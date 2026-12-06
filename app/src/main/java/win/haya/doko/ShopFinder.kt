package win.haya.doko

import android.content.Context
import android.util.Log

/**
 * 同梱の店舗データ（`assets/ramen_shops.tsv`）を読み込み、現在地から近いラーメン店を返す。
 *
 * データは OpenStreetMap（ODbL 1.0）由来で、`tools/fetch_osm_ramen.py` で再生成する。
 * 読み込みは重いので [load] を一度だけ呼び、以降はメモリ上のリストを使う。
 *
 * この端末で追加した店舗（[LocalShopStore]）は同梱データに混ぜて扱う。追加・削除のあとは
 * [reloadLocalShops] を呼び直すと、近い店舗リスト・地図・ウィジェットにそのまま反映される。
 */
object ShopFinder {

    internal const val ASSET_NAME = "ramen_shops.tsv"

    /** 店名の共通部分がこの数以上あればチェーンとみなす。 */
    internal const val MIN_CHAIN_BRANCHES = 3

    /** 同梱データ（都道府県順に並んでいる）。 */
    @Volatile
    private var bundledShops: List<RegisteredShop> = emptyList()

    /** この端末で追加した店舗。 */
    @Volatile
    private var localShops: List<RegisteredShop> = emptyList()

    /** 同梱データと追加店舗を混ぜたもの（緯度の昇順）。 */
    @Volatile
    private var shops: List<RegisteredShop> = emptyList()

    @Volatile
    private var loaded = false

    /** 店名の共通部分（チェーン名の候補）→ 系列店数。データ読み込み時に作る。 */
    @Volatile
    private var chainCounts: Map<String, Int> = emptyMap()

    /** 店舗データを読み込む。2 回目以降は何もしない。 */
    fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val context = context.applicationContext
            bundledShops = try {
                context.assets.open(ASSET_NAME).bufferedReader().use { reader ->
                    parseLines(reader.lineSequence())
                }
            } catch (e: Exception) {
                Log.w("ShopFinder", "店舗データの読み込みに失敗しました", e)
                emptyList()
            }
            localShops = readLocalShops(context)
            rebuild()
            loaded = true
        }
    }

    /**
     * この端末で追加した店舗を読み直す。
     * 追加・削除のあとに呼ぶと、検索結果に反映される。
     */
    fun reloadLocalShops(context: Context) {
        synchronized(this) {
            localShops = readLocalShops(context.applicationContext)
            if (loaded) rebuild()
        }
    }

    /** この端末で追加した店舗（削除などの管理用）。 */
    fun getLocalShops(): List<RegisteredShop> = localShops

    /** 追加した店舗を保存し、検索対象に加える。同じ店舗が登録済みなら false。 */
    fun addLocalShop(context: Context, shop: LocalShop): Boolean {
        val added = LocalShopStore(context).add(shop)
        if (added) reloadLocalShops(context)
        return added
    }

    /** 追加した店舗を削除し、検索対象から外す。 */
    fun removeLocalShop(context: Context, key: String) {
        LocalShopStore(context).remove(key)
        reloadLocalShops(context)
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

        return nearest.map { (shop, distance) -> toShopInfo(shop, current, distance) }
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

    /**
     * 店名の部分一致で店舗を探す（Maps の検索用）。
     *
     * [current] を渡すと近い順、渡さなければ名前順で返す。
     */
    fun searchByName(
        query: String,
        current: Coordinates? = null,
        limit: Int = 8,
        category: String? = null
    ): List<RegisteredShop> {
        val keyword = query.trim()
        if (keyword.isEmpty() || limit <= 0) return emptyList()

        val matched = shops.asSequence()
            .filter { it.name.contains(keyword, ignoreCase = true) }
            .filter { category == null || it.category == category }
            .take(if (current == null) limit else Int.MAX_VALUE)
            .toList()

        if (current == null) return matched.take(limit)
        return matched
            .sortedBy { calculateDistanceMeters(current, it.coordinates) }
            .take(limit)
    }

    /**
     * 店名からチェーン名を求める。チェーンでなければ null。
     *
     * まず既知のチェーン名（[KNOWN_CHAINS]）で判定し、当てはまらなければ
     * 店名の共通部分が同じ系列として [MIN_CHAIN_BRANCHES] 店舗以上あるかで判定する。
     */
    fun chainOf(shopName: String): String? {
        val name = shopName.trim()
        KNOWN_CHAINS.firstOrNull { name.contains(it) }?.let { return it }
        val base = baseNameOf(name)
        return if (base.length >= 3 && (chainCounts[base] ?: 0) >= MIN_CHAIN_BRANCHES) base else null
    }

    /** チェーンの系列店数。 */
    fun countChainShops(chain: String): Int = shops.count { chainOf(it.name) == chain }

    /** チェーンの系列店を現在地から近い順に返す。 */
    fun findChainShops(chain: String, current: Coordinates, limit: Int = 200): List<ShopInfo> =
        shops.asSequence()
            .filter { chainOf(it.name) == chain }
            .map { toShopInfo(it, current) }
            .sortedBy { it.distanceMeters }
            .take(limit)
            .toList()

    /** チェーンのうち現在地に最も近い店舗。 */
    fun findNearestShopOfChain(chain: String, current: Coordinates): ShopInfo? =
        findChainShops(chain, current, limit = 1).firstOrNull()

    /** 店舗と現在地から、距離・方角つきの [ShopInfo] を作る。 */
    fun toShopInfo(
        shop: RegisteredShop,
        current: Coordinates,
        distanceMeters: Float = calculateDistanceMeters(current, shop.coordinates)
    ): ShopInfo = ShopInfo(
        name = shop.name,
        coordinates = shop.coordinates,
        distanceMeters = distanceMeters,
        bearingDegrees = calculateBearing(current, shop.coordinates),
        category = shop.category,
        userAdded = shop.userAdded
    )

    /**
     * チェーン判定に使う店名の共通部分。
     *
     * 「山岡家 水戸店」のような「チェーン名 ○○店」の形のときだけ枝葉を落とす。
     * 「麺屋 いろは」のような店名を「麺屋」に潰すと、無関係な店を系列扱いしてしまう。
     */
    internal fun baseNameOf(shopName: String): String {
        val name = shopName.trim()
        BRANCH_NAME_PATTERN.matchEntire(name)?.let { match ->
            val base = match.groupValues[1].removeSuffix("本店").trim()
            if (base.isNotEmpty()) return base
        }
        return name.removeSuffix("本店").ifBlank { name }
    }

    /** 「チェーン名 ○○店」の形を切り出すためのパターン。 */
    private val BRANCH_NAME_PATTERN = Regex("""^(.+?)[\s　]+([^\s　]*店)$""")

    /** データに含まれるカテゴリの一覧（店舗数の多い順）。 */
    fun getCategories(): List<String> =
        shops.groupingBy { it.category }.eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }

    /**
     * TSV（`緯度<TAB>経度<TAB>店名<TAB>カテゴリ`）を店舗リストに変換する。
     * `#` で始まる行と空行は無視し、解釈できない行は読み飛ばす。
     *
     * 店名はこの時点で [ShopNames.normalize] を通し、チェーン店は「チェーン名 支店名」の形に整える。
     */
    internal fun parseLines(lines: Sequence<String>): List<RegisteredShop> {
        return lines
            .filter { line -> line.isNotBlank() && !line.startsWith("#") }
            .mapNotNull { line ->
                val columns = line.split('\t')
                if (columns.size < 3) return@mapNotNull null

                val lat = columns[0].trim().toDoubleOrNull() ?: return@mapNotNull null
                val lon = columns[1].trim().toDoubleOrNull() ?: return@mapNotNull null
                val name = ShopNames.normalize(columns[2].trim())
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

    // --- 端末内で追加した店舗 ------------------------------------------------

    private fun readLocalShops(context: Context): List<RegisteredShop> =
        try {
            LocalShopStore(context).shops().map { it.toRegisteredShop() }
        } catch (error: Exception) {
            Log.w("ShopFinder", "追加した店舗の読み込みに失敗しました", error)
            emptyList()
        }

    /** 同梱データと追加店舗を混ぜ直し、チェーン判定の索引も作り直す。 */
    private fun rebuild() {
        val merged = (bundledShops + localShops).sortedBy { it.coordinates.lat }
        shops = merged
        chainCounts = merged.groupingBy { baseNameOf(it.name) }.eachCount()
    }
}
