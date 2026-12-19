package dev.grumb13.hinter.bubble

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import dev.grumb13.hinter.MainActivity
import dev.grumb13.hinter.R

/**
 * Lab 8: one quiet, ongoing notification per app that anti-sleep keeps
 * awake, with the app's own icon. Island apps that mirror notifications
 * (Aura Island: Notification Access, per-app allow list) show it in their
 * pill, the way they show Rejsekort's ongoing check-in. Without such an app it
 * is a normal status bar icon. Posted only while the wake lock is really held.
 */
class AwakeNotifier(private val ctx: Context) {

    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val posted = HashSet<String>()
    private var channelMade = false

    /** Whether Android lets this app post notifications (runtime perm on API 33+ and channel enabled). */
    val allowed: Boolean get() = try {
        val permOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        permOk && nm?.areNotificationsEnabled() == true
    } catch (_: Exception) {
        false
    }

    /** Shows exactly [sessions]: reconciles with activeNotifications, posts new ones and cancels the rest. */
    fun sync(sessions: List<BubbleSession>) {
        val m = nm ?: return
        val live = try {
            m.activeNotifications.filter { it.id == ID && !it.tag.isNullOrEmpty() }.map { it.tag!! }.toSet()
        } catch (_: Exception) {
            posted.toSet()
        }
        posted.retainAll(live)
        val want = sessions.associateBy { it.pkg }
        ((posted + live) - want.keys).forEach { pkg ->
            try {
                m.cancel(pkg, ID)
            } catch (_: Exception) {
            }
            posted.remove(pkg)
        }
        if (want.isEmpty() || !allowed) return
        want.values.filter { it.pkg !in posted }.forEach { s ->
            try {
                ensureChannel(m)
                m.notify(s.pkg, ID, build(s))
                posted.add(s.pkg)
            } catch (_: Exception) {
            }
        }
    }

    fun cancelAll() = sync(emptyList())

    private fun ensureChannel(m: NotificationManager) {
        if (channelMade) return
        // Default importance (a status bar icon, which island apps pick up),
        // but no sound or vibration: it only says what is going on.
        m.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.awake_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
        channelMade = true
    }

    private fun build(s: BubbleSession): Notification {
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_moon)
            .setContentTitle(ctx.getString(R.string.awake_title, s.label))
            .setContentText(ctx.getString(R.string.awake_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(open)
        bitmapOf(s.icon)?.let { b.setLargeIcon(Icon.createWithBitmap(it)) }
        return b.build()
    }

    private fun bitmapOf(d: Drawable?): Bitmap? {
        if (d == null) return null
        if (d is BitmapDrawable && d.bitmap != null) return d.bitmap
        val size = (48 * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        return try {
            val bmp = createBitmap(size, size)
            val c = Canvas(bmp)
            val copy = d.constantState?.newDrawable()?.mutate() ?: d
            copy.setBounds(0, 0, size, size)
            copy.draw(c)
            bmp
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        const val CHANNEL = "bubble_awake"
        const val ID = 0x5A11
    }
}
