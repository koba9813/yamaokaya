package win.haya.doko

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** チェーン店の店名の扱い（「チェーン名 支店名」）のテスト。 */
class ShopNamesTest {

    @Test
    fun normalize_insertsSeparatorBetweenChainAndBranch() {
        assertEquals("山岡家 ひたちなか店", ShopNames.normalize("山岡家ひたちなか店"))
        assertEquals("山岡家 ひたちなか店", ShopNames.normalize("山岡家　ひたちなか店"))
        assertEquals("山岡家 ひたちなか店", ShopNames.normalize("  山岡家   ひたちなか店  "))
        assertEquals("味噌ラーメン山岡家 すすきの店", ShopNames.normalize("味噌ラーメン山岡家すすきの店"))
    }

    @Test
    fun normalize_keepsNamesThatAreNotBranchSeparated() {
        assertEquals("山岡家", ShopNames.normalize("山岡家"))
        assertEquals("麺屋 いろは", ShopNames.normalize("麺屋 いろは"))
        assertEquals("ラーメン山岡家 水戸店", ShopNames.normalize("ラーメン山岡家 水戸店"))
        assertEquals("日高屋 高田馬場店", ShopNames.normalize("日高屋 高田馬場店"))
    }

    @Test
    fun normalize_ignoresChainNamesFollowedBySomethingElse() {
        // 「らーめん」のように支店名と判断できない語は区切らない
        assertEquals("山岡家らーめん", ShopNames.normalize("山岡家らーめん"))
    }

    @Test
    fun branchOf_returnsBranchWithoutBranchSuffix() {
        assertEquals("ひたちなか", ShopNames.branchOf("山岡家 ひたちなか店"))
        assertEquals("高田馬場", ShopNames.branchOf("日高屋高田馬場店"))
        assertNull(ShopNames.branchOf("山岡家"))
        assertNull(ShopNames.branchOf("麺匠ことぶき"))
    }

    @Test
    fun hasBranch_detectsWhetherChainNameIsComplete() {
        assertTrue(ShopNames.hasBranch("山岡家 ひたちなか店"))
        assertTrue(ShopNames.hasBranch("麺匠ことぶき"))
        assertFalse(ShopNames.hasBranch("山岡家"))
        assertFalse(ShopNames.hasBranch("日高屋"))
    }

    @Test
    fun chainIn_usesTheLongestKnownChain() {
        assertEquals("喜多方ラーメン坂内", ShopNames.chainIn("喜多方ラーメン坂内 小川店"))
        assertEquals("山岡家", ShopNames.chainIn("山岡家 水戸店"))
        assertNull(ShopNames.chainIn("麺匠ことぶき"))
    }
}
