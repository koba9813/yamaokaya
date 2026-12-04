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
        self, method: str, path: str, payload: dict | None = None, token: str | None = None
    ) -> tuple[int, dict]:
        data = json.dumps(payload).encode("utf-8") if payload is not None else None
        request = urllib.request.Request(self.base_url + path, data=data, method=method)
        if data is not None:
            request.add_header("Content-Type", "application/json")
        if token:
            request.add_header("Authorization", f"Bearer {token}")
        try:
            with urllib.request.urlopen(request, timeout=10) as response:
                return response.status, json.loads(response.read().decode("utf-8"))
        except urllib.error.HTTPError as error:
            return error.code, json.loads(error.read().decode("utf-8"))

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
