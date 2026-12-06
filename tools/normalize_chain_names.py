#!/usr/bin/env python3
"""同梱店舗データのうち、チェーン店の店名を「チェーン名 支店名」の形に整える。

同梱データ（`app/src/main/assets/ramen_shops.tsv`）は OpenStreetMap 由来のため、
チェーン店の店名が「日高屋」「山岡家」のようにチェーン名だけになっていることがある。
アプリではチェーン店を必ず「チェーン名 支店名」（例: 山岡家 ひたちなか店）で見せたいので、
このスクリプトで支店名を補完する。

支店名は次の順で決める。

1. OSM の `branch` タグ（例: `branch=ひたちなか店`）
2. `addr:neighbourhood` / `addr:suburb` / `addr:city` などの住所タグ（「市」は落とす）
3. 店舗の最寄りの地名ノード（`place=quarter|suburb|city|town` など）

3 は「その場所にある支店」を表す推定名で、公式の支店名ではない。
`branch` タグが入っている店舗が最も正確なので、まずそちらを使う。

使い方:
    python tools/normalize_chain_names.py            # 変更内容を表示するだけ
    python tools/normalize_chain_names.py --apply     # TSV を書き換える

取得結果は `tools/cache/` に保存し、次回以降は再利用する（ミラーが不安定なときに有効）。
"""

from __future__ import annotations

import argparse
import json
import math
import re
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

# アプリ側の KNOWN_CHAINS（app/src/main/java/win/haya/doko/ShopChains.kt）と同じ並び。
# 追加・削除するときは両方を直す。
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

ENDPOINTS = [
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
]
REQUEST_TIMEOUT_SECONDS = 600
USER_AGENT = "ramen-is-doko-data-fetcher/1.0"

# 日本の OSM リレーション（382313）に対応するエリア ID。
JAPAN_AREA_ID = 3600382313

OUT_PATH = Path(__file__).resolve().parent.parent / "app/src/main/assets/ramen_shops.tsv"
CACHE_DIR = Path(__file__).resolve().parent / "cache"

TAB = "\t"

# 店舗と OSM 要素を同じ店とみなす距離。
MATCH_DISTANCE_METERS = 60

# 最寄りの地名ノードを採用する上限。これを超えると別の町の名前になる。
LOCALITY_MAX_METERS = 3000

# 支店名として扱う最大長（住所タグが長すぎるときは無視する）。
MAX_BRANCH_LENGTH = 20

LOCALITY_TYPES = ("city", "town", "suburb", "quarter", "neighbourhood", "ward", "borough")
FINE_LOCALITY_TYPES = ("suburb", "quarter", "neighbourhood", "ward", "borough")

SPACES = re.compile(r"[\s　]+")


# --- データの入出力 ---------------------------------------------------------


class Row:
    """TSV の 1 行。座標の桁数や行の並びは元のまま残し、店名だけを差し替える。"""

    def __init__(self, lat_text: str, lon_text: str, name: str, category: str) -> None:
        self.lat_text = lat_text
        self.lon_text = lon_text
        self.name = name
        self.category = category

    @property
    def coordinates(self) -> tuple[float, float]:
        return float(self.lat_text), float(self.lon_text)

    def to_line(self) -> str:
        return f"{self.lat_text}{TAB}{self.lon_text}{TAB}{self.name}{TAB}{self.category}"


def read_tsv() -> tuple[list[str], list[Row]]:
    """TSV を（コメント行, 店舗行）に分けて読む。"""
    comments: list[str] = []
    rows: list[Row] = []
    for line in OUT_PATH.read_text(encoding="utf-8").splitlines():
        if line.startswith("#"):
            comments.append(line)
            continue
        if not line.strip():
            continue
        columns = line.split(TAB)
        if len(columns) < 3:
            continue
        category = columns[3].strip() if len(columns) > 3 and columns[3].strip() else "その他"
        rows.append(Row(columns[0].strip(), columns[1].strip(), columns[2].strip(), category))
    return comments, rows


def write_tsv(comments: list[str], rows: list[Row]) -> None:
    lines = list(comments) + [row.to_line() for row in rows]
    # 既存データの改行コード（CRLF）を保つ
    OUT_PATH.write_bytes(('\r\n'.join(lines) + '\r\n').encode("utf-8"))


# --- 店名の扱い -------------------------------------------------------------


def chain_of(name: str) -> str | None:
    for chain in CHAINS_BY_LENGTH:
        if chain in name:
            return chain
    return None


def normalize_spacing(name: str) -> str:
    """全角スペースを潰し、チェーン名と支店名の区切りを入れる。"""
    squashed = SPACES.sub(" ", name.strip())
    chain = chain_of(squashed)
    if chain is None:
        return squashed
    rest = squashed.split(chain, 1)[1]
    if not rest or rest.startswith(" ") or not rest.endswith("店"):
        return squashed
    return f"{chain} {rest}"


def has_branch(name: str) -> bool:
    chain = chain_of(name)
    if chain is None:
        return True
    rest = name.split(chain, 1)[1].strip()
    return bool(rest) and rest.endswith("店") and rest != "店"


# チェーン名の前に付く「ラーメン」などの一般名詞。支店名の補完時には落とす。
GENERIC_PREFIXES = (
    "ラーメン",
    "らーめん",
    "らあめん",
    "中華そば",
    "支那そば",
    "つけ麺",
    "味噌ラーメン",
    "醤油ラーメン",
    "豚骨ラーメン",
    "塩ラーメン",
)

# これで終わる語は支店名ではなく、店名の一部とみなす。
NOT_BRANCH_SUFFIXES = ("ラーメン", "らーめん", "らあめん", "中華そば", "つけ麺")


def is_branch_like(rest: str) -> bool:
    """「桑山」「キャナルシティ」のように、支店名として使えそうな文字列か。"""
    if not rest or " " in rest or len(rest) > 12:
        return False
    if rest.endswith(NOT_BRANCH_SUFFIXES):
        return False
    if chain_of(rest) is not None:
        return False
    if not re.search(r"[^\d\-ー－]", rest):
        return False
    return True


def compose_display_name(core: str, chain: str, branch: str | None) -> str | None:
    """チェーン店の店名を「チェーン名 支店名」に組み立てる。支店名が無ければ None。"""
    head, rest = core.split(chain, 1)
    head = head.strip()
    rest = rest.strip()

    if rest and rest != "店" and rest.endswith("店"):
        branch_label = rest
    elif is_branch_like(rest):
        branch_label = f"{rest}店"
    elif branch:
        branch_label = branch
    else:
        return None

    if head in GENERIC_PREFIXES:
        head = ""
    return f"{head}{chain} {branch_label}"


def clean_branch(value: str) -> str | None:
    """住所タグなどから支店名に使える文字列を作る。"""
    text = SPACES.sub("", value.strip())
    if text.endswith("市"):
        text = text[:-1]
    if not text or len(text) > MAX_BRANCH_LENGTH:
        return None
    # 番地だけの値（例: 423）は支店名に使えない
    if not re.search(r"[^\d\-ー－]", text):
        return None
    return text if text.endswith("店") else f"{text}店"


# --- Overpass ---------------------------------------------------------------


def fetch(query: str, cache_path: Path) -> dict:
    """クエリを順にミラーへ投げる。取得済みのキャッシュがあればそれを使う。"""
    if cache_path.exists():
        print(f"キャッシュを使います: {cache_path}", file=sys.stderr)
        return json.loads(cache_path.read_text(encoding="utf-8"))

    errors = []
    for endpoint in ENDPOINTS:
        print(f"問い合わせ中: {endpoint}", file=sys.stderr)
        body = urllib.parse.urlencode({"data": query}).encode()
        request = urllib.request.Request(endpoint, data=body, headers={"User-Agent": USER_AGENT})
        try:
            with urllib.request.urlopen(request, timeout=REQUEST_TIMEOUT_SECONDS) as response:
                payload = json.loads(response.read().decode("utf-8"))
            time.sleep(1)
            CACHE_DIR.mkdir(parents=True, exist_ok=True)
            cache_path.write_text(json.dumps(payload), encoding="utf-8")
            return payload
        except Exception as error:  # noqa: BLE001 - どのミラーでも失敗したら最後に報告する
            errors.append(f"{endpoint}: {error}")
            print(f"  失敗: {error}", file=sys.stderr)
            time.sleep(2)

    raise SystemExit("Overpass から取得できませんでした:\n" + "\n".join(errors))


def element_coordinates(element: dict) -> tuple[float, float] | None:
    if "lat" in element and "lon" in element:
        return element["lat"], element["lon"]
    center = element.get("center") or {}
    if "lat" in center and "lon" in center:
        return center["lat"], center["lon"]
    return None


def distance_meters(a: tuple[float, float], b: tuple[float, float]) -> float:
    """緯度経度の概算距離（近距離の判定用なので平面近似で十分）。"""
    lat_meters = (a[0] - b[0]) * 111_320
    lon_meters = (a[1] - b[1]) * 111_320 * math.cos(math.radians(a[0]))
    return math.hypot(lat_meters, lon_meters)


# --- 支店名の決定 -----------------------------------------------------------


def load_chain_elements() -> list[dict]:
    regex = "|".join(re.escape(chain) for chain in CHAINS_BY_LENGTH)
    query = (
        "[out:json][timeout:180];"
        f"area({JAPAN_AREA_ID})->.a;"
        f'nwr["name"~"{regex}",i](area.a);'
        "out tags center;"
    )
    payload = fetch(query, CACHE_DIR / "chain_elements.json")
    elements = []
    for element in payload.get("elements", []):
        tags = element.get("tags") or {}
        name = (tags.get("name") or "").strip()
        chain = chain_of(name)
        if chain is None:
            continue
        coordinates = element_coordinates(element)
        if coordinates is None:
            continue
        elements.append(
            {"chain": chain, "name": name, "coordinates": coordinates, "tags": tags}
        )
    return elements


def load_places() -> list[tuple[float, float, str, str]]:
    """地名ノード（市区町村・町丁目）の一覧。地名の補完に使う。"""
    types = "|".join(LOCALITY_TYPES)
    query = (
        "[out:json][timeout:180];"
        f"area({JAPAN_AREA_ID})->.a;"
        f'node["place"~"^({types})$"](area.a);'
        "out tags center;"
    )
    payload = fetch(query, CACHE_DIR / "places.json")
    places = []
    for element in payload.get("elements", []):
        tags = element.get("tags") or {}
        name = (tags.get("name") or "").strip()
        if not name:
            continue
        coordinates = element_coordinates(element)
        if coordinates is None:
            continue
        places.append((coordinates[0], coordinates[1], name, tags.get("place") or ""))
    return places


class PlaceIndex:
    """地名ノードを格子状に分けて、最寄りの地名を速く引くための索引。"""

    # 1 マス 0.02 度（約 2km）。3km 以内を探すので ±2 マス見れば足りる。
    CELL_DEGREES = 0.02
    SEARCH_CELLS = 2

    def __init__(self, places: list[tuple[float, float, str, str]]) -> None:
        self.places = places
        self.grid: dict[tuple[int, int], list[tuple[float, float, str, str]]] = {}
        for place in places:
            self.grid.setdefault(self.cell_of(place[0], place[1]), []).append(place)

    def cell_of(self, lat: float, lon: float) -> tuple[int, int]:
        return int(math.floor(lat / self.CELL_DEGREES)), int(
            math.floor(lon / self.CELL_DEGREES)
        )

    def nearest(self, coordinates: tuple[float, float]) -> str | None:
        """最寄りの地名から支店名の候補を作る。細かい地名（町丁目）を優先する。"""
        cell_lat, cell_lon = self.cell_of(*coordinates)
        candidates: list[tuple[float, float, str, str]] = []
        for delta_lat in range(-self.SEARCH_CELLS, self.SEARCH_CELLS + 1):
            for delta_lon in range(-self.SEARCH_CELLS, self.SEARCH_CELLS + 1):
                candidates.extend(
                    self.grid.get((cell_lat + delta_lat, cell_lon + delta_lon), ())
                )
        if not candidates:
            candidates = self.places

        best_fine: tuple[float, str] | None = None
        best_coarse: tuple[float, str] | None = None
        for lat, lon, name, place_type in candidates:
            distance = distance_meters(coordinates, (lat, lon))
            if distance > LOCALITY_MAX_METERS:
                continue
            if place_type in FINE_LOCALITY_TYPES:
                if best_fine is None or distance < best_fine[0]:
                    best_fine = (distance, name)
            elif best_coarse is None or distance < best_coarse[0]:
                best_coarse = (distance, name)

        if best_fine is not None:
            return clean_branch(best_fine[1])
        if best_coarse is not None:
            return clean_branch(best_coarse[1])
        return None


def branch_from_tags(tags: dict) -> str | None:
    branch = clean_branch(tags.get("branch") or "")
    if branch:
        return branch
    for key in ("addr:neighbourhood", "addr:quarter", "addr:suburb", "addr:district", "addr:city"):
        branch = clean_branch(tags.get(key) or "")
        if branch:
            return branch
    return None


def build_element_names(elements: list[dict], places: PlaceIndex) -> list[dict]:
    """各 OSM 要素に、補完後の店名を持たせる。"""
    for element in elements:
        tags = element["tags"]
        branch = branch_from_tags(tags)
        if branch is None:
            branch = places.nearest(element["coordinates"])
        core = element["name"]
        element["derived_name"] = compose_display_name(core, element["chain"], branch)
    return elements


def resolve_shop_name(
    name: str,
    coordinates: tuple[float, float],
    elements_by_chain: dict[str, list[dict]],
) -> tuple[str, bool]:
    """1 店舗分の店名を決める。戻り値は（店名, 補完したか）。"""
    chain = chain_of(name)
    if chain is None:
        return normalize_spacing(name), False

    if has_branch(name):
        return normalize_spacing(name), False

    candidates = elements_by_chain.get(chain, [])
    best: tuple[float, str] | None = None
    for element in candidates:
        if not element.get("derived_name"):
            continue
        distance = distance_meters(coordinates, element["coordinates"])
        if distance > MATCH_DISTANCE_METERS:
            continue
        if best is None or distance < best[0]:
            best = (distance, element["derived_name"])

    if best is None:
        return normalize_spacing(name), False
    return best[1], True


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="TSV を書き換える")
    parser.add_argument(
        "--refresh", action="store_true", help="キャッシュを無視して Overpass に問い合わせる"
    )
    parser.add_argument(
        "--offline", action="store_true", help="キャッシュだけを使う（取得はしない）"
    )
    arguments = parser.parse_args()

    if arguments.refresh:
        for path in CACHE_DIR.glob("*.json"):
            path.unlink()

    comments, rows = read_tsv()
    print(f"店舗数: {len(rows)}", file=sys.stderr)

    elements: list[dict] = []
    places: list[tuple[float, float, str, str]] = []
    if arguments.offline and not (CACHE_DIR / "chain_elements.json").exists():
        print("キャッシュが無いため、OSM の取得をスキップします", file=sys.stderr)
    else:
        elements = build_element_names(load_chain_elements(), PlaceIndex(load_places()))

    elements_by_chain: dict[str, list[dict]] = {}
    for element in elements:
        elements_by_chain.setdefault(element["chain"], []).append(element)

    completed = 0
    respaced = 0
    unresolved: dict[str, int] = {}
    samples: list[str] = []

    for row in rows:
        resolved, filled = resolve_shop_name(row.name, row.coordinates, elements_by_chain)
        if resolved != row.name:
            if filled:
                completed += 1
                if len(samples) < 12:
                    samples.append(f"{row.name} → {resolved}")
            else:
                respaced += 1
            row.name = resolved
        elif chain_of(row.name) is not None and not has_branch(row.name):
            chain = chain_of(row.name) or ""
            unresolved[chain] = unresolved.get(chain, 0) + 1

    for sample in samples:
        print(f"  補完: {sample}", file=sys.stderr)
    print(f"支店名を補完: {completed} 件 / 区切りだけ整えた: {respaced} 件", file=sys.stderr)
    if unresolved:
        total = sum(unresolved.values())
        print(f"支店名が不明のまま: {total} 件", file=sys.stderr)
        for chain, count in sorted(unresolved.items(), key=lambda item: -item[1])[:10]:
            print(f"  {chain}: {count} 件", file=sys.stderr)

    if not arguments.apply:
        print("--apply を付けると書き換えます", file=sys.stderr)
        return

    header = [
        line
        for line in comments
        if not line.startswith("# チェーン店名")
    ]
    header.append(
        "# チェーン店名: 既知のチェーンは「チェーン名 支店名」に統一（tools/normalize_chain_names.py）"
    )
    write_tsv(header, rows)
    print(f"書き換えました: {OUT_PATH}", file=sys.stderr)


if __name__ == "__main__":
    main()
