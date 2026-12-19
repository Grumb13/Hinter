package dev.grumb13.hinter.bubble

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.core.graphics.createBitmap

/** Lab 9: the Android side of [LookSettings] - the palette from the phone's state, app colours, motion. */
object LookAndroid {

    fun isNight(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** Material You needs Android 12. */
    val hasSystemColors: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun palette(ctx: Context, s: LookSettings): Palette =
        Palette.of(s, isNight(ctx), if (s.theme == LookTheme.YOU) systemColors(ctx) else null)

    /** The phone's Material You colours, or null below Android 12. */
    fun systemColors(ctx: Context): SystemColors? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            SystemColors(
                accent100 = ctx.getColor(android.R.color.system_accent1_100),
                accent200 = ctx.getColor(android.R.color.system_accent1_200),
                accent900 = ctx.getColor(android.R.color.system_accent1_900),
                neutral50 = ctx.getColor(android.R.color.system_neutral1_50),
                neutral800 = ctx.getColor(android.R.color.system_neutral1_800),
                neutral900 = ctx.getColor(android.R.color.system_neutral1_900),
                neutralVariant200 = ctx.getColor(android.R.color.system_neutral2_200),
                neutralVariant700 = ctx.getColor(android.R.color.system_neutral2_700),
                neutralVariant800 = ctx.getColor(android.R.color.system_neutral2_800),
                neutralVariant900 = ctx.getColor(android.R.color.system_neutral2_900)
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * An app's own colour for the stripe: the average of its icon's opaque
     * pixels, made a little brighter and more saturated so it shows on a dark
     * bar. Drawn once into a 24 px bitmap; null when the icon has no colour.
     */
    fun appColor(icon: Drawable?): Int? {
        if (icon == null) return null
        return try {
            val size = 24
            val bmp = createBitmap(size, size)
            val c = Canvas(bmp)
            val d = icon.constantState?.newDrawable()?.mutate() ?: icon
            d.setBounds(0, 0, size, size)
            d.draw(c)
            var r = 0L
            var g = 0L
            var b = 0L
            var n = 0
            val px = IntArray(size * size)
            bmp.getPixels(px, 0, size, 0, 0, size, size)
            bmp.recycle()
            for (p in px) {
                if ((p ushr 24) < 160) continue
                val pr = (p shr 16) and 0xFF
                val pg = (p shr 8) and 0xFF
                val pb = p and 0xFF
                // Near-grey pixels (white outlines, black shadows) say little about the app's colour.
                if (maxOf(pr, pg, pb) - minOf(pr, pg, pb) < 24) continue
                r += pr; g += pg; b += pb; n++
            }
            if (n < 8) return null
            val hsvv = FloatArray(3)
            Color.RGBToHSV((r / n).toInt(), (g / n).toInt(), (b / n).toInt(), hsvv)
            hsv(hsvv[0], hsvv[1].coerceAtLeast(0.45f), hsvv[2].coerceAtLeast(0.75f))
        } catch (_: Exception) {
            null
        }
    }

    /** A light tick on [v] when haptics are on in the look settings. */
    fun tick(v: View, s: LookSettings) {
        if (!s.haptics) return
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

}
