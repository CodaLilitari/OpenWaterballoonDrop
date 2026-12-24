package com.openwbd3.app

import android.content.Context

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("openwbd3_settings", Context.MODE_PRIVATE)

    var dragMode: Boolean
        get() = prefs.getBoolean(KEY_DRAG_MODE, false)
        set(v) = prefs.edit().putBoolean(KEY_DRAG_MODE, v).apply()

    var muted: Boolean
        get() = prefs.getBoolean(KEY_MUTED, false)
        set(v) = prefs.edit().putBoolean(KEY_MUTED, v).apply()

    var hapticsEnabled: Boolean
        get() = prefs.getBoolean(KEY_HAPTICS, true)
        set(v) = prefs.edit().putBoolean(KEY_HAPTICS, v).apply()

    /** Button scale preset: 0 = Small (0.82x), 1 = Normal (1.0x), 2 = Large (1.22x). */
    var buttonSizePreset: Int
        get() = prefs.getInt(KEY_BTN_SIZE, 1).coerceIn(0, 2)
        set(v) = prefs.edit().putInt(KEY_BTN_SIZE, v.coerceIn(0, 2)).apply()

    /** Button opacity preset: 0 = Subtle (38%), 1 = Normal (62%), 2 = Solid (86%). */
    var buttonOpacityPreset: Int
        get() = prefs.getInt(KEY_BTN_OPACITY, 1).coerceIn(0, 2)
        set(v) = prefs.edit().putInt(KEY_BTN_OPACITY, v.coerceIn(0, 2)).apply()

    /** Last active game variant id ("wbd2", "wbd3", or "wbd4"). */
    var lastGameId: String?
        get() = prefs.getString(KEY_LAST_GAME_ID, null)
        set(v) = prefs.edit().putString(KEY_LAST_GAME_ID, v).apply()

    val buttonScaleFactor: Float
        get() = when (buttonSizePreset) {
            0 -> 0.82f
            2 -> 1.22f
            else -> 1.0f
        }

    val buttonIdleAlpha: Int
        get() = when (buttonOpacityPreset) {
            0 -> 96
            2 -> 220
            else -> 158
        }

    companion object {
        private const val KEY_DRAG_MODE = "drag_mode"
        private const val KEY_MUTED = "muted"
        private const val KEY_HAPTICS = "haptics"
        private const val KEY_BTN_SIZE = "btn_size_preset"
        private const val KEY_BTN_OPACITY = "btn_opacity_preset"
        private const val KEY_LAST_GAME_ID = "last_game_id"
    }
}
