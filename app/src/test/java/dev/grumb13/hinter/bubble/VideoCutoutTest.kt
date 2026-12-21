package dev.grumb13.hinter.bubble

import dev.grumb13.hinter.bubble.CutoutPolicy.AppTraits
import dev.grumb13.hinter.bubble.CutoutPolicy.Category
import dev.grumb13.hinter.lib.AwakeDisplayName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCutoutTest {

    // ---- CutoutPolicy: which displays skip the phone's cutout -----------------

    @Test
    fun videoCategoryNonGameDoesNotCopyThePhoneCutout() {
        assertTrue(
            CutoutPolicy.dropPhoneCutout(
                AppTraits(game = false, category = Category.VIDEO, handlesVideo = false, autoVideoEligible = true)
            )
        )
    }

    @Test
    fun gamesKeepTheCutout() {
        assertFalse(
            CutoutPolicy.dropPhoneCutout(
                AppTraits(game = true, category = Category.VIDEO, handlesVideo = true, autoVideoEligible = false)
            )
        )
        assertFalse(
            CutoutPolicy.dropPhoneCutout(
                AppTraits(game = true, category = Category.UNDEFINED, handlesVideo = true, autoVideoEligible = false)
            )
        )
    }

    @Test
    fun otherDeclaredCategoriesKeepTheCutoutEvenWhenTheyHandleVideo() {
        assertFalse(
            CutoutPolicy.dropPhoneCutout(
                AppTraits(game = false, category = Category.OTHER, handlesVideo = true, autoVideoEligible = true)
            )
        )
    }

    @Test
    fun undefinedCategoryNonGameHandlingVideoIsTreatedAsVideo() {
        assertTrue(
            CutoutPolicy.dropPhoneCutout(
                AppTraits(game = false, category = Category.UNDEFINED, handlesVideo = true, autoVideoEligible = true)
            )
        )
    }

    @Test
    fun undefinedCategoryWithoutVideoOrAutoEligibilityKeepsTheCutout() {
        assertFalse(
            CutoutPolicy.dropPhoneCutout(
                AppTraits(game = false, category = Category.UNDEFINED, handlesVideo = false, autoVideoEligible = true)
            )
        )
        assertFalse(
            CutoutPolicy.dropPhoneCutout(
                AppTraits(game = false, category = Category.UNDEFINED, handlesVideo = true, autoVideoEligible = false)
            )
        )
    }

    // ---- AwakeDisplayName #noCutout marker -----------------------------------

    @Test
    fun noCutoutMarkerRoundTripsAndLeavesTheDisplayNameAsThePackage() {
        val encoded = AwakeDisplayName.of("com.netflix.mediaclient", alwaysUnlocked = false, noCutout = true)
        assertEquals("com.netflix.mediaclient#noCutout", encoded)
        val opts = AwakeDisplayName.parseOptions(encoded)
        assertEquals("com.netflix.mediaclient", opts.packageName)
        assertTrue(opts.noCutout)
        assertFalse(opts.alwaysUnlocked)
        assertFalse(opts.hideSystemDecors)
    }

    @Test
    fun noCutoutCombinesWithExistingMarkersInAnyOrder() {
        val encoded = AwakeDisplayName.of(
            "com.netflix.mediaclient",
            alwaysUnlocked = true,
            hideSystemDecors = true,
            noCutout = true
        )
        assertEquals("com.netflix.mediaclient#alwaysUnlocked#noDecors#noCutout", encoded)
        val opts = AwakeDisplayName.parseOptions(encoded)
        assertEquals("com.netflix.mediaclient", opts.packageName)
        assertTrue(opts.alwaysUnlocked)
        assertTrue(opts.hideSystemDecors)
        assertTrue(opts.noCutout)

        val reversed = AwakeDisplayName.parseOptions("com.netflix.mediaclient#noCutout#alwaysUnlocked#noDecors")
        assertEquals(opts, reversed)
        // The existing parse() result is unchanged by the new marker.
        assertEquals("com.netflix.mediaclient" to true, AwakeDisplayName.parse(encoded))
    }

    @Test
    fun existingDisplayNamesHaveNoCutoutFlag() {
        val plain = AwakeDisplayName.parseOptions(AwakeDisplayName.of("com.habby.souls", false))
        assertEquals("com.habby.souls", plain.packageName)
        assertFalse(plain.noCutout)
        val decor = AwakeDisplayName.parseOptions(
            AwakeDisplayName.of("com.airbnb.android", alwaysUnlocked = true, hideSystemDecors = true)
        )
        assertFalse(decor.noCutout)
        assertTrue(decor.hideSystemDecors)
        assertTrue(decor.alwaysUnlocked)
    }
}
