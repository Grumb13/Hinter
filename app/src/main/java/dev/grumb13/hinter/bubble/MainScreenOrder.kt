package dev.grumb13.hinter.bubble

/**
 * Reads the order of the apps (root tasks) on one display from the text of
 * `dumpsys activity activities`, top first. Diagnosis for the front button:
 * when the app is not the RESUMED app on the main screen in time, this shows
 * whether it lies behind another app or on top but not resumed yet.
 *
 * Android lists each display as "Display #N (activities from top to bottom)",
 * with one "* Task{<hash> #<id> type=<type> A=<uid>:<affinity> ... visible=<b> ...}"
 * line per task; nested tasks are indented deeper than their root task.
 */
object MainScreenOrder {

    private val displayLine = Regex("Display #(\\d+)")
    private val taskLine = Regex("^(\\s*)\\* Task\\{[0-9a-f]+ #(\\d+)\\b(.*)\\}")
    private val typeField = Regex("\\btype=(\\w+)")
    private val affinityField = Regex("\\bA=\\d+:([\\w.]+)")
    private val intentField = Regex("\\bI=([\\w.]+)/")
    private val visibleField = Regex("\\bvisible=(\\w+)")

    /** Up to [max] root tasks of [displayId], top first: "#8658 com.habby.souls (standard, visible=true)". */
    fun rootTasks(dump: String, displayId: Int, max: Int = 3): List<String> =
        roots(dump, displayId).take(max).map { it.text }

    /**
     * Where [pkg] lies among ALL root tasks of [displayId]: "3 of 9", 1 = top;
     * null when it has no root task there. The top-N list cannot tell "just
     * under the home screen" from "at the very bottom"; this can.
     */
    fun positionOf(dump: String, displayId: Int, pkg: String): String? {
        val all = roots(dump, displayId)
        val i = all.indexOfFirst { it.name == pkg }
        return if (i < 0) null else "${i + 1} of ${all.size}"
    }

    private class Root(val name: String, val text: String)

    private fun roots(dump: String, displayId: Int): List<Root> {
        var current = -1
        val found = ArrayList<Pair<Int, Root>>()
        for (line in dump.lineSequence()) {
            displayLine.find(line)?.let { current = it.groupValues[1].toInt() }
            if (current != displayId) continue
            val m = taskLine.find(line) ?: continue
            found += m.groupValues[1].length to describe(m.groupValues[2], m.groupValues[3])
        }
        if (found.isEmpty()) return emptyList()
        val rootIndent = found.minOf { it.first }
        return found.filter { it.first == rootIndent }.map { it.second }
    }

    private fun describe(id: String, rest: String): Root {
        val name = affinityField.find(rest)?.groupValues?.get(1)
            ?: intentField.find(rest)?.groupValues?.get(1)
            ?: "?"
        val type = typeField.find(rest)?.groupValues?.get(1) ?: "?"
        val visible = visibleField.find(rest)?.groupValues?.get(1) ?: "?"
        return Root(name, "#$id $name ($type, visible=$visible)")
    }
}
