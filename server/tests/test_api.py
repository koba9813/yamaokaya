#!/usr/bin/env python3
"""フィードバック API のテスト（標準ライブラリの unittest のみ）。

実行:
    python -m unittest discover -s server/tests -v
"""

from __future__ import annotations

import json
import os
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))


class ApiTestCase(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.temp_dir = tempfile.TemporaryDirectory(ignore_cleanup_errors=True)
        os.environ["RAMEN_DB"] = str(Path(cls.temp_dir.name) / "test.db")

        import ramen_feedback_api

        # 環境変数を読み直すため、モジュールの定数を上書きする
        ramen_feedback_api.DB_PATH = os.environ["RAMEN_DB"]
        ramen_feedback_api.RATE_LIMIT_PER_MINUTE = 1000
        ramen_feedback_api.ADMIN_PASSWORD = "test-password"
        ramen_feedback_api.ADMIN_LOGIN_LIMIT_PER_MINUTE = 1000
        ramen_feedback_api.init_db()
        cls.api = ramen_feedback_api
        cls.server = ThreadingHTTPServer(("127.0.0.1", 0), ramen_feedback_api.Handler)
        cls.base_url = f"http://127.0.0.1:{cls.server.server_address[1]}"
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.shutdown()
        cls.server.server_close()
        cls.temp_dir.cleanup()

    def request(
        self,
        method: str,
        path: str,
        payload: dict | None = None,
        token: str | None = None,
        headers: dict | None = None,
    ) -> tuple[int, dict]:
        data = json.dumps(payload).encode("utf-8") if payload is not None else None
        request = urllib.request.Request(self.base_url + path, data=data, method=method)
        if data is not None:
            request.add_header("Content-Type", "application/json")
        if token:
            request.add_header("Authorization", f"Bearer {token}")
        for key, value in (headers or {}).items():
            request.add_header(key, value)
        try:
            with urllib.request.urlopen(request, timeout=10) as response:
                return response.status, json.loads(response.read().decode("utf-8"))
        except urllib.error.HTTPError as error:
            return error.code, json.loads(error.read().decode("utf-8"))

    def request_raw(
        self,
        method: str,
        path: str,
        payload: dict | None = None,
        headers: dict | None = None,
    ) -> tuple[int, dict, str]:
        data = json.dumps(payload).encode("utf-8") if payload is not None else None
        request = urllib.request.Request(self.base_url + path, data=data, method=method)
        if data is not None:
            request.add_header("Content-Type", "application/json")
        for key, value in (headers or {}).items():
            request.add_header(key, value)
        try:
            with urllib.request.urlopen(request, timeout=10) as response:
                return response.status, dict(response.headers), response.read().decode("utf-8")
        except urllib.error.HTTPError as error:
            return error.code, dict(error.headers), error.read().decode("utf-8")

    def admin_login(self) -> str:
        status, headers, body = self.request_raw(
            "POST", "/admin/api/login", {"password": "test-password"}
        )
        self.assertEqual(status, 200, body)
        cookie = headers.get("Set-Cookie", "").split(";")[0]
        self.assertTrue(cookie.startswith("ramen_admin="), headers)
        return cookie

    def create_thread(self, body: str = "起動時にクラッシュします") -> tuple[str, str]:
        status, payload = self.request(
            "POST",
            "/api/v1/threads",
            {"category": "bug", "body": body, "app_version": "V.beta4.0"},
        )
        self.assertEqual(status, 201, payload)
        return payload["thread_id"], payload["token"]

    def test_health(self) -> None:
        status, payload = self.request("GET", "/api/v1/health")
        self.assertEqual(status, 200)
        self.assertEqual(payload["status"], "ok")

    def test_thread_flow(self) -> None:
        thread_id, token = self.create_thread()

        status, payload = self.request("GET", f"/api/v1/threads/{thread_id}", token=token)
        self.assertEqual(status, 200)
        self.assertEqual(payload["category"], "bug")
        self.assertEqual(len(payload["messages"]), 1)
        self.assertEqual(payload["messages"][0]["role"], "user")

        status, payload = self.request(
            "POST", f"/api/v1/threads/{thread_id}/messages", {"body": "再現手順を追記します"}, token
        )
        self.assertEqual(status, 201)

        status, payload = self.request("GET", f"/api/v1/threads/{thread_id}", token=token)
        self.assertEqual(len(payload["messages"]), 2)

    def test_thread_requires_correct_token(self) -> None:
        thread_id, _ = self.create_thread("トークン確認")
        status, _ = self.request("GET", f"/api/v1/threads/{thread_id}", token="wrong-token")
        self.assertEqual(status, 404)

        status, _ = self.request("GET", f"/api/v1/threads/{thread_id}")
        self.assertEqual(status, 401)

    def test_thread_validation(self) -> None:
        status, _ = self.request("POST", "/api/v1/threads", {"category": "unknown", "body": "x"})
        self.assertEqual(status, 400)

        status, _ = self.request("POST", "/api/v1/threads", {"category": "idea", "body": ""})
        self.assertEqual(status, 400)

        status, _ = self.request("POST", "/api/v1/threads", {"category": "idea", "body": "x" * 2001})
        self.assertEqual(status, 400)

    def test_dev_reply_is_visible_to_user(self) -> None:
        thread_id, token = self.create_thread("返信テスト")
        self.api.init_db()
        with self.api.connect() as connection:
            connection.execute(
                "INSERT INTO messages (thread_id, role, body, created_at) VALUES (?, 'dev', ?, ?)",
                (thread_id, "修正版を公開しました", self.api.now_iso()),
            )
        status, payload = self.request("GET", f"/api/v1/threads/{thread_id}", token=token)
        self.assertEqual(status, 200)
        self.assertEqual(payload["messages"][-1]["role"], "dev")

    def test_shop_report_new_shop(self) -> None:
        status, payload = self.request(
            "POST",
            "/api/v1/shop-reports",
            {
                "kind": "new_shop",
                "shop_name": "ラーメン テスト",
                "category": "醤油",
                "lat": 36.12345,
                "lon": 140.12345,
                "comment": "駅前の新店です",
                "app_version": "V.beta4.0",
            },
        )
        self.assertEqual(status, 201, payload)
        self.assertTrue(payload["report_id"])

    def test_shop_report_requires_coordinates_for_new_shop(self) -> None:
        status, _ = self.request(
            "POST", "/api/v1/shop-reports", {"kind": "new_shop", "shop_name": "座標なし"}
        )
        self.assertEqual(status, 400)

    def test_shop_report_wrong_info_without_coordinates(self) -> None:
        status, _ = self.request(
            "POST",
            "/api/v1/shop-reports",
            {"kind": "wrong_info", "shop_name": "麺屋 テスト", "category": "家系", "comment": "家系ではありません"},
        )
        self.assertEqual(status, 201)

    def test_shop_report_rejects_out_of_range_coordinates(self) -> None:
        status, _ = self.request(
            "POST",
            "/api/v1/shop-reports",
            {"kind": "new_shop", "shop_name": "範囲外", "lat": 0.0, "lon": 0.0},
        )
        self.assertEqual(status, 400)

    # --- 管理画面（/admin） -------------------------------------------------
    def test_admin_requires_login(self) -> None:
        status, _, _ = self.request_raw("GET", "/admin/api/threads")
        self.assertEqual(status, 401)

        status, _, _ = self.request_raw("POST", "/admin/api/login", {"password": "wrong"})
        self.assertEqual(status, 401)

        status, _, _ = self.request_raw(
            "GET", "/admin/api/threads", headers={"Cookie": "ramen_admin=999.deadbeef"}
        )
        self.assertEqual(status, 401)

    def test_admin_ui_is_served(self) -> None:
        cookie = self.admin_login()
        status, headers, body = self.request_raw("GET", "/admin", headers={"Cookie": cookie})
        self.assertEqual(status, 200)
        self.assertIn("text/html", headers.get("Content-Type", ""))
        self.assertIn("Ramen is Doko?", body)

    def test_admin_disabled_without_password(self) -> None:
        original = self.api.ADMIN_PASSWORD
        self.api.ADMIN_PASSWORD = ""
        try:
            status, _, _ = self.request_raw("GET", "/admin")
            self.assertEqual(status, 404)
            status, _, _ = self.request_raw("POST", "/admin/api/login", {"password": "x"})
            self.assertEqual(status, 404)
        finally:
            self.api.ADMIN_PASSWORD = original

    def test_admin_reply_and_close(self) -> None:
        thread_id, token = self.create_thread("管理画面からの返信テスト")
        cookie = self.admin_login()

        status, _, body = self.request_raw(
            "GET", "/admin/api/threads", headers={"Cookie": cookie}
        )
        self.assertEqual(status, 200)
        threads = json.loads(body)["threads"]
        self.assertTrue(any(thread["id"] == thread_id for thread in threads))

        status, _, body = self.request_raw(
            "POST",
            f"/admin/api/threads/{thread_id}/messages",
            {"body": "修正版を公開しました"},
            headers={"Cookie": cookie},
        )
        self.assertEqual(status, 201, body)

        status, payload = self.request("GET", f"/api/v1/threads/{thread_id}", token=token)
        self.assertEqual(status, 200)
        self.assertEqual(payload["messages"][-1]["role"], "dev")
        self.assertEqual(payload["messages"][-1]["body"], "修正版を公開しました")

        status, _, body = self.request_raw(
            "POST", f"/admin/api/threads/{thread_id}", {"closed": True}, headers={"Cookie": cookie}
        )
        self.assertEqual(status, 200, body)

        status, _, body = self.request_raw(
            "GET", f"/admin/api/threads/{thread_id}", headers={"Cookie": cookie}
        )
        self.assertEqual(status, 200)
        self.assertTrue(json.loads(body)["thread"]["closed"])

        # アプリ側からも終了状態が見える
        status, payload = self.request("GET", f"/api/v1/threads/{thread_id}", token=token)
        self.assertTrue(payload["closed"])

    def test_admin_reports_flow(self) -> None:
        cookie = self.admin_login()
        status, payload = self.request(
            "POST",
            "/api/v1/shop-reports",
            {
                "kind": "new_shop",
                "shop_name": "GUI テスト店",
                "category": "醤油",
                "lat": 36.11111,
                "lon": 140.22222,
                "comment": "管理画面から確認する店舗",
            },
        )
        self.assertEqual(status, 201, payload)
        report_id = payload["report_id"]

        status, _, body = self.request_raw(
            "GET", "/admin/api/reports?status=open", headers={"Cookie": cookie}
        )
        self.assertEqual(status, 200)
        reports = json.loads(body)["reports"]
        self.assertTrue(any(report["id"] == report_id for report in reports))

        status, headers, body = self.request_raw(
            "GET", "/admin/api/reports.tsv", headers={"Cookie": cookie}
        )
        self.assertEqual(status, 200)
        self.assertIn("tab-separated-values", headers.get("Content-Type", ""))
        self.assertIn("GUI テスト店", body)

        status, _, body = self.request_raw(
            "POST",
            f"/admin/api/reports/{report_id}",
            {"status": "resolved"},
            headers={"Cookie": cookie},
        )
        self.assertEqual(status, 200, body)

        status, _, body = self.request_raw(
            "GET", "/admin/api/reports?status=resolved", headers={"Cookie": cookie}
        )
        self.assertTrue(any(item["id"] == report_id for item in json.loads(body)["reports"]))

        status, _, body = self.request_raw(
            "GET", "/admin/api/reports?status=open", headers={"Cookie": cookie}
        )
        self.assertFalse(any(item["id"] == report_id for item in json.loads(body)["reports"]))

    def test_admin_rejects_invalid_status(self) -> None:
        cookie = self.admin_login()
        status, _, _ = self.request_raw(
            "GET", "/admin/api/reports?status=bogus", headers={"Cookie": cookie}
        )
        self.assertEqual(status, 400)

    def test_rate_limit_cannot_be_bypassed_with_forwarded_for_header(self) -> None:
        """X-Forwarded-For を詐称してもレート制限を回避できない。"""
        original = self.api.RATE_LIMIT_PER_MINUTE
        self.api.RATE_LIMIT_PER_MINUTE = 1
        try:
            self.api._rate_buckets.clear()
            first, _ = self.request("POST", "/api/v1/threads", {"category": "other", "body": "1 通目"})
            forwarded = self.request(
                "POST",
                "/api/v1/threads",
                {"category": "other", "body": "2 通目"},
                headers={"X-Forwarded-For": "198.51.100.9"},
            )
            self.assertEqual(first, 201)
            self.assertEqual(forwarded[0], 429)
        finally:
            self.api.RATE_LIMIT_PER_MINUTE = original
            self.api._rate_buckets.clear()

    def test_admin_login_accepts_non_ascii_password(self) -> None:
        """非 ASCII のパスワードでも 500 にならずにログインできる。"""
        original = self.api.ADMIN_PASSWORD
        self.api.ADMIN_PASSWORD = "ぱすわーど"
        try:
            status, _, body = self.request_raw(
                "POST", "/admin/api/login", {"password": "ぱすわーど"}
            )
            self.assertEqual(status, 200, body)
            status, _, _ = self.request_raw("POST", "/admin/api/login", {"password": "ちがう"})
            self.assertEqual(status, 401)
        finally:
            self.api.ADMIN_PASSWORD = original

    def test_admin_cookie_is_secure(self) -> None:
        """管理 Cookie には常に Secure が付く。"""
        status, headers, body = self.request_raw(
            "POST", "/admin/api/login", {"password": "test-password"}
        )
        self.assertEqual(status, 200, body)
        self.assertIn("Secure", headers.get("Set-Cookie", ""))
        self.assertIn("HttpOnly", headers.get("Set-Cookie", ""))

    def test_admin_response_has_no_cors_header(self) -> None:
        cookie = self.admin_login()
        status, headers, _ = self.request_raw(
            "GET", "/admin/api/session", headers={"Cookie": cookie}
        )
        self.assertEqual(status, 200)
        self.assertIsNone(headers.get("Access-Control-Allow-Origin"))

    def test_report_tsv_escapes_tabs_and_formulas(self) -> None:
        """申請の店名にタブ・改行・数式が入っても TSV が壊れない。"""
        status, _ = self.request(
            "POST",
            "/api/v1/shop-reports",
            {
                "kind": "new_shop",
                "shop_name": "=1+1\t改行\n入り",
                "category": "その他",
                "lat": 35.0,
                "lon": 139.0,
                "app_version": "V.beta4.0",
            },
        )
        self.assertEqual(status, 201)
        cookie = self.admin_login()
        status, headers, body = self.request_raw(
            "GET", "/admin/api/reports.tsv", headers={"Cookie": cookie}
        )
        self.assertEqual(status, 200)
        line = [row for row in body.splitlines() if "35.00000" in row][0]
        self.assertEqual(len(line.split("\t")), 4)
        self.assertIn("'=1+1 改行 入り", line)

    def test_rate_limit(self) -> None:
        original = self.api.RATE_LIMIT_PER_MINUTE
        self.api.RATE_LIMIT_PER_MINUTE = 1
        try:
            self.api._rate_buckets.clear()
            first, _ = self.request("POST", "/api/v1/threads", {"category": "other", "body": "1 通目"})
            second, payload = self.request("POST", "/api/v1/threads", {"category": "other", "body": "2 通目"})
            self.assertEqual(first, 201)
            self.assertEqual(second, 429)
            self.assertIn("error", payload)
        finally:
            self.api.RATE_LIMIT_PER_MINUTE = original
            self.api._rate_buckets.clear()


if __name__ == "__main__":
    unittest.main()
