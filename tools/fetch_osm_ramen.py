#!/usr/bin/env python3
"""OpenStreetMap から日本国内のラーメン店を抽出し、アプリ同梱用の TSV を生成する。

出力: app/src/main/assets/ramen_shops.tsv
形式: 1 行 1 店舗、タブ区切りで `緯度<TAB>経度<TAB>店名`。緯度の昇順に並べる
      （アプリ側が緯度帯で絞り込んでから距離計算するため）。
      先頭行は `#` で始まるメタ情報コメント。

`tools/curated/*.tsv` に手動キュレーションした店舗があれば、OSM のデータに
重複排除してマージする（OSM に未登録の店舗や座標の補正を反映するため）。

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

# 取得クエリ。cuisine タグと店名の両方から拾い、最後に ID で重複を落とす。
# 国内一括のクエリは 1 本あたり 1〜3 分かかるので、分割せずまとめて投げる。
QUERIES = [
    # cuisine タグが付いているラーメン店（noodle も含める）
    f"""
[out:json][timeout:{REQUEST_TIMEOUT_SECONDS}];
area({JAPAN_AREA_ID})->.a;
nwr["amenity"~"^(restaurant|fast_food|pub|bar)$"]["cuisine"~"ramen|ラーメン|noodle",i](area.a);
out center tags;
""",
    # cuisine タグが無くても、店名からラーメン店と分かるもの
    f"""
[out:json][timeout:{REQUEST_TIMEOUT_SECONDS}];
area({JAPAN_AREA_ID})->.a;
nwr["amenity"~"^(restaurant|fast_food|pub|bar)$"]["name"~"ラーメン|らーめん|らあめん|中華そば|支那そば|つけ麺"](area.a);
out center tags;
""",
]

OUT_PATH = Path(__file__).resolve().parent.parent / "app/src/main/assets/ramen_shops.tsv"

# 手動キュレーションしたデータ（OSM より精度が高い店舗）を置くディレクトリ。
CURATED_DIR = Path(__file__).resolve().parent / "curated"

# キュレーション済み店舗とこの距離以内にある OSM の店舗は同じ店とみなす。
DUPLICATE_DISTANCE_METERS = 150

MAX_NAME_LENGTH = 50
TAB = "\t"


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
                return json.loads(response.read().decode("utf-8"))
        except Exception as error:  # noqa: BLE001 - どのミラーでも失敗したら最後に報告する
            errors.append(f"{endpoint}: {error}")
            print(f"  失敗: {error}", file=sys.stderr)
            time.sleep(2)
    raise SystemExit("全ての Overpass ミラーで取得に失敗しました:\n" + "\n".join(errors))


def normalize_name(name: str) -> str | None:
    # タブ・改行は TSV を壊すので空白に潰す。
    cleaned = re.sub(r"\s+", " ", name).strip()
    if not cleaned or len(cleaned) > MAX_NAME_LENGTH:
        return None
    return cleaned


def collect(elements: list[dict], shops: dict[tuple[str, int], tuple[float, float, str]]) -> None:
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

        if "lat" in element and "lon" in element:
            lat, lon = element["lat"], element["lon"]
        elif "center" in element:
            lat, lon = element["center"]["lat"], element["center"]["lon"]
        else:
            continue

        if not (min_lat <= lat <= max_lat and min_lon <= lon <= max_lon):
            continue

        shops[element_id] = (round(lat, 5), round(lon, 5), name)


def dedupe_by_place(shops: list[tuple[float, float, str]]) -> list[tuple[float, float, str]]:
    """同じ店が node と way の両方で登録されている場合に備えて、名前＋座標で重複を落とす。"""
    deduped: dict[tuple[str, float, float], tuple[float, float, str]] = {}
    for lat, lon, name in shops:
        deduped.setdefault((name, round(lat, 3), round(lon, 3)), (lat, lon, name))
    return list(deduped.values())


def load_curated() -> list[tuple[float, float, str]]:
    """`tools/curated/*.tsv` の手動キュレーションデータを読む。"""
    shops: list[tuple[float, float, str]] = []
    for path in sorted(CURATED_DIR.glob("*.tsv")):
        for line in path.read_text(encoding="utf-8").splitlines():
            if not line.strip() or line.startswith("#"):
                continue
            columns = line.split(TAB)
            if len(columns) < 3:
                continue
            shops.append((float(columns[0]), float(columns[1]), columns[2].strip()))
    return shops


def distance_meters(a: tuple[float, float], b: tuple[float, float]) -> float:
    """緯度経度の概算距離（近距離の重複判定用なので平面近似で十分）。"""
    lat_meters = (a[0] - b[0]) * 111_320
    lon_meters = (a[1] - b[1]) * 111_320 * math.cos(math.radians(a[0]))
    return math.hypot(lat_meters, lon_meters)


def merge_curated(
    curated: list[tuple[float, float, str]],
    osm: list[tuple[float, float, str]],
) -> list[tuple[float, float, str]]:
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
    shops: dict[tuple[str, int], tuple[float, float, str]] = {}
    for query in QUERIES:
        payload = fetch(query)
        if payload is None:
            continue
        collect(payload.get("elements", []), shops)
        print(f"  → 累計 {len(shops)} 件", file=sys.stderr)

    merged = dedupe_by_place(list(shops.values()))
    if len(merged) < 1000:
        raise SystemExit(f"取得件数が少なすぎます（{len(merged)} 件）。クエリかミラーを確認してください。")

    curated = load_curated()
    if curated:
        merged = merge_curated(curated, merged)

    merged.sort(key=lambda shop: (shop[0], shop[1]))

    lines = [
        f"# Ramen is Doko? 店舗データ / {len(merged)} 店舗（うち手動キュレーション {len(curated)} 店舗）",
        "# 出典: OpenStreetMap contributors (ODbL 1.0) https://www.openstreetmap.org/copyright",
        "# 形式: 緯度<TAB>経度<TAB>店名（緯度の昇順）",
        "# 再生成: python tools/fetch_osm_ramen.py",
    ]
    for lat, lon, name in merged:
        lines.append(f"{lat}{TAB}{lon}{TAB}{name}")

    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    OUT_PATH.write_text("\n".join(lines) + "\n", encoding="utf-8")

    print(f"{OUT_PATH} に {len(merged)} 店舗を書き出しました（{OUT_PATH.stat().st_size / 1024:.0f} KB）")


if __name__ == "__main__":
    main()
