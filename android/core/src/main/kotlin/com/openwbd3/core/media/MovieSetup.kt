package com.openwbd3.core.media

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.DecodedImage
import com.openwbd3.core.game.RenderSprite
import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class SetupResult(val originals: File, val hdFile: File?, val pack: HdPack?)

/**
 * Runs on the import worker. Each entry is derived directly from this verified archive.
 * Neither ZIP is a movie substitute. The game still opens and checks its local DCR on every launch.
 */
class MovieSetup(
    private val root: File,
    private val decode: (ByteArray) -> DecodedImage?,
    private val replace: (staged: File, target: File) -> Unit,
) {
    fun packFile(recipe: HdRecipe) = File(File(root, recipe.folder), "hd.zip")

    fun build(
        archive: DcrArchive,
        mode: SetupMode,
        report: (String, Int) -> Unit = { _, _ -> },
    ): SetupResult {
        val recipe = HdRecipe.forMovie(archive)
        val directory = File(root, recipe.folder)
        check(directory.mkdirs() || directory.isDirectory) { "Could not create the game library." }
        val originals = File(directory, "originals.zip")
        val hdFile = if (mode == SetupMode.HD) packFile(recipe) else null
        val staged = mutableListOf<File>()
        fun stage() = File.createTempFile("setup-", ".tmp", directory).also { staged.add(it) }
        fun File.zip() = ZipOutputStream(outputStream().buffered()).apply { setLevel(1) }
        try {
            val native = stage()
            val enhanced = hdFile?.let { stage() }
            native.zip().use { source ->
                enhanced?.zip().use { hd ->
                    val marker = recipe.hash.toByteArray(Charsets.US_ASCII)
                    source.entry("movie.sha256", marker)
                    hd?.entry("movie.sha256", marker)
                    extractImages(archive, recipe, source, hd, report)
                    report("Extracting ${recipe.sounds} sounds", 72)
                    for ((key, sound) in archive.sounds.toSortedMap()) {
                        if (sound.isPlaceholder) continue
                        val clip = archive.extractSoundAudio(key)
                        check(clip.bytes.isNotEmpty() && clip.format in listOf("mp3", "wav")) {
                            "Could not extract sound $key."
                        }
                        source.entry("sounds/$key.${clip.format}", clip.bytes)
                    }
                    if (hd != null) {
                        report("Preparing 48 kHz sound", 77)
                        check(HdPack.writeSounds(archive, hd) == recipe.sounds)
                    }
                }
            }
            report("Checking your files", 90)
            ZipFile(native).use {
                check(it.size() == 2 + recipe.textures + recipe.sounds + archive.embeddedGifs.size)
            }
            val pack = enhanced?.let { HdPack.read(it, archive, decode) }
            if (pack != null) {
                check(pack.textureCount == recipe.textures && pack.soundCount == recipe.sounds)
            }
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            report("Saving to your library", 98)
            replace(native, originals)
            if (hdFile != null) replace(checkNotNull(enhanced), hdFile)
            return SetupResult(originals, hdFile, pack)
        } finally {
            staged.forEach { it.delete() }
        }
    }

    private fun extractImages(
        archive: DcrArchive,
        recipe: HdRecipe,
        source: ZipOutputStream,
        hd: ZipOutputStream?,
        report: (String, Int) -> Unit,
    ) {
        val bank = TextureBank(archive, decode, { it }, pixelBudget = 0)
        val index = StringBuilder("member\twidth\theight\tregX\tregY\n")
        val ids = (archive.bitmaps.keys + archive.richTexts.keys + archive.embeddedGifs.keys).sorted()
        check(ids.size == recipe.images)
        var previous = -1
        for ((i, id) in ids.withIndex()) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val percent = i * 72 / ids.size
            if (percent != previous) {
                val action = if (hd == null) "Extracting" else "Extracting and scaling"
                report("$action images   ${i + 1} / ${ids.size}", percent)
                previous = percent
            }
            fun saveImage(transparent: Boolean, name: String) {
                val texture = checkNotNull(bank.get(RenderSprite(id, 0, 0, transparentBg = transparent))) {
                    "Could not decode image $id."
                }
                val image = texture.image
                if (transparent) {
                    index.append("$id\t${image.width}\t${image.height}\t${texture.regX}\t${texture.regY}\n")
                }
                source.entry(name, image.packPng())
                hd?.entry(name, upscale2x(image, id in archive.richTexts, id in recipe.dithered).packPng())
            }
            saveImage(true, "textures/$id.png")
            if (id in archive.bitmaps) saveImage(false, "textures/$id-opaque.png")
            archive.embeddedGifs[id]?.let { source.entry("gifs/$id.gif", it) }
        }
        source.entry("registration.tsv", index.toString().toByteArray())
    }
}
