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
    VOLUME("volume", "Volume", "Vol", R.drawable.ic_volume_up),
    RINGER("ringer", "Sound mode", "Sound", R.drawable.ic_ringer),
    BRIGHTNESS("brightness", "Brightness", "Bright", R.drawable.ic_brightness),
    ROTATION("rotation", "Rotation lock", "Rotate", R.drawable.ic_rotation),
    SCREENSHOT("screenshot", "Screenshot", "Shot", R.drawable.ic_screenshot),
    POWER("power", "Power menu", "Power", R.drawable.ic_power),
    LOCK("lock", "Lock screen", "Lock", R.drawable.ic_lock),
    MAGNIFIER("magnifier", "Magnifier", "Magnify", R.drawable.ic_magnifier),
    SETTINGS("settings", "Assistant menu settings", "Settings", R.drawable.ic_settings);

    companion object {
        val DEFAULT_KEYS: Set<String> = setOf(
            BACK, HOME, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, VOLUME, RINGER,
            BRIGHTNESS, ROTATION, SCREENSHOT, POWER, LOCK, MAGNIFIER, SETTINGS,
        ).map { it.key }.toSet()

        fun fromKey(key: String): MenuAction? = entries.firstOrNull { it.key == key }

        fun ordered(selected: Set<String>): List<MenuAction> = entries.filter { it.key in selected }

        fun orderedBy(order: List<String>, selected: Set<String>): List<MenuAction> {
            val byKey = entries.associateBy { it.key }
            val seen = linkedSetOf<String>()
            order.forEach { if (it in selected && byKey.containsKey(it)) seen += it }
            entries.forEach { if (it.key in selected) seen += it.key }
            return seen.mapNotNull { byKey[it] }
        }

        fun labels(selected: Set<String>): List<String> = ordered(selected).map { it.label }
    }
}
