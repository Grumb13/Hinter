package dev.grumb13.hinter.lib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LogFileStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun appendReadOrderAndSameMsCollision() {
        val store = LogFileStore(tmp.newFolder("logs"))
        val t = 1_800_000_000_000L
        store.append(Logging.Level.INFO, "Session", "first", nowMs = t)
        store.append(Logging.Level.DEBUG, "Session", "second\nline\twith\\slash", nowMs = t)
        store.append(Logging.Level.ERROR, null, "third", nowMs = t + 500)

        val asc = store.readSince(t - 1000, descendingOrder = false)
        assertEquals(3, asc.size)
        val values = asc.values.toList()
        assertEquals("[Session] first\n", values[0])
        assertEquals("[Session] second\nline\twith\\slash\n", values[1])
        assertEquals("third\n", values[2])

        val desc = store.readSince(t - 1000, descendingOrder = true)
        assertEquals(values.reversed(), desc.values.toList())
    }

    @Test
    fun rotatesWhenMaxFileSizeExceededAndStillReadsBothFiles() {
        val dir = tmp.newFolder("logs_rot")
        val store = LogFileStore(dir, maxFileBytes = 200L)
        val base = 1_800_000_000_000L
        for (i in 1..15) {
            store.append(Logging.Level.INFO, "Tag", "message-number-$i-padding-text", nowMs = base + i * 100L)
        }
        assertTrue("rotated backup file should exist", File(dir, "app.log.1").exists())
        val entries = store.readSince(base, descendingOrder = false)
        assertTrue("should retain recent entries across rotation", entries.size >= 5)
        assertTrue(entries.values.last().contains("message-number-15"))
    }

    @Test
    fun clearOlderThanDropsOnlyExpiredEntries() {
        val dir = tmp.newFolder("logs_clear")
        val store = LogFileStore(dir)
        val dayMs = 24L * 60L * 60L * 1000L
        val now = 1_800_000_000_000L
        store.append(Logging.Level.INFO, "Old", "stale", nowMs = now - 5 * dayMs)
        store.append(Logging.Level.INFO, "New", "fresh", nowMs = now - 1000L)

        store.clearOlderThan(Logging.cutoffFor(now, 2))
        val remaining = store.readSince(0L, descendingOrder = false)
        assertEquals(1, remaining.size)
        assertEquals("[New] fresh\n", remaining.values.single())
        assertFalse(File(dir, "app.log.1").exists())
    }

    @Test
    fun repeatedClearOlderThanNeverExceedsTwoTimesMaxFileSize() {
        val dir = tmp.newFolder("logs_bounded_clear")
        val maxBytes = 200L
        val store = LogFileStore(dir, maxFileBytes = maxBytes)
        val base = 1_800_000_000_000L
        var ts = base
        repeat(4) { round ->
            repeat(12) { i ->
                ts += 10L
                store.append(Logging.Level.INFO, "R$round", "payload-line-$i-abcdef", nowMs = ts)
            }
            store.clearOlderThan(base - 10_000L)
            val currentLen = File(dir, "app.log").takeIf { it.exists() }?.length() ?: 0L
            val backupLen = File(dir, "app.log.1").takeIf { it.exists() }?.length() ?: 0L
            assertTrue("current file exceeded maxBytes ($currentLen)", currentLen <= maxBytes + 80)
            assertTrue("backup file exceeded maxBytes ($backupLen)", backupLen <= maxBytes + 80)
            assertTrue("total exceeded 2*maxBytes (${currentLen + backupLen})", currentLen + backupLen <= maxBytes * 2 + 80)
        }
    }
}
