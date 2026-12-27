package com.openwbd3.core.media

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import java.util.Properties

/** Data only. Recipes are read from bundled resources, never from a selected document or ZIP. */
class HdRecipe private constructor(val game: GameVariant, private val fields: Properties) {
    val version = fields.getProperty("version").toInt()
    val hash: String = fields.getProperty("movie.sha256")
    val size = fields.getProperty("movie.bytes").toInt()
    private val bitmaps = fields.getProperty("count.bitmap").toInt()
    private val masks = fields.getProperty("count.rte2").toInt()
    private val gifs = fields.getProperty("count.gif").toInt()
    val sounds = fields.getProperty("count.sound").toInt()
    internal val dithered = fields.getProperty("bitmap.dedither")?.split(',')?.map { it.toInt() }?.toSet().orEmpty()
    val images = bitmaps + masks + gifs
    val textures = images + bitmaps // transparent and opaque ink for each bitmap
    internal val folder = "${game.id}-v$version-$hash"

    init {
        require(version == 1 && fields.getProperty("game") == game.id &&
            hash in DcrArchive.KNOWN_RETAIL_HASHES && size > 0 &&
            bitmaps > 0 && masks >= 0 && gifs >= 0 && sounds > 0 &&
            fields.getProperty("bitmap") == "edge2x-both-inks" &&
            fields.getProperty("rte2") == "coverage2x" &&
            fields.getProperty("gif") == "edge2x" &&
            fields.getProperty("sound") == "sinc64-air-48000-s16") {
            "Unsupported setup recipe for ${game.displayName}."
        }
    }

    internal fun verify(archive: DcrArchive) {
        require(archive.size == size && archive.sha256 == hash && archive.detectGameVariant() == game) {
            "This recipe requires the original ${game.defaultFilename}."
        }
        check(archive.bitmaps.size == bitmaps && archive.richTexts.size == masks &&
            archive.embeddedGifs.size == gifs && archive.sounds.values.count { !it.isPlaceholder } == sounds &&
            archive.bitmaps.keys.containsAll(dithered)) {
            "The extracted asset counts disagree with the recipe. No pack was saved."
        }
    }

    companion object {
        fun bundled(game: GameVariant): HdRecipe {
            val resource = "/hd/${game.id}.properties"
            val fields = Properties()
            checkNotNull(HdRecipe::class.java.getResourceAsStream(resource)) {
                "Missing setup recipe for ${game.displayName}."
            }.use { fields.load(it) }
            return HdRecipe(game, fields)
        }

        fun forMovie(archive: DcrArchive): HdRecipe =
            bundled(archive.detectGameVariant()).also { it.verify(archive) }
    }
}

enum class SetupMode(val options: Enhancements) {
    CLASSIC(Enhancements()),
    HD(Enhancements(hdTextures = true, picture = Picture.SMOOTH, hdSound = true)),
}
