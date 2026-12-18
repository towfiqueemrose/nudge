package com.example.assistantmenu

import androidx.annotation.DrawableRes

/**
 * The tiles shown in the floating Assistant menu.
 * Keys are persisted in Prefs, so never rename them casually.
 */
enum class MenuAction(
    val key: String,
    val label: String,
    val shortLabel: String,
    @param:DrawableRes val iconRes: Int,
) {
    BACK("back", "Back", "Back", R.drawable.ic_back),
    HOME("home", "Home", "Home", R.drawable.ic_home),
    RECENTS("recents", "Recents", "Recents", R.drawable.ic_recents),
    NOTIFICATIONS("notifications", "Notifications", "Alerts", R.drawable.ic_notifications),
    QUICK_SETTINGS("quick_settings", "Quick settings", "Quick", R.drawable.ic_quick_settings),
    VOLUME_UP("volume_up", "Volume up", "Vol +", R.drawable.ic_volume_up),
    VOLUME_DOWN("volume_down", "Volume down", "Vol -", R.drawable.ic_volume_down),
    BRIGHTNESS("brightness", "Brightness", "Bright", R.drawable.ic_brightness),
    ROTATION("rotation", "Rotation lock", "Rotate", R.drawable.ic_rotation),
    SCREENSHOT("screenshot", "Screenshot", "Shot", R.drawable.ic_screenshot),
    POWER("power", "Power menu", "Power", R.drawable.ic_power),
    LOCK("lock", "Lock screen", "Lock", R.drawable.ic_lock),
    POINTER("pointer", "Mouse pointer", "Pointer", R.drawable.ic_pointer),
    ACCESSIBILITY("accessibility", "Assistant menu settings", "Settings", R.drawable.ic_accessibility),
    ;

    companion object {
        val DEFAULT_KEYS: Set<String> = entries.map { it.key }.toSet()

        fun fromKey(key: String): MenuAction? = entries.firstOrNull { it.key == key }

        /** Order used by both the menu panel and the settings screen. */
        fun ordered(keys: Set<String>): List<MenuAction> = entries.filter { it.key in keys }

        fun labels(keys: Set<String>): List<String> = ordered(keys).map { it.label }
    }
}
