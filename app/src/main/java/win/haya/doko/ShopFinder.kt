package win.haya.doko

import android.content.Context
import android.util.Log

/**
 * 同梱の店舗データ（`assets/ramen_shops.tsv`）を読み込み、現在地から近いラーメン店を返す。
 *
 * データは OpenStreetMap（ODbL 1.0）由来で、`tools/fetch_osm_ramen.py` で再生成する。
 * 読み込みは重いので [load] を一度だけ呼び、以降はメモリ上のリストを使う。
 */
object ShopFinder {

    internal const val ASSET_NAME = "ramen_shops.tsv"

    @Volatile
    private var shops: List<RegisteredShop> = emptyList()

    @Volatile
    private var loaded = false

    /** 店舗データを読み込む。2 回目以降は何もしない。 */
    fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            shops = try {
                context.assets.open(ASSET_NAME).bufferedReader().use { reader ->
                    parseLines(reader.lineSequence())
                }
            } catch (e: Exception) {
                Log.w("ShopFinder", "店舗データの読み込みに失敗しました", e)
                emptyList()
            }
            loaded = true
        }
    }

    /** 店舗データを読み込み済みか。読み込み前は [findNearestShops] が空リストを返す。 */
    fun isLoaded(): Boolean = loaded

    fun getRegisteredShops(): List<RegisteredShop> = shops

    fun getShopCount(): Int = shops.size

    fun findNearest(current: Coordinates): ShopInfo? = findNearestShops(current, 1).firstOrNull()

    /**
     * 現在地から近い順に最大 [limit] 件の店舗を返す。
     *
     * 全店舗の距離を計算するが、ソートは上位 [limit] 件だけを保持する挿入方式にしてある。
     */
    fun findNearestShops(current: Coordinates, limit: Int = 5): List<ShopInfo> {
        val safeLimit = limit.coerceAtLeast(1)
        val nearest = ArrayList<Pair<RegisteredShop, Float>>(safeLimit + 1)

        for (shop in shops) {
            val distance = calculateDistanceMeters(current, shop.coordinates)
            if (nearest.size == safeLimit && distance >= nearest.last().second) continue

            var index = nearest.size
            while (index > 0 && nearest[index - 1].second > distance) index--
            nearest.add(index, shop to distance)
            if (nearest.size > safeLimit) nearest.removeAt(nearest.size - 1)
        }

        return nearest.map { (shop, distance) ->
            ShopInfo(
                name = shop.name,
                coordinates = shop.coordinates,
                distanceMeters = distance,
                bearingDegrees = calculateBearing(current, shop.coordinates),
                category = shop.category
            )
        }
    }

    /**
     * 地図の表示範囲に入る店舗を返す（最大 [limit] 件）。
     *
     * 店舗リストは緯度の昇順なので、緯度で範囲を二分探索してから経度で絞る。
     * 件数が多い場合は範囲の中心に近い順に [limit] 件まで返す。
     */
    fun findShopsInBounds(
        bounds: ShopBounds,
        limit: Int = 500,
        category: String? = null
    ): List<RegisteredShop> {
        if (shops.isEmpty() || limit <= 0) return emptyList()

        var low = 0
        var high = shops.size
        while (low < high) {
            val mid = (low + high) / 2
            if (shops[mid].coordinates.lat < bounds.minLat) low = mid + 1 else high = mid
        }

        val matched = ArrayList<RegisteredShop>()
        var index = low
        while (index < shops.size && shops[index].coordinates.lat <= bounds.maxLat) {
            val shop = shops[index]
            if (shop.coordinates.lon in bounds.minLon..bounds.maxLon &&
                (category == null || shop.category == category)
            ) {
                matched.add(shop)
            }
            index++
        }

        if (matched.size <= limit) return matched

        val centerLat = (bounds.minLat + bounds.maxLat) / 2.0
        val centerLon = (bounds.minLon + bounds.maxLon) / 2.0
        val center = Coordinates(centerLat, centerLon)
        return matched
            .sortedBy { calculateDistanceMeters(center, it.coordinates) }
            .take(limit)
    }

    /** データに含まれるカテゴリの一覧（店舗数の多い順）。 */
    fun getCategories(): List<String> =
        shops.groupingBy { it.category }.eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }

    /**
     * TSV（`緯度<TAB>経度<TAB>店名<TAB>カテゴリ`）を店舗リストに変換する。
     * `#` で始まる行と空行は無視し、解釈できない行は読み飛ばす。
     */
    internal fun parseLines(lines: Sequence<String>): List<RegisteredShop> {
        return lines
            .filter { line -> line.isNotBlank() && !line.startsWith("#") }
            .mapNotNull { line ->
                val columns = line.split('\t')
                if (columns.size < 3) return@mapNotNull null

                val lat = columns[0].trim().toDoubleOrNull() ?: return@mapNotNull null
                val lon = columns[1].trim().toDoubleOrNull() ?: return@mapNotNull null
                val name = columns[2].trim()
                if (name.isEmpty()) return@mapNotNull null
                if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return@mapNotNull null

                // 4 列目はカテゴリ（無いデータは「その他」として扱う）
                val category = columns.getOrNull(3)?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: DEFAULT_SHOP_CATEGORY

                RegisteredShop(Coordinates(lat, lon), name, category)
            }
            .toList()
    }
}
