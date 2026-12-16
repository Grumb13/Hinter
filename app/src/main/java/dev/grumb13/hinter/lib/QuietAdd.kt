package dev.grumb13.hinter.lib

/**
 * Which running task may be brought into a bubble display the quiet way
 * (v1.4.8, ADD_R): Recents' startActivityFromRecents with no animation and no
 * starting window, instead of moveRootTaskToDisplay.
 *
 * moveRootTaskToDisplay carries no animation options, so Android plays its
 * "open task" transition for whatever changes on the main screen, and Shell's
 * DefaultTransitionHandler lays R.color.overview_background under it. A task
 * that leaves the main screen for another display gets its transition root on
 * top of the main screen's whole window layer (android17
 * Transition.calculateTransitionRoots, Transition.java:3348-3355), so that grey
 * covers everything, the bubble and its black cover included: about half a
 * second of solid grey.
 *
 * It happens for a HIDDEN task (test video 11/12-2026, home in front) and
 * (lab4) for a VISIBLE one too, when an ordinary app lies under it (test video
 * 11/12-2026 16:26: the next app slid in over the grey). With home under it
 * the wallpaper transition suppresses the grey, which is why it was missed at
 * first. So visibility no longer decides the path; it is only logged.
 *
 * A task that shares its root with other tasks (split screen, a desktop
 * container) is left alone, so they are not dragged along.
 */
object QuietAdd {
    /** What is known about one of the app's tasks. [visible] null = unreadable; [parent] -1/null = own root. */
    data class Task(val id: Int, val display: Int, val visible: Boolean?, val parent: Int?)

    /** [taskId] to bring in quietly, or null with [why] the old path runs. */
    data class Pick(val taskId: Int?, val why: String)

    fun pick(tasks: List<Task>, targetDisplay: Int): Pick {
        val elsewhere = tasks.filter { it.display != targetDisplay }
        if (elsewhere.isEmpty()) return Pick(null, "not running elsewhere")
        if (elsewhere.size > 1) return Pick(null, "${elsewhere.size} tasks elsewhere")
        val t = elsewhere.single()
        if (t.parent != null && t.parent > 0 && t.parent != t.id) {
            return Pick(null, "task ${t.id} sits in root ${t.parent}")
        }
        val state = when (t.visible) {
            true -> "visible"
            false -> "hidden"
            null -> "visibility unknown"
        }
        return Pick(t.id, "$state on display ${t.display}")
    }

    /**
     * Any running task, as getRunningTasks lists it. [type] = topActivityType
     * (1 standard, 2 home, 3 recents; null = unreadable); [parent] -1/null = own root.
     */
    data class Other(val id: Int, val display: Int, val visible: Boolean?, val parent: Int?, val type: Int?, val pkg: String?)

    /** The task to bring forward before the app leaves its display, or null with [why] nothing is done first. */
    data class Under(val taskId: Int?, val why: String)

    /**
     * Lab5: ADD_R alone still went grey when the app was IN FRONT of the main
     * screen and an ordinary app lay under it (test video 11/12-2026 19:03:
     * solid grey, then Hermes slid in). startActivityFromRecents moves the
     * task to the bubble display in anyTaskForId (RootWindowContainer.java:3687)
     * before our no-animation options reach the transition
     * (ActivityTaskSupervisor.java:3001 vs :3042/:3052), so the app that comes
     * forward on the main screen gets Shell's default animation and its grey
     * background (DefaultTransitionHandler.java:536-547). A hidden app was
     * always clean, because nothing on the main screen changes.
     *
     * So that app is brought forward FIRST with its own quiet
     * startActivityFromRecents (the FRONT_R call, clean on the same video),
     * behind the bubble's black cover; then the now hidden app comes in by ADD_R.
     *
     * [all] is in getRunningTasks order: visible tasks first, then the hidden
     * ones of each display top to bottom (RunningTasks.java:41-111), so the
     * first hidden task of the app's display is the one right under it.
     * Home or Recents under it: nothing first (the wallpaper suppresses the
     * grey, and Android refuses to start them from Recents).
     */
    fun under(all: List<Other>, picked: Int, display: Int): Under {
        val onDisplay = all.filter { it.display == display }
        val me = onDisplay.firstOrNull { it.id == picked } ?: return Under(null, "task $picked not on display $display")
        when (me.visible) {
            false -> return Under(null, "app not in front")
            null -> return Under(null, "app visibility unknown")
            true -> Unit
        }
        val others = onDisplay.filter { it.id != picked && it.parent != picked }
        val alsoVisible = others.count { it.visible == true }
        if (alsoVisible > 0) return Under(null, "$alsoVisible other visible task(s) on display $display")
        val next = others.firstOrNull { it.visible == false } ?: return Under(null, "nothing under it")
        val name = next.pkg ?: "?"
        when (next.type) {
            1 -> Unit
            2 -> return Under(null, "home under it ($name)")
            3 -> return Under(null, "recents under it ($name)")
            else -> return Under(null, "type ${next.type ?: "?"} under it ($name)")
        }
        if (next.parent != null && next.parent > 0 && next.parent != next.id) {
            return Under(null, "task ${next.id} under it sits in root ${next.parent}")
        }
        return Under(next.id, "$name (task ${next.id}) was under it")
    }
}
