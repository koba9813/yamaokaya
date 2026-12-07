#!/usr/bin/env python3
"""Ramen is Doko? のフィードバック API サーバ。

アプリから次の 2 種類の投稿を受け付ける。

1. スレッド形式のメッセージ（不具合・アイデア・その他）。ユーザーは端末ごとに
   匿名のスレッドを持ち、開発者の返信をアプリ内で読める。認証はスレッド作成時に
   発行するトークン（Bearer）のみで、アカウントもメールアドレスも扱わない。
2. 店舗情報の修正申請（マップにない店舗 / 情報の誤り / 閉店）。店舗名・座標・
   カテゴリ・コメントを蓄積し、開発者が確認して同梱データへ反映する。

標準ライブラリだけで動く（Python 3.10+）。依存パッケージなし。

環境変数:
    RAMEN_DB           SQLite のパス（既定: ./feedback.db）
    RAMEN_HOST         待ち受けアドレス（既定: 127.0.0.1）
    RAMEN_PORT         待ち受けポート（既定: 8789）
    RAMEN_RATE_LIMIT   1 分あたりの投稿上限（既定: 12）

起動:
    python3 ramen_feedback_api.py
"""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import re
import secrets
import sqlite3
import sys
import threading
import time
from collections import defaultdict, deque
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs

DB_PATH = os.environ.get("RAMEN_DB", "feedback.db")
HOST = os.environ.get("RAMEN_HOST", "127.0.0.1")
PORT = int(os.environ.get("RAMEN_PORT", "8789"))
RATE_LIMIT_PER_MINUTE = int(os.environ.get("RAMEN_RATE_LIMIT", "12"))

# 開発者向け GUI（/admin）。パスワード未設定なら管理画面は無効（404）。
ADMIN_PASSWORD = os.environ.get("RAMEN_ADMIN_PASSWORD", "")
ADMIN_UI_PATH = Path(__file__).resolve().with_name("admin_ui.html")
ADMIN_COOKIE = "ramen_admin"
ADMIN_SESSION_SECONDS = 12 * 60 * 60
ADMIN_LOGIN_LIMIT_PER_MINUTE = int(os.environ.get("RAMEN_ADMIN_LOGIN_LIMIT", "10"))

MAX_BODY_BYTES = 16 * 1024
MAX_MESSAGE_LENGTH = 2000
MAX_COMMENT_LENGTH = 1000
MAX_NAME_LENGTH = 40
MAX_SHOP_NAME_LENGTH = 60

THREAD_CATEGORIES = ("bug", "idea", "other")
SHOP_REPORT_KINDS = ("new_shop", "wrong_info", "closed")

THREAD_ID_PATTERN = re.compile(r"^[A-Za-z0-9_-]{8,32}$")

# シンプルなレート制限（IP ごとの投稿時刻）。
_rate_buckets: dict[str, deque[float]] = defaultdict(deque)
_rate_lock = threading.Lock()

# 管理画面のログイン試行（IP ごと）。
_admin_login_buckets: dict[str, deque[float]] = defaultdict(deque)


def now_iso() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def connect() -> sqlite3.Connection:
    connection = sqlite3.connect(DB_PATH, timeout=5)
    connection.row_factory = sqlite3.Row
    connection.execute("PRAGMA journal_mode=WAL")
    connection.execute("PRAGMA foreign_keys=ON")
    return connection


def init_db() -> None:
    with connect() as connection:
        connection.executescript(
            """
            CREATE TABLE IF NOT EXISTS threads (
                id TEXT PRIMARY KEY,
                token_hash TEXT NOT NULL,
                category TEXT NOT NULL,
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL,
                app_version TEXT,
                closed INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                thread_id TEXT NOT NULL REFERENCES threads(id) ON DELETE CASCADE,
                role TEXT NOT NULL,
                body TEXT NOT NULL,
                created_at TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_messages_thread ON messages(thread_id, id);
            CREATE TABLE IF NOT EXISTS shop_reports (
                id TEXT PRIMARY KEY,
                created_at TEXT NOT NULL,
                kind TEXT NOT NULL,
                shop_name TEXT NOT NULL,
                category TEXT,
                lat REAL,
                lon REAL,
                comment TEXT,
                app_version TEXT,
                status TEXT NOT NULL DEFAULT 'open'
            );
            """
        )


def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def admin_enabled() -> bool:
    return bool(ADMIN_PASSWORD)


def admin_sign(expires: str) -> str:
    return hmac.new(
        ADMIN_PASSWORD.encode("utf-8"), f"admin:{expires}".encode("utf-8"), hashlib.sha256
    ).hexdigest()


def password_matches(candidate: str, expected: str) -> bool:
    """パスワードを定数時間で比較する（compare_digest は非 ASCII の str を受け付けない）。"""
    if not expected:
        return False
    return hmac.compare_digest(
        hashlib.sha256(candidate.encode("utf-8")).digest(),
        hashlib.sha256(expected.encode("utf-8")).digest(),
    )


def tsv_field(value: str) -> str:
    """TSV の 1 列として安全な文字列にする（タブ・改行の混入と数式注入を防ぐ）。"""
    text = re.sub(r"[\t\r\n]+", " ", value or "").strip()
    if text[:1] in ("=", "+", "-", "@"):
        text = "'" + text
    return text


def admin_session_token() -> str:
    expires = str(int(time.time()) + ADMIN_SESSION_SECONDS)
    return f"{expires}.{admin_sign(expires)}"


def admin_session_valid(token: str) -> bool:
    if not ADMIN_PASSWORD or not token:
        return False
    expires, _, mac = token.partition(".")
    if not expires.isdigit() or not mac:
        return False
    if int(expires) < int(time.time()):
        return False
    return hmac.compare_digest(mac, admin_sign(expires))


def cookie_value(header: str, name: str) -> str:
    for part in header.split(";"):
        key, _, value = part.strip().partition("=")
        if key == name:
            return value.strip()
    return ""


def check_admin_login_rate(client_ip: str) -> None:
    window_start = time.monotonic() - 60
    with _rate_lock:
        bucket = _admin_login_buckets[client_ip]
        while bucket and bucket[0] < window_start:
            bucket.popleft()
        if len(bucket) >= ADMIN_LOGIN_LIMIT_PER_MINUTE:
            raise ApiError(429, "試行が多すぎます。しばらく待ってからお試しください")
        bucket.append(time.monotonic())


class ApiError(Exception):
    def __init__(self, status: int, message: str) -> None:
        super().__init__(message)
        self.status = status
        self.message = message


def require_text(value: object, field: str, max_length: int, *, required: bool = True) -> str:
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
    return text


def require_choice(value: object, field: str, choices: tuple[str, ...]) -> str:
    text = require_text(value, field, 20)
    if text not in choices:
        raise ApiError(400, f"{field} は {'/'.join(choices)} のいずれかです")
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


def check_rate_limit(client_ip: str) -> None:
    """同一 IP からの投稿が多すぎる場合は 429 を返す。"""
    window_start = time.monotonic() - 60
    with _rate_lock:
        bucket = _rate_buckets[client_ip]
        while bucket and bucket[0] < window_start:
            bucket.popleft()
        if len(bucket) >= RATE_LIMIT_PER_MINUTE:
            raise ApiError(429, "投稿が多すぎます。しばらく待ってからお試しください")
        bucket.append(time.monotonic())


class Handler(BaseHTTPRequestHandler):
    server_version = "RamenFeedback/1.0"
    protocol_version = "HTTP/1.1"
    # 何も送ってこない接続をぶら下げられ続けないようにする
    timeout = 15

    # --- ルーティング -------------------------------------------------------
    def do_GET(self) -> None:  # noqa: N802 - BaseHTTPRequestHandler の規約
        try:
            path = self.path.split("?")[0].rstrip("/")
            if path in ("/health", "/api/v1/health"):
                self.send_json(200, {"status": "ok", "time": now_iso()})
                return
            if path in ("/admin", "/admin/"):
                self.serve_admin_ui()
                return
            if path.startswith("/admin/api/"):
                self.admin_required()
                self.handle_admin_get(path)
                return
            match = re.fullmatch(r"/api/v1/threads/([A-Za-z0-9_-]{8,32})", path)
            if match:
                self.handle_get_thread(match.group(1))
                return
            raise ApiError(404, "not found")
        except ApiError as error:
            self.send_json(error.status, {"error": error.message})
        except Exception as error:  # noqa: BLE001 - 想定外は 500 にまとめる
            self.log_error("unhandled error: %s", error)
            self.send_json(500, {"error": "internal error"})

    def do_POST(self) -> None:  # noqa: N802
        try:
            path = self.path.split("?")[0].rstrip("/")
            if path == "/admin/api/login":
                self.handle_admin_login()
                return
            if path.startswith("/admin/api/"):
                self.admin_required()
                self.handle_admin_post(path)
                return
            check_rate_limit(self.client_ip())
            if path == "/api/v1/threads":
                self.handle_create_thread()
                return
            match = re.fullmatch(r"/api/v1/threads/([A-Za-z0-9_-]{8,32})/messages", path)
            if match:
                self.handle_post_message(match.group(1))
                return
            if path == "/api/v1/shop-reports":
                self.handle_shop_report()
                return
            raise ApiError(404, "not found")
        except ApiError as error:
            self.send_json(error.status, {"error": error.message})
        except Exception as error:  # noqa: BLE001
            self.log_error("unhandled error: %s", error)
            self.send_json(500, {"error": "internal error"})

    # --- ハンドラ -----------------------------------------------------------
    def handle_create_thread(self) -> None:
        payload = self.read_json()
        category = require_choice(payload.get("category"), "category", THREAD_CATEGORIES)
        body = require_text(payload.get("body"), "body", MAX_MESSAGE_LENGTH)
        app_version = require_text(payload.get("app_version"), "app_version", 40, required=False)

        thread_id = secrets.token_urlsafe(9)
        token = secrets.token_urlsafe(24)
        timestamp = now_iso()
        with connect() as connection:
            connection.execute(
                "INSERT INTO threads (id, token_hash, category, created_at, updated_at, app_version)"
                " VALUES (?, ?, ?, ?, ?, ?)",
                (thread_id, hash_token(token), category, timestamp, timestamp, app_version),
            )
            connection.execute(
                "INSERT INTO messages (thread_id, role, body, created_at) VALUES (?, 'user', ?, ?)",
                (thread_id, body, timestamp),
            )
        self.send_json(201, {"thread_id": thread_id, "token": token, "created_at": timestamp})

    def handle_get_thread(self, thread_id: str) -> None:
        token = self.bearer_token()
        rows, category, closed, created_at = self.load_thread(thread_id, token)
        self.send_json(
            200,
            {
                "thread_id": thread_id,
                "category": category,
                "closed": bool(closed),
                "created_at": created_at,
                "messages": [
                    {
                        "id": row["id"],
                        "role": row["role"],
                        "body": row["body"],
                        "created_at": row["created_at"],
                    }
                    for row in rows
                ],
            },
        )

    def handle_post_message(self, thread_id: str) -> None:
        token = self.bearer_token()
        payload = self.read_json()
        body = require_text(payload.get("body"), "body", MAX_MESSAGE_LENGTH)
        self.load_thread(thread_id, token)
        timestamp = now_iso()
        with connect() as connection:
            cursor = connection.execute(
                "INSERT INTO messages (thread_id, role, body, created_at) VALUES (?, 'user', ?, ?)",
                (thread_id, body, timestamp),
            )
            connection.execute(
                "UPDATE threads SET updated_at = ?, closed = 0 WHERE id = ?", (timestamp, thread_id)
            )
        self.send_json(201, {"message_id": cursor.lastrowid, "created_at": timestamp})

    def handle_shop_report(self) -> None:
        payload = self.read_json()
        kind = require_choice(payload.get("kind"), "kind", SHOP_REPORT_KINDS)
        shop_name = require_text(payload.get("shop_name"), "shop_name", MAX_SHOP_NAME_LENGTH)
        category = require_text(payload.get("category"), "category", MAX_NAME_LENGTH, required=False)
        comment = require_text(payload.get("comment"), "comment", MAX_COMMENT_LENGTH, required=False)
        app_version = require_text(payload.get("app_version"), "app_version", 40, required=False)
        lat = optional_float(payload.get("lat"), "lat", 20.0, 50.0)
        lon = optional_float(payload.get("lon"), "lon", 120.0, 155.0)

        if kind == "new_shop" and (lat is None or lon is None):
            raise ApiError(400, "新しい店舗の申請には座標が必要です")

        report_id = secrets.token_urlsafe(9)
        timestamp = now_iso()
        with connect() as connection:
            connection.execute(
                "INSERT INTO shop_reports"
                " (id, created_at, kind, shop_name, category, lat, lon, comment, app_version)"
                " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (report_id, timestamp, kind, shop_name, category or None, lat, lon, comment or None, app_version),
            )
        self.send_json(201, {"report_id": report_id, "created_at": timestamp})

    # --- 管理画面（開発者向け GUI） -----------------------------------------
    def serve_admin_ui(self) -> None:
        if not admin_enabled():
            raise ApiError(404, "not found")
        try:
            body = ADMIN_UI_PATH.read_bytes()
        except OSError:
            raise ApiError(500, "管理画面のファイルが見つかりません") from None
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(body)

    def admin_required(self) -> None:
        if not admin_enabled():
            raise ApiError(404, "not found")
        token = cookie_value(self.headers.get("Cookie", ""), ADMIN_COOKIE)
        if not admin_session_valid(token):
            raise ApiError(401, "ログインが必要です")

    def handle_admin_login(self) -> None:
        if not admin_enabled():
            raise ApiError(404, "not found")
        check_admin_login_rate(self.client_ip())
        payload = self.read_json()
        password = payload.get("password")
        if not isinstance(password, str) or not password_matches(password, ADMIN_PASSWORD):
            raise ApiError(401, "パスワードが違います")
        attributes = [
            f"{ADMIN_COOKIE}={admin_session_token()}",
            "Path=/",
            "HttpOnly",
            "SameSite=Strict",
            f"Max-Age={ADMIN_SESSION_SECONDS}",
        ]
        # 本番はトンネル越しの HTTPS。平文で動かす検証時だけ RAMEN_COOKIE_INSECURE=1 にする
        if os.environ.get("RAMEN_COOKIE_INSECURE", "") != "1":
            attributes.append("Secure")
        self.send_json(200, {"ok": True}, cookies=["; ".join(attributes)])

    def handle_admin_get(self, path: str) -> None:
        if path in ("/admin/api/session", "/admin/api/summary"):
            self.send_json(200, {"ok": True, "threads": self.admin_threads()})
            return
        if path == "/admin/api/threads":
            self.send_json(200, {"threads": self.admin_threads()})
            return
        match = re.fullmatch(r"/admin/api/threads/([A-Za-z0-9_-]{8,32})", path)
        if match:
            self.send_json(200, self.admin_thread_detail(match.group(1)))
            return
        if path == "/admin/api/reports":
            query = parse_qs(self.path.split("?", 1)[1]) if "?" in self.path else {}
            status = (query.get("status") or ["open"])[0]
            self.send_json(200, {"reports": self.admin_reports(status)})
            return
        if path == "/admin/api/reports.tsv":
            self.serve_reports_tsv()
            return
        raise ApiError(404, "not found")

    def handle_admin_post(self, path: str) -> None:
        if path == "/admin/api/logout":
            self.send_json(
                200,
                {"ok": True},
                cookies=[f"{ADMIN_COOKIE}=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict"],
            )
            return
        match = re.fullmatch(r"/admin/api/threads/([A-Za-z0-9_-]{8,32})/messages", path)
        if match:
            self.admin_reply(match.group(1))
            return
        match = re.fullmatch(r"/admin/api/threads/([A-Za-z0-9_-]{8,32})", path)
        if match:
            self.admin_set_thread_closed(match.group(1))
            return
        match = re.fullmatch(r"/admin/api/reports/([A-Za-z0-9_-]{8,32})", path)
        if match:
            self.admin_set_report_status(match.group(1))
            return
        raise ApiError(404, "not found")

    def admin_threads(self) -> list[dict]:
        with connect() as connection:
            rows = connection.execute(
                """
                SELECT t.id, t.category, t.closed, t.created_at, t.updated_at, t.app_version,
                       (SELECT COUNT(*) FROM messages m WHERE m.thread_id = t.id) AS message_count,
                       (SELECT body FROM messages m WHERE m.thread_id = t.id ORDER BY m.id DESC LIMIT 1) AS last_body,
                       (SELECT role FROM messages m WHERE m.thread_id = t.id ORDER BY m.id DESC LIMIT 1) AS last_role,
                       (SELECT created_at FROM messages m WHERE m.thread_id = t.id ORDER BY m.id DESC LIMIT 1) AS last_at
                FROM threads t
                ORDER BY t.closed, t.updated_at DESC
                """
            ).fetchall()
        return [dict(row) for row in rows]

    def admin_thread_detail(self, thread_id: str) -> dict:
        with connect() as connection:
            thread = connection.execute(
                "SELECT id, category, closed, created_at, updated_at, app_version"
                " FROM threads WHERE id = ?",
                (thread_id,),
            ).fetchone()
            if thread is None:
                raise ApiError(404, "スレッドが見つかりません")
            messages = connection.execute(
                "SELECT id, role, body, created_at FROM messages WHERE thread_id = ? ORDER BY id",
                (thread_id,),
            ).fetchall()
        return {
            "thread": dict(thread),
            "messages": [dict(row) for row in messages],
        }

    def admin_reply(self, thread_id: str) -> None:
        payload = self.read_json()
        body = require_text(payload.get("body"), "body", MAX_MESSAGE_LENGTH)
        timestamp = now_iso()
        with connect() as connection:
            thread = connection.execute(
                "SELECT id FROM threads WHERE id = ?", (thread_id,)
            ).fetchone()
            if thread is None:
                raise ApiError(404, "スレッドが見つかりません")
            cursor = connection.execute(
                "INSERT INTO messages (thread_id, role, body, created_at) VALUES (?, 'dev', ?, ?)",
                (thread_id, body, timestamp),
            )
            connection.execute(
                "UPDATE threads SET updated_at = ?, closed = 0 WHERE id = ?", (timestamp, thread_id)
            )
        self.send_json(201, {"message_id": cursor.lastrowid, "created_at": timestamp})

    def admin_set_thread_closed(self, thread_id: str) -> None:
        payload = self.read_json()
        closed = bool(payload.get("closed"))
        with connect() as connection:
            thread = connection.execute(
                "SELECT id FROM threads WHERE id = ?", (thread_id,)
            ).fetchone()
            if thread is None:
                raise ApiError(404, "スレッドが見つかりません")
            connection.execute(
                "UPDATE threads SET closed = ?, updated_at = ? WHERE id = ?",
                (1 if closed else 0, now_iso(), thread_id),
            )
        self.send_json(200, {"ok": True, "closed": closed})

    def admin_reports(self, status: str) -> list[dict]:
        if status not in ("open", "resolved", "rejected", "all"):
            raise ApiError(400, "status の指定が正しくありません")
        query = "SELECT * FROM shop_reports"
        parameters: tuple = ()
        if status != "all":
            query += " WHERE status = ?"
            parameters = (status,)
        query += " ORDER BY created_at DESC"
        with connect() as connection:
            rows = connection.execute(query, parameters).fetchall()
        return [dict(row) for row in rows]

    def admin_set_report_status(self, report_id: str) -> None:
        payload = self.read_json()
        status = payload.get("status")
        if status not in ("open", "resolved", "rejected"):
            raise ApiError(400, "status は open/resolved/rejected のいずれかです")
        with connect() as connection:
            report = connection.execute(
                "SELECT id FROM shop_reports WHERE id = ?", (report_id,)
            ).fetchone()
            if report is None:
                raise ApiError(404, "申請が見つかりません")
            connection.execute("UPDATE shop_reports SET status = ? WHERE id = ?", (status, report_id))
        self.send_json(200, {"ok": True, "status": status})

    def serve_reports_tsv(self) -> None:
        """同梱データに取り込める TSV（緯度・経度・店名・カテゴリ）を返す。"""
        with connect() as connection:
            rows = connection.execute(
                "SELECT shop_name, category, lat, lon FROM shop_reports"
                " WHERE kind = 'new_shop' AND status = 'open'"
                " AND lat IS NOT NULL AND lon IS NOT NULL ORDER BY created_at"
            ).fetchall()
        lines = [
            f"{row['lat']:.5f}\t{row['lon']:.5f}\t{tsv_field(row['shop_name'])}"
            f"\t{tsv_field(row['category'] or 'その他')}"
            for row in rows
        ]
        body = ("\n".join(lines) + "\n" if lines else "").encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/tab-separated-values; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header(
            "Content-Disposition", 'attachment; filename="ramen-report-shops.tsv"'
        )
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    # --- 補助 ---------------------------------------------------------------
    def load_thread(self, thread_id: str, token: str) -> tuple[list[sqlite3.Row], str, int, str]:
        with connect() as connection:
            thread = connection.execute(
                "SELECT id, token_hash, category, closed, created_at FROM threads WHERE id = ?",
                (thread_id,),
            ).fetchone()
            if thread is None or not secrets.compare_digest(thread["token_hash"], hash_token(token)):
                # 存在しないスレッドとトークン不一致を区別しない
                raise ApiError(404, "thread not found")
            rows = connection.execute(
                "SELECT id, role, body, created_at FROM messages WHERE thread_id = ? ORDER BY id",
                (thread_id,),
            ).fetchall()
        return rows, thread["category"], thread["closed"], thread["created_at"]

    def bearer_token(self) -> str:
        header = self.headers.get("Authorization", "")
        if not header.lower().startswith("bearer "):
            raise ApiError(401, "token required")
        token = header[7:].strip()
        if not token:
            raise ApiError(401, "token required")
        return token

    def client_ip(self) -> str:
        # X-Forwarded-For はクライアントが自由に付けられるため参照しない。
        # Cloudflare Tunnel 経由なら CF-Connecting-IP がプロキシの付ける値になる。
        forwarded = self.headers.get("CF-Connecting-IP", "")
        if forwarded:
            return forwarded.split(",")[0].strip()
        return self.client_address[0]

    def read_json(self) -> dict:
        length_header = self.headers.get("Content-Length")
        if length_header is None:
            raise ApiError(411, "Content-Length required")
        try:
            length = int(length_header)
        except ValueError:
            raise ApiError(400, "Content-Length が不正です") from None
        if length <= 0 or length > MAX_BODY_BYTES:
            raise ApiError(413, "リクエストが大きすぎます")
        raw = self.rfile.read(length)
        try:
            payload = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            raise ApiError(400, "JSON を解釈できません") from None
        if not isinstance(payload, dict):
            raise ApiError(400, "JSON オブジェクトで送信してください")
        return payload

    def send_json(self, status: int, payload: dict, cookies: list[str] | None = None) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        if not self.path.startswith("/admin"):
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Allow-Headers", "Authorization, Content-Type")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        for cookie in cookies or []:
            self.send_header("Set-Cookie", cookie)
        self.end_headers()
        self.wfile.write(body)

    def do_OPTIONS(self) -> None:  # noqa: N802
        self.send_response(204)
        if not self.path.startswith("/admin"):
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Allow-Headers", "Authorization, Content-Type")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Content-Length", "0")
        self.end_headers()

    def log_message(self, format: str, *args: object) -> None:
        sys.stderr.write(f"{now_iso()} {self.client_ip()} {format % args}\n")


def main() -> None:
    init_db()
    server = ThreadingHTTPServer((HOST, PORT), Handler)
    print(f"Ramen feedback API listening on http://{HOST}:{PORT} (db={DB_PATH})", file=sys.stderr)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
