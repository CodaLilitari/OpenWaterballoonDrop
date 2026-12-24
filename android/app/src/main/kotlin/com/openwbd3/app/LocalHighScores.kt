package com.openwbd3.app

import android.content.Context
import com.openwbd3.core.game.HighScoreEntry

class LocalHighScores(context: Context) {
    private val prefs = context.getSharedPreferences("openwbd3_high_scores", Context.MODE_PRIVATE)

    fun load(): List<HighScoreEntry> {
        val raw = prefs.getString(KEY_ENTRIES, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").mapNotNull { line ->
            val sep = line.lastIndexOf('\t')
            if (sep <= 0) return@mapNotNull null
            val name = line.substring(0, sep)
            val score = line.substring(sep + 1).toIntOrNull() ?: return@mapNotNull null
            HighScoreEntry(name, score)
        }.sortedByDescending { it.score }.take(10)
    }

    fun save(entries: List<HighScoreEntry>) {
        val serialized = entries.sortedByDescending { it.score }.take(10)
            .joinToString("\n") { "${it.name.replace('\t', ' ').replace('\n', ' ')}\t${it.score}" }
        prefs.edit().putString(KEY_ENTRIES, serialized).apply()
    }

    var lastPlayerName: String
        get() = prefs.getString(KEY_LAST_NAME, "JOE").orEmpty().ifBlank { "JOE" }
        set(value) {
            prefs.edit().putString(KEY_LAST_NAME, value.trim().ifBlank { "JOE" }).apply()
        }

    companion object {
        private const val KEY_ENTRIES = "entries_v1"
        private const val KEY_LAST_NAME = "last_player_name"
    }
}
