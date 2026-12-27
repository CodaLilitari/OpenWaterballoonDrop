package com.openwbd3.desktop

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.game.HighScoreEntry
import com.openwbd3.core.game.Wbd3Engine
import com.openwbd3.core.game.openMovie
import com.openwbd3.core.game.readMovie
import com.openwbd3.core.media.Enhancements
import com.openwbd3.core.media.MediaState
import com.openwbd3.core.media.MovieSetup
import com.openwbd3.core.media.Picture
import com.openwbd3.core.media.SetupMode
import com.openwbd3.core.media.SetupResult
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.*
import java.util.Properties

internal data class PreparedSetup(val movie: Path, val assets: SetupResult, val media: MediaState)

/** Verified imports have a managed copy. Older links and unrecognized editions remain playable. */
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
    fun optionsFor(hash: String) = if (data.containsKey("picture.$hash")) Enhancements(
        data.getProperty("hdTextures.$hash").toBoolean(),
        Picture.parse(data.getProperty("picture.$hash")),
        data.getProperty("hdSound.$hash").toBoolean(),
    ) else enhancements

    fun packPath(movieHash: String): Path? = data.getProperty("pack.$movieHash")?.let { Path.of(it) }
    val last get() = data.getProperty("last")
    fun scores(game: GameVariant) = (0..9).mapNotNull { i ->
        val name = data.getProperty("${game.id}.name.$i") ?: return@mapNotNull null
        val count = data.getProperty("${game.id}.score.$i")?.toIntOrNull() ?: return@mapNotNull null
        HighScoreEntry(name.take(16), count)
    }

    fun installedHash(game: GameVariant): String? = data.getProperty("verified.${game.id}")

    private fun Properties.link(game: GameVariant, path: Path, hash: String?) {
        if (hash == null) remove("verified.${game.id}") else setProperty("verified.${game.id}", hash)
        setProperty(game.id, path.toAbsolutePath().normalize().toString())
        setProperty("last", game.id)
    }

    fun remember(game: GameVariant, path: Path, verifiedHash: String? = null) = update {
        link(game, path, verifiedHash)
    }

    /** Stage both archives and an exact copy of the bytes we verified. Commit preferences last. */
    fun prepareSetup(
        archive: DcrArchive, bytes: ByteArray, mode: SetupMode, progress: (String, Int) -> Unit,
    ): PreparedSetup {
        require(DcrArchive.computeSha256(bytes) == archive.sha256) { "The original file changed." }
        val setup = MovieSetup(directory.resolve("games").toFile(), ::decodeImage) { staged, target ->
            replace(staged.toPath(), target.toPath())
        }
        val assets = setup.build(archive, mode, progress)
        val media = MediaState.classic.change(archive, mode.options, assets.pack)
        val folder = assets.originals.parentFile.toPath()
        val movie = folder.resolve(archive.detectGameVariant().defaultFilename)
        val staged = Files.createTempFile(folder, "movie-", ".tmp")
        try {
            Files.write(staged, bytes)
            check(Files.readAllBytes(staged).contentEquals(bytes)) { "Could not verify the private copy." }
            replace(staged, movie)
        } finally {
            Files.deleteIfExists(staged)
        }
        return PreparedSetup(movie, assets, media)
    }

    fun rememberSetup(archive: DcrArchive, prepared: PreparedSetup) = update {
        link(archive.detectGameVariant(), prepared.movie, archive.sha256)
        select(archive.sha256, prepared.media.options, prepared.assets.hdFile?.toPath())
    }

    fun setMuted(value: Boolean) = update { setProperty("muted", value.toString()) }

    fun saveEnhancements(movieHash: String, options: Enhancements, pack: Path?) = update {
        select(movieHash, options, pack)
    }

    private fun Properties.select(movieHash: String, options: Enhancements, pack: Path?) {
        setProperty("hdTextures.$movieHash", options.hdTextures.toString())
        setProperty("picture.$movieHash", options.picture.name)
        setProperty("hdSound.$movieHash", options.hdSound.toString())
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

    private fun replace(staged: Path, target: Path) {
        try {
            Files.move(staged, target, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(staged, target, REPLACE_EXISTING)
        }
    }

    private fun update(change: Properties.() -> Unit) {
        val next = (data.clone() as Properties).apply(change)
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, ".library", ".tmp")
        try {
            Files.newOutputStream(temp).use { next.store(it, "OpenWaterballoonDrop") }
            replace(temp, file)
            data = next
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}

internal fun readSource(path: Path): ByteArray {
    require(Files.isRegularFile(path)) { "File unavailable. Locate your .dcr again." }
    return Files.newInputStream(path).use(::readMovie)
}

internal fun readGame(path: Path, expected: GameVariant? = null): Wbd3Engine =
    openMovie(readSource(path), expected)
