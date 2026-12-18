package dev.grumb13.hinter.bubble

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * 1.6.5 "hak-detektiv": while the panel shows an app, finds out WHY Hinter's
 * UI thread pauses. The 1.6.4 log showed 150-420 ms stops after Android had
 * the bubble display's picture ready but before the panel drew it.
 *
 * A background thread pings the UI thread every [PING_MS]. A ping answered
 * later than [PAUSE_MS] is a pause. While it lasts, the UI thread's stack is
 * sampled once, and the kernel's run-queue wait for the thread
 * (`/proc/self/task/<tid>/schedstat`, field 2) is read at the start and end.
 * [classify] then sorts the pause:
 * - STARVED: the thread was ready but got no CPU (most of the pause in the run queue);
 * - DRAW: waiting for the frame to be drawn or the GPU (`syncAndDrawFrame`);
 * - BUSY: running Hinter's or Android's code (the stack's first app frame is named);
 * - UNCLEAR: none of these.
 *
 * Cost: about 10 tiny posts a second, ONLY while the panel shows an app;
 * nothing at all otherwise (Settings → Troubleshooting can turn it off).
 */
class PanelHitchWatch {

    enum class Kind(val label: String) { STARVED("no CPU"), DRAW("draw/GPU"), BUSY("busy"), UNCLEAR("unclear") }

    data class Pause(val atWallMs: Long, val ms: Long, val kind: Kind, val where: String)

    private val mainHandler = Handler(Looper.getMainLooper())
    private var session: Session? = null

    private val uiTid = Process.myPid() // the main thread's tid is the process id

    /** What has been counted so far; replaced whole (never changed), so the UI thread reads it without waiting. */
    private class Snapshot(val kept: List<Pause>, val total: Int, val counts: Map<Kind, Int>)

    /**
     * One watch, from [start] to [stop], on its own thread. Its fields are touched on
     * that thread only, except [snapshot] (read by [stop] on the UI thread).
     * 1.6.7: [stop] no longer waits for this thread. It used to wait up to 200 ms on
     * the UI thread at every app switch - the moment a hitch shows most.
     */
    private inner class Session(val thread: HandlerThread, val bg: Handler, val startedAt: Long) {
        val snapshot = AtomicReference(Snapshot(emptyList(), 0, emptyMap()))
        private var pingSentAt = 0L
        private var pingWaitNs = -1L
        private var pingPending = false
        private var sampledStack: Array<StackTraceElement>? = null
        private var sampledState: Char = '?'

        val tick: Runnable = object : Runnable {
            override fun run() {
                val now = SystemClock.uptimeMillis()
                if (!pingPending) {
                    pingPending = true
                    pingSentAt = now
                    pingWaitNs = runQueueWaitNs(uiTid)
                    sampledStack = null
                    val sent = now
                    mainHandler.post {
                        val answered = SystemClock.uptimeMillis()
                        bg.post { onAnswer(sent, answered) }
                    }
                } else if (sampledStack == null && now - pingSentAt >= PAUSE_MS) {
                    // The UI thread is late: look at what it does, once per pause.
                    sampledStack = try {
                        Looper.getMainLooper().thread.stackTrace
                    } catch (_: Throwable) {
                        emptyArray()
                    }
                    sampledState = threadState(uiTid)
                }
                bg.postDelayed(this, PING_MS)
            }
        }

        private fun onAnswer(sent: Long, answered: Long) {
            if (!pingPending || sent != pingSentAt) return
            pingPending = false
            val ms = answered - sent
            if (ms < PAUSE_MS) return
            val waitNs = runQueueWaitNs(uiTid).let { end -> if (end >= 0 && pingWaitNs >= 0) end - pingWaitNs else -1L }
            val stack = sampledStack ?: emptyArray()
            val kind = classify(ms, waitNs, stack.map { "${it.className}.${it.methodName}" }, sampledState)
            val old = snapshot.get()
            var kept = old.kept + Pause(System.currentTimeMillis() - (SystemClock.uptimeMillis() - sent), ms, kind, where(stack))
            if (kept.size > MAX_KEPT) kept = kept.sortedByDescending { it.ms }.take(MAX_KEPT)
            snapshot.set(Snapshot(kept, old.total + 1, old.counts + (kind to (old.counts[kind] ?: 0) + 1)))
        }
    }

    /** Starts watching (the panel shows an app). Main thread. */
    fun start() {
        stop()
        val t = HandlerThread("hinter-hitch-watch", Process.THREAD_PRIORITY_BACKGROUND).also { it.start() }
        val s = Session(t, Handler(t.looper), SystemClock.uptimeMillis())
        session = s
        s.bg.postDelayed(s.tick, PING_MS)
    }

    /**
     * Stops watching and returns the summary for the panel line, or null when it
     * was not running. Never waits for the watch thread (a pause still being
     * measured right now is left out). Main thread.
     */
    fun stop(): String? {
        val s = session ?: return null
        session = null
        s.bg.removeCallbacksAndMessages(null)
        s.thread.quitSafely()
        val snap = s.snapshot.get()
        return summarize(snap.kept, SystemClock.uptimeMillis() - s.startedAt, snap.total, snap.counts)
    }

    companion object {
        const val PING_MS = 100L
        const val PAUSE_MS = 100L
        private const val MAX_KEPT = 50

        /** Share of a pause spent in the run queue from which it counts as "no CPU". */
        private const val STARVED_SHARE = 0.5

        private val DRAW_FRAMES = listOf("syncAndDrawFrame", "nSyncAndDrawFrame", "ThreadedRenderer.draw", "HardwareRenderer")
        private val IDLE_FRAMES = listOf("MessageQueue.nativePollOnce", "MessageQueue.next")

        /**
         * Sorts one pause. [waitNs]: run-queue wait during the pause (-1 = unknown).
         * [stack]: "Class.method" of the UI thread sampled during it, top first.
         * [state]: the thread's state letter from /proc (R = running or ready).
         */
        fun classify(ms: Long, waitNs: Long, stack: List<String>, state: Char): Kind {
            if (waitNs >= 0 && waitNs / 1_000_000.0 >= ms * STARVED_SHARE) return Kind.STARVED
            if (stack.any { f -> DRAW_FRAMES.any { f.contains(it) } }) return Kind.DRAW
            val top = stack.firstOrNull() ?: return Kind.UNCLEAR
            if (IDLE_FRAMES.any { top.contains(it) }) {
                // Sampled while idle: the thread had already finished; ready-but-waiting reads R.
                return if (state == 'R') Kind.STARVED else Kind.UNCLEAR
            }
            return Kind.BUSY
        }

        /** The first frame of the app's own code, else the top frame, short. */
        fun whereOf(stack: List<String>): String {
            val own = stack.firstOrNull { it.startsWith("dev.grumb13.") }
            val f = own ?: stack.firstOrNull() ?: return "?"
            return f.substringAfterLast('.', f).let { m -> f.substringBeforeLast('.').substringAfterLast('.') + "." + m }
        }

        private fun where(stack: Array<StackTraceElement>): String =
            whereOf(stack.map { "${it.className}.${it.methodName}" })

        /**
         * One line for the log, e.g. "hitch watch 61 s: 3 pauses > 100 ms on Hinter's UI
         * thread (no CPU 2, draw/GPU 1); worst: ...". [kept]: the worst pauses kept;
         * [total]/[counts]: every pause (default: counted from [kept]).
         */
        fun summarize(
            kept: List<Pause>,
            watchedMs: Long,
            total: Int = kept.size,
            counts: Map<Kind, Int> = kept.groupingBy { it.kind }.eachCount()
        ): String {
            val secs = watchedMs / 1000
            if (total == 0 || kept.isEmpty()) return "hitch watch $secs s: no pause > $PAUSE_MS ms on Hinter's UI thread"
            val byKind = Kind.entries.mapNotNull { k -> counts[k]?.takeIf { it > 0 }?.let { "${k.label} $it" } }.joinToString(", ")
            val pauses = kept
            val fmt = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
            val worst = pauses.sortedByDescending { it.ms }.take(3).joinToString(", ") { p ->
                val at = fmt.format(Date(p.atWallMs))
                if (p.kind == Kind.BUSY || p.kind == Kind.DRAW) "${p.ms} ms ${p.kind.label} in ${p.where} at $at"
                else "${p.ms} ms ${p.kind.label} at $at"
            }
            return "hitch watch $secs s: $total pauses > $PAUSE_MS ms on Hinter's UI thread ($byKind); worst: $worst"
        }

        /** Run-queue wait of thread [tid] in ns (schedstat field 2), or -1. */
        fun runQueueWaitNs(tid: Int): Long = try {
            File("/proc/self/task/$tid/schedstat").readText().trim().split(' ').getOrNull(1)?.toLongOrNull() ?: -1L
        } catch (_: Exception) {
            -1L
        }

        private fun threadState(tid: Int): Char = try {
            // /proc/<tid>/stat: "tid (comm) S ..." - the state follows the last ')'.
            val s = File("/proc/self/task/$tid/stat").readText()
            s.substring(s.lastIndexOf(')') + 2).firstOrNull() ?: '?'
        } catch (_: Exception) {
            '?'
        }

        /**
         * Once per bubble start: the nice values of Hinter's UI thread and RenderThread
         * and the CPU group of the process (top-app gets the best CPUs).
         */
        fun threadInfo(): String {
            val ui = Process.myPid()
            val render = try {
                File("/proc/self/task").listFiles()?.firstOrNull { d ->
                    try {
                        File(d, "comm").readText().trim() == "RenderThread"
                    } catch (_: Exception) {
                        false
                    }
                }?.name?.toIntOrNull()
            } catch (_: Exception) {
                null
            }
            fun nice(tid: Int?) = tid?.let {
                try {
                    Process.getThreadPriority(it).toString()
                } catch (_: Exception) {
                    "?"
                }
            } ?: "?"
            val group = try {
                File("/proc/self/cpuset").readText().trim().ifEmpty { "?" }
            } catch (_: Exception) {
                "?"
            }
            return "Hinter threads: UI nice ${nice(ui)}, RenderThread nice ${nice(render)}; cpuset $group"
        }
    }
}
