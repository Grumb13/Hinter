package dev.grumb13.hinter.lib

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Keeps the apps in Hinter's bubble displays out of the main screen's Recents,
 * and gives them back to Recents once they are on the main screen again.
 *
 * Samsung One UI (S25 Ultra, Android 17, RTL test 18/12-26) lists the tasks of
 * every display in its Recents. FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS and a
 * VirtualDevice RECENTS policy were both ignored there; the task-level
 * WindowContainerTransaction.setTaskForceExcludedFromRecents was honoured
 * ("Drop Reason: PARAM_FLAG"). Pixel already hides tasks of other displays,
 * so there this only confirms what the user saw before.
 *
 * Safe for a running game: RecentTasks.trimInactiveRecentTasks skips tasks
 * that are not visible recents, and isTrimmable() is false off the home
 * display. getRunningTasks still lists an excluded task (emulator, 18/12-26),
 * so Hinter's own task lookups are unaffected.
 *
 * Close needs [giveBack] first: getRecentTasks never lists a force-excluded
 * task, not even with RECENT_WITH_EXCLUDED (RecentTasks.isVisibleRecentTask,
 * android17-release :1548), and ActivityHelper.removePackageTask finds the
 * tasks it removes through getRecentTasks.
 *
 * Runs in the shell process (MANAGE_ACTIVITY_TASKS). Only tasks this object
 * excluded are ever given back, so tasks the system itself excludes (system
 * bubbles, desktop windowing) are never touched.
 */
@SuppressLint("PrivateApi") // hidden APIs are this file's purpose; every call is caught
object RecentsExclusion {
    private const val TAG = "RecentsExclusion"

    /** A running task and the display it is on. */
    data class TaskSpot(val taskId: Int, val displayId: Int)

    /** What one sync changes: tasks to hide, to give back, and to forget (gone). */
    data class Plan(val exclude: Set<Int>, val restore: Set<Int>, val forget: Set<Int>) {
        val changesTasks: Boolean get() = exclude.isNotEmpty() || restore.isNotEmpty()
        val isEmpty: Boolean get() = !changesTasks && forget.isEmpty()
    }

    /**
     * Pure decision. A task on a bubble display that is not hidden yet is
     * hidden; a task this object hid that is now on another display is given
     * back; a hidden task that no longer runs is forgotten.
     */
    fun plan(tasks: List<TaskSpot>, bubbleDisplays: Set<Int>, excluded: Set<Int>): Plan {
        val byId = tasks.associateBy { it.taskId }
        val exclude = tasks.asSequence()
            .filter { it.displayId in bubbleDisplays && it.taskId !in excluded }
            .map { it.taskId }
            .toSet()
        val restore = excluded.filter { id ->
            val spot = byId[id]
            spot != null && spot.displayId !in bubbleDisplays
        }.toSet()
        val forget = excluded.filter { it !in byId }.toSet()
        return Plan(exclude, restore, forget)
    }

    /** A running task and the packages it belongs to (base activity and base intent). */
    data class TaskApp(val taskId: Int, val packages: Set<String>)

    /** Pure decision for [giveBack]: the tasks of [pkg] that this object hid. */
    fun giveBackPlan(tasks: List<TaskApp>, pkg: String, excluded: Set<Int>): Set<Int> =
        tasks.asSequence()
            .filter { it.taskId in excluded && pkg in it.packages }
            .map { it.taskId }
            .toSet()

    private val lock = Any()
    private val excluded = HashSet<Int>()

    /** Set once this Android build cannot do it at all; later syncs return it at once. */
    @Volatile
    private var unavailable: String? = null

    /** The last result, for the bubble's diagnostics. */
    @Volatile
    var lastLog: String = "recents: not run yet"
        private set

    /** Hides/gives back tasks so Recents matches where each app is now. Never throws. */
    fun sync(ctx: Context, bubbleDisplays: Set<Int>): String = synchronized(lock) {
        unavailable?.let { return it }
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            @Suppress("DEPRECATION")
            val running = am.getRunningTasks(100)
            val byId = HashMap<Int, ActivityManager.RunningTaskInfo>()
            val spots = running.mapNotNull { t ->
                val display = displayOf(t) ?: return@mapNotNull null
                byId[t.taskId] = t
                TaskSpot(t.taskId, display)
            }
            val p = plan(spots, bubbleDisplays, excluded)
            if (p.isEmpty) return lastLog
            excluded.removeAll(p.forget)
            if (p.changesTasks) {
                val wct = api.newTransaction()
                for (id in p.exclude) api.set(wct, tokenOf(byId.getValue(id)), true)
                for (id in p.restore) api.set(wct, tokenOf(byId.getValue(id)), false)
                api.apply(wct)
                excluded.addAll(p.exclude)
                excluded.removeAll(p.restore)
            }
            lastLog = "recents: hid ${p.exclude.sorted()}, gave back ${p.restore.sorted()}, " +
                "hidden now ${excluded.sorted()}"
            Log.i(TAG, lastLog)
            lastLog
        } catch (e: Throwable) {
            failed(e, "sync")
        }
    }

    /**
     * Gives [pkg]'s hidden tasks back to Recents at once, right before Close
     * removes them (see the class comment). Never throws.
     */
    fun giveBack(ctx: Context, pkg: String): String = synchronized(lock) {
        if (excluded.isEmpty()) return "recents: nothing hidden"
        unavailable?.let { return it }
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            @Suppress("DEPRECATION")
            val running = am.getRunningTasks(100)
            val byId = running.associateBy { it.taskId }
            val ids = giveBackPlan(running.map { TaskApp(it.taskId, packagesOf(it)) }, pkg, excluded)
            if (ids.isEmpty()) return "recents: nothing of $pkg hidden"
            val wct = api.newTransaction()
            for (id in ids) api.set(wct, tokenOf(byId.getValue(id)), false)
            api.apply(wct)
            excluded.removeAll(ids)
            lastLog = "recents: gave back ${ids.sorted()} before closing $pkg, hidden now ${excluded.sorted()}"
            Log.i(TAG, lastLog)
            lastLog
        } catch (e: Throwable) {
            failed(e, "giving back $pkg")
        }
    }

    /** Records a failure; a missing hidden API or a refused permission stops all later calls. */
    private fun failed(e: Throwable, what: String): String {
        val cause = (e as? InvocationTargetException)?.targetException ?: e
        val msg = "${cause.javaClass.simpleName}: ${cause.message}".take(160)
        lastLog = if (cause is ReflectiveOperationException || cause is SecurityException ||
            cause is LinkageError
        ) {
            // A missing hidden API or a refused permission does not change
            // while this process lives: stop trying, nothing else changes.
            "recents: not available on this Android ($msg)".also { unavailable = it }
        } else {
            "recents: $what failed ($msg)"
        }
        Log.w(TAG, lastLog)
        return lastLog
    }

    /** The same package match as ActivityHelper.removePackageTask. */
    private fun packagesOf(t: ActivityManager.RunningTaskInfo): Set<String> = setOfNotNull(
        t.baseActivity?.packageName,
        t.baseIntent?.component?.packageName,
        t.baseIntent?.`package`,
    )

    private fun displayOf(t: ActivityManager.RunningTaskInfo): Int? = try {
        t.javaClass.getField("displayId").getInt(t)
    } catch (_: Exception) {
        null
    }

    private fun tokenOf(t: ActivityManager.RunningTaskInfo): Any =
        t.javaClass.getField("token").get(t) ?: throw IllegalStateException("task ${t.taskId} has no token")

    /** The hidden WindowContainerTransaction API, resolved once. */
    private val api by lazy { Api() }

    private class Api {
        private val wctClass: Class<*> = Class.forName("android.window.WindowContainerTransaction")
        private val setExcluded: Method = wctClass.getMethod(
            "setTaskForceExcludedFromRecents",
            Class.forName("android.window.WindowContainerToken"),
            Boolean::class.javaPrimitiveType,
        )
        private val organizer: Any = run {
            val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
                ?: throw IllegalStateException("no ActivityTaskManager service")
            atm.javaClass.getMethod("getWindowOrganizerController").invoke(atm)
                ?: throw IllegalStateException("no WindowOrganizerController")
        }
        private val applyTransaction: Method = organizer.javaClass.methods.first {
            it.name == "applyTransaction" && it.parameterTypes.size == 1
        }

        fun newTransaction(): Any = wctClass.getConstructor().newInstance()
        fun set(wct: Any, token: Any, exclude: Boolean) {
            setExcluded.invoke(wct, token, exclude)
        }
        fun apply(wct: Any) {
            applyTransaction.invoke(organizer, wct)
        }
    }
}
