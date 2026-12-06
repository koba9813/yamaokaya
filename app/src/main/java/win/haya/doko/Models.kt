package win.haya.doko

/** カテゴリを判定できなかった店舗に付ける名前。 */
const val DEFAULT_SHOP_CATEGORY = "その他"

data class Coordinates(val lat: Double, val lon: Double)

/** 地図の表示範囲（緯度経度の矩形）。 */
data class ShopBounds(
    val minLat: Double,
    val minLon: Double,
    val maxLat: Double,
    val maxLon: Double
)

/** 同梱データに含まれる 1 店舗分の静的データ。 */
data class RegisteredShop(
    val coordinates: Coordinates,
    val name: String,
    /** 二郎系 / 家系 / 醤油 などのカテゴリ。判定できない店舗は [DEFAULT_SHOP_CATEGORY]。 */
    val category: String = DEFAULT_SHOP_CATEGORY,
    /** この端末で追加した店舗か（同梱データには含まれない）。 */
    val userAdded: Boolean = false
)

data class ShopInfo(
    val name: String,
    val coordinates: Coordinates,
    val distanceMeters: Float,
    val bearingDegrees: Double,
    val category: String = DEFAULT_SHOP_CATEGORY,
    /** この端末で追加した店舗か。 */
    val userAdded: Boolean = false
)

/** ホーム画面に距離・方角を出している店舗を、どう選んだか。 */
enum class ShopDisplaySource {
    /** 現在地から最も近い店舗。 */
    NEAREST,

    /** お気に入り（系列店を含む）のうち最も近い店舗。 */
    FAVORITE,

    /** 近い店舗リストから手動で選んだ店舗。 */
    MANUAL
}
