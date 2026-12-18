package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayScaleTest {

    private val pixel11ProXl = DisplaySpec(1440, 3120, 560)

    @Test
    fun full_resolution_is_the_same_spec() {
        assertSame(pixel11ProXl, DisplayScale.scaled(pixel11ProXl, 100))
    }

    @Test
    fun pixel_80_and_75_keep_the_dp_size() {
        assertEquals(DisplaySpec(1152, 2496, 448), DisplayScale.scaled(pixel11ProXl, 80))
        assertEquals(DisplaySpec(1080, 2340, 420), DisplayScale.scaled(pixel11ProXl, 75))
    }

    @Test
    fun landscape_display_scales_the_same_way() {
        assertEquals(DisplaySpec(2340, 1080, 420), DisplayScale.scaled(DisplaySpec(3120, 1440, 560), 75))
    }

    @Test
    fun every_common_phone_keeps_width_and_height_in_dp() {
        val phones = listOf(
            DisplaySpec(1080, 2340, 450), // Galaxy S25 Ultra at its default FHD+
            DisplaySpec(1440, 3120, 600),
            DisplaySpec(1080, 2400, 420),
            DisplaySpec(1344, 2992, 480),
            DisplaySpec(1080, 2424, 420),
            DisplaySpec(1260, 2800, 480)
        )
        for (p in phones) for (pct in intArrayOf(80, 75)) {
            val s = DisplayScale.scaled(p, pct)
            assertNotNull("$p at $pct %", s)
            s!!
            assertEquals("$p -> $s width dp", DisplayScale.dp(p.width, p.densityDpi), DisplayScale.dp(s.width, s.densityDpi))
            assertEquals("$p -> $s height dp", DisplayScale.dp(p.height, p.densityDpi), DisplayScale.dp(s.height, s.densityDpi))
            assertTrue("$p -> $s about $pct %", kotlin.math.abs(s.width * 100.0 / p.width - pct) < 2.0)
        }
    }

    @Test
    fun sanitize_falls_back_to_100() {
        assertEquals(80, DisplayScale.sanitize(80))
        assertEquals(100, DisplayScale.sanitize(50))
    }
}
