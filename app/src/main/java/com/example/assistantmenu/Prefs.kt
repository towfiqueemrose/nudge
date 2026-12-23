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

    // Screen size at the time buttonX/buttonY were saved (for rotation remap).
    var buttonScreenW: Int
        get() = sp.getInt(KEY_BTN_SCREEN_W, -1)
        set(value) = sp.edit().putInt(KEY_BTN_SCREEN_W, value).apply()

    var buttonScreenH: Int
        get() = sp.getInt(KEY_BTN_SCREEN_H, -1)
        set(value) = sp.edit().putInt(KEY_BTN_SCREEN_H, value).apply()

    // "floating" (default) or "edge"
    var buttonStyle: String
        get() = sp.getString(KEY_BUTTON_STYLE, STYLE_FLOATING)?.takeIf { it == STYLE_FLOATING || it == STYLE_EDGE } ?: STYLE_FLOATING
        set(value) = sp.edit().putString(KEY_BUTTON_STYLE, if (value == STYLE_EDGE) STYLE_EDGE else STYLE_FLOATING).apply()

    // "left" or "right" (default)
    var edgeSide: String
        get() = sp.getString(KEY_EDGE_SIDE, EDGE_RIGHT)?.takeIf { it == EDGE_LEFT || it == EDGE_RIGHT } ?: EDGE_RIGHT
        set(value) = sp.edit().putString(KEY_EDGE_SIDE, if (value == EDGE_LEFT) EDGE_LEFT else EDGE_RIGHT).apply()

    // Vertical offset for edge handle in px; -1 = auto.
    var edgeY: Int
        get() = sp.getInt(KEY_EDGE_Y, -1)
        set(value) = sp.edit().putInt(KEY_EDGE_Y, value).apply()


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
        sp.edit().remove(KEY_X).remove(KEY_Y).remove(KEY_BTN_SCREEN_W).remove(KEY_BTN_SCREEN_H).apply()
    }

    fun resetTileOrder() {
        sp.edit().remove(KEY_ORDER).apply()
    }

    var savedRingVolume: Int
        get() = sp.getInt(KEY_RING_VOLUME, -1)
        set(value) = sp.edit().putInt(KEY_RING_VOLUME, value).apply()

    var savedNotificationVolume: Int
        get() = sp.getInt(KEY_NOTIF_VOLUME, -1)
        set(value) = sp.edit().putInt(KEY_NOTIF_VOLUME, value).apply()

    // 2=general,1=vibrate,0=mute (matches AudioManager constants for convenience)
    var soundMode: Int
        get() = sp.getInt(KEY_SOUND_MODE, 2)
        set(value) = sp.edit().putInt(KEY_SOUND_MODE, value).apply()

    // Popup size as percent (100 = default). Affects tile grid and page controls.
    var popupSizePercent: Int
        get() = sp.getInt(KEY_POPUP_SIZE, 90).coerceIn(MIN_POPUP_SIZE, MAX_POPUP_SIZE)
        set(value) = sp.edit().putInt(KEY_POPUP_SIZE, value.coerceIn(MIN_POPUP_SIZE, MAX_POPUP_SIZE)).apply()

    // App-controlled appearance for popup/button/edge: "dark" or "light".
    var menuTheme: String
        get() = sp.getString(KEY_MENU_THEME, THEME_DARK)?.takeIf { it == THEME_LIGHT } ?: THEME_DARK
        set(value) = sp.edit().putString(KEY_MENU_THEME, if (value == THEME_LIGHT) THEME_LIGHT else THEME_DARK).apply()

    // Popup icon/accent color.
    var iconColor: String
        get() = sp.getString(KEY_ICON_COLOR, ICON_BLUE)?.takeIf { it in ICON_COLORS } ?: ICON_BLUE
        set(value) = sp.edit().putString(KEY_ICON_COLOR, if (value in ICON_COLORS) value else ICON_BLUE).apply()

    // Keeps the one-click permission chain alive across settings screens.
    var guidedSetupActive: Boolean
        get() = sp.getBoolean(KEY_GUIDED_SETUP, false)
        set(value) = sp.edit().putBoolean(KEY_GUIDED_SETUP, value).apply()

    var pendingPermissionKey: String
        get() = sp.getString(KEY_PENDING_PERMISSION, "") ?: ""
        set(value) = sp.edit().putString(KEY_PENDING_PERMISSION, value).apply()

    fun resetButtonSettings() {
        sp.edit()
            .remove(KEY_X).remove(KEY_Y)
            .remove(KEY_BTN_SCREEN_W).remove(KEY_BTN_SCREEN_H)
            .remove(KEY_SIZE).remove(KEY_OPACITY)
            .remove(KEY_POPUP_SIZE)
            .remove(KEY_MENU_THEME)
            .remove(KEY_ICON_COLOR)
            .remove(KEY_ORDER)
            .remove(KEY_EDGE_Y)
            .remove(KEY_EDGE_SIDE)
            // Keep button_style: user explicitly chose it.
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
        private const val KEY_BTN_SCREEN_W = "button_screen_w"
        private const val KEY_BTN_SCREEN_H = "button_screen_h"
        private const val KEY_ORDER = "tile_order"
        private const val KEY_RING_VOLUME = "ring_volume"
        private const val KEY_NOTIF_VOLUME = "notif_volume"
        private const val KEY_SOUND_MODE = "sound_mode"
        private const val KEY_POPUP_SIZE = "popup_size"
        private const val KEY_MENU_THEME = "menu_theme"
        private const val KEY_ICON_COLOR = "icon_color"
        private const val KEY_GUIDED_SETUP = "guided_setup_active"
        private const val KEY_PENDING_PERMISSION = "pending_permission_key"
        private const val KEY_BUTTON_STYLE = "button_style"
        private const val KEY_EDGE_SIDE = "edge_side"
        private const val KEY_EDGE_Y = "edge_y"
        private const val KEY_SEPARATOR = ","

        const val STYLE_FLOATING = "floating"
        const val STYLE_EDGE = "edge"
        const val EDGE_LEFT = "left"
        const val EDGE_RIGHT = "right"

        const val MIN_OPACITY = 30
        const val MAX_OPACITY = 100
        const val MIN_SIZE_DP = 36
        const val MAX_SIZE_DP = 72
        const val MIN_POPUP_SIZE = 80
        const val MAX_POPUP_SIZE = 120

        const val THEME_DARK = "dark"
        const val THEME_LIGHT = "light"

        const val ICON_BLUE = "blue"
        const val ICON_WHITE = "white"
        const val ICON_BLACK = "black"
        const val ICON_GREEN = "green"
        const val ICON_ORANGE = "orange"
        const val ICON_PURPLE = "purple"
        val ICON_COLORS = setOf(ICON_BLUE, ICON_WHITE, ICON_BLACK, ICON_GREEN, ICON_ORANGE, ICON_PURPLE)
    }
}
