package com.openwbd3.desktop

import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.game.HighScoreEntry
import com.openwbd3.core.game.Wbd3Engine
import com.openwbd3.core.game.openMovie
import com.openwbd3.core.game.readMovie
import com.openwbd3.core.media.Enhancements
import com.openwbd3.core.media.Picture
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.*
import java.util.Properties

/** Save file references only. Players can replace a moved file without losing scores. */
internal class Library(private val directory: Path) {
    private val file = directory.resolve("library.properties")
    private var data = Properties()

    init {
        if (Files.exists(file)) Files.newInputStream(file).use { data.load(it) }
    }

    fun path(game: GameVariant): Path? = data.getProperty(game.id)?.let { Path.of(it) }
    val muted get() = data.getProperty("muted").toBoolean()
    val enhancements get() = Enhancements(
        data.getProperty("hdTextures").toBoolean(),
        Picture.parse(data.getProperty("picture")),
        data.getProperty("hdSound").toBoolean(),
    )
    fun packPath(movieHash: String): Path? = data.getProperty("pack.$movieHash")?.let { Path.of(it) }
    val last get() = data.getProperty("last")
    fun scores(game: GameVariant) = (0..9).mapNotNull { i ->
        val name = data.getProperty("${game.id}.name.$i") ?: return@mapNotNull null
        val count = data.getProperty("${game.id}.score.$i")?.toIntOrNull() ?: return@mapNotNull null
        HighScoreEntry(name.take(16), count)
    }

    fun remember(game: GameVariant, path: Path) = update {
        setProperty(game.id, path.toAbsolutePath().normalize().toString())
        setProperty("last", game.id)
    }

    fun setMuted(value: Boolean) = update { setProperty("muted", value.toString()) }

    fun saveEnhancements(movieHash: String, options: Enhancements, pack: Path?) = update {
        setProperty("hdTextures", options.hdTextures.toString())
        setProperty("picture", options.picture.name)
        setProperty("hdSound", options.hdSound.toString())
        if (pack == null) remove("pack.$movieHash")
        else setProperty("pack.$movieHash", pack.toAbsolutePath().normalize().toString())
    }

    fun saveScores(game: GameVariant, scores: List<HighScoreEntry>) = update {
        for (i in 0..9) {
            remove("${game.id}.name.$i")
            remove("${game.id}.score.$i")
        }
        scores.take(10).forEachIndexed { i, entry ->
            setProperty("${game.id}.name.$i", entry.name)
            setProperty("${game.id}.score.$i", entry.score.toString())
        }
    }

    private fun update(change: Properties.() -> Unit) {
        val next = (data.clone() as Properties).apply(change)
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, ".library", ".tmp")
        try {
            Files.newOutputStream(temp).use { next.store(it, "OpenWaterballoonDrop") }
            try {
                Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, file, REPLACE_EXISTING)
            }
            data = next
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}

internal fun readGame(path: Path, expected: GameVariant? = null): Wbd3Engine {
    require(Files.isRegularFile(path)) { "File unavailable. Locate your .dcr again." }
    return openMovie(Files.newInputStream(path).use(::readMovie), expected)
}
