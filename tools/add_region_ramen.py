#!/usr/bin/env python3
"""指定した都道府県のラーメン店を Overpass API から追加取得し、既存 TSV に追記する。

`fetch_osm_ramen.py` の全国取得は、ミラーの失敗などで取りこぼしが出る。
都道府県単位（OSM のエリア）で条件を広げて拾い直し、未登録の店舗だけを既存データへ足す。

- 既存の店舗と同じ店（近距離・同名）は追加しない
- 蕎麦・うどん・製麺所などは除外する
- カテゴリは `fetch_osm_ramen.py` の推定処理をそのまま使う

使い方:
    python tools/add_region_ramen.py --dry-run            # 追加候補を表示するだけ
    python tools/add_region_ramen.py                      # 実際に追記する（既定は茨城県）
    python tools/add_region_ramen.py --area 3602682940 --dry-run

エリア ID は `関係 ID + 3600000000`（例: 茨城県 = 2,682,940 → 3,602,682,940）。
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from fetch_osm_ramen import (  # noqa: E402 - 同じディレクトリのスクリプトを読み込むため
    NON_RAMEN_CHAINS,
    NON_RAMEN_CUISINES,
    NON_RAMEN_NAME_KEYWORDS,
    OUT_PATH,
    STRONG_RAMEN_NAME_KEYWORDS,
    TAB,
    categorize,
    distance_meters,
    fetch,
    normalize_name,
)

# 既定の対象: 茨城県と隣接県（北関東・福島）。
DEFAULT_AREA_IDS = [
    3_602_682_940,  # 茨城県
    3_601_800_742,  # 栃木県
    3_601_851_649,  # 群馬県
    3_601_768_185,  # 埼玉県
    3_602_679_957,  # 千葉県
    3_601_800_608,  # 福島県
]

REQUEST_TIMEOUT_SECONDS = 300

# 既存店舗と同じ店とみなす距離。
SAME_PLACE_DISTANCE_METERS = 15
SAME_NAME_DISTANCE_METERS = 200
# 近傍判定で見る緯度の幅（0.004 度 ≒ 450m）。
LAT_WINDOW = 0.004

# 追加取得のクエリ。全国取得より広い条件で拾い、あとで絞り込む。
SUPPLEMENT_QUERIES = [
    'nwr["amenity"~"^(restaurant|fast_food|pub|bar|cafe|food_court)$"]["name"]',
    'nwr["cuisine"~"ramen|noodle|中華|chinese|japanese",i]',
]

# ラーメン店と判断できる店名の手がかり（全国取得のキーワードより広い）。
SUPPLEMENT_NAME_KEYWORDS = (
    "ラーメン",
    "らーめん",
    "らあめん",
    "らぁ麺",
    "らー麺",
    "ラー麺",
    "拉麺",
    "中華そば",
    "支那そば",
    "支那麺",
    "つけ麺",
    "つけめん",
    "つけそば",
    "油そば",
    "まぜそば",
    "麺屋",
    "麺処",
    "麺や",
    "麺匠",
    "担々麺",
    "担担麺",
    "中華麺",
    "煮干しそば",
    "にぼしそば",
    "鶏そば",
    "家系",
    "二郎",
    "豚骨",
    "とんこつ",
    "麺",
)

# 麺を含んでいてもラーメン店ではない店名。
# 「製麺所」「麺類」「麺飯」はラーメン店の店名にも使われるので、除外の根拠にしない。
EXTRA_NON_RAMEN_KEYWORDS = ("洋麺", "スパゲッティ", "パスタ", "焼きそば", "やきそば")

# 閉店・休業のタグが付いた要素は追加しない。
CLOSED_TAG_KEYS = (
    "disused:amenity",
    "was:amenity",
    "abandoned:amenity",
    "closed:amenity",
    "disused",
)


def build_area_query(body: str, area_id: int) -> str:
    """エリア内の要素を取得する Overpass クエリを組み立てる。"""
    newline = chr(10)
    return newline.join(
        [
            f"[out:json][timeout:{REQUEST_TIMEOUT_SECONDS}];",
            f"area({area_id})->.a;",
            f"{body}(area.a);",
            "out center tags;",
        ]
    ) + newline


def load_cached_elements(cache_path: Path) -> list[dict] | None:
    if not cache_path.exists():
        return None
    try:
        return json.loads(cache_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError:
        return None


def fetch_area(area_id: int, cache_path: Path | None, refresh: bool) -> list[dict]:
    """エリア内の要素を取得する（キャッシュがあれば使う）。"""
    if cache_path is not None and not refresh:
        cached = load_cached_elements(cache_path)
        if cached is not None:
            print(f"キャッシュを使用: {cache_path}（{len(cached)} 件）", file=sys.stderr)
            return cached

    elements: list[dict] = []
    for body in SUPPLEMENT_QUERIES:
        print(f"問い合わせ: {body[:56]}...", file=sys.stderr)
        payload = fetch(build_area_query(body, area_id))
        if payload is None:
            print("  この条件は取得できませんでした（続行します）", file=sys.stderr)
            continue
        found = payload.get("elements", [])
        print(f"  {len(found)} 件", file=sys.stderr)
        elements.extend(found)

    if cache_path is not None and elements:
        cache_path.parent.mkdir(parents=True, exist_ok=True)
        cache_path.write_text(json.dumps(elements, ensure_ascii=False), encoding="utf-8")
    return elements


def has_food_tags(tags: dict) -> bool:
    """飲食店らしいタグが付いているか（名前だけの POI を拾わないため）。"""
    return any(key in tags for key in ("amenity", "cuisine", "shop", "building", "operator", "brand"))


def is_closed(tags: dict) -> bool:
    return any(key in tags for key in CLOSED_TAG_KEYS)


def has_non_ramen_signal(name: str, tags: dict) -> bool:
    """蕎麦・うどん・製麺所など、ラーメン店ではないと判断できる手がかりがあるか。"""
    if any(keyword in name for keyword in NON_RAMEN_CHAINS):
        return True
    if any(keyword in name for keyword in EXTRA_NON_RAMEN_KEYWORDS):
        return True

    strong_ramen_word = any(keyword in name for keyword in STRONG_RAMEN_NAME_KEYWORDS)
    if any(keyword in name for keyword in NON_RAMEN_NAME_KEYWORDS) and not strong_ramen_word:
        return True

    cuisine = (tags.get("cuisine") or "").lower()
    has_ramen_cuisine = "ramen" in cuisine or "ラーメン" in cuisine
    # noodle はラーメンにも蕎麦・うどんにも付くので、除外の根拠にはしない。
    if any(non_ramen in cuisine for non_ramen in NON_RAMEN_CUISINES if non_ramen != "noodle") and not has_ramen_cuisine:
        return True
    return False


def is_ramen_candidate(name: str, tags: dict) -> bool:
    """追加取得の候補として妥当か。"""
    if is_closed(tags) or not has_food_tags(tags):
        return False
    if has_non_ramen_signal(name, tags):
        return False
    cuisine = (tags.get("cuisine") or "").lower()
    if "ramen" in cuisine or "ラーメン" in cuisine:
        return True
    return any(keyword in name for keyword in SUPPLEMENT_NAME_KEYWORDS)


def coordinates(element: dict) -> tuple[float, float] | None:
    if "lat" in element and "lon" in element:
        return element["lat"], element["lon"]
    if "center" in element:
        return element["center"]["lat"], element["center"]["lon"]
    return None


def prune_non_ramen(shops: list[tuple[float, float, str, str]]) -> list[tuple[float, float, str, str]]:
    """既存データから、蕎麦・うどん・パスタなどラーメン店でない行を取り除く。"""
    kept = []
    for shop in shops:
        if has_non_ramen_signal(shop[2], {}):
            print(f"  除外: {shop[2]}", file=sys.stderr)
            continue
        kept.append(shop)
    return kept


def load_existing() -> list[tuple[float, float, str, str]]:
    shops: list[tuple[float, float, str, str]] = []
    for line in OUT_PATH.read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        columns = line.split(TAB)
        if len(columns) < 3:
            continue
        category = columns[3] if len(columns) > 3 and columns[3].strip() else "その他"
        shops.append((float(columns[0]), float(columns[1]), columns[2], category))
    return shops


class NearIndex:
    """緯度で絞って近傍だけ距離計算する簡易インデックス。"""

    def __init__(self, shops: list[tuple[float, float, str, str]]) -> None:
        self._shops = sorted(shops, key=lambda shop: shop[0])
        self._lats = [shop[0] for shop in self._shops]

    def contains_same_shop(self, lat: float, lon: float, name: str) -> bool:
        from bisect import bisect_left, bisect_right

        start = bisect_left(self._lats, lat - LAT_WINDOW)
        end = bisect_right(self._lats, lat + LAT_WINDOW)
        normalized = normalize_for_compare(name)
        for shop in self._shops[start:end]:
            distance = distance_meters((lat, lon), (shop[0], shop[1]))
            if distance <= SAME_PLACE_DISTANCE_METERS:
                return True
            if normalize_for_compare(shop[2]) == normalized and distance <= SAME_NAME_DISTANCE_METERS:
                return True
        return False


def normalize_for_compare(name: str) -> str:
    return "".join(name.split())


def collect_new(
    elements: list[dict], known: list[tuple[float, float, str, str]]
) -> list[tuple[float, float, str, str]]:
    """取得した要素のうち、既存データに無いラーメン店を返す。"""
    index = NearIndex(known)
    added: list[tuple[float, float, str, str]] = []
    seen_ids: set[tuple[str, int]] = set()

    for element in elements:
        element_id = (element.get("type", ""), element.get("id", 0))
        if element_id in seen_ids:
            continue
        seen_ids.add(element_id)

        tags = element.get("tags") or {}
        name = normalize_name(tags.get("name", ""))
        if not name or not is_ramen_candidate(name, tags):
            continue

        position = coordinates(element)
        if position is None:
            continue
        lat, lon = position
        if index.contains_same_shop(lat, lon, name):
            continue

        shop = (round(lat, 5), round(lon, 5), name, categorize(name, tags))
        if any(
            distance_meters((lat, lon), (other[0], other[1])) <= SAME_PLACE_DISTANCE_METERS
            or (
                normalize_for_compare(other[2]) == normalize_for_compare(name)
                and distance_meters((lat, lon), (other[0], other[1])) <= SAME_NAME_DISTANCE_METERS
            )
            for other in added
        ):
            continue
        added.append(shop)

    return added


def write_tsv(shops: list[tuple[float, float, str, str]], supplement_count: int) -> None:
    shops.sort(key=lambda shop: (shop[0], shop[1]))

    category_counts: dict[str, int] = {}
    for _, _, _, category in shops:
        category_counts[category] = category_counts.get(category, 0) + 1
    summary = " / ".join(
        f"{category} {count}" for category, count in sorted(category_counts.items(), key=lambda item: -item[1])
    )

    lines = [f"# Ramen is Doko? 店舗データ / {len(shops)} 店舗"]
    if supplement_count:
        lines.append(f"# 都道府県単位の追加取得: {supplement_count} 店舗")
    lines.extend(
        [
            "# 出典: OpenStreetMap contributors (ODbL 1.0) https://www.openstreetmap.org/copyright",
            "# 形式: 緯度<TAB>経度<TAB>店名<TAB>カテゴリ（緯度の昇順）",
            f"# カテゴリ内訳: {summary}",
            "# 再生成: python tools/fetch_osm_ramen.py（追加: python tools/add_region_ramen.py）",
        ]
    )
    for lat, lon, name, category in shops:
        lines.append(f"{lat}{TAB}{lon}{TAB}{name}{TAB}{category}")

    OUT_PATH.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser(description="都道府県のラーメン店を追加取得して TSV に追記する")
    parser.add_argument(
        "--area",
        type=int,
        action="append",
        default=None,
        help="Overpass のエリア ID（複数指定可。既定: 茨城県と隣接県）",
    )
    parser.add_argument("--dry-run", action="store_true", help="追加候補を表示するだけ（ファイルは書き換えない）")
    parser.add_argument("--cache", type=Path, default=None, help="取得結果のキャッシュファイル")
    parser.add_argument("--refresh", action="store_true", help="キャッシュを無視して取得し直す")
    parser.add_argument("--prune", action="store_true", help="既存データからラーメン店でない行を取り除く")
    args = parser.parse_args()

    existing = load_existing()
    initial_count = len(existing)
    print(f"既存データ: {initial_count} 店舗", file=sys.stderr)
    if args.prune:
        existing = prune_non_ramen(existing)
        if len(existing) != initial_count:
            print(f"ラーメン店でない {initial_count - len(existing)} 店舗を取り除きます", file=sys.stderr)

    area_ids = args.area or DEFAULT_AREA_IDS
    added: list[tuple[float, float, str, str]] = []
    for area_id in area_ids:
        cache = args.cache
        if cache is not None and len(area_ids) > 1:
            cache = cache.with_name(f"{cache.stem}_{area_id}{cache.suffix}")
        elements = fetch_area(area_id, cache, args.refresh)
        print(f"  エリア {area_id}: 取得 {len(elements)} 件", file=sys.stderr)
        found = collect_new(elements, existing + added)
        print(f"  エリア {area_id}: 未登録 {len(found)} 店舗", file=sys.stderr)
        added.extend(found)

    print(f"未登録のラーメン店: 合計 {len(added)} 店舗", file=sys.stderr)

    if args.dry_run:
        for lat, lon, name, category in sorted(added, key=lambda shop: shop[2]):
            print(f"{lat}\t{lon}\t{name}\t{category}")
        return

    if not added and len(existing) == initial_count:
        print("追加・削除する店舗はありませんでした")
        return

    write_tsv(existing + added, len(added))
    print(f"{OUT_PATH} に {len(existing) + len(added)} 店舗を書き出しました（+{len(added)}）")


if __name__ == "__main__":
    main()
