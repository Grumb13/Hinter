package dev.grumb13.hinter.bubble

import android.os.SystemClock
import android.view.MotionEvent
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Serializes and injects touch events from the bubble panel into a virtual
 * display via the root process, keeping gestures balanced with proper
 * `ACTION_CANCEL` termination and coalescing backlogged `ACTION_MOVE` events.
 */
internal class TouchInjector(
    private val postMain: (Runnable) -> Unit,
    private val displayForKey: (String) -> Int?,
    private val sizeLabelForKey: (String) -> String,
    private val dispatchEvent: (event: MotionEvent, displayId: Int, checked: Boolean) -> String,
    private val log: (String) -> Unit,
    /** Troubleshooting opt-in (Prefs.logTapPositions): include tap positions in the log. */
    private val logPositions: () -> Boolean = { false },
    private val input: ExecutorService = Executors.newSingleThreadExecutor(),
    private val uptimeMs: () -> Long = { SystemClock.uptimeMillis() }
) {
    // The touch in progress in the panel: the display its DOWN went to, a copy
    // of the last event sent there (to end it with a proper CANCEL) and, for
    // the first taps per run, its probe. Main thread only.
    private var gestureDisplay: Int? = null
    private var lastSent: MotionEvent? = null
    private var tap: TapProbe? = null

    // Bounded gesture context for diagnostics (no coordinates, no raw errors).
    private var gestureNo = 0L
    private var gestureEventNo = 0
    private var gestureDownAt = 0L

    // Diagnosis of taps that don't reach the app: the first taps per service
    // run are logged with their result and latency (capped, the Logs page is
    // small). Positions only with the troubleshooting opt-in: exported logs get
    // shared, and positions on a PIN pad or keyboard reveal what was typed.
    private var tapsLogged = 0

    // Failed touches are logged once per touch and at most
    // MAX_TOUCH_ERRORS_LOGGED times per run (each log line is a disk write).
    @Volatile
    private var touchErrorLogged = false

    @Volatile
    private var touchErrorsLogged = 0

    private val queue = CoalescingTouchQueue<MotionEvent>(recycle = { it.recycle() })

    fun onPanelTouch(key: String, event: MotionEvent) {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            // A touch that never ended keeps its display's input open, and
            // Android then refuses that display's next DOWN (one lost tap).
            if (gestureDisplay != null) endGesture("a new touch began before the last one ended")
            val id = displayForKey(key)
            if (id == null) {
                event.recycle()
                return
            }
            gestureDisplay = id
            gestureNo++
            gestureEventNo = 0
            gestureDownAt = uptimeMs()
            touchErrorLogged = false
            tap = if (tapsLogged < MAX_TAPS_LOGGED) {
                tapsLogged++
                val withPosition = logPositions()
                TapProbe(
                    tapsLogged, id,
                    if (withPosition) event.x.toInt() else null,
                    if (withPosition) event.y.toInt() else null,
                    sizeLabelForKey(key)
                )
            } else null
        }
        // Every event of a touch goes to the display its DOWN went to, even if
        // the panel has switched apps meanwhile.
        val id = gestureDisplay
        if (id == null) {
            event.recycle()
            return
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            // A CANCEL made by the view system carries none of the touch's
            // pointers and no FLAG_CANCELED: end the touch from the last event
            // sent instead.
            event.recycle()
            endGesture(null)
            return
        }
        lastSent?.recycle()
        lastSent = if (action == MotionEvent.ACTION_UP) null else MotionEvent.obtain(event)
        val probe = tap
        val checked = probe != null && (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP)
        if (action == MotionEvent.ACTION_UP) {
            gestureDisplay = null
            tap = null
        }
        val now = uptimeMs()
        gestureEventNo++
        val ctx = GestureContext(gestureNo, gestureEventNo, action, event.pointerCount, now - gestureDownAt)
        // The event is queued first; logging (a disk write) never delays it.
        send(event, id, if (checked) probe else null, action, ctx, now)
    }

    /** Starts the capped tap log over (main thread), e.g. when position logging is switched on. */
    fun restartTapLog() {
        tapsLogged = 0
    }

    /**
     * Ends the touch in progress with a proper CANCEL on its display (the
     * touch's own pointers plus FLAG_CANCELED), so Android does not refuse that
     * display's next DOWN. [why] is logged when the panel itself cut it off.
     */
    fun endGesture(why: String?) {
        val id = gestureDisplay ?: return
        val last = lastSent
        val probe = tap
        gestureDisplay = null
        lastSent = null
        tap = null
        if (last == null) return
        val cancel = try {
            cancelOf(last)
        } catch (t: Throwable) {
            log("ending the touch on display $id failed: ${t.javaClass.simpleName}")
            null
        } finally {
            last.recycle()
        }
        if (cancel == null) return
        if (why != null) log("touch on display $id cancelled: $why")
        val now = uptimeMs()
        gestureEventNo++
        val ctx = GestureContext(gestureNo, gestureEventNo, MotionEvent.ACTION_CANCEL, cancel.pointerCount, now - gestureDownAt)
        send(cancel, id, probe, MotionEvent.ACTION_CANCEL, ctx, now)
    }

    /** Drops active gesture state without sending CANCEL (displays already died). */
    fun resetGesture() {
        lastSent?.recycle()
        lastSent = null
        gestureDisplay = null
        tap = null
    }

    /** Runs a serialized input action (such as key injection) on the input thread. */
    fun runInput(block: () -> Unit) {
        try {
            input.execute(block)
        } catch (_: Exception) {
        }
    }

    fun shutdown() {
        input.shutdownNow()
        queue.clear()
        resetGesture()
    }

    private fun send(event: MotionEvent, id: Int, probe: TapProbe?, action: Int, ctx: GestureContext, enqueuedAt: Long) {
        val shouldSchedule = queue.enqueue(event, id, probe, action, ctx, enqueuedAt)
        if (shouldSchedule) {
            try {
                input.execute(::drainQueue)
            } catch (_: Exception) {
                // Input thread already shut down (service stopping).
                queue.clear()
            }
        }
    }

    private fun drainQueue() {
        while (true) {
            val next = queue.pollOrFinish() ?: return
            dispatchTouch(next)
        }
    }

    private fun dispatchTouch(entry: CoalescingTouchQueue.Entry<MotionEvent>) {
        val event = entry.event
        val id = entry.id
        val probe = entry.probe
        val action = entry.action
        val t0 = uptimeMs()
        val waitMs = (t0 - entry.enqueuedAt).coerceAtLeast(0L)
        val r = try {
            dispatchEvent(event, id, probe != null)
        } catch (t: Throwable) {
            "error:${t.javaClass.simpleName}"
        } finally {
            event.recycle()
        }
        val dispatchMs = (uptimeMs() - t0).coerceAtLeast(0L)
        if (r != "ok" && !touchErrorLogged && touchErrorsLogged < MAX_TOUCH_ERRORS_LOGGED) {
            touchErrorLogged = true
            touchErrorsLogged++
            val line = failureLine(id, entry.ctx, waitMs, dispatchMs, failureKind(r), touchErrorsLogged)
            postMain(Runnable { log(line) })
        }
        if (probe != null) {
            val result = "${safeResult(r)} ($dispatchMs ms)"
            if (action == MotionEvent.ACTION_DOWN) {
                probe.down = result
            } else {
                val line = probe.line(actionLabel(action), result)
                postMain(Runnable { log(line) })
            }
        }
    }

    /** ACTION_CANCEL with the pointers still down after [last], flagged FLAG_CANCELED. */
    private fun cancelOf(last: MotionEvent): MotionEvent {
        // After POINTER_UP that pointer is no longer down.
        val lifted = if (last.actionMasked == MotionEvent.ACTION_POINTER_UP) last.actionIndex else -1
        val indices = (0 until last.pointerCount).filter { it != lifted }
        val props = Array(indices.size) { MotionEvent.PointerProperties().also { p -> last.getPointerProperties(indices[it], p) } }
        val coords = Array(indices.size) { MotionEvent.PointerCoords().also { c -> last.getPointerCoords(indices[it], c) } }
        // Event times must never go backwards within a touch.
        val now = maxOf(last.eventTime, uptimeMs())
        return MotionEvent.obtain(
            last.downTime, now, MotionEvent.ACTION_CANCEL, indices.size, props, coords,
            last.metaState, last.buttonState, last.xPrecision, last.yPrecision, last.deviceId,
            last.edgeFlags, last.source, last.flags or FLAG_CANCELED
        )
    }

    /** One logged tap. Written on the input thread only; logged once, when it ends. */
    internal class TapProbe(val n: Int, val display: Int, val x: Int?, val y: Int?, val size: String) {
        @Volatile
        var down = "not sent"

        fun line(end: String, result: String): String {
            val where = if (x != null && y != null) "at ($x, $y) of $size" else "($size)"
            return "tap $n/$MAX_TAPS_LOGGED on display $display $where: DOWN=$down, $end=$result"
        }
    }

    /** Immutable gesture context carried with a queued event (never coordinates). */
    internal data class GestureContext(
        val gesture: Long,
        val index: Int,
        val action: Int,
        val pointers: Int,
        val elapsedMs: Long
    )

    /**
     * Thread-safe touch queue that coalesces consecutive pending ACTION_MOVE
     * events for the same display (recycling superseded events) while preserving
     * exact ordering for DOWN/POINTER/UP/CANCEL and probed events.
     */
    internal class CoalescingTouchQueue<E>(
        private val recycle: (E) -> Unit
    ) {
        class Entry<E>(
            var event: E,
            val id: Int,
            val probe: TapProbe?,
            val action: Int,
            var ctx: GestureContext? = null,
            var enqueuedAt: Long = 0L
        )

        private val lock = Any()
        private val items = ArrayDeque<Entry<E>>()
        private var drainScheduled = false

        /** Enqueues [event]; returns true when the caller must schedule a drain pass. */
        fun enqueue(
            event: E,
            id: Int,
            probe: TapProbe?,
            action: Int,
            ctx: GestureContext? = null,
            enqueuedAt: Long = 0L
        ): Boolean {
            synchronized(lock) {
                val last = items.lastOrNull()
                if (action == MotionEvent.ACTION_MOVE &&
                    probe == null &&
                    last != null &&
                    last.action == MotionEvent.ACTION_MOVE &&
                    last.id == id &&
                    last.probe == null
                ) {
                    val superseded = last.event
                    last.event = event
                    last.ctx = ctx
                    last.enqueuedAt = enqueuedAt
                    recycle(superseded)
                } else {
                    items.addLast(Entry(event, id, probe, action, ctx, enqueuedAt))
                }
                if (!drainScheduled) {
                    drainScheduled = true
                    return true
                }
                return false
            }
        }

        /** Pops the next queued event, or marks draining complete and returns null. */
        fun pollOrFinish(): Entry<E>? {
            synchronized(lock) {
                if (items.isEmpty()) {
                    drainScheduled = false
                    return null
                }
                return items.removeFirst()
            }
        }

        fun clear() {
            synchronized(lock) {
                drainScheduled = false
                while (items.isNotEmpty()) {
                    recycle(items.removeFirst().event)
                }
            }
        }
    }

    companion object {
        const val MAX_TAPS_LOGGED = 40
        const val MAX_TOUCH_ERRORS_LOGGED = 20

        /** MotionEvent.FLAG_CANCELED (public only from API 33). */
        const val FLAG_CANCELED = 0x20

        internal fun actionLabel(action: Int): String = when (action) {
            MotionEvent.ACTION_DOWN -> "DOWN"
            MotionEvent.ACTION_UP -> "UP"
            MotionEvent.ACTION_MOVE -> "MOVE"
            MotionEvent.ACTION_CANCEL -> "CANCEL"
            MotionEvent.ACTION_OUTSIDE -> "OUTSIDE"
            MotionEvent.ACTION_POINTER_DOWN -> "POINTER_DOWN"
            MotionEvent.ACTION_POINTER_UP -> "POINTER_UP"
            else -> "ACTION_$action"
        }

        /** Failure category without raw error text or coordinates. */
        internal fun failureKind(result: String): String = when {
            result == "ok" -> ""
            result.startsWith("not sent:") -> "not connected"
            result.startsWith("error:") -> {
                val cls = result.removePrefix("error:").trim().substringBefore(':').trim()
                when (cls.substringAfterLast('.')) {
                    "SecurityException" -> "error SecurityException"
                    "DeadObjectException" -> "error DeadObjectException"
                    "RemoteException" -> "error RemoteException"
                    else -> "error"
                }
            }
            result == "failed" -> "inject refused"
            else -> "failed"
        }

        /** Tap-probe result: success stays "ok", failures never carry raw messages. */
        internal fun safeResult(result: String): String = if (result == "ok") "ok" else failureKind(result)

        internal fun failureLine(
            display: Int,
            ctx: GestureContext?,
            waitMs: Long,
            dispatchMs: Long,
            kind: String,
            n: Int
        ): String {
            val where = if (ctx == null) "gesture ?"
            else "${actionLabel(ctx.action)}, gesture #${ctx.gesture} event ${ctx.index}, " +
                "${ctx.pointers} pointer(s), ${ctx.elapsedMs} ms into gesture"
            return "touch failure $n/$MAX_TOUCH_ERRORS_LOGGED: display $display, $where, " +
                "queue wait $waitMs ms, dispatch $dispatchMs ms, $kind"
        }
    }
}
