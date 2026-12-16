package dev.grumb13.hinter.bubble

/**
 * Lab7: the pure decisions around the curtain ([Curtain]), kept free of
 * Android so they can be tested on the JVM.
 */
object CurtainPlan {
    /** Whether an add uses the curtain, and why (for the log). */
    data class Use(val curtain: Boolean, val why: String)

    /**
     * The curtain is only for the app that is in front of the main screen
     * (only its move shows Android's transition over our overlay), with its
     * picture at hand (the curtain shows it) in the screen's own shape (a
     * landscape app would turn the main screen), and one at a time.
     */
    fun use(wasInFront: Boolean, hasPicture: Boolean, screenShape: Boolean, alreadyOpen: Boolean): Use = when {
        !wasInFront -> Use(false, "the app was not in front")
        !hasPicture -> Use(false, "no picture of the app")
        !screenShape -> Use(false, "the app is not in the screen's shape")
        alreadyOpen -> Use(false, "a curtain is already open")
        else -> Use(true, "the app was in front")
    }

    /** The first of several callers to [take] wins; every later one gets false. */
    class Once {
        var taken = false
            private set

        fun take(): Boolean {
            if (taken) return false
            taken = true
            return true
        }
    }
}
