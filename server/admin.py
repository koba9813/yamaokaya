#!/usr/bin/env python3
"""フィードバック API の管理用 CLI（開発者が SSH 先で使う）。

使い方（サーバ上）:
    python3 admin.py threads            # スレッド一覧
    python3 admin.py show <thread_id>   # やり取りを表示
    python3 admin.py reply <thread_id> "返信内容"
    python3 admin.py close <thread_id>
    python3 admin.py reports            # 店舗の修正申請一覧
    python3 admin.py resolve <report_id>
    python3 admin.py export --out ../../tools/curated/reports.tsv

DB は API サーバと同じ `RAMEN_DB`（既定: ./feedback.db）を見る。
"""

from __future__ import annotations

import argparse
import os
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from ramen_feedback_api import connect, init_db, now_iso, tsv_field  # noqa: E402

CATEGORY_LABELS = {"bug": "不具合", "idea": "アイデア", "other": "その他"}
KIND_LABELS = {"new_shop": "マップにない店舗", "wrong_info": "情報の誤り", "closed": "閉店"}


def print_threads() -> None:
    with connect() as connection:
        rows = connection.execute(
            """
            SELECT t.id, t.category, t.closed, t.updated_at, t.app_version,
                   (SELECT COUNT(*) FROM messages m WHERE m.thread_id = t.id) AS message_count,
                   (SELECT body FROM messages m WHERE m.thread_id = t.id ORDER BY m.id DESC LIMIT 1) AS last_body
            FROM threads t
            ORDER BY t.closed, t.updated_at DESC
            """
        ).fetchall()

    if not rows:
        print("スレッドはありません")
        return

    for row in rows:
        state = "CLOSED" if row["closed"] else "open"
        label = CATEGORY_LABELS.get(row["category"], row["category"])
        snippet = " ".join((row["last_body"] or "").split())[:60]
        print(
            f"{row['id']}  [{state}] {label}  {row['updated_at']}  "
            f"{row['message_count']}件  {row['app_version'] or '-'}  {snippet}"
        )


def print_thread(thread_id: str) -> None:
    with connect() as connection:
        thread = connection.execute("SELECT * FROM threads WHERE id = ?", (thread_id,)).fetchone()
        if thread is None:
            raise SystemExit(f"スレッドが見つかりません: {thread_id}")
        messages = connection.execute(
            "SELECT role, body, created_at FROM messages WHERE thread_id = ? ORDER BY id", (thread_id,)
        ).fetchall()

    label = CATEGORY_LABELS.get(thread["category"], thread["category"])
    print(f"# {thread_id}  {label}  {thread['created_at']}  closed={bool(thread['closed'])}")
    for message in messages:
        speaker = "開発者" if message["role"] == "dev" else "ユーザー"
        print(f"\n[{message['created_at']}] {speaker}:\n{message['body']}")
    print()


def reply(thread_id: str, body: str) -> None:
    timestamp = now_iso()
    with connect() as connection:
        thread = connection.execute("SELECT id FROM threads WHERE id = ?", (thread_id,)).fetchone()
        if thread is None:
            raise SystemExit(f"スレッドが見つかりません: {thread_id}")
        connection.execute(
            "INSERT INTO messages (thread_id, role, body, created_at) VALUES (?, 'dev', ?, ?)",
            (thread_id, body, timestamp),
        )
        connection.execute(
            "UPDATE threads SET updated_at = ?, closed = 0 WHERE id = ?", (timestamp, thread_id)
        )
    print(f"{thread_id} に返信しました")


def close_thread(thread_id: str) -> None:
    with connect() as connection:
        connection.execute("UPDATE threads SET closed = 1, updated_at = ? WHERE id = ?", (now_iso(), thread_id))
    print(f"{thread_id} をクローズしました")


def print_reports(only_open: bool) -> None:
    query = "SELECT * FROM shop_reports"
    if only_open:
        query += " WHERE status = 'open'"
    query += " ORDER BY created_at DESC"
    with connect() as connection:
        rows = connection.execute(query).fetchall()

    if not rows:
        print("修正申請はありません")
        return

    for row in rows:
        label = KIND_LABELS.get(row["kind"], row["kind"])
        coordinates = f"{row['lat']:.5f},{row['lon']:.5f}" if row["lat"] is not None else "-"
        print(
            f"{row['id']}  [{row['status']}] {label}  {row['created_at']}  "
            f"{row['shop_name']}  カテゴリ={row['category'] or '-'}  座標={coordinates}"
        )
        if row["comment"]:
            print(f"    {row['comment']}")
        if row["app_version"]:
            print(f"    app={row['app_version']}")


def resolve_report(report_id: str, status: str) -> None:
    with connect() as connection:
        connection.execute("UPDATE shop_reports SET status = ? WHERE id = ?", (status, report_id))
    print(f"{report_id} を {status} にしました")


def export_reports(path: Path) -> None:
    """アプリ同梱データへ取り込める TSV（緯度・経度・店名・カテゴリ）を書き出す。"""
    with connect() as connection:
        rows = connection.execute(
            "SELECT shop_name, category, lat, lon FROM shop_reports"
            " WHERE kind = 'new_shop' AND status = 'open' AND lat IS NOT NULL AND lon IS NOT NULL"
            " ORDER BY created_at"
        ).fetchall()

    if not rows:
        print("取り込める新しい店舗の申請はありません")
        return

    path.parent.mkdir(parents=True, exist_ok=True)
    existing = path.read_text(encoding="utf-8") if path.exists() else ""
    lines = [
        f"{row['lat']:.5f}\t{row['lon']:.5f}\t{tsv_field(row['shop_name'])}"
        f"\t{tsv_field(row['category'] or 'その他')}"
        for row in rows
        if f"\t{row['shop_name']}\t" not in existing
    ]
    if not lines:
        print("すべて取り込み済みです")
        return

    separator = "" if not existing or existing.endswith("\n") else "\n"
    path.write_text(existing + separator + "\n".join(lines) + "\n", encoding="utf-8")
    print(f"{path} に {len(lines)} 件を書き出しました")


def main() -> None:
    parser = argparse.ArgumentParser(description="Ramen is Doko? フィードバック管理 CLI")
    subparsers = parser.add_subparsers(dest="command", required=True)

    subparsers.add_parser("threads", help="スレッド一覧")

    show_parser = subparsers.add_parser("show", help="スレッドのやり取りを表示")
    show_parser.add_argument("thread_id")

    reply_parser = subparsers.add_parser("reply", help="ユーザーへ返信する")
    reply_parser.add_argument("thread_id")
    reply_parser.add_argument("body")

    close_parser = subparsers.add_parser("close", help="スレッドをクローズする")
    close_parser.add_argument("thread_id")

    reports_parser = subparsers.add_parser("reports", help="店舗の修正申請一覧")
    reports_parser.add_argument("--all", action="store_true", help="対応済みも含める")

    resolve_parser = subparsers.add_parser("resolve", help="申請の状態を変更する")
    resolve_parser.add_argument("report_id")
    resolve_parser.add_argument("--status", default="resolved", choices=("open", "resolved", "rejected"))

    export_parser = subparsers.add_parser("export", help="店舗申請を curated TSV として書き出す")
    export_parser.add_argument("--out", type=Path, default=Path("reports.tsv"))

    args = parser.parse_args()
    init_db()

    if args.command == "threads":
        print_threads()
    elif args.command == "show":
        print_thread(args.thread_id)
    elif args.command == "reply":
        reply(args.thread_id, args.body)
    elif args.command == "close":
        close_thread(args.thread_id)
    elif args.command == "reports":
        print_reports(only_open=not args.all)
    elif args.command == "resolve":
        resolve_report(args.report_id, args.status)
    elif args.command == "export":
        export_reports(args.out)


if __name__ == "__main__":
    main()
