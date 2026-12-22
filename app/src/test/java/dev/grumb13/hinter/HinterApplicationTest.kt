package dev.grumb13.hinter

import org.junit.Assert.assertEquals
import org.junit.Test

class HinterApplicationTest {
    @Test fun startupContinuesAfterRefusalOrUnavailableLibrary() {
        val warnings = mutableListOf<String>()
        fun attempt(block: () -> Boolean) = tryHiddenApiSetup(block) { warnings.add(it) }
        attempt { true }
        assertEquals(0, warnings.size)
        attempt { false }
        attempt { throw SecurityException("private detail") }
        attempt { throw NoClassDefFoundError("missing dependency") }
        assertEquals(listOf("refused", "SecurityException", "NoClassDefFoundError"), warnings)
    }

    @Test(expected = OutOfMemoryError::class)
    fun fatalVmErrorsAreNotMasked() {
        tryHiddenApiSetup({ throw OutOfMemoryError() }) { }
    }
}
