#!/usr/bin/env python3
"""OpenStreetMap から日本国内のラーメン店を抽出し、アプリ同梱用の TSV を生成する。

出力: app/src/main/assets/ramen_shops.tsv
形式: 1 行 1 店舗、タブ区切りで `緯度<TAB>経度<TAB>店名<TAB>カテゴリ`。緯度の昇順に並べる
      （アプリ側が緯度帯で絞り込んでから距離計算するため）。
      先頭行は `#` で始まるメタ情報コメント。

蕎麦・うどん・パスタなどラーメン以外の麺類は、店名と cuisine タグの両方から判定して除外する。
カテゴリ（二郎系 / 家系 / 豚骨 / 味噌 / 塩 / 醤油 / 煮干し / つけ麺 / 油そば / 鶏白湯）は
店名とタグから推定する。

`tools/curated/*.tsv` に手動キュレーションした店舗があれば、OSM のデータに
重複排除してマージする（OSM に未登録の店舗や座標の補正を反映するため）。

チェーン店（KNOWN_CHAINS）は「チェーン名 支店名」の形に統一する。OSM の `branch`
タグがあればそれを使い、無ければ店名のままにする。残りは生成後に
`python tools/normalize_chain_names.py --apply` で最寄りの地名から補完する。

使い方:
    python tools/fetch_osm_ramen.py

データのライセンスは ODbL 1.0（© OpenStreetMap contributors）。
"""

from __future__ import annotations

import json
import math
import re
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

# Overpass API のミラー。混雑や遮断に備えて順に試す。
# 公式の overpass-api.de は環境によって 406 を返したり応答しないことがあるため、
# 実際に動作を確認したミラーを先頭に置いている。
ENDPOINTS = [
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
]

# 1 リクエストで待つ秒数。応答しないミラーで長時間止まらないようにする。
REQUEST_TIMEOUT_SECONDS = 600

# 日本の OSM リレーション（382313）に対応するエリア ID。
JAPAN_AREA_ID = 3600382313

# 日本国内とみなす範囲。離島・沖縄を含む。
JAPAN_BBOX = (24.0, 122.0, 46.0, 154.0)

# 取得フィルタ。cuisine タグと店名の両方から拾い、最後に ID で重複を落とす。
# cuisine の判定に noodle を使うと蕎麦・うどん・パスタまで拾ってしまうので使わない。
CUISINE_FILTER = 'nwr["cuisine"~"ramen|ラーメン",i]'
NAME_FILTER = (
    'nwr["amenity"~"^(restaurant|fast_food|pub|bar|cafe)$"]'
    '["name"~"ラーメン|らーめん|らあめん|拉麺|中華そば|支那そば|つけ麺|つけめん|油そば|まぜそば|麺屋|麺処"]'
)
QUERY_FILTERS = [CUISINE_FILTER, NAME_FILTER]

# 全国一括のクエリをミラーが処理しきれないことがあるため、
# 失敗したら日本を 4 分割して取り直す。
SPLIT_DIVISIONS = 2

OUT_PATH = Path(__file__).resolve().parent.parent / "app/src/main/assets/ramen_shops.tsv"

# 手動キュレーションしたデータ（OSM より精度が高い店舗）を置くディレクトリ。
CURATED_DIR = Path(__file__).resolve().parent / "curated"

# キュレーション済み店舗とこの距離以内にある OSM の店舗は同じ店とみなす。
DUPLICATE_DISTANCE_METERS = 150

MAX_NAME_LENGTH = 50
TAB = "\t"

# ラーメン店と判断できる店名のキーワード。
RAMEN_NAME_KEYWORDS = (
    "ラーメン",
    "らーめん",
    "らあめん",
    "拉麺",
    "中華そば",
    "支那そば",
    "つけ麺",
    "つけめん",
    "油そば",
    "まぜそば",
    "麺屋",
    "麺処",
    "ラーメン食堂",
)

# 「そば」を含んでいてもラーメンと判断できる強いキーワード（中華そば など）。
STRONG_RAMEN_NAME_KEYWORDS = (
    "ラーメン",
    "らーめん",
    "らあめん",
    "拉麺",
    "中華そば",
    "支那そば",
    "つけ麺",
    "つけめん",
    "油そば",
    "まぜそば",
)

# ラーメン以外の麺類・飲食店。店名にこれらがあれば除外する（ラーメン系の語と併記されていれば残す）。
NON_RAMEN_NAME_KEYWORDS = (
    "蕎麦",
    "そば処",
    "手打ちそば",
    "うどん",
    "饂飩",
    "きしめん",
    "そうめん",
    "スパゲ",
    "パスタ",
    "焼きそば",
    "洋麺",
    "お好み焼",
    "たこ焼",
    "ラーメン以外",
)

# cuisine タグがこれらだけの店舗はラーメン店ではない。
NON_RAMEN_CUISINES = ("soba", "udon", "pasta", "spaghetti", "noodle")

# 店名に「麺」を含むが、うどん・そば・製麺所であってラーメン店ではないもの。
NON_RAMEN_CHAINS = (
    "丸亀製麺",
    "はなまるうどん",
    "中村麺兵衛",
    "田中製麺",
    "うどん",
    "ゆで太郎",
    "富士そば",
    "小諸そば",
    "箱根そば",
    "しぶそば",
    "嵯峨谷",
    "そじ坊",
)

# 有名チェーンのカテゴリ（店名に含まれていればキーワード判定より優先する）。
CHAIN_CATEGORIES = {
    "山岡家": "家系",
    "天下一品": "鶏白湯",
    "蒙古タンメン中本": "味噌",
    "田所商店": "味噌",
    "くるまやラーメン": "味噌",
    "幸楽苑": "醤油",
    "来来亭": "醤油",
    "魁力屋": "醤油",
    "日高屋": "醤油",
    "喜多方ラーメン": "醤油",
    "坂内": "醤油",
    "一蘭": "豚骨",
    "一風堂": "豚骨",
    "ラーメン二郎": "二郎系",
    "大勝軒": "つけ麺",
    "三田製麺所": "つけ麺",
    "TETSU": "つけ麺",
}

# 店名・チェーン名からカテゴリを推定するためのキーワード。上から順に判定する。
CATEGORY_RULES = [
    ("家系", ("家系", "横浜家系", "壱角家", "町田商店", "武道家", "魂心家")),
    ("煮干し", ("煮干", "にぼし", "NIBOSHI", "煮干し")),
    ("つけ麺", ("つけ麺", "つけめん", "沾麺", "つけそば")),
    ("油そば", ("油そば", "まぜそば", "汁なし", "油拌麺")),
    ("鶏白湯", ("鶏白湯", "白湯", "とりぱいたん", "水炊き")),
    ("豚骨", ("豚骨", "とんこつ", "トンコツ", "博多", "長浜", "久留米", "熊本", "一蘭", "一風堂")),
    ("味噌", ("味噌", "みそ", "信州", "札幌", "白味噌", "赤味噌")),
    ("塩", ("塩", "しお", "汐", "あご塩", "鶏塩")),
    ("醤油", ("醤油", "しょうゆ", "正油", "中華そば", "支那そば", "喜多方", "佐野", "佐野らーめん")),
]

DEFAULT_CATEGORY = "その他"


def build_query(filter_expression: str, bbox: tuple[float, float, float, float] | None = None) -> str:
    """フィルタ式から Overpass クエリを組み立てる。bbox を渡すとその範囲だけを対象にする。"""
    if bbox is None:
        scope = "area({JAPAN_AREA_ID})->.a;".format(JAPAN_AREA_ID=JAPAN_AREA_ID)
        target = "(area.a)"
    else:
        south, west, north, east = bbox
        scope = ""
        target = f"({south},{west},{north},{east})"

    header = f"[out:json][timeout:{REQUEST_TIMEOUT_SECONDS}];"
    newline = chr(10)
    return newline.join([header, scope, f"{filter_expression}{target};", "out center tags;"]) + newline


def split_bbox(
    bbox: tuple[float, float, float, float], divisions: int
) -> list[tuple[float, float, float, float]]:
    """範囲を divisions × divisions に分割する。"""
    south, west, north, east = bbox
    lat_step = (north - south) / divisions
    lon_step = (east - west) / divisions
    boxes = []
    for lat_index in range(divisions):
        for lon_index in range(divisions):
            boxes.append(
                (
                    south + lat_step * lat_index,
                    west + lon_step * lon_index,
                    south + lat_step * (lat_index + 1),
                    west + lon_step * (lon_index + 1),
                )
            )
    return boxes


def fetch_region(
    filter_expression: str,
    bbox: tuple[float, float, float, float],
    depth: int = 0,
) -> list[dict]:
    """範囲を取得する。失敗したら範囲を 4 分割して深さ [depth] まで再試行する。"""
    payload = fetch(build_query(filter_expression, bbox))
    if payload is not None:
        return payload.get("elements", [])

    if depth <= 0:
        print(f"  この範囲は取得できませんでした: {bbox}", file=sys.stderr)
        return []

    elements: list[dict] = []
    for sub_bbox in split_bbox(bbox, SPLIT_DIVISIONS):
        elements.extend(fetch_region(filter_expression, sub_bbox, depth - 1))
    return elements


def fetch_elements(filter_expression: str) -> list[dict]:
    """1 つのフィルタを取得する。全国一括が失敗したら分割して取り直す。"""
    payload = fetch(build_query(filter_expression))
    if payload is not None:
        return payload.get("elements", [])

    print("  全国一括に失敗したため、範囲を分割して取り直します", file=sys.stderr)
    elements: list[dict] = []
    for bbox in split_bbox(JAPAN_BBOX, SPLIT_DIVISIONS):
        elements.extend(fetch_region(filter_expression, bbox, depth=1))
    return elements


def fetch(query: str) -> dict | None:
    """クエリを順にミラーへ投げ、最初に成功した応答を返す。全滅したら None。"""
    errors = []
    for endpoint in ENDPOINTS:
        print(f"問い合わせ中: {endpoint}", file=sys.stderr)
        body = urllib.parse.urlencode({"data": query}).encode()
        request = urllib.request.Request(
            endpoint,
            data=body,
            headers={"User-Agent": "ramen-is-doko-data-fetcher/1.0"},
        )
        try:
            with urllib.request.urlopen(request, timeout=REQUEST_TIMEOUT_SECONDS) as response:
                payload = json.loads(response.read().decode("utf-8"))
                # 連続アクセスを避ける
                time.sleep(1)
                return payload
        except Exception as error:  # noqa: BLE001 - どのミラーでも失敗したら最後に報告する
            errors.append(f"{endpoint}: {error}")
            print(f"  失敗: {error}", file=sys.stderr)
            time.sleep(2)
    print("  このクエリは取得できませんでした:\n" + "\n".join(errors), file=sys.stderr)
    return None


def normalize_name(name: str) -> str | None:
    # タブ・改行は TSV を壊すので空白に潰す。
    cleaned = re.sub(r"\s+", " ", name).strip()
    if not cleaned or len(cleaned) > MAX_NAME_LENGTH:
        return None
    return cleaned


def chain_of(name: str) -> str | None:
    """店名に含まれる既知のチェーン名。チェーン店でなければ None。"""
    for chain in CHAINS_BY_LENGTH:
        if chain in name:
            return chain
    return None


def compose_chain_name(name: str, tags: dict) -> str:
    """チェーン店は「チェーン名 支店名」の形に整える。

    店名に支店名が入っていれば区切りだけ整え、入っていなければ `branch` タグを使う。
    どちらも無い場合は店名だけを残す（`tools/normalize_chain_names.py` で地名から補完する）。
    """
    chain = chain_of(name)
    if chain is None:
        return name

    head, rest = name.split(chain, 1)
    rest = rest.strip()
    if rest and rest.endswith("店") and rest != "店":
        return f"{head}{chain} {rest}"

    branch = normalize_name(tags.get("branch") or "")
    if branch:
        if not branch.endswith("店"):
            branch = f"{branch}店"
        return f"{head}{chain} {branch}"
    return name


def cuisine_tags(tags: dict) -> str:
    return (tags.get("cuisine") or "").lower()


def is_ramen_cuisine(tags: dict) -> bool:
    cuisine = cuisine_tags(tags)
    return "ramen" in cuisine or "ラーメン" in cuisine


def is_non_ramen_shop(name: str, tags: dict) -> bool:
    """蕎麦・うどん・パスタなど、ラーメン店ではない店舗かどうか。"""
    # 「中華そば」のように、そば以外の語でもラーメンと分かる強い手がかり
    strong_ramen_word = any(keyword in name for keyword in STRONG_RAMEN_NAME_KEYWORDS)

    # うどん・そばのチェーン、製麺所はラーメン店ではない
    if any(chain in name for chain in NON_RAMEN_CHAINS) and not strong_ramen_word:
        return True

    if any(keyword in name for keyword in NON_RAMEN_NAME_KEYWORDS):
        return not strong_ramen_word

    cuisine = cuisine_tags(tags)
    if any(non_ramen in cuisine for non_ramen in NON_RAMEN_CUISINES) and not is_ramen_cuisine(tags):
        return True

    # 店名にもタグにもラーメンの手がかりが無いものは除外する
    return not any(keyword in name for keyword in RAMEN_NAME_KEYWORDS) and not is_ramen_cuisine(tags)


# 「二郎」「久二郎」のような別の語に引っかからないよう、二郎系だけは形を限定して判定する。
Jiro_STYLE_PATTERN = re.compile(r"ラーメン二郎|二郎系|ジロリアン|(^|[\s　])二郎")


def categorize(name: str, tags: dict) -> str:
    """店名と cuisine タグからカテゴリを推定する。"""
    for chain, category in CHAIN_CATEGORIES.items():
        if chain in name:
            return category

    if Jiro_STYLE_PATTERN.search(name):
        return "二郎系"

    haystack = f"{name} {tags.get('cuisine', '')} {tags.get('description', '')}"
    for category, keywords in CATEGORY_RULES:
        if any(keyword in haystack for keyword in keywords):
            return category
    return DEFAULT_CATEGORY


def collect(elements: list[dict], shops: dict[tuple[str, int], tuple[float, float, str, str]]) -> None:
    """取得した要素を店舗リストへ追加する（同じ ID は 1 度だけ）。"""
    min_lat, min_lon, max_lat, max_lon = JAPAN_BBOX

    for element in elements:
        element_id = (element.get("type", ""), element.get("id", 0))
        if element_id in shops:
            continue

        tags = element.get("tags") or {}
        name = normalize_name(tags.get("name", ""))
        if not name:
            continue

        if is_non_ramen_shop(name, tags):
            continue

        if "lat" in element and "lon" in element:
            lat, lon = element["lat"], element["lon"]
        elif "center" in element:
            lat, lon = element["center"]["lat"], element["center"]["lon"]
        else:
            continue

        if not (min_lat <= lat <= max_lat and min_lon <= lon <= max_lon):
            continue

        display_name = compose_chain_name(name, tags)
        shops[element_id] = (
            round(lat, 5),
            round(lon, 5),
            display_name,
            categorize(display_name, tags),
        )


def dedupe_by_place(
    shops: list[tuple[float, float, str, str]]
) -> list[tuple[float, float, str, str]]:
    """同じ店が node と way の両方で登録されている場合に備えて、名前＋座標で重複を落とす。"""
    deduped: dict[tuple[str, float, float], tuple[float, float, str, str]] = {}
    for lat, lon, name, category in shops:
        deduped.setdefault((name, round(lat, 3), round(lon, 3)), (lat, lon, name, category))
    return list(deduped.values())


def load_curated() -> list[tuple[float, float, str, str]]:
    """`tools/curated/*.tsv` の手動キュレーションデータを読む（カテゴリは店名から推定）。"""
    shops: list[tuple[float, float, str, str]] = []
    for path in sorted(CURATED_DIR.glob("*.tsv")):
        for line in path.read_text(encoding="utf-8").splitlines():
            if not line.strip() or line.startswith("#"):
                continue
            columns = line.split(TAB)
            if len(columns) < 3:
                continue
            name = columns[2].strip()
            category = columns[3].strip() if len(columns) > 3 and columns[3].strip() else categorize(name, {})
            shops.append((float(columns[0]), float(columns[1]), name, category))
    return shops


def distance_meters(a: tuple[float, float], b: tuple[float, float]) -> float:
    """緯度経度の概算距離（近距離の重複判定用なので平面近似で十分）。"""
    lat_meters = (a[0] - b[0]) * 111_320
    lon_meters = (a[1] - b[1]) * 111_320 * math.cos(math.radians(a[0]))
    return math.hypot(lat_meters, lon_meters)


def merge_curated(
    curated: list[tuple[float, float, str, str]],
    osm: list[tuple[float, float, str, str]],
) -> list[tuple[float, float, str, str]]:
    """キュレーション済みの店舗を優先し、近傍の OSM データは重複として取り除く。"""
    merged = list(curated)
    for shop in osm:
        if any(
            distance_meters((shop[0], shop[1]), (known[0], known[1])) <= DUPLICATE_DISTANCE_METERS
            for known in curated
        ):
            continue
        merged.append(shop)
    return merged


def main() -> None:
    shops: dict[tuple[str, int], tuple[float, float, str, str]] = {}
    for filter_expression in QUERY_FILTERS:
        collect(fetch_elements(filter_expression), shops)
        print(f"  → 累計 {len(shops)} 件", file=sys.stderr)

    merged = dedupe_by_place(list(shops.values()))
    if len(merged) < 1000:
        raise SystemExit(f"取得件数が少なすぎます（{len(merged)} 件）。クエリかミラーを確認してください。")

    curated = load_curated()
    if curated:
        merged = merge_curated(curated, merged)

    merged.sort(key=lambda shop: (shop[0], shop[1]))

    category_counts: dict[str, int] = {}
    for _, _, _, category in merged:
        category_counts[category] = category_counts.get(category, 0) + 1
    summary = " / ".join(
        f"{category} {count}" for category, count in sorted(category_counts.items(), key=lambda item: -item[1])
    )

    lines = [
        f"# Ramen is Doko? 店舗データ / {len(merged)} 店舗（うち手動キュレーション {len(curated)} 店舗）",
        "# 出典: OpenStreetMap contributors (ODbL 1.0) https://www.openstreetmap.org/copyright",
        "# 形式: 緯度<TAB>経度<TAB>店名<TAB>カテゴリ（緯度の昇順）",
        f"# カテゴリ内訳: {summary}",
        "# 再生成: python tools/fetch_osm_ramen.py",
    ]
    for lat, lon, name, category in merged:
        lines.append(f"{lat}{TAB}{lon}{TAB}{name}{TAB}{category}")

    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    OUT_PATH.write_text("\n".join(lines) + "\n", encoding="utf-8")

    print(f"{OUT_PATH} に {len(merged)} 店舗を書き出しました（{OUT_PATH.stat().st_size / 1024:.0f} KB）")
    print(f"カテゴリ内訳: {summary}")


if __name__ == "__main__":
    main()
