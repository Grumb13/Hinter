package dev.grumb13.hinter.lib

import java.util.Locale

/**
 * 1.7.0: the Logs page's level and search filter. Pure, so it runs on the page's
 * background thread (every key press used to walk the whole log on the UI thread)
 * and is unit-tested. Keys are "yyyy-MM-dd HH:mm:ss.SSS|level".
 */
object LogFilter {
    fun apply(logs: Map<String, String>, level: Logging.Level?, query: String): Map<String, String> {
        val q = query.lowercase(Locale.ROOT)
        if (level == null && q.isEmpty()) return logs
        val filtered = LinkedHashMap<String, String>()
        for ((k, v) in logs) {
            if (level != null) {
                val sep = k.lastIndexOf('|')
                val entryLevel = if (sep >= 0) Logging.Level.fromKey(k.substring(sep + 1)) else null
                if (entryLevel != level) continue
            }
            if (q.isNotEmpty() && !v.lowercase(Locale.ROOT).contains(q) && !k.lowercase(Locale.ROOT).contains(q)) continue
            filtered[k] = v
        }
        return filtered
    }
}
