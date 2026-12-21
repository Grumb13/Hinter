package dev.grumb13.hinter.bubble

import android.graphics.drawable.Drawable
import dev.grumb13.hinter.lib.KeepAliveConsumer
import java.util.concurrent.atomic.AtomicLong

/**
 * One app parked in the bubble. Its virtual display id lives in
 * MediaCore.virtualDisplayIds; [keepAlive] is the surface the display renders
 * into while the app is not shown in the panel (null while it is shown).
 */
class BubbleSession(
    val pkg: String,
    val label: String,
    val icon: Drawable,
    spec: DisplaySpec
) {
    /** Stable identity for orientation-lock evidence scoped to this session. */
    internal val sessionId: Long = nextSessionId.incrementAndGet()

    /** The app's display size and density; 1.7.0: turned by Orientation in the app's menu. */
    @Volatile
    var spec: DisplaySpec = spec

    var keepAlive: KeepAliveConsumer? = null

    /**
     * Set when the user adds the same app to the bubble again while this
     * session is still on its way to full screen: that move must then no
     * longer bring the app forward on the main screen (it would pull it out of
     * the new bubble). Read on the io thread.
     */
    @Volatile
    var superseded = false

    private companion object {
        val nextSessionId = AtomicLong()
    }
}
