package dev.grumb13.hinter.bubble

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.WindowManager
import android.widget.ImageView
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Lab7 ("gardin", notes § 36g): while the app in front of the main screen
 * moves into the bubble, an opaque full-screen activity of our own lies on
 * top of the main screen and shows that app's picture.
 *
 * Why: a task that leaves display 0 for another display gets display 0's
 * transition root laid over ALL of display 0's windows, our overlay included
 * (Transition.calculateTransitionRoots, Transition.java:3348-3355). In lab6b
 * that showed the app under it (Hermes) in full brightness for ~0.5 s. A
 * HIDDEN app leaves cleanly, because nothing on display 0 changes. The
 * curtain hides the app first. Opening and closing the curtain are ordinary
 * transitions on one display, whose root lies in the app layer (the common
 * ancestor of the tasks), under our overlay - that is the hypothesis lab7 tests.
 *
 * Main thread only. One curtain at a time; a close is requested after [MAX_LIFE_MS].
 */
object Curtain {
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var session: Session? = null

    private class Session(val picture: Bitmap, val log: (String) -> Unit, val onShown: (String) -> Unit) {
        val t0 = SystemClock.uptimeMillis()
        var activity: CurtainActivity? = null
        var shown = false
        var closing = false
        var closeRequestedAtMs: Long? = null
        var timeoutRequested = false
        var timeout: Runnable? = null
        val gone = ArrayList<(String) -> Unit>()
        val ms get() = SystemClock.uptimeMillis() - t0
    }

    val isOpen: Boolean get() = session != null

    /** It is being closed (its end has not been reported yet). */
    val isClosing: Boolean get() = session?.closing == true

    /** The curtain activity exists (it may not have reported its opening done). */
    val isUp: Boolean get() = session?.activity != null

    /**
     * Starts the curtain on the main screen with [picture], which it owns from
     * now on. [onShown] runs once Android reports the curtain's opening done
     * (onEnterAnimationComplete). Null when started, else why not (the
     * picture is let go then).
     */
    fun open(ctx: Context, picture: Bitmap, log: (String) -> Unit, onShown: (String) -> Unit): String? {
        if (session != null) {
            picture.recycle()
            return "a curtain is already open"
        }
        val s = Session(picture, log, onShown)
        session = s
        // No animation (FLAG_ACTIVITY_NO_ANIMATION -> FLAG_NO_ANIMATION on the
        // change) and no starting window (windowDisablePreview in its theme).
        val intent = Intent(ctx, CurtainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        )
        return try {
            val opts = ActivityOptions.makeCustomAnimation(ctx, 0, 0).setLaunchDisplayId(Display.DEFAULT_DISPLAY)
            ctx.startActivity(intent, opts.toBundle())
            val timeout = Runnable { if (session === s) close("it was up for $MAX_LIFE_MS ms", fromTimeout = true) }
            s.timeout = timeout
            main.postDelayed(timeout, MAX_LIFE_MS)
            null
        } catch (e: Exception) {
            s.timeout?.let { main.removeCallbacks(it) }
            s.timeout = null
            session = null
            picture.recycle()
            "${e.javaClass.simpleName}: ${e.message}"
        }
    }

    /**
     * Runs [then] once the curtain is gone (its lifecycle reported it ended),
     * with how it went; at once when there is none.
     */
    fun whenGone(then: (String) -> Unit) {
        val s = session ?: return then("no curtain")
        s.gone += then
    }

    /**
     * Requests the curtain to close, without animation. [fromTimeout] marks a
     * close requested because no lifecycle callback had arrived. Nothing when
     * there is none; the activity's lifecycle callback reports when it ends.
     */
    fun close(why: String, fromTimeout: Boolean = false) {
        val s = session ?: return
        if (s.closing) return
        s.closing = true
        s.closeRequestedAtMs = s.ms
        if (fromTimeout) s.timeoutRequested = true
        s.log(closeRequestLine(why, s.ms, fromTimeout))
        val a = s.activity
        if (a != null) a.finishQuietly() else end(s, "ended before onCreate (no activity to stop)")
    }

    /** The curtain's picture for [a], or null when [a] must go at once (no curtain wanted any more). */
    internal fun attach(a: CurtainActivity): Bitmap? {
        val s = session ?: return null
        if (s.closing || s.activity != null) return null
        s.activity = a
        return s.picture
    }

    internal fun shown(a: CurtainActivity, how: String) {
        val s = session ?: return
        if (s.activity !== a || s.shown || s.closing) return
        s.shown = true
        s.onShown("$how after ${s.ms} ms")
    }

    internal fun gone(a: CurtainActivity, how: String) {
        val s = session ?: return
        if (s.activity !== a) return
        end(s, how)
    }

    /** [a] no longer draws its picture: let it go. */
    internal fun released(a: CurtainActivity, picture: Bitmap) {
        if (session?.activity === a) return
        picture.recycle()
    }

    private fun end(s: Session, how: String) {
        if (session !== s) return
        s.timeout?.let { main.removeCallbacks(it) }
        s.timeout = null
        session = null
        // The picture goes with the activity (released); never shown: now.
        if (s.activity == null) s.picture.recycle()
        val text = endedLine(how, s.ms, s.closeRequestedAtMs, s.timeoutRequested)
        s.gone.toList().forEach { it(text) }
        s.gone.clear()
    }

    /** Log line for a close request: close-request time, not when the curtain ended. */
    internal fun closeRequestLine(why: String, ms: Long, fromTimeout: Boolean): String =
        if (fromTimeout) "curtain: timeout close requested at $ms ms after opening (waiting for lifecycle callback; $why)"
        else "curtain: close requested at $ms ms after opening ($why; waiting for lifecycle callback)"

    /**
     * End line from a lifecycle callback: total time since opening, time from
     * the close request to that callback, and whether the request was the timeout.
     */
    internal fun endedLine(how: String, totalMs: Long, closeRequestedAtMs: Long?, timeout: Boolean): String {
        val base = "curtain: $how; total $totalMs ms after opening"
        return if (closeRequestedAtMs == null) "$base, no close request before it"
        else "$base, ${(totalMs - closeRequestedAtMs).coerceAtLeast(0L)} ms after close request" +
            if (timeout) " (timeout request)" else ""
    }

    /** A close is requested after this; the lifecycle callback reports when it ended. */
    const val MAX_LIFE_MS = 4000L
}

/**
 * Lab7: the curtain itself - the app's picture over the whole main screen,
 * system bars hidden like a game's, no animation in or out. See [Curtain].
 */
class CurtainActivity : Activity() {
    private var image: ImageView? = null
    private var picture: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        val p = Curtain.attach(this)
        if (p == null) {
            finishQuietly()
            return
        }
        picture = p
        window.setBackgroundDrawable(Color.BLACK.toDrawable())
        if (Build.VERSION.SDK_INT >= 30) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        } else {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val v = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            setImageBitmap(p)
        }
        image = v
        setContentView(v)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        Curtain.shown(this, "onEnterAnimationComplete")
    }

    override fun onStop() {
        super.onStop()
        // Lifecycle callback only; says nothing about what is visible on screen.
        Curtain.gone(this, if (isFinishing) "onStop after finish()" else "onStop without finish()")
        if (!isFinishing) finishQuietly()
    }

    override fun onDestroy() {
        super.onDestroy()
        Curtain.gone(this, "onDestroy")
        image?.setImageDrawable(null)
        image = null
        picture?.let { Curtain.released(this, it) }
        picture = null
    }

    /** finish() without the closing animation. */
    fun finishQuietly() {
        if (isFinishing) return
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
