package com.openwbd3.app

import android.content.Context
import com.openwbd3.core.game.HighScoreEntry

class LocalHighScores(context: Context) {
    private val prefs = context.getSharedPreferences("openwbd3_high_scores", Context.MODE_PRIVATE)

    fun load(gameId: String = "wbd3"): List<HighScoreEntry> {
        val scopedKey = "$KEY_PREFIX$gameId"
        val raw = prefs.getString(scopedKey, null)
            ?: if (gameId == "wbd3") prefs.getString(KEY_LEGACY_WBD3, "") else ""
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split("\n").mapNotNull { line ->
            val sep = line.lastIndexOf('\t')
            if (sep <= 0) return@mapNotNull null
            val name = line.substring(0, sep)
            val score = line.substring(sep + 1).toIntOrNull() ?: return@mapNotNull null
            HighScoreEntry(name, score)
        }.sortedByDescending { it.score }.take(10)
    }

    fun save(gameId: String, entries: List<HighScoreEntry>) {
        val serialized = entries.sortedByDescending { it.score }.take(10)
            .joinToString("\n") { "${it.name.replace('\t', ' ').replace('\n', ' ')}\t${it.score}" }
        prefs.edit().putString("$KEY_PREFIX$gameId", serialized).apply()
    }

    var lastPlayerName: String
        get() = prefs.getString(KEY_LAST_NAME, "JOE").orEmpty().ifBlank { "JOE" }
        set(value) {
            prefs.edit().putString(KEY_LAST_NAME, value.trim().ifBlank { "JOE" }).apply()
        }

    companion object {
        private const val KEY_LEGACY_WBD3 = "entries_v1"
        private const val KEY_PREFIX = "entries_v2_"
        private const val KEY_LAST_NAME = "last_player_name"
    }
}
