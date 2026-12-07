#!/usr/bin/env python3
"""チェーン店の公式店舗リストを取り込み、同梱データの店名を「チェーン名 支店名」に直す。

OpenStreetMap にはチェーン店の支店名が入っていないことが多く、店名が「幸楽苑」だけに
なってしまう。そこで各チェーンの公式店舗検索から店名と座標を取得し、同梱データ
（`app/src/main/assets/ramen_shops.tsv`）の最寄りの同一チェーン店に紐づけて店名を直す。

- 取得した店舗は `tools/curated/<チェーン名>.tsv` にも書き出す
  （`tools/fetch_osm_ramen.py` が OSM データに重複排除してマージするため、
  再取得しても公式の店名が残る）
- 座標が一致する店舗が見つからない場合は何もしない（推測で名前を作らない）

使い方:
    python tools/fetch_chain_shops.py                 # 取得だけ（キャッシュに保存）
    python tools/fetch_chain_shops.py --apply         # 同梱データと curated を書き換える
    python tools/fetch_chain_shops.py --chain 幸楽苑   # チェーンを指定して実行
    python tools/fetch_chain_shops.py --refresh       # キャッシュを捨てて取り直す

公式サイトの構造は変わりやすい。取得できなかったチェーンはそのまま（店名は変えない）。

取得時のマナー:

- robots.txt を取得して尊重する（許可されていないパスは取りに行かない）
- 1 ホストあたり既定 2 秒間隔で逐次取得する（`--delay` で変更可）。並列取得はしない
- 取得した内容は `tools/cache/chains/` に保存し、再実行では再取得しない（`--refresh` で破棄）
- 1 回の実行で取りに行く数に上限を設ける（`--max-requests`、既定 800）
"""

from __future__ import annotations

import argparse
import hashlib
import html
import json
import math
import re
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TSV_PATH = ROOT / "app/src/main/assets/ramen_shops.tsv"
CURATED_DIR = Path(__file__).resolve().parent / "curated"
CACHE_DIR = Path(__file__).resolve().parent / "cache" / "chains"

# 相手に分かるよう、アプリ名とリポジトリを名乗る。
USER_AGENT = "RamenIsDoko-data-fetcher/1.0 (+https://github.com/koba9813/yamaokaya)"

# 1 ホストあたりの取得間隔（秒）と、1 回の実行での取得数の上限。
DEFAULT_DELAY_SECONDS = 2.0
DEFAULT_MAX_REQUESTS = 800

# 店舗と公式リストの店舗を同じ店とみなす距離。
MATCH_DISTANCE_METERS = 80

# 公式サイトの座標が OSM から一律にずれている場合の補正（緯度, 経度 / 度）。
# 魁力屋は全 205 店が OSM より約 230m 西にずれており、サイト側の座標がそのまま
# 使えないため、照合時だけ東へ寄せる（書き出す座標は変えない）。
SOURCE_OFFSETS: dict[str, tuple[float, float]] = {"魁力屋": (0.0, 0.0026)}

TAB = "\t"

# OSM でチェーンと判定できる店名（アプリの KNOWN_CHAINS と同じ並び）。
CHAIN_NAMES = [
    "蒙古タンメン中本",
    "喜多方ラーメン坂内",
    "ニュータンタンメン",
    "くるまやラーメン",
    "ラーメンショップ",
    "三田製麺所",
    "丸源ラーメン",
    "ラーメン二郎",
    "風風ラーメン",
    "天下一品",
    "田所商店",
    "魁力屋",
    "幸楽苑",
    "来来亭",
    "日高屋",
    "山岡家",
    "大勝軒",
    "一風堂",
    "神座",
    "一蘭",
    "坂内",
    "TETSU",
]
CHAINS_BY_LENGTH = sorted(CHAIN_NAMES, key=len, reverse=True)


# --- 共通処理 ---------------------------------------------------------------


class RateLimitedFetcher:
    """サーバーに負荷をかけないための取得役。

    - robots.txt を尊重する（取得できない場合はアクセスしない）
    - ホストごとに一定間隔を空けて 1 件ずつ取得する
    - 取得件数の上限を超えたら止まる
    - 取得した内容はキャッシュして再取得しない
    """

    def __init__(self, delay: float, max_requests: int, refresh: bool) -> None:
        self.delay = max(delay, 1.0)
        self.max_requests = max_requests
        self.refresh = refresh
        self.last_request_at: dict[str, float] = {}
        self.requests_made = 0
        self.robots_cache: dict[str, tuple[float, list[str]] | None] = {}

    # -- robots.txt --------------------------------------------------------
    def _robots(self, host: str) -> tuple[float, list[str]] | None:
        if host in self.robots_cache:
            return self.robots_cache[host]

        cache_path = CACHE_DIR / f"robots_{host}.txt"
        text: str | None = None
        if cache_path.exists():
            text = cache_path.read_text(encoding="utf-8", errors="replace")
        else:
            text = self._download(f"https://{host}/robots.txt", cache_path)
            time.sleep(self.delay)

        rules: tuple[float, list[str]] | None = None
        if text:
            crawl_delay = 0.0
            disallows: list[str] = []
            applies = False
            for line in text.splitlines():
                line = line.split("#", 1)[0].strip()
                if not line or ":" not in line:
                    continue
                key, value = (part.strip() for part in line.split(":", 1))
                key = key.lower()
                if key == "user-agent":
                    applies = value == "*"
                elif applies and key == "disallow" and value:
                    disallows.append(value)
                elif applies and key == "crawl-delay":
                    try:
                        crawl_delay = float(value)
                    except ValueError:
                        pass
            rules = (crawl_delay, disallows)
        self.robots_cache[host] = rules
        return rules

    @staticmethod
    def _path_disallowed(path: str, disallows: list[str]) -> bool:
        for rule in disallows:
            if rule == "/":
                return True
            pattern = re.escape(rule).replace(r"\*", ".*")
            if pattern.endswith(r"\$"):
                pattern = pattern[:-2] + "$"
            if re.match(pattern, path):
                return True
        return False

    # -- 取得 --------------------------------------------------------------
    def _download(self, url: str, cache_path: Path | None) -> str | None:
        request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                raw = response.read()
        except Exception as error:  # noqa: BLE001 - 取得できなければそのチェーンは諦める
            print(f"  取得失敗: {url} ({error})", file=sys.stderr)
            return None
        text = decode(raw)
        if cache_path is not None:
            cache_path.parent.mkdir(parents=True, exist_ok=True)
            cache_path.write_text(text, encoding="utf-8")
        return text

    def get(self, url: str, cache_name: str | None = None) -> str | None:
        cache_path = CACHE_DIR / cache_name if cache_name else None
        if cache_path is not None and cache_path.exists() and not self.refresh:
            return cache_path.read_text(encoding="utf-8", errors="replace")

        parsed = urllib.parse.urlparse(url)
        robots = self._robots(parsed.netloc)
        if robots is not None and self._path_disallowed(parsed.path or "/", robots[1]):
            print(f"  robots.txt で禁止されているためスキップ: {url}", file=sys.stderr)
            return None

        if self.requests_made >= self.max_requests:
            raise SystemExit(
                f"取得回数の上限（{self.max_requests} 件）に達しました。"
                "時間をおいて実行するか、--max-requests を増やしてください。"
            )

        interval = max(self.delay, robots[0] if robots else 0.0)
        last = self.last_request_at.get(parsed.netloc)
        if last is not None:
            wait = interval - (time.monotonic() - last)
            if wait > 0:
                time.sleep(wait)

        self.requests_made += 1
        text = self._download(url, cache_path)
        self.last_request_at[parsed.netloc] = time.monotonic()
        return text


def decode(raw: bytes) -> str:
    """日本語サイトの文字コードを判定して文字列にする。"""
    for encoding in ("utf-8", "cp932", "euc-jp"):
        try:
            return raw.decode(encoding)
        except UnicodeDecodeError:
            continue
    return raw.decode("utf-8", errors="replace")


def strip_tags(fragment: str) -> str:
    text = re.sub(r"<[^>]+>", "", fragment)
    return html.unescape(re.sub(r"[\s　]+", " ", text)).strip()


COORD_PATTERNS = (
    # ll=36.34501,140.47437 / q=35.1,139.2 / daddr=...,center=... など
    r"(?:ll|q|sll|center|daddr|destination)=(-?\d+\.\d+),\s*(-?\d+\.\d+)",
    r"[?&]lat=(-?\d+\.\d+)[^\"'&]*[?&]l[n]?g=(-?\d+\.\d+)",
    r"[?&]latitude=(-?\d+\.\d+)[^\"'&]*[?&]longitude=(-?\d+\.\d+)",
    r"map_center\s*[=:]\s*[\"']?(-?\d+\.\d+),\s*(-?\d+\.\d+)",
    r"\"lat\"\s*:\s*(-?\d+\.\d+)[^}]*?\"l(?:ng|on)\"\s*:\s*(-?\d+\.\d+)",
    r"data-lat\s*=\s*[\"'](-?\d+\.\d+)[\"'][^>]*data-ln?g\s*=\s*[\"'](-?\d+\.\d+)",
)

# Google マップの埋め込みURLは !2d経度!3d緯度 の順で入っている
EMBED_PATTERN = re.compile(r"!2d(-?\d+\.\d+)!3d(-?\d+\.\d+)")


def extract_coordinates(fragment: str) -> tuple[float, float] | None:
    """Google マップの埋め込みなどから緯度経度を取り出す。"""
    for pattern in COORD_PATTERNS:
        match = re.search(pattern, fragment)
        if not match:
            continue
        lat, lon = float(match.group(1)), float(match.group(2))
        if 20.0 <= lat <= 50.0 and 120.0 <= lon <= 155.0:
            return lat, lon

    embed = EMBED_PATTERN.search(fragment)
    if embed:
        lon, lat = float(embed.group(1)), float(embed.group(2))
        if 20.0 <= lat <= 50.0 and 120.0 <= lon <= 155.0:
            return lat, lon
    return None


def chain_of(name: str) -> str | None:
    for chain in CHAINS_BY_LENGTH:
        if chain in name:
            return chain
    return None


def normalize_official_name(name: str, chain: str) -> str | None:
    """公式の店名を「チェーン名 支店名」に整える。支店名が無ければ None。"""
    text = re.sub(r"[\s　]+", " ", html.unescape(name)).strip()
    # 「水戸店｜店舗のご案内｜…」「秋津店 – 蒙古タンメン中本」のような飾りを落とす
    text = re.split(r"\s*[–—｜|]\s*", text)[0].strip()
    text = re.split(r"\s+-\s+", text)[0].strip()
    # 「尼崎店（本店）」のような補足は落とす
    text = re.sub(r"[（(][^）)]*[）)]", "", text).strip()
    if not text:
        return None

    if chain in text:
        head, rest = text.split(chain, 1)
        head = head.strip()
        rest = rest.strip()
    else:
        head, rest = "", text

    if not rest or rest == "店":
        return None
    if not rest.endswith("店"):
        rest = f"{rest}店"
    # 「ラーメン」「京都北白川ラーメン」のような前置きは落とす
    if head.endswith(("ラーメン", "らーめん", "中華そば")):
        head = ""
    return f"{head}{chain} {rest}"


def distance_meters(a: tuple[float, float], b: tuple[float, float]) -> float:
    lat_meters = (a[0] - b[0]) * 111_320
    lon_meters = (a[1] - b[1]) * 111_320 * math.cos(math.radians(a[0]))
    return math.hypot(lat_meters, lon_meters)


def source_offset(chain: str) -> tuple[float, float]:
    """公式サイトの座標のずれ（緯度, 経度）。ずれが無ければ (0, 0)。"""
    return SOURCE_OFFSETS.get(chain, (0.0, 0.0))



# --- チェーンごとの取得 -----------------------------------------------------


def crawl_shop_pages(
    fetcher: RateLimitedFetcher,
    chain: str,
    seeds: list[str],
    shop_pattern: str,
    index_patterns: tuple[str, ...] = (),
) -> list[tuple[float, float, str]]:
    """一覧ページ → 店舗ページをたどり、店名と座標を集める。

    店名は一覧ページのリンク文字列から取り、座標は店舗ページの地図埋め込みから取る。
    """
    shops: list[tuple[float, float, str]] = []
    candidates: dict[str, str] = {}

    # 都道府県ページなど、もう 1 段下の一覧があれば辿る（1 段だけ）
    pages = list(seeds)
    for seed in seeds:
        listing = fetcher.get(seed, cache_name=cache_name_for(seed))
        if not listing:
            continue
        for href in re.findall(r'<a[^>]*href="([^"]+)"', listing):
            url = urllib.parse.urljoin(seed, href)
            if any(re.search(pattern, url) for pattern in index_patterns) and url not in pages:
                pages.append(url)

    for seed in pages:
        listing = fetcher.get(seed, cache_name=cache_name_for(seed))
        if not listing:
            continue
        for href, anchor in re.findall(r'<a[^>]*href="([^"]+)"[^>]*>(.*?)</a>', listing, re.S):
            url = urllib.parse.urljoin(seed, href)
            if not re.search(shop_pattern, url):
                continue
            if any(re.search(pattern, url) for pattern in index_patterns):
                continue
            name = strip_tags(anchor)
            if not name or url in candidates:
                continue
            candidates[url] = name

    for url, anchor_name in candidates.items():
        page = fetcher.get(url, cache_name=cache_name_for(url))
        if not page:
            continue
        coordinates = extract_coordinates(page)
        if not coordinates:
            continue
        title = re.search(r"<title>(.*?)</title>", page, re.S)
        raw_name = strip_tags(title.group(1)) if title else anchor_name
        name = normalize_official_name(raw_name, chain)
        if name:
            shops.append((coordinates[0], coordinates[1], name))
    return shops


def cache_name_for(url: str) -> str:
    """URL からキャッシュ用のファイル名を作る。"""
    parsed = urllib.parse.urlparse(url)
    digest = hashlib.sha1(url.encode("utf-8")).hexdigest()[:12]
    slug = re.sub(r"[^a-zA-Z0-9]+", "_", parsed.path).strip("_")[-40:]
    return f"{parsed.netloc}_{slug}_{digest}.html"


def fetch_kourakuen(fetcher: RateLimitedFetcher) -> list[tuple[float, float, str]]:
    """幸楽苑: 都道府県ごとの一覧 → 店舗詳細の地図埋め込みから座標を取る。"""
    shops: list[tuple[float, float, str]] = []
    seen: set[str] = set()
    for pref in range(1, 48):
        listing = fetcher.get(
            f"https://stores.kourakuen.co.jp/store/search.html?action=prefSearch&pref={pref}",
            cache_name=f"kourakuen_list_{pref}.html",
        )
        if not listing:
            continue
        for href in re.findall(r'<a class="storeListLink[^"]*"[^>]*href="([^"]+)"', listing):
            store_id = re.search(r"id=(\d+)", href)
            if not store_id or store_id.group(1) in seen:
                continue
            seen.add(store_id.group(1))
            page = urllib.parse.urljoin(
                "https://stores.kourakuen.co.jp/store/", href
            )
            detail = fetcher.get(
                page,
                cache_name=f"kourakuen_shop_{store_id.group(1)}.html",
            )
            if not detail:
                continue
            coordinates = extract_coordinates(detail)
            title = re.search(r"<title>(.*?)</title>", detail, re.S)
            if not coordinates or not title:
                continue
            # <title>幸楽苑　水戸笠原店 - 茨城県 水戸市 - ...</title>
            raw_name = strip_tags(title.group(1)).split(" - ")[0]
            name = normalize_official_name(raw_name, "幸楽苑")
            if name:
                shops.append((coordinates[0], coordinates[1], name))
    return shops


# 店舗ページに座標が入っているチェーン（一覧ページから店舗ページをたどる）。
CRAWL_SOURCES = {
    "一蘭": {
        "seeds": [
            f"https://ichiran.com/shop/area-{area}.html"
            for area in (
                "hokkaido",
                "tohoku",
                "kanto",
                "tokyo",
                "chubu",
                "kinki",
                "chugoku",
                "shikoku",
                "kyushu",
            )
        ],
        "shop_pattern": r"https://ichiran\.com/shop/[a-z]+/[a-z0-9_-]+/?$",
    },
    "蒙古タンメン中本": {
        "seeds": ["https://www.moukotanmen-nakamoto.com/shop/"],
        "shop_pattern": r"https://www\.moukotanmen-nakamoto\.com/shop/[a-z0-9_-]+/?$",
    },
    "神座": {
        "seeds": [
            "https://kamukura.co.jp/shoplist/",
        ],
        "index_patterns": (r"https://kamukura\.co\.jp/category/shop/",),
        "shop_pattern": r"https://kamukura\.co\.jp/shop/\d+/?$",
    },
    "田所商店": {
        "seeds": ["https://misoya.net/store/"],
        "index_patterns": (r"https://misoya\.net/store/area/",),
        "shop_pattern": r"https://misoya\.net/store/[a-z0-9-]+/$",
    },
}


def crawl_adapter(chain: str):
    source = CRAWL_SOURCES[chain]

    def fetch(fetcher: RateLimitedFetcher) -> list[tuple[float, float, str]]:
        return crawl_shop_pages(
            fetcher,
            chain,
            source["seeds"],
            source["shop_pattern"],
            source.get("index_patterns", ()),
        )

    return fetch


KAIRIKIYA_PATTERN = re.compile(
    '"([^"]{2,50}?店)",\{"prefecture":\d+[^}]*\},'
    '(?:[^"]*?"[^"]*",|\[[^\]]*\],|\d+,|[^",\[\]]+,)*?'
    '(-?\d{2}\.\d{4,}),(-?\d{2,3}\.\d{4,}),'
)


def fetch_kairikiya(fetcher: RateLimitedFetcher) -> list[tuple[float, float, str]]:
    """魁力屋: 店舗検索アプリの 1 ページに全店舗の店名と座標が埋め込まれている。"""
    page = fetcher.get(
        "https://shop.kairikiya.co.jp/", cache_name="kairikiya_shop.html"
    )
    if not page:
        return []

    shops: list[tuple[float, float, str]] = []
    for raw_name, lat_text, lon_text in KAIRIKIYA_PATTERN.findall(page):
        name = normalize_official_name(raw_name, "魁力屋")
        if not name:
            continue
        lat, lon = float(lat_text), float(lon_text)
        if 20.0 <= lat <= 50.0 and 120.0 <= lon <= 155.0:
            shops.append((lat, lon, name))
    return shops


def fetch_kurumaya(fetcher: RateLimitedFetcher) -> list[tuple[float, float, str]]:
    """くるまやラーメン: 店舗案内の 1 ページに全店舗の地図が並んでいる。"""
    page = fetcher.get(
        "https://www.kurumaya.co.jp/tenpo", cache_name="kurumaya_tenpo.html"
    )
    if not page:
        return []

    shops: list[tuple[float, float, str]] = []
    # 見出し（店名）ごとに区切って、その中の地図埋め込みから座標を取る
    for segment in re.split(r"(?=<h[1-6])", page):
        heading = re.search(r"<h[1-6][^>]*>(.*?)</h[1-6]>", segment, re.S)
        coordinates = extract_coordinates(segment)
        if not heading or not coordinates:
            continue
        name = normalize_official_name(strip_tags(heading.group(1)), "くるまやラーメン")
        if name:
            shops.append((coordinates[0], coordinates[1], name))
    return shops


ADAPTERS = {
    "幸楽苑": fetch_kourakuen,
    "くるまやラーメン": fetch_kurumaya,
    "魁力屋": fetch_kairikiya,
}
ADAPTERS.update({chain: crawl_adapter(chain) for chain in CRAWL_SOURCES})


# --- 同梱データの書き換え ---------------------------------------------------


def read_tsv() -> tuple[list[str], list[tuple[str, str, str, str]]]:
    comments: list[str] = []
    rows: list[tuple[str, str, str, str]] = []
    for line in TSV_PATH.read_text(encoding="utf-8").splitlines():
        if line.startswith("#"):
            comments.append(line)
            continue
        if not line.strip():
            continue
        columns = line.split(TAB)
        if len(columns) < 3:
            continue
        category = columns[3].strip() if len(columns) > 3 and columns[3].strip() else "その他"
        rows.append((columns[0].strip(), columns[1].strip(), columns[2].strip(), category))
    return comments, rows


def write_tsv(comments: list[str], rows: list[tuple[str, str, str, str]]) -> None:
    lines = list(comments) + [TAB.join(row) for row in rows]
    TSV_PATH.write_bytes(("\r\n".join(lines) + "\r\n").encode("utf-8"))


def write_curated(slug: str, shops: list[tuple[float, float, str]]) -> Path:
    """OSM 再取得でも名前が残るように、キュレーションデータとして書き出す。"""
    path = CURATED_DIR / f"{slug}.tsv"
    lines = [
        f"# {slug} 公式店舗検索から取得（tools/fetch_chain_shops.py）",
        "# 形式: 緯度<TAB>経度<TAB>店名",
    ]
    for lat, lon, name in sorted(shops, key=lambda shop: shop[0]):
        lines.append(f"{lat:.6f}{TAB}{lon:.6f}{TAB}{name}")
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return path


def apply_names(
    rows: list[tuple[str, str, str, str]],
    shops: list[tuple[float, float, str]],
    offset: tuple[float, float] = (0.0, 0.0),
) -> tuple[int, list[str]]:
    """公式の店名を、座標が最も近い同一チェーンの行に反映する。

    1 つの公式店舗が 2 行に割り当たらないよう、双方向で最も近い組み合わせだけを採用する。
    `offset` は公式サイトの座標がずれている場合の補正（度）。
    """
    official = [
        (lat + offset[0], lon + offset[1], name) for lat, lon, name in shops
    ]

    # 行 → 最も近い公式店舗
    row_best: dict[int, tuple[float, str]] = {}
    for index, (lat_text, lon_text, name, _) in enumerate(rows):
        chain = chain_of(name)
        if chain is None:
            continue
        coordinates = (float(lat_text), float(lon_text))
        best: tuple[float, str] | None = None
        for shop_lat, shop_lon, official_name in official:
            if chain_of(official_name) != chain:
                continue
            distance = distance_meters(coordinates, (shop_lat, shop_lon))
            if distance > MATCH_DISTANCE_METERS:
                continue
            if best is None or distance < best[0]:
                best = (distance, official_name)
        if best is not None:
            row_best[index] = best

    # 公式店舗 → 最も近い行（双方向で一致したものだけ採用する）
    shop_best: dict[str, tuple[float, int]] = {}
    for index, (_, best_name) in row_best.items():
        lat_text, lon_text = rows[index][0], rows[index][1]
        coordinates = (float(lat_text), float(lon_text))
        for shop_lat, shop_lon, official_name in official:
            if official_name != best_name:
                continue
            distance = distance_meters(coordinates, (shop_lat, shop_lon))
            current = shop_best.get(official_name)
            if current is None or distance < current[0]:
                shop_best[official_name] = (distance, index)
            break

    renamed = 0
    samples: list[str] = []
    for index, (_, best_name) in row_best.items():
        owner = shop_best.get(best_name)
        if owner is None or owner[1] != index:
            continue
        lat_text, lon_text, name, category = rows[index]
        if best_name == name:
            continue
        if len(samples) < 10:
            samples.append(f"{name} → {best_name}")
        rows[index] = (lat_text, lon_text, best_name, category)
        renamed += 1
    return renamed, samples


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--chain", action="append", help="対象のチェーン名（複数指定可）")
    parser.add_argument("--apply", action="store_true", help="同梱データを書き換える")
    parser.add_argument("--refresh", action="store_true", help="キャッシュを無視して取り直す")
    parser.add_argument(
        "--delay",
        type=float,
        default=DEFAULT_DELAY_SECONDS,
        help="1 ホストあたりの取得間隔（秒）。1 秒未満にはしない",
    )
    parser.add_argument(
        "--max-requests",
        type=int,
        default=DEFAULT_MAX_REQUESTS,
        help="1 回の実行で取りに行く数の上限",
    )
    arguments = parser.parse_args()
    fetcher = RateLimitedFetcher(arguments.delay, arguments.max_requests, arguments.refresh)

    targets = arguments.chain or list(ADAPTERS)
    unknown = [chain for chain in targets if chain not in ADAPTERS]
    if unknown:
        raise SystemExit(f"未対応のチェーンです: {', '.join(unknown)}")

    comments, rows = read_tsv()
    print(f"店舗数: {len(rows)}", file=sys.stderr)

    for chain in targets:
        print(f"== {chain}", file=sys.stderr)
        shops = ADAPTERS[chain](fetcher)
        print(f"  公式リスト: {len(shops)} 件", file=sys.stderr)
        if not shops:
            continue
        renamed, samples = apply_names(rows, shops, source_offset(chain))
        for sample in samples:
            print(f"  {sample}", file=sys.stderr)
        print(f"  店名を更新: {renamed} 件", file=sys.stderr)
        if arguments.apply:
            path = write_curated(chain, shops)
            print(f"  書き出し: {path}", file=sys.stderr)

    if not arguments.apply:
        print("--apply を付けると書き換えます", file=sys.stderr)
        return

    write_tsv(comments, rows)
    print(f"書き換えました: {TSV_PATH}", file=sys.stderr)
    print(f"取得した件数: {fetcher.requests_made} 件", file=sys.stderr)


if __name__ == "__main__":
    main()
