package win.haya.doko

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * この端末で追加した店舗（同梱データに無いラーメン店）。
 *
 * 同梱データはアプリの更新でしか増えないため、見つけた店舗をその場で登録できるようにしている。
 * 保存先は SharedPreferences（`local_shops` / `items`）で、サーバーには送らない。
 * 運営のデータにも反映してほしいときは [ShopReportKind.NEW_SHOP] の申請を別途送る。
 */
data class LocalShop(
    val name: String,
    val coordinates: Coordinates,
    val category: String = DEFAULT_SHOP_CATEGORY,
    val createdAt: Long = 0L
) {
    /** 保存・削除に使う一意キー。 */
    val key: String get() = "$name|${coordinates.lat}|${coordinates.lon}"

    fun toRegisteredShop(): RegisteredShop =
        RegisteredShop(coordinates = coordinates, name = name, category = category, userAdded = true)

    companion object {
        fun atCurrentLocation(name: String, coordinates: Coordinates, category: String) =
            LocalShop(
                name = ShopNames.normalize(name),
                coordinates = coordinates,
                category = category,
                createdAt = System.currentTimeMillis()
            )
    }
}

/** 追加した店舗の保存。端末内の設定のみで、サーバーには送らない。 */
internal class LocalShopStore(context: Context) {

    private val preferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun shops(): List<LocalShop> {
        val raw = preferences.getString(KEY_SHOPS, null) ?: return emptyList()
        val array = try {
            JSONArray(raw)
        } catch (error: Exception) {
            return emptyList()
        }
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val name = item.optString("name", "").trim()
            val lat = item.optDouble("lat", Double.NaN)
            val lon = item.optDouble("lon", Double.NaN)
            if (name.isEmpty() || lat.isNaN() || lon.isNaN()) return@mapNotNull null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return@mapNotNull null
            LocalShop(
                name = ShopNames.normalize(name),
                coordinates = Coordinates(lat, lon),
                category = item.optString("category", DEFAULT_SHOP_CATEGORY)
                    .takeIf { it.isNotBlank() } ?: DEFAULT_SHOP_CATEGORY,
                createdAt = item.optLong("created_at", 0L)
            )
        }
    }

    /** 追加できたら true、同じ店舗が登録済みなら false。 */
    fun add(shop: LocalShop): Boolean {
        val current = shops()
        if (current.any { it.key == shop.key }) return false
        persist(current + shop)
        return true
    }

    fun remove(key: String) {
        persist(shops().filterNot { it.key == key })
    }

    fun contains(key: String): Boolean = shops().any { it.key == key }

    private fun persist(shops: List<LocalShop>) {
        val array = JSONArray()
        shops.forEach { shop ->
            array.put(
                JSONObject()
                    .put("name", shop.name)
                    .put("lat", shop.coordinates.lat)
                    .put("lon", shop.coordinates.lon)
                    .put("category", shop.category)
                    .put("created_at", shop.createdAt)
            )
        }
        preferences.edit().putString(KEY_SHOPS, array.toString()).apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "local_shops"
        const val KEY_SHOPS = "items"
    }
}
