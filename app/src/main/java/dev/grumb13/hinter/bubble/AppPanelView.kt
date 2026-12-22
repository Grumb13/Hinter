package dev.grumb13.hinter.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import androidx.core.graphics.createBitmap

/**
 * Shows one app's virtual display live inside the panel.
 *
 * The TextureView's buffer is fixed at the display's full size ([DisplaySpec]),
 * so the picture is rendered at full resolution and scaled DOWN by the GPU
 * (sharp, and identical to full screen). TextureView rather than SurfaceView:
 * it clips to the card's rounded corners and animates without punch-through.
 *
 * Touches are mapped from view pixels to display pixels with one scale matrix
 * (the view always has the display's aspect ratio, see ExpandedWindow).
 */
@SuppressLint("ViewConstructor")
class AppPanelView(ctx: Context) : FrameLayout(ctx) {

    interface Listener {
        fun onPanelSurface(key: String, surface: Surface)
        fun onPanelSurfaceGone(key: String, surface: Surface)

        /** [event] is a copy in display coordinates; the receiver must recycle it. */
        fun onPanelTouch(key: String, event: MotionEvent)

        /** Frame pacing while [key] was shown (see [FrameStats]); called when it stops showing. */
        fun onPanelStats(key: String, summary: String) {}
    }

    var listener: Listener? = null

    /** Runs once, on the first frame of the next app shown (then cleared). Main thread. */
    var onFirstFrame: (() -> Unit)? = null

    /**
     * Lab 3: runs once, on the next frame the panel draws (then cleared), also
     * after the first. Cleared with [clear]. Main thread.
     */
    var onNextFrame: (() -> Unit)? = null

    private var key: String? = null
    private var sawFrame = false
    private var spec: DisplaySpec? = null
    private var texture: TextureView? = null
    private var surfaceIdHash: Int = 0
    private var statsFrozenAtNs: Long = 0L
    private val toDisplay = Matrix()
    private val stats = FrameStats()

    // 1.6.5: why Hinter's UI thread pauses while an app is shown (Settings → Troubleshooting).
    private val hitchWatch = PanelHitchWatch()
    private val prefs = dev.grumb13.hinter.Prefs(ctx.applicationContext)

    // Lab 8d: frames drawn since the last look, for the hang check (main thread).
    private var frameCount = 0L
    private var lookedFrames = 0L
    private var lookedAt = 0L

    /** Lab 8d: frames per second since the previous call, and the ms it covered. */
    fun recentRate(): Pair<Double, Long> {
        val now = SystemClock.uptimeMillis()
        val ms = now - lookedAt
        val fps = if (ms > 0) (frameCount - lookedFrames) * 1000.0 / ms else 0.0
        lookedFrames = frameCount
        lookedAt = now
        return fps to ms
    }
    /** Lab6b: small reused bitmap for [hasPicture]. */
    private var probe: Bitmap? = null
    private var probePixels: IntArray? = null

    /** Starts showing [key]. A fresh TextureView each time, so buffers never mix. */
    fun show(key: String, spec: DisplaySpec) {
        clear()
        this.key = key
        this.spec = spec
        sawFrame = false
        statsFrozenAtNs = 0L
        frameCount = 0L
        lookedFrames = 0L
        lookedAt = SystemClock.uptimeMillis()
        val tv = TextureView(context)
        tv.isOpaque = true
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            private var surface: Surface? = null

            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                if (texture !== tv) return
                st.setDefaultBufferSize(spec.width, spec.height)
                val s = Surface(st)
                surface = s
                surfaceIdHash = System.identityHashCode(s)
                listener?.onPanelSurface(key, s)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                // TextureView resets the buffer size to the view size on layout.
                st.setDefaultBufferSize(spec.width, spec.height)
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                surface?.let {
                    listener?.onPanelSurfaceGone(key, it)
                    it.release()
                }
                surface = null
                return true
            }

            // Runs once per frame the panel draws: only a time stamp is kept.
            // sawFrame is set BEFORE the callbacks run: hasPicture() is what decides
            // whether the black cover may lift, and on the very first frame it still
            // read false, so an app that only drew once hung in the 1.5 s cover timeout.
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                if (texture !== tv) return
                // st.timestamp: when the game made this frame (1.6.4, see FrameStats).
                stats.onFrame(System.nanoTime(), st.timestamp)
                frameCount++
                val first = !sawFrame
                if (first) sawFrame = true
                if (first) onFirstFrame?.let { onFirstFrame = null; it() }
                onNextFrame?.let { onNextFrame = null; it() }
            }
        }
        texture = tv
        addView(tv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (prefs.measureHitches) hitchWatch.start()
    }

    /**
     * The picture shown right now, at the display's full resolution (the
     * buffer is display-sized, so this is not the scaled-down panel). Main
     * thread only; null before the first frame.
     */
    fun capture(): Bitmap? {
        val tv = texture ?: return null
        val s = spec ?: return null
        if (!sawFrame || !tv.isAvailable) return null
        return try {
            tv.getBitmap(s.width, s.height)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    /**
     * Lab 2: the picture shown right now at half the panel's size (a still for the
     * switch transition, which scales it back up). Half size quarters the GPU
     * read-back on the main thread at the start of every switch. Main thread only;
     * null before the first frame.
     */
    fun snapshot(): Bitmap? {
        val tv = texture ?: return null
        if (!sawFrame || !tv.isAvailable || tv.width <= 0 || tv.height <= 0) return null
        return try {
            tv.getBitmap(maxOf(1, tv.width / 2), maxOf(1, tv.height / 2))
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    /**
     * Lab6b: true when the frame shown now has a picture, false while it is
     * still plain black (see [PanelPicture]). A sample it cannot take counts
     * as a picture, so this never holds anything up. Main thread only.
     */
    fun hasPicture(): Boolean {
        val tv = texture ?: return true
        if (!sawFrame || !tv.isAvailable) return false
        return try {
            val b = probe ?: createBitmap(PanelPicture.SAMPLE_W, PanelPicture.SAMPLE_H).also { probe = it }
            val px = probePixels ?: IntArray(PanelPicture.SAMPLE_W * PanelPicture.SAMPLE_H).also { probePixels = it }
            tv.getBitmap(b)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            PanelPicture.hasPicture(px)
        } catch (_: Exception) {
            true
        } catch (_: OutOfMemoryError) {
            true
        }
    }

    /** Marks when the panel surface was parked so collapse-animation time is not counted as trailing silence. */
    fun freezeStats() {
        if (statsFrozenAtNs == 0L) statsFrozenAtNs = System.nanoTime()
    }

    fun clear() {
        val k = key
        val endNs = if (statsFrozenAtNs > 0L) statsFrozenAtNs else System.nanoTime()
        statsFrozenAtNs = 0L
        val frames = stats.summary(System.currentTimeMillis(), endNs)?.let { base ->
            if (surfaceIdHash != 0) "$base; surface=0x${Integer.toHexString(surfaceIdHash)}" else base
        }
        surfaceIdHash = 0
        val hitches = hitchWatch.stop()
        val summary = when {
            frames == null -> null
            hitches == null -> frames
            !threadInfoLogged -> {
                threadInfoLogged = true
                "$frames; $hitches; ${PanelHitchWatch.threadInfo()}"
            }
            else -> "$frames; $hitches"
        }
        stats.reset()
        onFirstFrame = null
        onNextFrame = null
        sawFrame = false
        texture?.let { removeView(it) }
        texture = null
        key = null
        spec = null
        if (k != null && summary != null) listener?.onPanelStats(k, summary)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val k = key ?: return false
        val s = spec ?: return false
        if (width <= 0 || height <= 0) return true
        val copy = MotionEvent.obtain(ev)
        toDisplay.setScale(s.width.toFloat() / width, s.height.toFloat() / height)
        copy.transform(toDisplay)
        val l = listener
        if (l != null) l.onPanelTouch(k, copy) else copy.recycle()
        return true
    }

    private companion object {
        // The thread priorities and CPU group go into the first hitch-watch line per process.
        var threadInfoLogged = false
    }
}
