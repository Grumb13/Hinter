package dev.grumb13.hinter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneTipsTest {

    @Test
    fun brands() {
        assertEquals(PhoneTips.Brand.SAMSUNG, PhoneTips.brandOf("samsung"))
        assertEquals(PhoneTips.Brand.XIAOMI, PhoneTips.brandOf("Xiaomi"))
        assertEquals(PhoneTips.Brand.XIAOMI, PhoneTips.brandOf("POCO"))
        assertEquals(PhoneTips.Brand.OPPO, PhoneTips.brandOf("OnePlus"))
        assertEquals(PhoneTips.Brand.OPPO, PhoneTips.brandOf(" realme "))
        assertNull(PhoneTips.brandOf("Google"))
        assertNull(PhoneTips.brandOf(null))
    }

    @Test
    fun makerTipsFirstThenEveryPhone() {
        val all = listOf(R.string.tips_all_battery, R.string.tips_all_shizuku)
        assertEquals(all, PhoneTips.tips(null))
        assertEquals(
            listOf(R.string.tips_samsung_sleep, R.string.tips_samsung_games, R.string.tips_samsung_edge) + all,
            PhoneTips.tips(PhoneTips.Brand.SAMSUNG)
        )
        assertEquals(4, PhoneTips.tips(PhoneTips.Brand.XIAOMI).size)
        assertEquals(4, PhoneTips.tips(PhoneTips.Brand.OPPO).size)
    }
}
