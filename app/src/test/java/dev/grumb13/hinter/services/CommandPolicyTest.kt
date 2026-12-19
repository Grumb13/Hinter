package dev.grumb13.hinter.services

import dev.grumb13.hinter.bubble.AwakeLocks
import dev.grumb13.hinter.bubble.BubbleWake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CommandPolicyTest {
    private val pkg = "com.example.game"

    /** Every command shape the app sends, built with the app's own builders where it has them. */
    private val appCommands = listOf(
        "/system/bin/dumpsys display",
        "/system/bin/dumpsys power",
        "/system/bin/dumpsys window displays",
        "/system/bin/dumpsys activity activities",
        "/system/bin/dumpsys activity processes $pkg",
        "/system/bin/pidof $pkg",
        "/system/bin/ps -T -p 1234 -o TID,S,WCHAN,CMD",
        "/system/bin/cmd game list-modes $pkg",
        "/system/bin/cmd game set --fps 30 $pkg",
        "/system/bin/cmd game mode standard $pkg",
        "/system/bin/cmd game mode performance $pkg",
        "/system/bin/cmd game mode battery $pkg",
        "/system/bin/cmd game reset $pkg",
        AwakeLocks.LIST,
        AwakeLocks.acquire(7),
        AwakeLocks.release(7),
        BubbleWake.command(7),
        "/system/bin/am force-stop $pkg",
        "/system/bin/dumpsys SurfaceFlinger --scheduler",
        "/system/bin/cmd appops get $pkg PLAY_AUDIO",
        "/system/bin/cmd appops set $pkg PLAY_AUDIO ignore",
        "/system/bin/cmd appops set $pkg PLAY_AUDIO allow"
    )

    @Test
    fun everyAppCommandIsAllowed() {
        appCommands.forEach { assertNull(it, CommandPolicy.refusal(it)) }
    }

    @Test
    fun otherProgramsAndShapesAreRefused() {
        listOf(
            "/system/bin/sh -c id",
            "sh",
            "/system/bin/rm -rf /sdcard",
            "dumpsys activity activities", // no absolute path
            "/system/bin/dumpsys package",
            "/system/bin/dumpsys activity processes",
            "/system/bin/cmd package uninstall $pkg",
            "/system/bin/cmd game mode custom $pkg",
            "/system/bin/cmd game set --fps 30 $pkg extra",
            "/system/bin/am start -n $pkg/.Main",
            "/system/bin/am force-stop",
            "/system/bin/settings put global adb_enabled 0",
            "/system/bin/../bin/sh",
            "/system/bin/ps -A",
            "/system/bin/dumpsys SurfaceFlinger",
            "/system/bin/dumpsys SurfaceFlinger --latency",
            "/system/bin/cmd appops set $pkg CAMERA allow",
            "/system/bin/cmd appops set $pkg PLAY_AUDIO default extra",
            "/system/bin/cmd appops set $pkg PLAY_AUDIO default",
            "/system/bin/cmd appops reset $pkg",
            "/system/bin/cmd appops get android..x PLAY_AUDIO"
        ).forEach { assertNotNull(it, CommandPolicy.refusal(it)) }
    }

    @Test
    fun argumentsAreChecked() {
        // Not a package name.
        assertNotNull(CommandPolicy.refusal("/system/bin/pidof ../../etc"))
        assertNotNull(CommandPolicy.refusal("/system/bin/am force-stop android"))
        // The phone's own screen (0) and non-numbers are never wake-locked or woken.
        assertNotNull(CommandPolicy.refusal(AwakeLocks.acquire(0)))
        assertNotNull(CommandPolicy.refusal("/system/bin/cmd power wakeup --display-id 0"))
        assertNotNull(CommandPolicy.refusal("/system/bin/cmd power set-wakelock acquire -d x SCREEN_BRIGHT_WAKE_LOCK"))
        assertNotNull(CommandPolicy.refusal("/system/bin/cmd power set-wakelock acquire -d 3 PARTIAL_WAKE_LOCK"))
        assertNotNull(CommandPolicy.refusal("/system/bin/ps -T -p -1 -o TID,S,WCHAN,CMD"))
    }

    @Test
    fun refusalNamesOnlyTheProgram() {
        assertEquals("command not allowed: /system/bin/cmd", CommandPolicy.refusal("/system/bin/cmd secret thing"))
        assertEquals("empty command", CommandPolicy.refusal("   "))
    }

    @Test
    fun tokenizeSplitsLikeRuntimeExec() {
        assertEquals(listOf("/system/bin/cmd", "game", "reset", pkg), CommandPolicy.tokenize("  /system/bin/cmd  game\treset $pkg "))
    }
}
