package dev.grumb13.hinter.bubble

/**
 * Lab 7b: reads why a bubble display shows nothing from three dumpsys texts.
 * Diagnosis for the black panel (log 12/12 08:01: "placed ... but drew
 * nothing", the app's window invisible, the system bars visible): that is
 * the signature of a display Android has turned off.
 *
 * - `dumpsys window displays`: each display is "Display: mDisplayId=N", later
 *   "mSleeping=<b> mAllSleepTokens=[{"<tag>", acquire at ...}]"
 *   (DisplayContent.java:4146-4147). A non-default display that is OFF holds
 *   the "Display-off" token (DisplayContent.java:6539-6541); its apps sleep.
 * - `dumpsys display`: "Logical Displays:" lists "Display N:" with
 *   mPrimaryDisplayDevice=<name>(<uniqueId>), mIsEnabled, mBaseDisplayInfo
 *   (", state X") and mDisplayGroupId (LogicalDisplay.java:1282-1302);
 *   "Display Groups:" lists "Group G:" with one "Display N <device>" line per
 *   member (DisplayGroup.java:135-144); "Display Devices:" has one
 *   "DisplayDeviceInfo{...}" line per device followed by its dump, for a
 *   virtual display mDisplayState and mStopped (VirtualDisplayAdapter.java:597-605).
 * - `dumpsys power`: "mWakefulness=<global>" and, under "Display Group User
 *   Activity:", "displayGroupId=G" followed by userActivitySummary and
 *   lastUserActivityTime per power group.
 *
 * Everything returns short text for one log line; a missing part says so.
 */
object DisplayDiag {

    private val windowDisplayLine = Regex("Display: mDisplayId=(\\d+)")
    private val sleepTag = Regex("\\{\"([^\"]*)\"")
    private val stateWord = Regex("\\bstate (\\w+)")
    private val logicalHeader = Regex("^\\s*Display (\\d+):\\s*$")
    private val groupHeader = Regex("^(\\s*)Group (\\d+):\\s*$")
    private val groupMember = Regex("^\\s*Display (\\d+)\\b")

    /** Display.STATE_* as text (Display.stateToString is hidden). */
    fun stateName(state: Int): String = when (state) {
        0 -> "UNKNOWN"
        1 -> "OFF"
        2 -> "ON"
        3 -> "DOZE"
        4 -> "DOZE_SUSPEND"
        5 -> "VR"
        6 -> "ON_SUSPEND"
        else -> "state $state"
    }

    /** "sleeping=true, tokens=[Display-off]" for [displayId]; "display N not found". */
    fun sleep(windowDump: String, displayId: Int): String {
        var current = -1
        for (line in windowDump.lineSequence()) {
            val d = windowDisplayLine.find(line)
            if (d != null) {
                current = d.groupValues[1].toInt()
                continue
            }
            if (current != displayId) continue
            val t = line.trim()
            if (!t.startsWith("mSleeping=")) continue
            val sleeping = t.removePrefix("mSleeping=").substringBefore(' ')
            val tokens = t.substringAfter("mAllSleepTokens=", "")
            val tags = sleepTag.findAll(tokens).map { it.groupValues[1] }.toList()
            return "sleeping=$sleeping, " + if (tags.isEmpty()) "no sleep tokens" else "tokens=$tags"
        }
        return "display $displayId not found"
    }

    /** What `dumpsys display` says about [displayId]: one display, its group and its device. */
    data class DisplayInfo(
        val groupId: Int?,
        val groupName: String?,
        val enabled: String?,
        val state: String?,
        val uniqueId: String?,
        val groupDisplays: List<Int>,
        val deviceState: String?,
        val deviceDisplayState: String?,
        val deviceStopped: String?,
    ) {
        fun text(displayId: Int): String = buildString {
            append("group ${groupId ?: "?"}")
            if (!groupName.isNullOrEmpty() && groupName != "null") append(" '$groupName'")
            val others = groupDisplays.filter { it != displayId }
            append(if (others.isEmpty()) " (alone)" else " (shared with $others)")
            append(", enabled=${enabled ?: "?"}, state ${state ?: "?"}")
            append("; device: state ${deviceState ?: "?"}")
            deviceDisplayState?.let { append(", mDisplayState=$it") }
            deviceStopped?.let { append(", mStopped=$it") }
        }
    }

    /** Null when [displayId] is not among the logical displays. */
    fun display(displayDump: String, displayId: Int): DisplayInfo? {
        val lines = displayDump.lines()
        val logical = lines.indexOfFirst { it.trim().startsWith("Logical Displays:") }
        if (logical < 0) return null
        var groupId: Int? = null
        var groupName: String? = null
        var enabled: String? = null
        var state: String? = null
        var uniqueId: String? = null
        var found = false
        var i = logical + 1
        while (i < lines.size) {
            val t = lines[i].trim()
            if (t.startsWith("Display Groups:")) break
            val h = logicalHeader.find(lines[i])
            if (h != null) {
                if (found) break
                found = h.groupValues[1].toInt() == displayId
                i++
                continue
            }
            if (found) {
                when {
                    t.startsWith("mDisplayGroupId=") -> groupId = t.removePrefix("mDisplayGroupId=").toIntOrNull()
                    t.startsWith("mDisplayGroupName=") -> groupName = t.removePrefix("mDisplayGroupName=")
                    t.startsWith("mIsEnabled=") -> enabled = t.removePrefix("mIsEnabled=")
                    t.startsWith("mBaseDisplayInfo=") -> state = stateWord.find(t)?.groupValues?.get(1)
                    t.startsWith("mPrimaryDisplayDevice=") -> {
                        val v = t.removePrefix("mPrimaryDisplayDevice=")
                        val open = v.lastIndexOf('(')
                        if (open >= 0 && v.endsWith(")")) uniqueId = v.substring(open + 1, v.length - 1)
                    }
                }
            }
            i++
        }
        if (!found) return null
        val (deviceState, deviceDisplayState, deviceStopped) = deviceFields(lines, uniqueId)
        return DisplayInfo(
            groupId, groupName, enabled, state, uniqueId,
            groupId?.let { groupMembers(lines, it) } ?: emptyList(),
            deviceState, deviceDisplayState, deviceStopped
        )
    }

    private fun groupMembers(lines: List<String>, groupId: Int): List<Int> {
        val start = lines.indexOfFirst { it.trim().startsWith("Display Groups:") }
        if (start < 0) return emptyList()
        val members = ArrayList<Int>()
        var indent = -1
        for (i in start + 1 until lines.size) {
            val line = lines[i]
            if (line.isBlank()) continue
            val g = groupHeader.find(line)
            if (g != null) {
                indent = if (g.groupValues[2].toInt() == groupId) g.groupValues[1].length else -1
                continue
            }
            val lead = line.length - line.trimStart().length
            if (indent >= 0 && lead <= indent) break
            if (indent < 0) continue
            groupMember.find(line)?.let { members += it.groupValues[1].toInt() }
        }
        return members
    }

    /** state, mDisplayState and mStopped of the device with [uniqueId] (nulls when not found). */
    private fun deviceFields(lines: List<String>, uniqueId: String?): Array<String?> {
        val none = arrayOf<String?>(null, null, null)
        if (uniqueId == null) return none
        val at = lines.indexOfFirst { it.contains("DisplayDeviceInfo{") && it.contains("uniqueId=\"$uniqueId\"") }
        if (at < 0) return none
        val state = stateWord.find(lines[at])?.groupValues?.get(1)
        var displayState: String? = null
        var stopped: String? = null
        for (i in at + 1 until lines.size) {
            val t = lines[i].trim()
            if (t.contains("DisplayDeviceInfo{") || t.startsWith("Logical Displays:")) break
            if (displayState == null && t.startsWith("mDisplayState=")) displayState = t.removePrefix("mDisplayState=")
            if (stopped == null && t.startsWith("mStopped=")) stopped = t.removePrefix("mStopped=")
        }
        return arrayOf(state, displayState, stopped)
    }

    private val activityDisplayLine = Regex("Display #(\\d+)")
    private val resumedPackage = Regex("u\\d+ ([\\w.]+)/")

    /**
     * The resumed app of [displayId] from `dumpsys activity activities`, the
     * same rule as RootService.getTopAppOnDisplay (first mResumedActivity: /
     * topResumedActivity= line in its "Display #N" section); null = none.
     */
    fun resumed(activityDump: String, displayId: Int): String? {
        var current = -1
        for (line in activityDump.lineSequence()) {
            activityDisplayLine.find(line)?.let { current = it.groupValues[1].toInt() }
            if (current != displayId) continue
            if (line.contains("mResumedActivity:") || line.contains("topResumedActivity=")) {
                resumedPackage.find(line)?.let { return it.groupValues[1] }
            }
        }
        return null
    }

    /** "device Awake; group 3: userActivitySummary=0x0, lastUserActivityTime=-1m2s" (parts that are missing say so). */
    fun power(powerDump: String, groupId: Int?): String {
        val lines = powerDump.lines()
        val global = lines.firstOrNull { it.trim().startsWith("mWakefulness=") }?.trim()?.removePrefix("mWakefulness=")
        val sb = StringBuilder("device ${global ?: "?"}")
        if (groupId == null) return sb.toString()
        val at = lines.indexOfFirst { it.trim() == "displayGroupId=$groupId" }
        if (at < 0) return sb.append("; group $groupId not in dumpsys power").toString()
        val fields = ArrayList<String>()
        for (i in at + 1 until lines.size) {
            val t = lines[i].trim()
            if (t.startsWith("displayGroupId=") || t.isEmpty() || !t.contains('=')) break
            if (t.startsWith("userActivitySummary=") || t.startsWith("lastUserActivityTime=") ||
                t.startsWith("mWakeLockSummary=") || t.contains("akefulness")
            ) fields += t
        }
        return sb.append("; group $groupId: ").append(fields.joinToString(", ").ifEmpty { "no fields" }).toString()
    }
}
