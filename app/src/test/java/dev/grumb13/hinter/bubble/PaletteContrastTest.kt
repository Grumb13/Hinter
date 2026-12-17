package dev.grumb13.hinter.bubble

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/** Ring and stripe states must stay apart from the fills they sit on (WCAG 1.4.11: 3:1). */
class PaletteContrastTest {
    private fun channel(c: Int): Double {
        val s = c / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    private fun luminance(argb: Int): Double =
        0.2126 * channel((argb shr 16) and 0xFF) + 0.7152 * channel((argb shr 8) and 0xFF) + 0.0722 * channel(argb and 0xFF)

    private fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    @Test
    fun lightThemeStatusColoursReachThreeToOne() {
        val p = Palette.LIGHT
        listOf("asleep" to p.asleep, "capped" to p.capped).forEach { (name, colour) ->
            listOf("bar" to p.bar, "tile" to p.tile, "dock" to p.dock).forEach { (fill, bg) ->
                val ratio = contrast(colour, bg)
                assertTrue("$name on $fill is ${"%.2f".format(java.util.Locale.ROOT, ratio)}:1", ratio >= 3.0)
            }
        }
    }
}
