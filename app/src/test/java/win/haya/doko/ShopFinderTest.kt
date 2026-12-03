package win.haya.doko

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ShopFinderTest {

    private fun shops(vararg lines: String) = ShopFinder.parseLines(lines.asSequence())

    @Test
    fun parseLines_readsLatLonAndName() {
        val parsed = shops("35.6812\t139.7671\t東京らーめん")

        assertEquals(1, parsed.size)
        assertEquals(35.6812, parsed[0].coordinates.lat, 1e-6)
        assertEquals(139.7671, parsed[0].coordinates.lon, 1e-6)
        assertEquals("東京らーめん", parsed[0].name)
    }

    @Test
    fun parseLines_skipsCommentsBlankAndBrokenRows() {
        val parsed = shops(
            "# 見出しのコメント",
            "",
            "   ",
            "35.0\t139.0",
            "not-a-number\t139.0\t壊れた行",
            "35.0\t139.0\t",
            "91.0\t139.0\t緯度が範囲外",
            "35.0\t200.0\t経度が範囲外",
            "35.0\t139.0\t正しい店"
        )

        assertEquals(1, parsed.size)
        assertEquals("正しい店", parsed[0].name)
    }

    @Test
    fun findNearestShops_returnsAscendingByDistanceAndRespectsLimit() {
        // 同梱データを読み込んで、現在地から近い順に並ぶことを確認する
        val context = ApplicationProvider.getApplicationContext<Context>()
        ShopFinder.load(context)
        assertTrue("店舗データを読み込めませんでした", ShopFinder.getShopCount() > 1000)

        val current = Coordinates(35.681236, 139.767125)
        val shops = ShopFinder.findNearestShops(current, 5)

        assertEquals(5, shops.size)
        assertEquals(shops.sortedBy { it.distanceMeters }, shops)
        assertEquals(
            ShopFinder.findNearest(current)?.name,
            shops.first().name
        )
    }

    @Test
    fun findNearestShops_treatsNonPositiveLimitAsOne() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ShopFinder.load(context)

        assertEquals(1, ShopFinder.findNearestShops(Coordinates(35.681236, 139.767125), 0).size)
    }

    @Test
    fun load_isIdempotent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ShopFinder.load(context)
        val first = ShopFinder.getShopCount()
        ShopFinder.load(context)

        assertEquals(first, ShopFinder.getShopCount())
        assertTrue(ShopFinder.isLoaded())
    }

    @Test
    fun bundledData_coversAllJapanPrefectures() {
        // 主要都市の近くに店舗があること（データが特定地域に偏っていないことの確認）
        val context = ApplicationProvider.getApplicationContext<Context>()
        ShopFinder.load(context)

        val cities = listOf(
            Coordinates(43.068664, 141.350755), // 札幌
            Coordinates(35.681236, 139.767125), // 東京
            Coordinates(34.693738, 135.502165), // 大阪
            Coordinates(33.590355, 130.401716), // 福岡
            Coordinates(26.212401, 127.680932)  // 那覇
        )
        cities.forEach { city ->
            val nearest = ShopFinder.findNearest(city)
            assertTrue("$city の近くに店舗が見つかりません", nearest != null && nearest.distanceMeters < 3000f)
        }
    }
}
