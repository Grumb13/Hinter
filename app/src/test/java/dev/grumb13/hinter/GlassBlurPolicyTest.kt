package dev.grumb13.hinter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class GlassBlurPolicyTest {
    @Test
    fun api29UsesStaticGlassEvenWhenBlurIsReportedEnabled() {
        assertMode("STATIC", apiLevel = 29, crossWindowBlurEnabled = true)
    }

    @Test
    fun api30UsesStaticGlassEvenWhenBlurIsReportedEnabled() {
        assertMode("STATIC", apiLevel = 30, crossWindowBlurEnabled = true)
    }

    @Test
    fun api31UsesStaticGlassWhenSystemBlurIsDisabled() {
        assertMode("STATIC", apiLevel = 31, crossWindowBlurEnabled = false)
    }

    @Test
    fun api31UsesLiveBlurWhenSystemBlurIsEnabled() {
        assertMode("LIVE", apiLevel = 31, crossWindowBlurEnabled = true)
    }

    private fun assertMode(expected: String, apiLevel: Int, crossWindowBlurEnabled: Boolean) {
        val policyClass = runCatching {
            Class.forName("dev.grumb13.hinter.GlassBlurPolicy")
        }.getOrNull()
        assertNotNull("GlassBlurPolicy must be implemented", policyClass)
        val instance = policyClass!!.getField("INSTANCE").get(null)
        val method = policyClass.getMethod(
            "mode",
            Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType
        )
        val actual = runCatching {
            (method.invoke(instance, apiLevel, crossWindowBlurEnabled) as? Enum<*>)?.name
        }.getOrNull()
        assertNotNull("GlassBlurPolicy.mode must return a blur mode", actual)
        assertEquals(expected, actual)
    }
}
