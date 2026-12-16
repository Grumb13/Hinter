package dev.grumb13.hinter.bubble

/**
 * The apps in the bubble, in row order: newest first, stable while the user
 * switches between them (the row must not jump). At most [MAX] entries.
 *
 * Pure Kotlin so the ordering rules are unit-testable on the JVM.
 */
class SessionRegistry<T>(private val keyOf: (T) -> String) {

    private val items = ArrayList<T>()

    /** Package shown in the panel most recently; reopened on the next expand. */
    var lastShown: String? = null
        private set

    val size: Int get() = items.size
    val isEmpty: Boolean get() = items.isEmpty()
    val isFull: Boolean get() = items.size >= MAX

    /** Row order: newest first. A copy, safe to iterate while the registry changes. */
    fun ordered(): List<T> = items.toList()

    fun get(key: String): T? = items.firstOrNull { keyOf(it) == key }

    fun contains(key: String): Boolean = get(key) != null

    /** Adds [item] at the front. Returns false (and changes nothing) when full or already present. */
    fun add(item: T): Boolean {
        if (isFull || contains(keyOf(item))) return false
        items.add(0, item)
        return true
    }

    fun remove(key: String): T? {
        val i = items.indexOfFirst { keyOf(it) == key }
        if (i < 0) return null
        val removed = items.removeAt(i)
        if (lastShown == key) lastShown = null
        return removed
    }

    /** Records that [key] is now shown. Does NOT reorder the row. */
    fun markShown(key: String) {
        if (contains(key)) lastShown = key
    }

    /** The app to reopen or send out: the last shown one, else the newest. */
    fun mostRecent(): T? = lastShown?.let { get(it) } ?: items.firstOrNull()

    fun clear() {
        items.clear()
        lastShown = null
    }

    companion object {
        const val MAX = 3
    }
}
