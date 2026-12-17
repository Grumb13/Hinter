package dev.grumb13.hinter.bubble

import dev.grumb13.hinter.services.IRootService

/**
 * Releases a virtual display that an app has just LEFT for another display.
 *
 * A plain release runs SystemUI's display-disconnect handling, which moves every
 * task its (possibly stale) list still places on that display to the BOTTOM of the
 * main screen - the app that just moved away included. The root process's
 * `releaseEmptyDisplay` releases in DESTROY mode instead, and only when nothing but a
 * launcher is left there. A plain release is the fallback for any other answer.
 */
internal object LeftDisplayRelease {
    /** Releases display [id]; returns the log text of the path that ran. Off the main thread. */
    fun release(svc: IRootService?, id: Int): String {
        svc ?: return "no root service"
        val r = try {
            svc.releaseEmptyDisplay(id)
        } catch (e: Exception) {
            "Error: ${e.javaClass.simpleName}: ${e.message}"
        }
        if (isExplicitAnswer(r)) return r!!
        return try {
            svc.destroyVirtualDisplay(id)
            "plain release ($r)"
        } catch (e: Exception) {
            "plain release failed: ${e.javaClass.simpleName} ($r)"
        }
    }

    /** "DONE …" (released in DESTROY mode) or "KEEP …" (kept, so nothing on it is closed). */
    fun isExplicitAnswer(reply: String?): Boolean =
        reply != null && (reply.startsWith("DONE ") || reply.startsWith("KEEP "))
}
