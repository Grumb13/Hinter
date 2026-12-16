package dev.grumb13.hinter

internal enum class GlassBlurMode {
    LIVE,
    STATIC,
}

internal object GlassBlurPolicy {
    fun mode(apiLevel: Int, crossWindowBlurEnabled: Boolean): GlassBlurMode =
        if (apiLevel >= 31 && crossWindowBlurEnabled) GlassBlurMode.LIVE else GlassBlurMode.STATIC
}
