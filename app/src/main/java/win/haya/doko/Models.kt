package win.haya.doko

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
    val name: String
)

data class ShopInfo(
    val name: String,
    val coordinates: Coordinates,
    val distanceMeters: Float,
    val bearingDegrees: Double
)
