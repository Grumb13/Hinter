package dev.grumb13.hinter.services

/**
 * 1.7.0: how often [ExtendService] binds RootService again by itself after the
 * helper process went away or stopped answering (review: Samsung left the bubble
 * without an engine until the next tile tap). A few one-shot waits, never a
 * repeating timer; a successful connect gives the budget back.
 */
internal class RebindBudget(private val waitsMs: LongArray = longArrayOf(2_000L, 10_000L, 30_000L)) {
    private var used = 0

    /** The wait before the next automatic bind, or null when the budget is spent. */
    fun next(): Long? = waitsMs.getOrNull(used)?.also { used++ }

    fun reset() {
        used = 0
    }
}
