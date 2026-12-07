#!/usr/bin/env python3
"""Susutter API のテスト。

テスト用のソフトウェア認証器（ES256, UV フラグあり）を自前で用意し、
実際の WebAuthn のシリアライズ形式でやり取りする。

実行:
    python -m unittest discover -s server/tests -v
"""

from __future__ import annotations

import base64
import hashlib
import io
import json
import os
import struct
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec
from fido2 import cbor
from fido2.cose import ES256
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

RP_ID = "susutter.haya.win"
ORIGIN = "https://susutter.haya.win"
CERT = ["AA:BB:CC:DD"]


def b64u(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).decode("ascii").rstrip("=")


def unb64u(value: str) -> bytes:
    padding = "=" * (-len(value) % 4)
    return base64.urlsafe_b64decode(value + padding)


class TestAuthenticator:
    """1 つのパスキーを持つソフトウェア認証器（User Verification あり）。"""

    def __init__(self) -> None:
        self.private_key = ec.generate_private_key(ec.SECP256R1())
        self.credential_id = os.urandom(32)
        self.user_handle = b""
        self.rp_id = RP_ID
        self.sign_count = 0

    def create(self, payload: dict, origin: str) -> dict:
        public_key = payload["publicKey"]
        self.rp_id = public_key["rp"]["id"]
        self.user_handle = unb64u(public_key["user"]["id"])
        challenge = unb64u(public_key["challenge"])
        client_data = json.dumps(
            {"type": "webauthn.create", "challenge": b64u(challenge), "origin": origin},
            separators=(",", ":"),
        ).encode("utf-8")
        auth_data = (
            hashlib.sha256(self.rp_id.encode("utf-8")).digest()
            + bytes([0x45])  # user present + user verified + attested credential data
            + struct.pack(">I", self.sign_count)
            + b"\x00" * 16
            + struct.pack(">H", len(self.credential_id))
            + self.credential_id
            + cbor.encode(ES256.from_cryptography_key(self.private_key.public_key()))
        )
        attestation = cbor.encode({"authData": auth_data, "fmt": "none", "attStmt": {}})
        return {
            "id": b64u(self.credential_id),
            "rawId": b64u(self.credential_id),
            "type": "public-key",
            "authenticatorAttachment": "platform",
            "clientExtensionResults": {},
            "response": {
                "clientDataJSON": b64u(client_data),
                "attestationObject": b64u(attestation),
                "transports": ["internal"],
            },
        }

    def get(self, payload: dict, origin: str) -> dict:
        challenge = unb64u(payload["publicKey"]["challenge"])
        client_data = json.dumps(
            {"type": "webauthn.get", "challenge": b64u(challenge), "origin": origin},
            separators=(",", ":"),
        ).encode("utf-8")
        self.sign_count += 1
        auth_data = (
            hashlib.sha256(self.rp_id.encode("utf-8")).digest()
            + bytes([0x05])  # user present + user verified
            + struct.pack(">I", self.sign_count)
        )
        signature = self.private_key.sign(
            auth_data + hashlib.sha256(client_data).digest(), ec.ECDSA(hashes.SHA256())
        )
        return {
            "id": b64u(self.credential_id),
            "rawId": b64u(self.credential_id),
            "type": "public-key",
            "clientExtensionResults": {},
            "response": {
                "clientDataJSON": b64u(client_data),
                "authenticatorData": b64u(auth_data),
                "signature": b64u(signature),
                "userHandle": b64u(self.user_handle),
            },
        }


class SusutterTestCase(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.temp_dir = tempfile.TemporaryDirectory(ignore_cleanup_errors=True)
        root = Path(cls.temp_dir.name)

        import susutter_api

        susutter_api.DB_PATH = str(root / "susutter.db")
        susutter_api.MEDIA_DIR = root / "media"
        susutter_api.RP_ID = RP_ID
        susutter_api.ORIGIN = ORIGIN
        susutter_api.EXPECTED_ORIGINS = [ORIGIN]
        susutter_api.APP_CERT_SHA256 = CERT
        susutter_api.APP_PACKAGE = "win.haya.doko"
        susutter_api.POSTS_PER_HOUR = 1000
        susutter_api.init_db()

        cls.api = susutter_api
        cls.server = ThreadingHTTPServer(("127.0.0.1", 0), susutter_api.Handler)
        cls.base_url = f"http://127.0.0.1:{cls.server.server_address[1]}"
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.shutdown()
        cls.server.server_close()
        cls.temp_dir.cleanup()

    # --- ヘルパー -------------------------------------------------------
    def call(
        self,
        method: str,
        path: str,
        payload: dict | None = None,
        token: str | None = None,
        raw: bytes | None = None,
        content_type: str | None = None,
    ) -> tuple[int, object]:
        data = raw
        if payload is not None:
            data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            content_type = "application/json; charset=utf-8"
        request = urllib.request.Request(self.base_url + path, data=data, method=method)
        if content_type:
            request.add_header("Content-Type", content_type)
        if token:
            request.add_header("Authorization", f"Bearer {token}")
        request.add_header("CF-Connecting-IP", "203.0.113.7")
        try:
            with urllib.request.urlopen(request, timeout=15) as response:
                body = response.read()
                if response.headers.get("Content-Type", "").startswith("application/json"):
                    return response.status, json.loads(body.decode("utf-8"))
                return response.status, body
        except urllib.error.HTTPError as error:
            body = error.read()
            try:
                return error.code, json.loads(body.decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError):
                return error.code, body

    def register(self, display_name: str = "テスト") -> tuple[str, dict]:
        status, payload = self.call(
            "POST", "/api/v1/register/options", {"display_name": display_name}
        )
        self.assertEqual(status, 200, payload)
        device = TestAuthenticator()
        attestation = device.create(payload, ORIGIN)
        status, verified = self.call(
            "POST",
            "/api/v1/register/verify",
            {"session_id": payload["session_id"], "credential": attestation},
        )
        self.assertEqual(status, 201, verified)
        return verified["token"], {"device": device, "user": verified["user"]}

    def login(self, device: TestAuthenticator) -> str:
        status, payload = self.call("POST", "/api/v1/login/options", {})
        self.assertEqual(status, 200, payload)
        assertion = device.get(payload, ORIGIN)
        status, verified = self.call(
            "POST",
            "/api/v1/login/verify",
            {"session_id": payload["session_id"], "credential": assertion},
        )
        self.assertEqual(status, 200, verified)
        return verified["token"]

    @staticmethod
    def sample_jpeg(width: int = 1200, height: int = 900) -> bytes:
        buffer = io.BytesIO()
        Image.new("RGB", (width, height), (200, 60, 40)).save(buffer, format="JPEG", quality=92)
        return buffer.getvalue()

    # --- 公開エンドポイント ---------------------------------------------
    def test_health_and_assetlinks(self) -> None:
        status, payload = self.call("GET", "/api/v1/health")
        self.assertEqual(status, 200)
        self.assertEqual(payload["status"], "ok")

        status, payload = self.call("GET", "/.well-known/assetlinks.json")
        self.assertEqual(status, 200)
        self.assertEqual(payload[0]["target"]["package_name"], "win.haya.doko")
        self.assertIn("delegate_permission/common.get_login_creds", payload[0]["relation"])
        self.assertEqual(payload[0]["target"]["sha256_cert_fingerprints"], CERT)

    def test_feed_requires_login(self) -> None:
        status, _ = self.call("GET", "/api/v1/posts")
        self.assertEqual(status, 401)
        status, _ = self.call("GET", "/api/v1/me")
        self.assertEqual(status, 401)
        status, _ = self.call("GET", "/media/1.jpg")
        self.assertEqual(status, 401)

    # --- パスキー -------------------------------------------------------
    def test_passkey_register_and_login(self) -> None:
        token, context = self.register("パスキー太郎")
        status, payload = self.call("GET", "/api/v1/me", token=token)
        self.assertEqual(status, 200)
        self.assertEqual(payload["user"]["display_name"], "パスキー太郎")

        new_token = self.login(context["device"])
        status, payload = self.call("GET", "/api/v1/me", token=new_token)
        self.assertEqual(status, 200)
        self.assertEqual(payload["user"]["handle"], context["user"]["handle"])

    def test_login_rejects_unknown_passkey(self) -> None:
        status, payload = self.call("POST", "/api/v1/login/options", {})
        self.assertEqual(status, 200, payload)
        stranger = TestAuthenticator()
        stranger.create(self.call("POST", "/api/v1/register/options", {})[1], ORIGIN)
        assertion = stranger.get(payload, ORIGIN)
        status, body = self.call(
            "POST",
            "/api/v1/login/verify",
            {"session_id": payload["session_id"], "credential": assertion},
        )
        self.assertEqual(status, 401, body)

    def test_challenge_cannot_be_reused(self) -> None:
        status, payload = self.call("POST", "/api/v1/register/options", {})
        self.assertEqual(status, 200)
        device = TestAuthenticator()
        attestation = device.create(payload, ORIGIN)
        first = self.call(
            "POST",
            "/api/v1/register/verify",
            {"session_id": payload["session_id"], "credential": attestation},
        )
        self.assertEqual(first[0], 201, first[1])
        second = self.call(
            "POST",
            "/api/v1/register/verify",
            {"session_id": payload["session_id"], "credential": attestation},
        )
        self.assertEqual(second[0], 400, second[1])

    def test_duplicate_passkey_is_rejected(self) -> None:
        _, context = self.register("重複テスト")
        status, payload = self.call("POST", "/api/v1/register/options", {})
        self.assertEqual(status, 200)
        attestation = context["device"].create(payload, ORIGIN)
        status, body = self.call(
            "POST",
            "/api/v1/register/verify",
            {"session_id": payload["session_id"], "credential": attestation},
        )
        self.assertEqual(status, 409, body)

    def test_tampered_assertion_is_rejected(self) -> None:
        _, context = self.register("改ざんテスト")
        status, payload = self.call("POST", "/api/v1/login/options", {})
        assertion = context["device"].get(payload, ORIGIN)
        # 署名だけ別の鍵で作られたものに差し替える
        forged = TestAuthenticator()
        forged.credential_id = context["device"].credential_id
        forged.rp_id = RP_ID
        forged.sign_count = context["device"].sign_count
        assert payload is not None
        broken = forged.get(payload, ORIGIN)
        status, body = self.call(
            "POST",
            "/api/v1/login/verify",
            {"session_id": payload["session_id"], "credential": broken},
        )
        self.assertEqual(status, 401, body)

    # --- 投稿 -----------------------------------------------------------
    def test_post_like_delete_flow(self) -> None:
        token, _ = self.register("投稿テスト")
        status, payload = self.call(
            "POST",
            "/api/v1/posts",
            {
                "shop_name": "麺屋 テスト",
                "category": "醤油",
                "lat": 36.12345,
                "lon": 140.12345,
                "caption": "今日の一杯",
            },
            token=token,
        )
        self.assertEqual(status, 201, payload)
        post_id = payload["post_id"]

        status, uploaded = self.call(
            "POST",
            f"/api/v1/posts/{post_id}/image",
            raw=self.sample_jpeg(3000, 2000),
            content_type="image/jpeg",
            token=token,
        )
        self.assertEqual(status, 201, uploaded)
        self.assertEqual(uploaded["width"], 2048)
        self.assertLess(uploaded["height"], 2048)

        status, feed = self.call("GET", "/api/v1/posts", token=token)
        self.assertEqual(status, 200)
        post = next(item for item in feed["posts"] if item["id"] == post_id)
        self.assertEqual(post["shop_name"], "麺屋 テスト")
        self.assertEqual(post["likes"], 0)
        self.assertTrue(post["mine"])
        self.assertFalse(post["liked"])
        self.assertEqual(post["image_url"], f"/media/{post_id}.jpg")

        status, media = self.call("GET", f"/media/{post_id}.jpg", token=token)
        self.assertEqual(status, 200)
        self.assertTrue(media.startswith(b"\xff\xd8\xff"))

        status, liked = self.call("POST", f"/api/v1/posts/{post_id}/like", token=token)
        self.assertEqual(status, 200, liked)
        self.assertEqual(liked["likes"], 1)
        status, liked = self.call("POST", f"/api/v1/posts/{post_id}/like", token=token)
        self.assertEqual(liked["likes"], 1)

        status, feed = self.call("GET", "/api/v1/posts", token=token)
        post = next(item for item in feed["posts"] if item["id"] == post_id)
        self.assertTrue(post["liked"])

        status, unliked = self.call("DELETE", f"/api/v1/posts/{post_id}/like", token=token)
        self.assertEqual(status, 200, unliked)
        self.assertEqual(unliked["likes"], 0)

        status, deleted = self.call("DELETE", f"/api/v1/posts/{post_id}", token=token)
        self.assertEqual(status, 200, deleted)
        status, _ = self.call("GET", f"/media/{post_id}.jpg", token=token)
        self.assertEqual(status, 404)

    def test_other_users_post_cannot_be_deleted(self) -> None:
        owner_token, _ = self.register("持ち主")
        other_token, _ = self.register("他人")
        status, payload = self.call(
            "POST", "/api/v1/posts", {"shop_name": "削除テスト"}, token=owner_token
        )
        self.assertEqual(status, 201, payload)
        post_id = payload["post_id"]
        self.call(
            "POST",
            f"/api/v1/posts/{post_id}/image",
            raw=self.sample_jpeg(600, 400),
            content_type="image/jpeg",
            token=owner_token,
        )
        status, body = self.call("DELETE", f"/api/v1/posts/{post_id}", token=other_token)
        self.assertEqual(status, 403, body)

    def test_post_without_image_is_not_in_feed(self) -> None:
        token, _ = self.register("画像なし")
        status, payload = self.call(
            "POST", "/api/v1/posts", {"shop_name": "画像なし店"}, token=token
        )
        self.assertEqual(status, 201, payload)
        status, feed = self.call("GET", "/api/v1/posts", token=token)
        self.assertFalse(any(item["id"] == payload["post_id"] for item in feed["posts"]))

    def test_image_validation(self) -> None:
        token, _ = self.register("画像検証")
        status, payload = self.call(
            "POST", "/api/v1/posts", {"shop_name": "検証店"}, token=token
        )
        post_id = payload["post_id"]
        status, body = self.call(
            "POST",
            f"/api/v1/posts/{post_id}/image",
            raw=b"not an image",
            content_type="image/jpeg",
            token=token,
        )
        self.assertEqual(status, 415, body)

    def test_oversized_image_pixels_are_rejected(self) -> None:
        """画素数が上限を超える画像は 413 で弾く（バイト数が少なくても通さない）。"""
        token, _ = self.register("画素上限")
        status, payload = self.call(
            "POST", "/api/v1/posts", {"shop_name": "画素検査店"}, token=token
        )
        post_id = payload["post_id"]

        buffer = io.BytesIO()
        Image.new("RGB", (20, 20), (200, 30, 30)).save(buffer, format="PNG")

        original = self.api.MAX_IMAGE_PIXELS
        self.api.MAX_IMAGE_PIXELS = 100
        try:
            status, body = self.call(
                "POST",
                f"/api/v1/posts/{post_id}/image",
                raw=buffer.getvalue(),
                content_type="image/png",
                token=token,
            )
        finally:
            self.api.MAX_IMAGE_PIXELS = original
        self.assertEqual(status, 413, body)
    def test_caption_and_shop_validation(self) -> None:
        token, _ = self.register("入力検証")
        status, _ = self.call(
            "POST", "/api/v1/posts", {"shop_name": "検証", "caption": "あ" * 301}, token=token
        )
        self.assertEqual(status, 400)
        status, _ = self.call("POST", "/api/v1/posts", {"shop_name": ""}, token=token)
        self.assertEqual(status, 400)
        status, _ = self.call(
            "POST", "/api/v1/posts", {"shop_name": "検証", "lat": 10.0, "lon": 140.0}, token=token
        )
        self.assertEqual(status, 400)

    def test_logout_invalidates_session(self) -> None:
        token, _ = self.register("ログアウト")
        status, _ = self.call("POST", "/api/v1/logout", token=token)
        self.assertEqual(status, 200)
        status, _ = self.call("GET", "/api/v1/me", token=token)
        self.assertEqual(status, 401)


if __name__ == "__main__":
    unittest.main()
