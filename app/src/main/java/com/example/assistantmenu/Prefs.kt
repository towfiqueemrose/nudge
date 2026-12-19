package com.example.assistantmenu

import android.content.Context

/** Small SharedPreferences wrapper for the menu settings. */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean(KEY_ENABLED, true)
        set(value) = sp.edit().putBoolean(KEY_ENABLED, value).apply()

    var selectedKeys: Set<String>
        get() {
            val stored = sp.getString(KEY_SELECTED, null)
                ?.split(KEY_SEPARATOR)
                ?.map { if (it == "volume_up" || it == "volume_down") "volume" else it }
                ?.filter { it.isNotBlank() && MenuAction.fromKey(it) != null }
                ?.toSet()
                ?.ifEmpty { MenuAction.DEFAULT_KEYS }
                ?: MenuAction.DEFAULT_KEYS
            // Older installs had two volume tiles and no sound-mode tile.
            return if (stored.any { it == "volume" }) stored + "ringer" else stored
        }
        set(value) = sp.edit().putString(KEY_SELECTED, value.joinToString(KEY_SEPARATOR)).apply()

    var tileOrder: List<String>
        get() {
            val saved = sp.getString(KEY_ORDER, null)
                ?.split(KEY_SEPARATOR)
                ?.map { if (it == "volume_up" || it == "volume_down") "volume" else it }
                ?.filter { it.isNotBlank() && MenuAction.fromKey(it) != null }
                ?.distinct()
                ?: emptyList()
            val all = MenuAction.entries.map { it.key }
            val merged = (saved + all).distinct()
            return merged
        }
        set(value) {
            val all = MenuAction.entries.map { it.key }
            val normalized = (value.filter { MenuAction.fromKey(it) != null } + all).distinct()
            sp.edit().putString(KEY_ORDER, normalized.joinToString(KEY_SEPARATOR)).apply()
        }

    var opacity: Int
        get() = sp.getInt(KEY_OPACITY, 85).coerceIn(MIN_OPACITY, MAX_OPACITY)
        set(value) = sp.edit().putInt(KEY_OPACITY, value.coerceIn(MIN_OPACITY, MAX_OPACITY)).apply()

    var buttonSizeDp: Int
        get() = sp.getInt(KEY_SIZE, 52).coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)
        set(value) = sp.edit().putInt(KEY_SIZE, value.coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)).apply()

    var buttonX: Int
        get() = sp.getInt(KEY_X, -1)
        set(value) = sp.edit().putInt(KEY_X, value).apply()

    var buttonY: Int
        get() = sp.getInt(KEY_Y, -1)
        set(value) = sp.edit().putInt(KEY_Y, value).apply()


    fun isSelected(key: String): Boolean = key in selectedKeys

    fun setSelected(key: String, selected: Boolean) {
        val current = selectedKeys.toMutableSet()
        if (selected) current.add(key) else current.remove(key)
        selectedKeys = current
    }

    fun moveTile(key: String, delta: Int): List<String> {
        val order = tileOrder.toMutableList()
        val from = order.indexOf(key)
        if (from == -1) return order
        val to = (from + delta).coerceIn(0, order.lastIndex)
        if (from == to) return order
        order.removeAt(from)
        order.add(to, key)
        tileOrder = order
        return order
    }

    fun orderedSelectedActions(): List<MenuAction> {
        val selected = selectedKeys
        return tileOrder.mapNotNull { key -> MenuAction.fromKey(key)?.takeIf { key in selected } }
    }

    fun resetPosition() {
        sp.edit().remove(KEY_X).remove(KEY_Y).apply()
    }

    fun resetTileOrder() {
        sp.edit().remove(KEY_ORDER).apply()
    }

    fun resetButtonSettings() {
        sp.edit()
            .remove(KEY_X).remove(KEY_Y)
            .remove(KEY_SIZE).remove(KEY_OPACITY)
            .remove(KEY_ORDER)
            .apply()
    }

    fun registerListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        private const val PREFS_NAME = "assistant_menu_prefs"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_SELECTED = "selected_keys"
        private const val KEY_OPACITY = "opacity"
        private const val KEY_SIZE = "button_size_dp"
        private const val KEY_X = "button_x"
        private const val KEY_Y = "button_y"
        private const val KEY_ORDER = "tile_order"
        private const val KEY_SEPARATOR = ","

        const val MIN_OPACITY = 30
        const val MAX_OPACITY = 100
        const val MIN_SIZE_DP = 36
        const val MAX_SIZE_DP = 72
    }
}
