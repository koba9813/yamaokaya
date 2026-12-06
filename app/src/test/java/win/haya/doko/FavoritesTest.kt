package win.haya.doko

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FavoritesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("favorites", Context.MODE_PRIVATE).edit().clear().commit()
        ShopFinder.load(context)
    }

    @Test
    fun baseNameOf_dropsBranchSuffix() {
        assertEquals("山岡家", ShopFinder.baseNameOf("山岡家 水戸店"))
        assertEquals("山岡家", ShopFinder.baseNameOf("山岡家　水戸店"))
        // 「麺屋 いろは」のような店名は潰さない（枝葉は「○○店」の形だけ落とす）
        assertEquals("麺屋 いろは", ShopFinder.baseNameOf("麺屋 いろは"))
        assertEquals("大勝軒", ShopFinder.baseNameOf("大勝軒本店"))
    }

    @Test
    fun chainOf_detectsKnownChains() {
        assertEquals("山岡家", ShopFinder.chainOf("ラーメン山岡家 水戸店"))
        assertEquals("山岡家", ShopFinder.chainOf("山岡家"))
        assertEquals("幸楽苑", ShopFinder.chainOf("らーめん幸楽苑 土浦店"))
        assertEquals("ラーメン二郎", ShopFinder.chainOf("ラーメン二郎 三田本店"))
    }

    @Test
    fun chainOf_returnsNullForIndependentShops() {
        assertNull(ShopFinder.chainOf("麺匠ことぶき"))
        assertNull(ShopFinder.chainOf("麺屋 いろは"))
    }

    @Test
    fun findChainShops_returnsBranchesSortedByDistance() {
        val current = Coordinates(36.0, 140.0)
        val branches = ShopFinder.findChainShops("山岡家", current, limit = 5)

        // 同梱データに山岡家の系列店が複数あること
        assertTrue("山岡家の系列店が見つかりません", branches.size > 1)
        assertEquals(branches.sortedBy { it.distanceMeters }, branches)
        assertTrue(ShopFinder.countChainShops("山岡家") >= branches.size)
        assertNotNull(ShopFinder.findNearestShopOfChain("山岡家", current))
    }

    @Test
    fun toShopInfo_computesDistanceAndBearing() {
        val current = Coordinates(35.0, 139.0)
        val north = ShopFinder.toShopInfo(
            RegisteredShop(Coordinates(35.01, 139.0), "北の店", "醤油"),
            current
        )

        assertEquals("北の店", north.name)
        assertTrue(north.distanceMeters in 1_000f..1_200f)
        assertEquals(0.0, north.bearingDegrees, 1.0)
    }

    @Test
    fun store_addsRemovesChainsAndSingles() {
        val store = FavoriteStore(context)
        val chain = FavoriteShop.ofChain("山岡家", "山岡家 水戸店", "家系")
        val single = FavoriteShop.ofShop("麺屋 いろは", Coordinates(36.0, 140.0), "その他")

        assertTrue(store.add(chain))
        assertTrue(store.add(single))
        // 同じチェーンは 1 件として扱う
        assertFalse(store.add(FavoriteShop.ofChain("山岡家", "山岡家 牛久店", "家系")))
        assertEquals(2, store.favorites().size)

        assertTrue(store.contains(chain.key))
        store.remove(chain.key)
        assertEquals(1, store.favorites().size)
        assertEquals("麺屋 いろは", store.favorites().first().name)
        assertFalse(store.favorites().first().isChain)
    }

    @Test
    fun store_favoriteFirstDefaultsToTrue() {
        val store = FavoriteStore(context)

        assertTrue(store.isFavoriteFirst)
        store.isFavoriteFirst = false
        assertFalse(FavoriteStore(context).isFavoriteFirst)
    }

    @Test
    fun lookup_matchesChainAndSingleShop() {
        val shop = Coordinates(36.0, 140.0)
        val lookup = FavoriteLookup.of(
            listOf(
                FavoriteShop.ofChain("山岡家", "山岡家 水戸店", "家系"),
                FavoriteShop.ofShop("麺屋 いろは", shop, "その他")
            )
        )

        assertTrue(lookup.contains("山岡家 牛久店", Coordinates(35.9, 140.1)))
        assertTrue(lookup.contains("麺屋 いろは", shop))
        assertFalse(lookup.contains("麺屋 いろは", Coordinates(36.5, 140.5)))
        assertFalse(lookup.contains("幸楽苑 土浦店", shop))
        assertTrue(FavoriteLookup.EMPTY.isEmpty)
    }

    @Test
    fun searchByName_findsShopsByPartialName() {
        val query = ShopFinder.searchByName("山岡家", current = Coordinates(36.0, 140.0), limit = 5)

        assertTrue(query.isNotEmpty())
        assertTrue(query.all { it.name.contains("山岡家") })
        assertEquals(query.sortedBy { ShopFinder.toShopInfo(it, Coordinates(36.0, 140.0)).distanceMeters }, query)
        assertTrue(ShopFinder.searchByName("   ").isEmpty())
    }

    @Test
    fun favoriteKeys_distinguishChainAndShop() {
        val chain = FavoriteShop.ofChain("山岡家", "山岡家 水戸店", "家系")
        val shop = FavoriteShop.ofShop("山岡家 水戸店", Coordinates(36.0, 140.0), "家系")

        assertTrue(chain.key.startsWith("chain|"))
        assertTrue(shop.key.startsWith("shop|"))
        assertTrue(chain.key != shop.key)
        assertEquals("山岡家（系列店すべて）", chain.label)
        assertEquals("山岡家 水戸店", shop.label)
    }
}
