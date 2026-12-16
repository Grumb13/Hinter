package dev.grumb13.hinter.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LookSettingsTest {

    @Test
    fun fpsDisplayCanBeHiddenWithoutChangingOtherLookOptions() {
        val before = LookSettings(
            theme = LookTheme.AMOLED,
            ringFps = false,
            names = true
        )

        val hidden = before.withFpsDisplay(false)

        assertFalse(hidden.showFps)
        assertEquals(before.copy(showFps = false), hidden)
        assertFalse(hidden.ringFps)
        assertTrue(hidden.names)
    }

    @Test
    fun fpsDisplaySettingRoundTripsIndependently() {
        val hidden = LookSettings().withFpsDisplay(false)
        val restored = LookSettings.fromMap(hidden.toMap())

        assertFalse(restored.showFps)
        assertTrue(restored.ringFps)
        assertEquals(LookTheme.GRAPHITE, restored.theme)
    }

    @Test
    fun legacyTapOpenPreferenceIsIgnored() {
        val restored = LookSettings.fromMap(mapOf("look_tapOpens" to true))

        assertFalse(restored.toMap().containsKey("look_tapOpens"))
    }

    @Test
    fun animationSpeedScalesLocalDurationsAndSpringStiffness() {
        assertEquals(140L, AnimSpeed.CALM.durationMillis(100L))
        assertEquals(100L, AnimSpeed.NORMAL.durationMillis(100L))
        assertEquals(65L, AnimSpeed.FAST.durationMillis(100L))
        assertEquals(0L, AnimSpeed.OFF.durationMillis(100L))
        assertEquals(0L, AnimSpeed.OFF.delayMillis(120L))
        assertEquals(500f, AnimSpeed.NORMAL.scaleSpringStiffness(500f), 0.01f)
        assertTrue(AnimSpeed.CALM.scaleSpringStiffness(500f) < 500f)
        assertTrue(AnimSpeed.FAST.scaleSpringStiffness(500f) > 500f)
    }

    @Test
    fun namesLabelIsUsedOnlyWhenItHasANameAndFpsDisplayIsNotTakingPriority() {
        val ring = RingState(RingKind.SHOWN, 1f, 30, awake = false)

        assertEquals(
            RingLabel.FPS,
            LookRules.label(ring, LookSettings(showFps = true, names = true), "Calculator")
        )
        assertEquals(
            RingLabel.NAME,
            LookRules.label(ring, LookSettings(showFps = false, names = true), "Calculator")
        )
        // N1: "shown" is no longer rendered under the active sidebar icon.
        assertEquals(
            RingLabel.NONE,
            LookRules.label(ring, LookSettings(showFps = false, names = true), "")
        )
        assertEquals(
            RingLabel.NONE,
            LookRules.label(RingState(RingKind.SHOWN, 1f, null, awake = false), LookSettings(showFps = true, names = false), "Calculator")
        )
        assertEquals(
            RingLabel.STUCK,
            LookRules.label(RingState(RingKind.STALLED, 0f, 0, awake = false), LookSettings(showFps = false, names = true), "Calculator")
        )
        assertEquals(
            RingLabel.ASLEEP,
            LookRules.label(RingState(RingKind.ASLEEP, 0f, null, awake = false), LookSettings(showFps = false, names = true), "Calculator")
        )
    }

    @Test
    fun panelSizeCyclesCompactNormalLargeAndParsesKeys() {
        assertEquals(PanelSize.NORMAL, PanelSize.COMPACT.next())
        assertEquals(PanelSize.LARGE, PanelSize.NORMAL.next())
        assertEquals(PanelSize.COMPACT, PanelSize.LARGE.next())
        assertEquals("S", PanelSize.COMPACT.shortLabel)
        assertEquals("M", PanelSize.NORMAL.shortLabel)
        assertEquals("L", PanelSize.LARGE.shortLabel)
        assertEquals(PanelSize.COMPACT, PanelSize.fromKey("compact"))
        assertEquals(PanelSize.NORMAL, PanelSize.fromKey("normal"))
        assertEquals(PanelSize.LARGE, PanelSize.fromKey("large"))
        assertEquals(null, PanelSize.fromKey("unknown"))
    }

    @Test
    fun outsideTapHonorsPanelChoiceButAlwaysClosesTheBar() {
        assertEquals(
            OutsideTapAction.TO_BAR,
            LookRules.outsideTap(inBar = false, outside = Outside.BAR)
        )
        assertEquals(
            OutsideTapAction.COLLAPSE,
            LookRules.outsideTap(inBar = false, outside = Outside.CLOSE)
        )
        assertEquals(
            OutsideTapAction.COLLAPSE,
            LookRules.outsideTap(inBar = true, outside = Outside.BAR)
        )
    }

    @Test
    fun customAccentInkMaintainsAccessibleContrast() {
        val accents = listOf(0xFFAFAF31.toInt(), 0xFF3D7EFF.toInt(), 0xFF111111.toInt(), 0xFFF2F2F2.toInt())
        accents.forEach { accent ->
            val ink = Palette.of(
                LookSettings(colors = mapOf(ColorKey.ACCENT to accent)),
                night = true,
                sys = null
            ).ink
            val inkLuminance = luminance(ink)
            val accentLuminance = luminance(accent)
            val contrast = (maxOf(inkLuminance, accentLuminance) + 0.05f) /
                (minOf(inkLuminance, accentLuminance) + 0.05f)
            assertTrue("Accent #${hex(accent)} has contrast $contrast", contrast >= 4.5f)
        }
    }

    @Test
    fun materialYouFollowsLightAndDarkMode() {
        val sys = SystemColors(
            accent100 = 0xFFD0F0E0.toInt(),
            accent200 = 0xFF7FCFA4.toInt(),
            accent900 = 0xFF0A3826.toInt(),
            neutral50 = 0xFFF7F9F8.toInt(),
            neutral800 = 0xFF1F2422.toInt(),
            neutral900 = 0xFF111413.toInt(),
            neutralVariant200 = 0xFFCDD5D0.toInt(),
            neutralVariant700 = 0xFF3E4944.toInt(),
            neutralVariant800 = 0xFF28302C.toInt(),
            neutralVariant900 = 0xFF191F1C.toInt()
        )
        val dark = Palette.you(sys, night = true)
        val light = Palette.you(sys, night = false)
        assertTrue("dark Material You card must be dark", luminance(dark.card) < 0.2f)
        assertTrue("light Material You card must be light", luminance(light.card) > 0.7f)
        assertTrue("light Material You bar must be light", luminance(light.bar) > 0.7f)
        assertTrue("light Material You text must be dark", luminance(light.text) < 0.2f)
        assertEquals("dark Material You frame follows system accent", sys.accent200, dark.frame)
        assertEquals("light Material You frame follows system accent", sys.accent900, light.frame)
    }

    @Test
    fun tileColorOverrideUpdatesConceptBDockBackground() {
        val customDock = 0xFF1A2233.toInt()
        val p = Palette.of(
            LookSettings(theme = LookTheme.GRAPHITE, colors = mapOf(ColorKey.TILE to customDock)),
            night = true,
            sys = null
        )
        assertEquals(customDock, p.tile)
        assertEquals(customDock, p.dock)
    }

    @Test
    fun frameColorIsIndependentFromSidebarAccentAndDefaultsToTheme() {
        val defaultGraphite = Palette.of(LookSettings(theme = LookTheme.GRAPHITE), night = true, sys = null)
        assertEquals(defaultGraphite.accent, defaultGraphite.frame)

        val customAccent = 0xFF3D7EFF.toInt()
        val onlyAccentChanged = Palette.of(
            LookSettings(theme = LookTheme.GRAPHITE, colors = mapOf(ColorKey.ACCENT to customAccent)),
            night = true,
            sys = null
        )
        assertEquals(customAccent, onlyAccentChanged.accent)
        assertEquals("changing sidebar accent must not override frame default", defaultGraphite.frame, onlyAccentChanged.frame)

        val customFrame = 0xFF42A879.toInt()
        val onlyFrameChanged = Palette.of(
            LookSettings(theme = LookTheme.GRAPHITE, colors = mapOf(ColorKey.FRAME to customFrame)),
            night = true,
            sys = null
        )
        assertEquals(customFrame, onlyFrameChanged.frame)
        assertEquals(defaultGraphite.accent, onlyFrameChanged.accent)
    }

    @Test
    fun handleLongPressDefaultsToMoveRoundTripsAndRespectsLock() {
        assertEquals(HandleLongPress.MOVE, LookSettings().longPress)
        assertEquals(HandleLongPress.MOVE, LookRules.effectiveLongPress(LookSettings(lock = false, longPress = HandleLongPress.MOVE)))
        assertEquals(HandleLongPress.OFF, LookRules.effectiveLongPress(LookSettings(lock = true, longPress = HandleLongPress.MOVE)))
        assertEquals(HandleLongPress.OPEN, LookRules.effectiveLongPress(LookSettings(lock = true, longPress = HandleLongPress.OPEN)))

        val restored = LookSettings.fromMap(LookSettings(longPress = HandleLongPress.OPEN).toMap())
        assertEquals(HandleLongPress.OPEN, restored.longPress)
    }
}
