package dev.grumb13.hinter.bubble

import android.view.Display

/**
 * Lab 7c: waking a bubble display that Android has turned off.
 *
 * A bubble display has its own display group (OWN_DISPLAY_GROUP), so it also
 * has its own power group with its own screen timeout. On the phone (lab7b log,
 * 12/12) it went OFF together with the phone's automatic screen-off, and
 * waking the phone did not wake it: `IPowerManager.wakeUp()` wakes only the
 * default and "adjacent" groups (PowerManagerService.java:6667-6690), and taps
 * do not wake a sleeping group. The panel then stayed black.
 *
 * `cmd power wakeup --display-id N` wakes exactly the group of display N
 * (PowerManagerShellCommand.java:401-500 -> wakeUpWithDisplayId,
 * PowerManagerService.java:6696-6716). It runs through the existing
 * executeCommand as the shell. Only stdout comes back (nothing on success, and
 * an error goes to stderr), so the result is read from the display's state
 * afterwards.
 */
object BubbleWake {

    fun command(displayId: Int): String = "/system/bin/cmd power wakeup --display-id $displayId"

    /** True for a display the app can see that is off or dozing. */
    fun needsWake(state: Int?): Boolean =
        state == Display.STATE_OFF || state == Display.STATE_DOZE || state == Display.STATE_DOZE_SUSPEND

    /**
     * Lab 8c: the phone is in use - its own screen (display 0, [mainState]) is
     * on and the lock screen is gone. Not `PowerManager.isInteractive`: that is
     * the GLOBAL wakefulness, the highest of all power groups
     * (PowerManagerService.recalculateGlobalWakefulnessLocked), so an awake
     * bubble group keeps it true with the phone screen off.
     */
    fun phoneInUse(mainState: Int?, locked: Boolean): Boolean =
        !locked && (mainState == Display.STATE_ON || mainState == Display.STATE_ON_SUSPEND || mainState == Display.STATE_VR)

    /** What to do with a bubble display that Android turned off by itself. */
    enum class AutoWake { PHONE_IN_USE, ANTI_SLEEP, WAIT_FOR_UNLOCK }

    /**
     * Lab 8c: a bubble display that turned off is woken at once only while the
     * phone is in use, or when anti-sleep should have held it. Behind the lock
     * screen a woken display gets the keyguard sleep token anyway (lab8b log
     * 15:18:56: `tokens=[keyguard, Display-off]`, nothing resumed), so its game
     * does not run - but the awake group keeps the whole phone awake (no
     * SCREEN_OFF, no Doze). It waits for the unlock instead.
     */
    fun autoWake(mainState: Int?, locked: Boolean, antiSleep: Boolean): AutoWake = when {
        phoneInUse(mainState, locked) -> AutoWake.PHONE_IN_USE
        antiSleep -> AutoWake.ANTI_SLEEP
        else -> AutoWake.WAIT_FOR_UNLOCK
    }

    /**
     * Caps the wakes that happen by themselves (a display that turned off while
     * the phone screen is on), so a display Android keeps turning off is not
     * woken in a loop. Main thread only.
     */
    class Budget(private val max: Int = 3, private val windowMs: Long = 60_000L) {
        private val times = HashMap<Int, ArrayDeque<Long>>()

        /** Counts a wake of [displayId] at [now] (uptime ms); false when the cap is reached. */
        fun take(displayId: Int, now: Long): Boolean {
            val q = times.getOrPut(displayId) { ArrayDeque() }
            while (q.isNotEmpty() && now - q.first() >= windowMs) q.removeFirst()
            if (q.size >= max) return false
            q.addLast(now)
            return true
        }

        fun forget(displayId: Int) {
            times.remove(displayId)
        }
    }
}
