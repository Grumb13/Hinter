package dev.grumb13.hinter

import java.util.Locale

/**
 * 1.7.0: the tips on the Status screen for this phone's maker. Phone makers stop
 * background apps in their own ways; these are the settings that keep Hinter and
 * Shizuku running there. The general tips apply to every phone. Pure, so tested.
 */
object PhoneTips {

    enum class Brand(val label: String) {
        SAMSUNG("Samsung"),
        XIAOMI("Xiaomi"),
        OPPO("OPPO, OnePlus and realme")
    }

    /** [manufacturer] is Build.MANUFACTURER; Redmi and POCO phones report Xiaomi. */
    fun brandOf(manufacturer: String?): Brand? = when (manufacturer?.trim()?.lowercase(Locale.ROOT)) {
        "samsung" -> Brand.SAMSUNG
        "xiaomi", "redmi", "poco" -> Brand.XIAOMI
        "oppo", "oneplus", "realme" -> Brand.OPPO
        else -> null
    }

    /** String ids, the maker's own tips first, then the ones for every phone. */
    fun tips(brand: Brand?): List<Int> = when (brand) {
        Brand.SAMSUNG -> listOf(R.string.tips_samsung_sleep, R.string.tips_samsung_games, R.string.tips_samsung_edge)
        Brand.XIAOMI -> listOf(R.string.tips_xiaomi_autostart, R.string.tips_xiaomi_popups)
        Brand.OPPO -> listOf(R.string.tips_oppo_background, R.string.tips_oppo_lock)
        null -> emptyList()
    } + listOf(R.string.tips_all_battery, R.string.tips_all_shizuku)
}
