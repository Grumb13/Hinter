package dev.grumb13.hinter.lib

import android.content.Context
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class Logging(val ctx: Context) {
    private val appCtx = ctx.applicationContext
    private val store: LogFileStore = storeFor(File(appCtx.filesDir, LOG_DIR_NAME))

    init {
        if (legacyPrefsCleaned.compareAndSet(false, true)) {
            writer.execute {
                try {
                    appCtx.deleteSharedPreferences(LEGACY_PREFS_NAME)
                } catch (_: Throwable) {
                }
            }
        }
    }

    /**
     * Lab 8c: writes the line to disk before it returns. For a crash: async
     * writes may be lost when the dying process exits.
     */
    fun saveNow(level: Level, tag: String?, message: String) = saveLog(level, tag, message, sync = true)

    fun saveLog(level: Level, tag: String?, message: String, sync: Boolean = false) {
        val now = System.currentTimeMillis()
        if (sync) {
            store.append(level, tag, message, now, fsync = true)
        } else {
            writer.execute {
                store.append(level, tag, message, now, fsync = false)
            }
        }
    }

    fun d(debug: String, tag: String?) {
        saveLog(Level.DEBUG, tag, debug)
    }

    fun i(info: String, tag: String?) {
        saveLog(Level.INFO, tag, info)
    }

    fun e(error: String, tag: String?) {
        saveLog(Level.ERROR, tag, error)
        Log.e(tag ?: "Hinter", error)
    }

    fun e(error: Throwable, tag: String?) {
        saveLog(Level.ERROR, tag, "${error.message}\n${error.cause}\n${error.stackTraceToString()}")
        Log.e(tag ?: "Hinter", error.message ?: error.javaClass.simpleName, error)
    }

    fun clearLogsOlderThan(days: Int) {
        flushPendingWrites()
        val cutoff = cutoffFor(System.currentTimeMillis(), days)
        store.clearOlderThan(cutoff)
        i("Logs older than ${logDateFormat.get()!!.format(Date(cutoff))} were cleared.", "Logging")
    }

    fun getLogsOf(days: Int, descendingOrder: Boolean): Map<String, String> {
        flushPendingWrites()
        val cutoff = cutoffFor(System.currentTimeMillis(), days)
        return store.readSince(cutoff, descendingOrder)
    }

    private fun flushPendingWrites() {
        try {
            writer.submit {}.get(2, TimeUnit.SECONDS)
        } catch (_: Exception) {
        }
    }

    enum class Level(val key: String) {
        INFO("i"),
        ERROR("e"),
        DEBUG("d"),
        NOTIFICATION("n");

        companion object {
            fun fromKey(key: String?): Level? {
                return Level.entries.find { it.key == key }
            }
        }
    }

    companion object {
        private const val LOG_DIR_NAME = "logs"
        private const val LEGACY_PREFS_NAME = "logs"

        /**
         * The cutoff for "older than [days] days". Long arithmetic on purpose: the
         * 32-bit form `days * 24 * 60 * 60 * 1000` wrapped to a negative number at 25
         * days, and every log then counted as older than the cutoff.
         */
        fun cutoffFor(nowMillis: Long, days: Int): Long = nowMillis - days * 24L * 60L * 60L * 1000L

        internal val logDateFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
        }

        private val writer = Executors.newSingleThreadExecutor { r ->
            Thread(r, "hinter-log-writer").apply { isDaemon = true }
        }

        private val stores = ConcurrentHashMap<String, LogFileStore>()
        private val legacyPrefsCleaned = AtomicBoolean(false)

        private fun storeFor(dir: File): LogFileStore {
            val key = try {
                dir.canonicalPath
            } catch (_: Exception) {
                dir.absolutePath
            }
            return stores.computeIfAbsent(key) { LogFileStore(dir) }
        }
    }
}

/**
 * Append-only rotating log file store (`app.log` + `app.log.1`), bounded to
 * 2 × [maxFileBytes]. Replaces the old SharedPreferences("logs") store that
 * rewrote the full XML on every log line.
 */
internal class LogFileStore(
    private val dir: File,
    private val maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES
) {
    private val lock = Any()
    private val currentFile = File(dir, "app.log")
    private val backupFile = File(dir, "app.log.1")
    private var lastTimestampMs = 0L

    fun append(
        level: Logging.Level,
        tag: String?,
        message: String,
        nowMs: Long = System.currentTimeMillis(),
        fsync: Boolean = false
    ) {
        val logEntry = if (tag != null) "[$tag] $message\n" else "$message\n"
        synchronized(lock) {
            try {
                if (!dir.exists()) dir.mkdirs()
                val t = if (nowMs <= lastTimestampMs) lastTimestampMs + 1L else nowMs
                lastTimestampMs = t
                val key = "${Logging.logDateFormat.get()!!.format(Date(t))}|${level.key}"
                val line = "$key\t${escape(logEntry)}\n"
                if (currentFile.exists() && currentFile.length() >= maxFileBytes) {
                    rotate()
                }
                FileOutputStream(currentFile, true).use { fos ->
                    fos.write(line.toByteArray(StandardCharsets.UTF_8))
                    fos.flush()
                    if (fsync) {
                        try {
                            fos.fd.sync()
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun readSince(cutoffMs: Long, descendingOrder: Boolean): Map<String, String> {
        val entries = synchronized(lock) {
            readAllLocked().filter { it.timestampMs >= cutoffMs }
        }
        val sorted = if (descendingOrder) entries.sortedByDescending { it.key }
        else entries.sortedBy { it.key }
        val result = LinkedHashMap<String, String>(sorted.size)
        for (entry in sorted) {
            result[entry.key] = entry.value
        }
        return result
    }

    fun clearOlderThan(cutoffMs: Long) {
        synchronized(lock) {
            try {
                val kept = readAllLocked().filter { it.timestampMs >= cutoffMs }
                if (backupFile.exists()) backupFile.delete()
                if (kept.isEmpty()) {
                    if (currentFile.exists()) currentFile.delete()
                    return
                }
                if (!dir.exists()) dir.mkdirs()
                // Keep at most 2 * maxFileBytes (newest entries) split across backup + current
                // so repeated clears never grow app.log.1 beyond maxFileBytes.
                val encoded = kept.map { entry ->
                    "${entry.key}\t${escape(entry.value)}\n".toByteArray(StandardCharsets.UTF_8)
                }
                val currentLines = ArrayList<ByteArray>()
                val backupLines = ArrayList<ByteArray>()
                var currentBytes = 0L
                var backupBytes = 0L
                for (i in encoded.lastIndex downTo 0) {
                    val bytes = encoded[i]
                    if (currentBytes + bytes.size <= maxFileBytes || currentLines.isEmpty()) {
                        currentLines.add(bytes)
                        currentBytes += bytes.size
                    } else if (backupBytes + bytes.size <= maxFileBytes) {
                        backupLines.add(bytes)
                        backupBytes += bytes.size
                    } else {
                        break
                    }
                }
                currentLines.reverse()
                backupLines.reverse()
                if (backupLines.isNotEmpty()) {
                    writeAtomically(backupFile, backupLines)
                }
                writeAtomically(currentFile, currentLines)
            } catch (_: Throwable) {
            }
        }
    }

    private fun writeAtomically(target: File, lines: List<ByteArray>) {
        val tmp = File(dir, "${target.name}.tmp")
        FileOutputStream(tmp, false).use { fos ->
            for (line in lines) {
                fos.write(line)
            }
            fos.flush()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun rotate() {
        if (backupFile.exists()) backupFile.delete()
        if (!currentFile.renameTo(backupFile)) {
            try {
                currentFile.copyTo(backupFile, overwrite = true)
                currentFile.delete()
            } catch (_: Throwable) {
            }
        }
    }

    private data class Record(val key: String, val timestampMs: Long, val value: String)

    private fun readAllLocked(): List<Record> {
        val out = ArrayList<Record>()
        val fmt = Logging.logDateFormat.get()!!
        for (file in arrayOf(backupFile, currentFile)) {
            if (!file.exists()) continue
            try {
                BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val raw = line ?: continue
                        val tab = raw.indexOf('\t')
                        if (tab <= 0) continue
                        val key = raw.substring(0, tab)
                        val sep = key.indexOf('|')
                        if (sep <= 0) continue
                        val tsStr = key.substring(0, sep)
                        val ts = try {
                            fmt.parse(tsStr)?.time
                        } catch (_: Exception) {
                            null
                        } ?: continue
                        val value = unescape(raw.substring(tab + 1))
                        out.add(Record(key, ts, value))
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return out
    }

    companion object {
        const val DEFAULT_MAX_FILE_BYTES = 256L * 1024L

        internal fun escape(s: String): String {
            val sb = StringBuilder(s.length + 8)
            for (ch in s) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        internal fun unescape(s: String): String {
            val sb = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val ch = s[i]
                if (ch == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) {
                        '\\' -> { sb.append('\\'); i += 2; continue }
                        'n' -> { sb.append('\n'); i += 2; continue }
                        'r' -> { sb.append('\r'); i += 2; continue }
                        't' -> { sb.append('\t'); i += 2; continue }
                    }
                }
                sb.append(ch)
                i++
            }
            return sb.toString()
        }
    }
}
