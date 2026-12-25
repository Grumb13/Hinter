package dev.grumb13.hinter.lib

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Turns the in-app log (Logging's SharedPreferences entries) into one plain
 * text file in Download/, so a test run can be shared as a file instead of
 * screenshots of the Logs page. MediaStore needs no permission for the app's
 * own files (Android 10+). Call [save] off the main thread.
 */
object LogExport {

    /**
     * One line per entry, oldest first: "2026-12-10 19:41:34.452 I [Tag] message".
     * Keys are "yyyy-MM-dd HH:mm:ss.SSS|level" (fixed width), so sorting the keys
     * sorts by time. Extra lines of a multi-line message (stack traces) are
     * indented so every entry still starts with its timestamp.
     */
    fun format(entries: Map<String, String>, header: String, tapPositions: Boolean = false): String {
        val sb = StringBuilder()
        if (header.isNotEmpty()) sb.append(header.trimEnd()).append("\n\n")
        for (key in entries.keys.sorted()) {
            val line = lineOf(key, entries.getValue(key))
            sb.append(forSharing(line, tapPositions)).append('\n')
        }
        return sb.toString()
    }

    // TouchInjector's "tap N/40 on display D at (x, y) of WxH" (only written while the
    // troubleshooting switch was on); without the position it reads "… display D (WxH)".
    private val TAP_AT = Regex("""(\btap \d+/\d+ on display \d+) at \(-?\d+, -?\d+\) of (\d+x\d+)""")

    /**
     * 1.7.0: an export leaves tap positions out unless asked for: lines written while
     * "Log tap positions" was on keep them in the store, and an export may go public.
     */
    fun withoutTapPosition(line: String): String = TAP_AT.replace(line, "$1 ($2)")

    fun forSharing(line: String, tapPositions: Boolean): String =
        if (tapPositions) line else withoutTapPosition(line)

    fun lineOf(key: String, value: String): String {
        val sep = key.lastIndexOf('|')
        val time = if (sep == -1) key else key.substring(0, sep)
        val level = if (sep == -1) "?" else levelLetter(key.substring(sep + 1))
        // trimEnd() and not only '\n': entries read back from the prefs file end
        // in "\n    " (seen in exports), which printed as an extra blank line.
        val body = value.trimEnd().replace("\n", "\n    ")
        return "$time $level $body"
    }

    private fun levelLetter(key: String): String = when (Logging.Level.fromKey(key)) {
        Logging.Level.INFO -> "I"
        Logging.Level.ERROR -> "E"
        Logging.Level.DEBUG -> "D"
        Logging.Level.NOTIFICATION -> "N"
        null -> key.uppercase(Locale.ROOT).ifEmpty { "?" }
    }

    /** "Elsewhere_log_<yyyyMMdd_HHmmss>.txt" */
    fun fileName(time: Date): String =
        "Elsewhere_log_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(time)}.txt"

    /** Writes [text] to Download/<fileName(time)> and returns its content uri. */
    fun save(ctx: Context, text: String, time: Date): Uri {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName(time))
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("the media store refused the file")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("no output stream")
            out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        } catch (e: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
            }
            throw e
        }
    }
}
