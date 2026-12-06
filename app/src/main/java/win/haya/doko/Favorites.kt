package win.haya.doko

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * お気に入り。
 *
 * チェーン店（山岡家など）は [chain] にチェーン名を持たせて系列店をまとめて登録し、
 * 個人経営の店は [coordinates] を持つ単店として登録する。
 */
data class FavoriteShop(
    val chain: String?,
    val name: String,
    val coordinates: Coordinates?,
    val category: String
) {
    val isChain: Boolean get() = chain != null

    /**
     * 一覧やカードに出す名前。
     *
     * チェーン店は系列店をまとめた 1 件なので、店名ではなく「山岡家（系列店すべて）」と出す。
     * 一番近い系列店の店名は、一覧の 2 行目に別途表示する。
     */
    val label: String get() = chain?.let { "$it（系列店すべて）" } ?: name

    /** 保存・削除に使う一意キー。 */
    val key: String
        get() = if (chain != null) {
            "chain|$chain"
        } else {
            "shop|$name|${coordinates?.lat}|${coordinates?.lon}"
        }

    companion object {
        fun ofChain(chain: String, representativeName: String, category: String) =
            FavoriteShop(chain = chain, name = representativeName, coordinates = null, category = category)

        fun ofShop(name: String, coordinates: Coordinates, category: String) =
            FavoriteShop(chain = null, name = name, coordinates = coordinates, category = category)
    }
}

/**
 * お気に入りの判定を速くするための索引。
 *
 * 地図のピンを描くたびに設定を読み直さないよう、チェーン名と単店キーだけを持つ。
 */
class FavoriteLookup(
    private val chains: Set<String>,
    private val singleKeys: Set<String>
) {
    fun contains(name: String, coordinates: Coordinates): Boolean {
        val chain = ShopFinder.chainOf(name)
        if (chain != null && chain in chains) return true
        return FavoriteShop.ofShop(name, coordinates, DEFAULT_SHOP_CATEGORY).key in singleKeys
    }

    val isEmpty: Boolean get() = chains.isEmpty() && singleKeys.isEmpty()

    companion object {
        val EMPTY = FavoriteLookup(emptySet(), emptySet())

        fun of(favorites: List<FavoriteShop>): FavoriteLookup = FavoriteLookup(
            chains = favorites.mapNotNull { it.chain }.toSet(),
            singleKeys = favorites.filterNot { it.isChain }.map { it.key }.toSet()
        )
    }
}

/**
 * お気に入りの保存。
 *
 * 設定のバックアップ対象（テーマなど）とは別に、`favorites` に保存する。
 * 端末内の設定のみで、サーバーには送らない。
 */
internal class FavoriteStore(context: Context) {

    private val preferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun favorites(): List<FavoriteShop> {
        val raw = preferences.getString(KEY_FAVORITES, null) ?: return emptyList()
        val array = try {
            JSONArray(raw)
        } catch (error: Exception) {
            return emptyList()
        }
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val name = item.optString("name", "")
            val category = item.optString("category", DEFAULT_SHOP_CATEGORY)
            val chain = item.optString("chain", "").takeIf { it.isNotBlank() }
            if (chain != null) {
                FavoriteShop.ofChain(chain, name, category)
            } else {
                val lat = item.optDouble("lat", Double.NaN)
                val lon = item.optDouble("lon", Double.NaN)
                if (name.isBlank() || lat.isNaN() || lon.isNaN()) return@mapNotNull null
                FavoriteShop.ofShop(name, Coordinates(lat, lon), category)
            }
        }
    }

    /** 追加できたら true、すでに登録済みなら false。 */
    fun add(favorite: FavoriteShop): Boolean {
        val current = favorites()
        if (current.any { it.key == favorite.key }) return false
        persist(current + favorite)
        return true
    }

    fun remove(key: String) {
        persist(favorites().filterNot { it.key == key })
    }

    fun contains(key: String): Boolean = favorites().any { it.key == key }

    /** お気に入り優先で表示するか（既定は true）。 */
    var isFavoriteFirst: Boolean
        get() = preferences.getBoolean(KEY_FAVORITE_FIRST, true)
        set(value) {
            preferences.edit().putBoolean(KEY_FAVORITE_FIRST, value).apply()
        }

    private fun persist(favorites: List<FavoriteShop>) {
        val array = JSONArray()
        favorites.forEach { favorite ->
            val item = JSONObject()
                .put("name", favorite.name)
                .put("category", favorite.category)
            if (favorite.chain != null) {
                item.put("chain", favorite.chain)
            } else {
                favorite.coordinates?.let {
                    item.put("lat", it.lat)
                    item.put("lon", it.lon)
                }
            }
            array.put(item)
        }
        preferences.edit().putString(KEY_FAVORITES, array.toString()).apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "favorites"
        const val KEY_FAVORITES = "items"
        const val KEY_FAVORITE_FIRST = "favorite_first"
    }
}
