package dev.grumb13.hinter

/** The stable destinations hosted by the main activity's bottom navigation. */
internal enum class MainDestination(val menuId: Int, val fragmentTag: String) {
    STATUS(R.id.nav_status, "tab_status"),
    APPEARANCE(R.id.nav_appearance, "tab_appearance"),
    SETTINGS(R.id.nav_settings, "tab_settings");

    companion object {
        fun fromMenuId(menuId: Int): MainDestination? = entries.firstOrNull { it.menuId == menuId }

        fun restore(savedMenuId: Int?): MainDestination =
            savedMenuId?.let(::fromMenuId) ?: STATUS
    }
}
