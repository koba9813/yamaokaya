package win.haya.doko

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** この端末で追加した店舗（同梱データに無い店舗）の保存と検索反映のテスト。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LocalShopsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val store: LocalShopStore get() = LocalShopStore(context)

    @Before
    fun clearLocalShops() {
        store.shops().forEach { store.remove(it.key) }
        ShopFinder.reloadLocalShops(context)
    }

    @After
    fun cleanUp() {
        store.shops().forEach { store.remove(it.key) }
        ShopFinder.reloadLocalShops(context)
    }

    @Test
    fun store_addsListsAndRemovesShops() {
        val shop = LocalShop.atCurrentLocation("麺屋 ことぶき", Coordinates(35.5, 139.5), "醤油")

        assertTrue(store.add(shop))
        assertEquals(1, store.shops().size)
        assertEquals("麺屋 ことぶき", store.shops().first().name)
        assertTrue(store.contains(shop.key))

        // 同じ店舗は二重に登録しない
        assertFalse(store.add(shop))

        store.remove(shop.key)
        assertTrue(store.shops().isEmpty())
    }

    @Test
    fun store_normalizesChainNames() {
        val shop = LocalShop.atCurrentLocation("山岡家ひたちなか店", Coordinates(36.4, 140.5), "家系")

        store.add(shop)

        assertEquals("山岡家 ひたちなか店", store.shops().first().name)
    }

    @Test
    fun finderIncludesAddedShop() {
        ShopFinder.load(context)

        val point = Coordinates(35.5000, 139.5000)
        val added = LocalShop.atCurrentLocation("追加した 麺屋 一号店", point, "味噌")

        assertTrue(ShopFinder.addLocalShop(context, added))

        val nearest = ShopFinder.findNearestShops(point, 1).first()
        assertEquals("追加した 麺屋 一号店", nearest.name)
        assertTrue(nearest.userAdded)
        assertEquals(point.lat, nearest.coordinates.lat, 1e-6)

        // 地図用の検索と名前検索にも出る
        val bounds = ShopBounds(minLat = 35.4, minLon = 139.4, maxLat = 35.6, maxLon = 139.6)
        assertTrue(ShopFinder.findShopsInBounds(bounds, limit = 100).any { it.userAdded })
        assertTrue(ShopFinder.searchByName("一号店").any { it.userAdded })

        ShopFinder.removeLocalShop(context, added.key)
        assertTrue(ShopFinder.getLocalShops().isEmpty())
        assertTrue(ShopFinder.findNearestShops(point, 1).none { it.userAdded })
    }
}
