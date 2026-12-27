package com.openwbd3.app

import android.content.Context
import com.openwbd3.core.media.Enhancements
import com.openwbd3.core.media.Picture

internal enum class PackSource { RECIPE, CUSTOM, NONE }

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("openwbd3_settings", Context.MODE_PRIVATE)

    var enhancements: Enhancements
        get() = Enhancements(
            prefs.getBoolean("hd_textures", false),
            Picture.parse(prefs.getString("picture", null)),
            prefs.getBoolean("hd_sound", false),
        )
        set(value) = prefs.edit()
            .putBoolean("hd_textures", value.hdTextures)
            .putString("picture", value.picture.name)
            .putBoolean("hd_sound", value.hdSound)
            .apply()

    internal fun optionsFor(hash: String) =
        if (prefs.contains("picture.$hash")) Enhancements(
            prefs.getBoolean("hd_textures.$hash", false),
            Picture.parse(prefs.getString("picture.$hash", null)),
            prefs.getBoolean("hd_sound.$hash", false),
        ) else enhancements

    internal fun installedHash(id: String): String? = prefs.getString("verified.$id", null)

    internal fun bindMovie(id: String, verifiedHash: String?) =
        prefs.edit().putString("verified.$id", verifiedHash).apply()

    internal fun source(hash: String) =
        PackSource.entries.firstOrNull { it.name == prefs.getString("pack.$hash", null) } ?: PackSource.CUSTOM

    internal fun remember(hash: String, options: Enhancements, source: PackSource) {
        prefs.edit()
            .putBoolean("hd_textures.$hash", options.hdTextures)
            .putString("picture.$hash", options.picture.name)
            .putBoolean("hd_sound.$hash", options.hdSound)
            .putString("pack.$hash", source.name)
            .apply()
        enhancements = options
    }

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

    /** Last active game variant id ("wbd1" through "wbd4"). */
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
