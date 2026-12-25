package dev.grumb13.hinter.bubble

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Saves a screenshot of a bubble app as a PNG in Pictures/Screenshots, next to
 * the phone's own screenshots. MediaStore needs no permission for the app's
 * own files (Android 10+). Call off the main thread: encoding takes a moment.
 */
object ScreenshotSaver {

    const val FOLDER = "Screenshots"

    fun save(ctx: Context, bitmap: Bitmap, label: String): Uri {
        val resolver = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName(label, Date()))
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IOException("the media store refused the file")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("no output stream")
            out.use {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("PNG encoding failed")
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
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

    /**
     * "Elsewhere_<app>_<yyyyMMdd_HHmmss>.png" in [zone] (the phone's own by default); the
     * app name keeps only letters, digits, '-' and '_'. Screenshots saved before 1.6.2
     * are named "Bubble_…".
     */
    fun fileName(label: String, time: Date, zone: TimeZone = TimeZone.getDefault()): String {
        val app = label.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }
            .joinToString("").replace(Regex("_+"), "_").trim('_').take(40).ifEmpty { "app" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).apply { timeZone = zone }.format(time)
        return "Elsewhere_${app}_$stamp.png"
    }
}
