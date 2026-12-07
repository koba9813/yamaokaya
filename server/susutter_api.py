#!/usr/bin/env python3
"""Susutter API — ラーメンの写真を送り合う付属 SNS のサーバー。

「Ramen is Doko?」を入れた人だけが使える、小さな写真 SNS。投稿は店舗に紐づく。

- 認証はパスキー（WebAuthn, discoverable credential）。パスワードもメールアドレスも持たない
- 投稿画像はサーバーで EXIF を落として JPEG に正規化し、サムネイルも作る
- フィードと画像の閲覧にもログイン（Bearer セッション）が要る

依存（venv に入れる）: webauthn, Pillow
    python3 -m venv ~/susutter/venv
    ~/susutter/venv/bin/pip install webauthn Pillow

環境変数:
    SUSUTTER_DB            SQLite のパス（既定: ./susutter.db）
    SUSUTTER_MEDIA         画像の保存先（既定: ./media）
    SUSUTTER_HOST          待ち受け（既定: 127.0.0.1）
    SUSUTTER_PORT          ポート（既定: 8791）
    SUSUTTER_RP_ID         パスキーの RP ID（既定: susutter.haya.win）
    SUSUTTER_ORIGIN        期待するオリジン（既定: https://susutter.haya.win）
    SUSUTTER_APP_PACKAGE   assetlinks のパッケージ名（既定: win.haya.doko）
    SUSUTTER_APP_CERT_SHA256  assetlinks に載せる署名証明書（カンマ区切り）
起動:
    ~/susutter/venv/bin/python susutter_api.py
"""

from __future__ import annotations

import io
import json
import os
import re
import secrets
import sqlite3
import sys
import threading
import time
from collections import defaultdict, deque
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs

from PIL import Image, ImageOps, UnidentifiedImageError

# 画素数の上限。バイト数だけの制限では、単色の巨大 PNG で数百 MB を確保させられる。
MAX_IMAGE_PIXELS = 30_000_000
Image.MAX_IMAGE_PIXELS = MAX_IMAGE_PIXELS
from webauthn import (
    generate_authentication_options,
    generate_registration_options,
    options_to_json,
    verify_authentication_response,
    verify_registration_response,
)
from webauthn.helpers import base64url_to_bytes
from webauthn.helpers.exceptions import (
    InvalidAuthenticationResponse,
    InvalidRegistrationResponse,
)
from webauthn.helpers.structs import (
    AttestationConveyancePreference,
    AuthenticatorAttachment,
    AuthenticatorSelectionCriteria,
    ResidentKeyRequirement,
    UserVerificationRequirement,
)

DB_PATH = os.environ.get("SUSUTTER_DB", "susutter.db")
MEDIA_DIR = Path(os.environ.get("SUSUTTER_MEDIA", "media"))
HOST = os.environ.get("SUSUTTER_HOST", "127.0.0.1")
PORT = int(os.environ.get("SUSUTTER_PORT", "8791"))
RP_ID = os.environ.get("SUSUTTER_RP_ID", "susutter.haya.win")
RP_NAME = os.environ.get("SUSUTTER_RP_NAME", "Susutter")
ORIGIN = os.environ.get("SUSUTTER_ORIGIN", "https://susutter.haya.win")
# WebAuthn の expected_origin。Android アプリのパスキーは
# `android:apk-key-hash:<署名証明書の SHA-256（base64url）>` を送ってくる
EXPECTED_ORIGINS = [
    value.strip()
    for value in os.environ.get("SUSUTTER_ORIGINS", ORIGIN).split(",")
    if value.strip()
]
APP_PACKAGE = os.environ.get("SUSUTTER_APP_PACKAGE", "win.haya.doko")
APP_CERT_SHA256 = [
    value.strip()
    for value in os.environ.get("SUSUTTER_APP_CERT_SHA256", "").split(",")
    if value.strip()
]

SESSION_DAYS = 30
CEREMONY_SECONDS = 300
MAX_BODY_BYTES = 64 * 1024
MAX_IMAGE_BYTES = 12 * 1024 * 1024
IMAGE_MAX_DIMENSION = 2048
IMAGE_QUALITY = 90
THUMB_MAX_DIMENSION = 480
THUMB_QUALITY = 82

MAX_CAPTION = 300
MAX_SHOP_NAME = 60
MAX_CATEGORY = 40
MAX_DISPLAY_NAME = 24
FEED_PAGE_DEFAULT = 20
FEED_PAGE_MAX = 50

POSTS_PER_HOUR = 20
LIKES_PER_MINUTE = 120

_thread_local = threading.local()
_rate_lock = threading.Lock()
_rate_buckets: dict[str, deque[float]] = defaultdict(deque)


def now() -> datetime:
    return datetime.now(timezone.utc)


def now_iso() -> str:
    return now().isoformat(timespec="seconds")


def connect() -> sqlite3.Connection:
    connection = sqlite3.connect(DB_PATH, timeout=10)
    connection.row_factory = sqlite3.Row
    connection.execute("PRAGMA journal_mode=WAL")
    connection.execute("PRAGMA foreign_keys=ON")
    return connection


def init_db() -> None:
    MEDIA_DIR.mkdir(parents=True, exist_ok=True)
    with connect() as connection:
        connection.executescript(
            """
            CREATE TABLE IF NOT EXISTS users (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                handle TEXT NOT NULL UNIQUE,
                display_name TEXT NOT NULL,
                created_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS credentials (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                credential_id TEXT NOT NULL UNIQUE,
                public_key BLOB NOT NULL,
                sign_count INTEGER NOT NULL DEFAULT 0,
                transports TEXT,
                backed_up INTEGER NOT NULL DEFAULT 0,
                created_at TEXT NOT NULL,
                last_used_at TEXT
            );
            CREATE INDEX IF NOT EXISTS idx_credentials_user ON credentials(user_id);
            CREATE TABLE IF NOT EXISTS sessions (
                token_hash TEXT PRIMARY KEY,
                user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                created_at TEXT NOT NULL,
                expires_at TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS ceremonies (
                id TEXT PRIMARY KEY,
                kind TEXT NOT NULL,
                challenge BLOB NOT NULL,
                user_id INTEGER,
                display_name TEXT,
                created_at TEXT NOT NULL,
                expires_at TEXT NOT NULL,
                used INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS posts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                shop_name TEXT NOT NULL,
                category TEXT,
                lat REAL,
                lon REAL,
                caption TEXT,
                image TEXT,
                width INTEGER,
                height INTEGER,
                created_at TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_posts_created ON posts(created_at DESC, id DESC);
            CREATE TABLE IF NOT EXISTS likes (
                post_id INTEGER NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
                user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                created_at TEXT NOT NULL,
                PRIMARY KEY (post_id, user_id)
            );
            """
        )


class ApiError(Exception):
    def __init__(self, status: int, message: str) -> None:
        super().__init__(message)
        self.status = status
        self.message = message


# --- 汎用 ---------------------------------------------------------------


def rate_limit(bucket: str, key: str, limit: int, window_seconds: int = 60) -> None:
    now_monotonic = time.monotonic()
    window_start = now_monotonic - window_seconds
    with _rate_lock:
        entries = _rate_buckets[f"{bucket}:{key}"]
        while entries and entries[0] < window_start:
            entries.popleft()
        if len(entries) >= limit:
            raise ApiError(429, "リクエストが多すぎます。しばらく待ってからお試しください")
        entries.append(now_monotonic)


def require_text(
    value: object, field: str, max_length: int, *, required: bool = True
) -> str:
    if value is None:
        if required:
            raise ApiError(400, f"{field} は必須です")
        return ""
    if not isinstance(value, str):
        raise ApiError(400, f"{field} は文字列で指定してください")
    text = value.strip()
    if required and not text:
        raise ApiError(400, f"{field} は必須です")
    if len(text) > max_length:
        raise ApiError(400, f"{field} は {max_length} 文字以内で指定してください")
    if any(ord(ch) < 32 and ch not in "\n\t" for ch in text):
        raise ApiError(400, f"{field} に使用できない文字が含まれています")
    return text


def optional_float(value: object, field: str, minimum: float, maximum: float) -> float | None:
    if value is None or value == "":
        return None
    try:
        number = float(value)
    except (TypeError, ValueError):
        raise ApiError(400, f"{field} は数値で指定してください") from None
    if not minimum <= number <= maximum:
        raise ApiError(400, f"{field} は {minimum}〜{maximum} の範囲で指定してください")
    return round(number, 5)


def hash_token(token: str) -> str:
    import hashlib

    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def new_handle() -> str:
    return "r" + secrets.token_hex(5)


def new_display_name() -> str:
    return f"ラーメン好き #{secrets.token_hex(2)}"


# --- 画像 ---------------------------------------------------------------


def looks_like_image(raw: bytes) -> bool:
    return raw.startswith(b"\xff\xd8\xff") or raw.startswith(b"\x89PNG\r\n\x1a\n")


def encode_image(raw: bytes) -> tuple[bytes, bytes, int, int]:
    """アップロードされた画像を、EXIF を落とした JPEG とサムネイルにする。"""
    if not looks_like_image(raw):
        raise ApiError(415, "JPEG または PNG を送ってください")
    try:
        with Image.open(io.BytesIO(raw)) as source:
            pixel_count = source.size[0] * source.size[1]
            if pixel_count > MAX_IMAGE_PIXELS:
                raise ApiError(413, "画像の解像度が大きすぎます")
            source.load()
            image = ImageOps.exif_transpose(source)
            if image.mode not in ("RGB", "L"):
                image = image.convert("RGB")
            image.thumbnail((IMAGE_MAX_DIMENSION, IMAGE_MAX_DIMENSION), Image.LANCZOS)
            full = io.BytesIO()
            image.save(full, format="JPEG", quality=IMAGE_QUALITY, optimize=True, progressive=True)
            width, height = image.size
            thumb_image = image.copy()
            thumb_image.thumbnail((THUMB_MAX_DIMENSION, THUMB_MAX_DIMENSION), Image.LANCZOS)
            thumb = io.BytesIO()
            thumb_image.save(thumb, format="JPEG", quality=THUMB_QUALITY, optimize=True)
    except UnidentifiedImageError:
        raise ApiError(415, "画像として読み取れませんでした") from None
    except Image.DecompressionBombError:
        raise ApiError(413, "画像が大きすぎます") from None
    except ApiError:
        raise
    except OSError:
        # 途中で切れた JPEG などは Pillow が OSError を投げる
        raise ApiError(415, "画像として読み取れませんでした") from None
    return full.getvalue(), thumb.getvalue(), width, height


# --- ハンドラ -----------------------------------------------------------


class Handler(BaseHTTPRequestHandler):
    server_version = "Susutter/1.0"
    protocol_version = "HTTP/1.1"
    # 何も送ってこない接続をぶら下げられ続けないようにする
    timeout = 15

    # --- ルーティング ---------------------------------------------------
    def do_GET(self) -> None:  # noqa: N802
        try:
            path, query = self.split_path()
            if path in ("/health", "/api/v1/health"):
                self.send_json(200, {"status": "ok", "time": now_iso()})
                return
            if path == "/.well-known/assetlinks.json":
                self.serve_assetlinks()
                return
            if path == "/api/v1/me":
                user = self.require_user()
                self.send_json(200, {"user": self.user_json(user)})
                return
            if path == "/api/v1/posts":
                self.handle_feed(query)
                return
            if path.startswith("/media/"):
                self.serve_media(path)
                return
            raise ApiError(404, "not found")
        except ApiError as error:
            self.send_json(error.status, {"error": error.message})
        except BrokenPipeError:
            pass
        except Exception as error:  # noqa: BLE001
            self.log_error("unhandled: %s", error)
            self.send_json(500, {"error": "internal error"})

    def do_POST(self) -> None:  # noqa: N802
        try:
            path, _ = self.split_path()
            if path == "/api/v1/register/options":
                self.handle_register_options()
                return
            if path == "/api/v1/register/verify":
                self.handle_register_verify()
                return
            if path == "/api/v1/login/options":
                self.handle_login_options()
                return
            if path == "/api/v1/login/verify":
                self.handle_login_verify()
                return
            if path == "/api/v1/logout":
                self.handle_logout()
                return
            if path == "/api/v1/posts":
                self.handle_create_post()
                return
            match = re.fullmatch(r"/api/v1/posts/(\d+)/image", path)
            if match:
                self.handle_upload_image(int(match.group(1)))
                return
            match = re.fullmatch(r"/api/v1/posts/(\d+)/like", path)
            if match:
                self.handle_like(int(match.group(1)), liked=True)
                return
            raise ApiError(404, "not found")
        except ApiError as error:
            self.send_json(error.status, {"error": error.message})
        except BrokenPipeError:
            pass
        except Exception as error:  # noqa: BLE001
            self.log_error("unhandled: %s", error)
            self.send_json(500, {"error": "internal error"})

    def do_DELETE(self) -> None:  # noqa: N802
        try:
            path, _ = self.split_path()
            if path == "/api/v1/logout":
                self.handle_logout()
                return
            match = re.fullmatch(r"/api/v1/posts/(\d+)/like", path)
            if match:
                self.handle_like(int(match.group(1)), liked=False)
                return
            match = re.fullmatch(r"/api/v1/posts/(\d+)", path)
            if match:
                self.handle_delete_post(int(match.group(1)))
                return
            raise ApiError(404, "not found")
        except ApiError as error:
            self.send_json(error.status, {"error": error.message})
        except BrokenPipeError:
            pass
        except Exception as error:  # noqa: BLE001
            self.log_error("unhandled: %s", error)
            self.send_json(500, {"error": "internal error"})

    # --- パスキー -------------------------------------------------------
    def handle_register_options(self) -> None:
        rate_limit("register-options", self.client_ip(), 20)
        payload = self.read_json_body()
        display_name = (
            require_text(payload.get("display_name"), "display_name", MAX_DISPLAY_NAME, required=False)
            or new_display_name()
        )
        # user_id は 16 バイトの乱数。登録完了までユーザー行は作らない
        user_handle = secrets.token_hex(8)
        options = generate_registration_options(
            rp_id=RP_ID,
            rp_name=RP_NAME,
            user_id=user_handle.encode("utf-8"),
            user_name=new_handle(),
            user_display_name=display_name,
            authenticator_selection=AuthenticatorSelectionCriteria(
                authenticator_attachment=AuthenticatorAttachment.PLATFORM,
                resident_key=ResidentKeyRequirement.REQUIRED,
                user_verification=UserVerificationRequirement.REQUIRED,
            ),
            attestation=AttestationConveyancePreference.NONE,
        )
        ceremony_id = self.create_ceremony(
            kind="register", challenge=options.challenge, display_name=display_name, user_handle=user_handle
        )
        self.send_json(200, {"session_id": ceremony_id, "publicKey": json.loads(options_to_json(options))})

    def handle_register_verify(self) -> None:
        rate_limit("register-verify", self.client_ip(), 20)
        payload = self.read_json_body()
        ceremony = self.take_ceremony(require_text(payload.get("session_id"), "session_id", 64), "register")
        credential = payload.get("credential")
        if not isinstance(credential, dict):
            raise ApiError(400, "credential が必要です")
        try:
            verified = verify_registration_response(
                credential=json.dumps(credential),
                expected_challenge=ceremony["challenge"],
                expected_rp_id=RP_ID,
                expected_origin=EXPECTED_ORIGINS,
                require_user_verification=True,
            )
        except InvalidRegistrationResponse as error:
            raise ApiError(400, f"パスキーを確認できませんでした（{error}）") from None

        display_name = ceremony["display_name"] or new_display_name()
        user_handle = ceremony["user_handle"] or secrets.token_hex(8)
        timestamp = now_iso()
        with connect() as connection:
            existing = connection.execute(
                "SELECT user_id FROM credentials WHERE credential_id = ?",
                (self.credential_key(verified.credential_id),),
            ).fetchone()
            if existing is not None:
                raise ApiError(409, "このパスキーは登録済みです")
            cursor = connection.execute(
                "INSERT INTO users (handle, display_name, created_at) VALUES (?, ?, ?)",
                (user_handle, display_name[:MAX_DISPLAY_NAME], timestamp),
            )
            user_id = int(cursor.lastrowid)
            connection.execute(
                "INSERT INTO credentials"
                " (user_id, credential_id, public_key, sign_count, transports, backed_up, created_at)"
                " VALUES (?, ?, ?, ?, ?, ?, ?)",
                (
                    user_id,
                    self.credential_key(verified.credential_id),
                    verified.credential_public_key,
                    verified.sign_count,
                    json.dumps(payload.get("transports") or []),
                    1 if verified.credential_backed_up else 0,
                    timestamp,
                ),
            )
            user = connection.execute("SELECT * FROM users WHERE id = ?", (user_id,)).fetchone()
            token = self.create_session(connection, user_id)
        self.send_json(201, {"token": token, "user": self.user_json(user)})

    def handle_login_options(self) -> None:
        rate_limit("login-options", self.client_ip(), 30)
        options = generate_authentication_options(
            rp_id=RP_ID,
            user_verification=UserVerificationRequirement.REQUIRED,
        )
        ceremony_id = self.create_ceremony(kind="login", challenge=options.challenge)
        self.send_json(200, {"session_id": ceremony_id, "publicKey": json.loads(options_to_json(options))})

    def handle_login_verify(self) -> None:
        rate_limit("login-verify", self.client_ip(), 30)
        payload = self.read_json_body()
        ceremony = self.take_ceremony(require_text(payload.get("session_id"), "session_id", 64), "login")
        credential = payload.get("credential")
        if not isinstance(credential, dict):
            raise ApiError(400, "credential が必要です")
        key = self.credential_key_from_assertion(credential)
        with connect() as connection:
            row = connection.execute(
                "SELECT c.*, u.id AS uid FROM credentials c JOIN users u ON u.id = c.user_id"
                " WHERE c.credential_id = ?",
                (key,),
            ).fetchone()
            if row is None:
                raise ApiError(401, "このパスキーは登録されていません")
            try:
                verified = verify_authentication_response(
                    credential=json.dumps(credential),
                    expected_challenge=ceremony["challenge"],
                    expected_rp_id=RP_ID,
                    expected_origin=EXPECTED_ORIGINS,
                    credential_public_key=row["public_key"],
                    credential_current_sign_count=row["sign_count"],
                    require_user_verification=True,
                )
            except InvalidAuthenticationResponse as error:
                raise ApiError(401, f"ログインできませんでした（{error}）") from None
            connection.execute(
                "UPDATE credentials SET sign_count = ?, last_used_at = ? WHERE id = ?",
                (verified.new_sign_count, now_iso(), row["id"]),
            )
            token = self.create_session(connection, row["uid"])
            user = connection.execute("SELECT * FROM users WHERE id = ?", (row["uid"],)).fetchone()
        self.send_json(200, {"token": token, "user": self.user_json(user)})

    def handle_logout(self) -> None:
        token = self.bearer_token(required=False)
        if token:
            with connect() as connection:
                connection.execute("DELETE FROM sessions WHERE token_hash = ?", (hash_token(token),))
        self.send_json(200, {"ok": True})

    # --- 投稿 -----------------------------------------------------------
    def handle_feed(self, query: dict[str, list[str]]) -> None:
        user = self.require_user()
        try:
            limit = int((query.get("limit") or [FEED_PAGE_DEFAULT])[0])
        except ValueError:
            limit = FEED_PAGE_DEFAULT
        limit = max(1, min(limit, FEED_PAGE_MAX))
        before = (query.get("before") or [""])[0]
        sql = (
            "SELECT p.id, p.user_id, p.shop_name, p.category, p.caption, p.created_at, p.width, p.height,"
            " u.display_name AS author,"
            " (SELECT COUNT(*) FROM likes l WHERE l.post_id = p.id) AS likes,"
            " EXISTS(SELECT 1 FROM likes l WHERE l.post_id = p.id AND l.user_id = ?) AS liked"
            " FROM posts p JOIN users u ON u.id = p.user_id"
            " WHERE p.image IS NOT NULL"
        )
        parameters: list = [user["id"]]
        if before.isdigit():
            sql += " AND p.id < ?"
            parameters.append(int(before))
        sql += " ORDER BY p.id DESC LIMIT ?"
        parameters.append(limit + 1)
        with connect() as connection:
            rows = connection.execute(sql, parameters).fetchall()
        posts = [self.post_json(row, user["id"]) for row in rows[:limit]]
        next_before = rows[limit - 1]["id"] if len(rows) > limit else None
        self.send_json(200, {"posts": posts, "next_before": next_before})

    def handle_create_post(self) -> None:
        user = self.require_user()
        rate_limit("posts", str(user["id"]), POSTS_PER_HOUR, window_seconds=3600)
        payload = self.read_json_body()
        shop_name = require_text(payload.get("shop_name"), "shop_name", MAX_SHOP_NAME)
        category = require_text(payload.get("category"), "category", MAX_CATEGORY, required=False)
        caption = require_text(payload.get("caption"), "caption", MAX_CAPTION, required=False)
        lat = optional_float(payload.get("lat"), "lat", 20.0, 50.0)
        lon = optional_float(payload.get("lon"), "lon", 120.0, 155.0)
        with connect() as connection:
            cursor = connection.execute(
                "INSERT INTO posts (user_id, shop_name, category, lat, lon, caption, created_at)"
                " VALUES (?, ?, ?, ?, ?, ?, ?)",
                (user["id"], shop_name, category or None, lat, lon, caption or None, now_iso()),
            )
            post_id = int(cursor.lastrowid)
        self.send_json(201, {"post_id": post_id})

    def handle_upload_image(self, post_id: int) -> None:
        user = self.require_user()
        rate_limit("uploads", str(user["id"]), POSTS_PER_HOUR, window_seconds=3600)
        with connect() as connection:
            post = connection.execute(
                "SELECT id, user_id FROM posts WHERE id = ?", (post_id,)
            ).fetchone()
            if post is None:
                raise ApiError(404, "投稿が見つかりません")
            if post["user_id"] != user["id"]:
                raise ApiError(403, "この投稿には画像を追加できません")
        raw = self.read_body(max_bytes=MAX_IMAGE_BYTES)
        full, thumb, width, height = encode_image(raw)
        MEDIA_DIR.mkdir(parents=True, exist_ok=True)
        (MEDIA_DIR / f"{post_id}.jpg").write_bytes(full)
        (MEDIA_DIR / f"{post_id}_thumb.jpg").write_bytes(thumb)
        with connect() as connection:
            connection.execute(
                "UPDATE posts SET image = ?, width = ?, height = ? WHERE id = ?",
                (f"{post_id}.jpg", width, height, post_id),
            )
        self.send_json(201, {"post_id": post_id, "width": width, "height": height})

    def handle_like(self, post_id: int, liked: bool) -> None:
        user = self.require_user()
        rate_limit("likes", str(user["id"]), LIKES_PER_MINUTE)
        with connect() as connection:
            post = connection.execute("SELECT id FROM posts WHERE id = ?", (post_id,)).fetchone()
            if post is None:
                raise ApiError(404, "投稿が見つかりません")
            if liked:
                connection.execute(
                    "INSERT OR IGNORE INTO likes (post_id, user_id, created_at) VALUES (?, ?, ?)",
                    (post_id, user["id"], now_iso()),
                )
            else:
                connection.execute(
                    "DELETE FROM likes WHERE post_id = ? AND user_id = ?", (post_id, user["id"])
                )
            count = connection.execute(
                "SELECT COUNT(*) FROM likes WHERE post_id = ?", (post_id,)
            ).fetchone()[0]
        self.send_json(200, {"post_id": post_id, "likes": count, "liked": liked})

    def handle_delete_post(self, post_id: int) -> None:
        user = self.require_user()
        with connect() as connection:
            post = connection.execute(
                "SELECT id, user_id FROM posts WHERE id = ?", (post_id,)
            ).fetchone()
            if post is None:
                raise ApiError(404, "投稿が見つかりません")
            if post["user_id"] != user["id"]:
                raise ApiError(403, "自分の投稿だけ削除できます")
            connection.execute("DELETE FROM posts WHERE id = ?", (post_id,))
        for name in (f"{post_id}.jpg", f"{post_id}_thumb.jpg"):
            try:
                (MEDIA_DIR / name).unlink()
            except FileNotFoundError:
                pass
        self.send_json(200, {"ok": True})

    # --- メディア -------------------------------------------------------
    def serve_media(self, path: str) -> None:
        self.require_user()
        match = re.fullmatch(r"/media/(\d+)(_thumb)?\.jpg", path)
        if not match:
            raise ApiError(404, "not found")
        name = f"{match.group(1)}{match.group(2) or ''}.jpg"
        target = MEDIA_DIR / name
        try:
            body = target.read_bytes()
        except OSError:
            raise ApiError(404, "画像が見つかりません") from None
        self.send_response(200)
        self.send_header("Content-Type", "image/jpeg")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "private, max-age=31536000, immutable")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Content-Security-Policy", "default-src 'none'")
        self.end_headers()
        self.wfile.write(body)

    def serve_assetlinks(self) -> None:
        if not APP_CERT_SHA256:
            raise ApiError(404, "not found")
        body = json.dumps(
            [
                {
                    "relation": [
                        "delegate_permission/common.handle_all_urls",
                        "delegate_permission/common.get_login_creds",
                    ],
                    "target": {
                        "namespace": "android_app",
                        "package_name": APP_PACKAGE,
                        "sha256_cert_fingerprints": APP_CERT_SHA256,
                    },
                }
            ],
            ensure_ascii=False,
        ).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "public, max-age=600")
        self.end_headers()
        self.wfile.write(body)

    # --- セッション -----------------------------------------------------
    def create_session(self, connection: sqlite3.Connection, user_id: int) -> str:
        token = secrets.token_urlsafe(32)
        expires = (now() + timedelta(days=SESSION_DAYS)).isoformat(timespec="seconds")
        connection.execute(
            "INSERT INTO sessions (token_hash, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)",
            (hash_token(token), user_id, now_iso(), expires),
        )
        connection.execute(
            "DELETE FROM sessions WHERE expires_at < ?", (now_iso(),)
        )
        return token

    def require_user(self) -> sqlite3.Row:
        token = self.bearer_token()
        with connect() as connection:
            row = connection.execute(
                "SELECT u.* FROM sessions s JOIN users u ON u.id = s.user_id"
                " WHERE s.token_hash = ? AND s.expires_at > ?",
                (hash_token(token), now_iso()),
            ).fetchone()
        if row is None:
            raise ApiError(401, "ログインが必要です")
        return row

    def bearer_token(self, required: bool = True) -> str:
        header = self.headers.get("Authorization", "")
        if not header.lower().startswith("bearer "):
            if required:
                raise ApiError(401, "ログインが必要です")
            return ""
        token = header[7:].strip()
        if not token and required:
            raise ApiError(401, "ログインが必要です")
        return token

    def user_json(self, user: sqlite3.Row) -> dict:
        return {
            "id": user["id"],
            "handle": user["handle"],
            "display_name": user["display_name"],
            "created_at": user["created_at"],
        }

    def post_json(self, row: sqlite3.Row, viewer_id: int) -> dict:
        return {
            "id": row["id"],
            "mine": row["user_id"] == viewer_id,
            "shop_name": row["shop_name"],
            "category": row["category"] or "",
            "caption": row["caption"] or "",
            "author": row["author"],
            "created_at": row["created_at"],
            "likes": row["likes"],
            "liked": bool(row["liked"]),
            "width": row["width"],
            "height": row["height"],
            "image_url": f"/media/{row['id']}.jpg",
            "thumb_url": f"/media/{row['id']}_thumb.jpg",
        }

    # --- セレモニー（challenge の一時保存） -----------------------------
    def create_ceremony(
        self,
        *,
        kind: str,
        challenge: bytes,
        display_name: str | None = None,
        user_handle: str | None = None,
    ) -> str:
        ceremony_id = secrets.token_urlsafe(16)
        with connect() as connection:
            connection.execute(
                "INSERT INTO ceremonies"
                " (id, kind, challenge, display_name, created_at, expires_at)"
                " VALUES (?, ?, ?, ?, ?, ?)",
                (
                    ceremony_id,
                    kind,
                    challenge,
                    f"{user_handle or ''}|{display_name or ''}",
                    now_iso(),
                    (now() + timedelta(seconds=CEREMONY_SECONDS)).isoformat(timespec="seconds"),
                ),
            )
            connection.execute(
                "DELETE FROM ceremonies WHERE expires_at < ?", (now_iso(),)
            )
        return ceremony_id

    def take_ceremony(self, ceremony_id: str, kind: str) -> dict:
        with connect() as connection:
            row = connection.execute(
                "SELECT * FROM ceremonies WHERE id = ? AND kind = ?", (ceremony_id, kind)
            ).fetchone()
            if row is None:
                raise ApiError(400, "セッションが無効です。やり直してください")
            if row["used"] or row["expires_at"] < now_iso():
                raise ApiError(400, "セッションの有効期限が切れました。やり直してください")
            connection.execute("UPDATE ceremonies SET used = 1 WHERE id = ?", (ceremony_id,))
        user_handle, _, display_name = (row["display_name"] or "|").partition("|")
        return {
            "challenge": row["challenge"],
            "user_handle": user_handle or None,
            "display_name": display_name or None,
        }

    # --- 補助 -----------------------------------------------------------
    def split_path(self) -> tuple[str, dict[str, list[str]]]:
        raw = self.path
        path, _, query = raw.partition("?")
        return path.rstrip("/") or "/", parse_qs(query)

    def client_ip(self) -> str:
        # X-Forwarded-For はクライアントが自由に付けられるため参照しない。
        # Cloudflare Tunnel 経由なら CF-Connecting-IP がプロキシの付ける値になる。
        forwarded = self.headers.get("CF-Connecting-IP", "")
        if forwarded:
            return forwarded.split(",")[0].strip()
        return self.client_address[0]

    def read_body(self, max_bytes: int) -> bytes:
        length_header = self.headers.get("Content-Length")
        if length_header is None:
            raise ApiError(411, "Content-Length required")
        try:
            length = int(length_header)
        except ValueError:
            raise ApiError(400, "Content-Length が不正です") from None
        if length <= 0:
            raise ApiError(400, "本文が空です")
        if length > max_bytes:
            raise ApiError(413, "送信できるサイズを超えています")
        return self.rfile.read(length)

    def read_json_body(self) -> dict:
        raw = self.read_body(MAX_BODY_BYTES)
        try:
            payload = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            raise ApiError(400, "JSON を解釈できません") from None
        if not isinstance(payload, dict):
            raise ApiError(400, "JSON オブジェクトで送信してください")
        return payload

    def credential_key(self, credential_id: bytes) -> str:
        import base64

        return base64.urlsafe_b64encode(credential_id).decode("ascii").rstrip("=")

    def credential_key_from_assertion(self, credential: dict) -> str:
        raw_id = credential.get("rawId") or credential.get("id")
        if not isinstance(raw_id, str) or not raw_id:
            raise ApiError(400, "credential が不正です")
        try:
            return self.credential_key(base64url_to_bytes(raw_id))
        except Exception:  # noqa: BLE001
            raise ApiError(400, "credential が不正です") from None

    def send_json(self, status: int, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Content-Security-Policy", "default-src 'none'")
        self.send_header("Referrer-Policy", "no-referrer")
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, format: str, *args: object) -> None:
        sys.stderr.write(f"{now_iso()} {self.client_ip()} {format % args}\n")


def main() -> None:
    init_db()
    server = ThreadingHTTPServer((HOST, PORT), Handler)
    print(
        f"Susutter API listening on http://{HOST}:{PORT} (db={DB_PATH}, rp_id={RP_ID})",
        file=sys.stderr,
    )
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
