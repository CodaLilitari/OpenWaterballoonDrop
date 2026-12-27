package com.openwbd3.core.media

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.DecodedImage
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.abs

/** A passive ZIP for one exact movie. No extraction, scripts or paths from the pack on disk. */
class HdPack private constructor(
    private val art: Map<String, ByteArray>,
    private val clips: Map<Int, Pcm>,
) {
    val textureCount get() = art.size
    val soundCount get() = clips.size
    val summary get() = listOfNotNull(
        if (textureCount > 0) "$textureCount " + (if (textureCount == 1) "texture" else "textures") else null,
        if (soundCount > 0) "$soundCount " + (if (soundCount == 1) "sound" else "sounds") else null,
    ).joinToString(" · ")

    internal fun texture(id: Int, transparent: Boolean): ByteArray? =
        (if (!transparent) art["textures/$id-opaque.png"] else null) ?: art["textures/$id.png"]

    internal fun sound(id: Int) = clips[id]

    companion object {
        private const val MIB = 1024 * 1024
        private const val SIZE_LIMIT = 24 * MIB
        private val texture = Regex("""textures/([1-9][0-9]{0,5})(-opaque)?\.png""")
        private val sound = Regex("""sounds/([1-9][0-9]{0,8})\.wav""")

        /** Make a portable 48 kHz pack from the local movie, including unreferenced sound members. */
        fun exportSounds(archive: DcrArchive, output: OutputStream): Int {
            ZipOutputStream(output).use { zip ->
                zip.entry("movie.sha256", archive.sha256.toByteArray(Charsets.US_ASCII))
                return writeSounds(archive, zip)
            }
        }

        internal fun writeSounds(archive: DcrArchive, zip: ZipOutputStream): Int {
            val effects = EnhancedEffects.prepare(archive)
            require(effects.count > 0) { "No supported sound clips in this movie." }
            require(effects.skipped == 0) { "Could not convert ${effects.skipped} clips. No partial pack saved." }
            for (key in archive.sounds.keys.sorted()) {
                val pcm = effects.byKey(key) ?: continue
                zip.entry("sounds/$key.wav", DcrArchive.wrapPcmAsWav(pcm.bytes, pcm.rate, pcm.channels, 16))
            }
            return effects.count
        }

        /** Copy Android document providers to a private staging file, even without a reported size. */
        fun copy(input: InputStream, output: OutputStream) {
            val buffer = ByteArray(16384)
            var left = SIZE_LIMIT
            while (true) {
                val n = input.read(buffer)
                if (n < 0) return
                left -= n
                require(left >= 0) { "HD pack exceeds 24 MiB." }
                output.write(buffer, 0, n)
            }
        }

        fun read(file: File, archive: DcrArchive, decode: (ByteArray) -> DecodedImage?): HdPack {
            require(file.isFile && file.length() in 1L..SIZE_LIMIT.toLong()) { "Choose an HD ZIP up to 24 MiB." }
            val art = mutableMapOf<String, ByteArray>()
            val clips = mutableMapOf<Int, Pcm>()
            ZipFile(file).use { zip ->
                require(zip.size() in 2..1024) { "Invalid HD pack entry count." }
                val marker = requireNotNull(zip.getEntry("movie.sha256")) { "Missing movie.sha256." }
                require(zip.checkedBytes(marker, 68).toString(Charsets.US_ASCII).trim() == archive.sha256) {
                    "This HD pack belongs to another movie or edition."
                }
                val entries = zip.entries()
                val seen = mutableSetOf<String>()
                var left = SIZE_LIMIT
                var pixels = 0L
                while (entries.hasMoreElements()) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val entry = entries.nextElement()
                    val path = entry.name
                    require(seen.add(path)) { "Duplicate HD pack entry." }
                    if (path == "movie.sha256" || path == "textures/" || path == "sounds/") continue
                    val image = texture.matchEntire(path)
                    val wave = sound.matchEntire(path)
                    require(entry.size in 1L..left.toLong()) { "Expanded HD pack exceeds 24 MiB or has an empty entry." }
                    left -= entry.size.toInt()
                    when {
                        image != null -> {
                            val id = image.groupValues[1].toInt()
                            val original = requireNotNull(archive.memberSize(id)) { "Unknown texture $id." }
                            require(image.groupValues[2].isEmpty() || id in archive.bitmaps) { "Invalid opaque variant." }
                            val png = zip.checkedBytes(entry, 8 * MIB)
                            val dimensions = pngSize(png)
                            val w = dimensions.width
                            val h = dimensions.height
                            require(w in 1..4096 && h in 1..4096 && w * h <= TextureBank.MAX_PIXELS &&
                                (2..4).any { w == it * original.width && h == it * original.height }) {
                                "Texture $id must be 2×, 3× or 4× its original size and at most 4 megapixels."
                            }
                            pixels += w * h
                            require(pixels <= 64L * MIB) { "Too many texture pixels." }
                            val decoded = decode(png)
                            require(decoded?.width == w && decoded.height == h) { "Unreadable PNG for texture $id." }
                            art[path] = png
                        }
                        wave != null -> {
                            val id = wave.groupValues[1].toInt()
                            require(archive.sounds[id]?.isPlaceholder == false) { "Unknown or empty sound $id." }
                            val wav = zip.checkedBytes(entry, Pcm.MAX_BYTES + 65536)
                            val clip = requireNotNull(Pcm.decodeWav(wav, replacement = true)) {
                                "Sound $id must be a 48 kHz 16-bit PCM WAV."
                            }
                            val source = requireNotNull(Pcm.decode(archive.extractSoundAudio(id))) {
                                "Could not verify the original for sound $id."
                            }
                            require(clip.channels == source.channels && abs(clip.frames - HdAudio.frames(source)) <= 1) {
                                "Sound $id must match the original channels and duration (${HdAudio.frames(source)} frames)."
                            }
                            clips[id] = clip
                        }
                        else -> error("Use only movie.sha256, numbered textures/*.png and sounds/*.wav.")
                    }
                }
            }
            require(art.isNotEmpty() || clips.isNotEmpty()) { "The HD pack is empty." }
            return HdPack(art, clips)
        }

        private fun ZipFile.checkedBytes(entry: ZipEntry, limit: Int): ByteArray {
            require(entry.size in 1L..limit.toLong()) { "Invalid HD entry size." }
            val bytes = ByteArray(entry.size.toInt())
            getInputStream(entry).use { stream ->
                var offset = 0
                while (offset < bytes.size) {
                    val n = stream.read(bytes, offset, bytes.size - offset)
                    require(n > 0) { "Incomplete HD entry." }
                    offset += n
                }
                require(stream.read() == -1) { "HD entry exceeds its declared size." }
            }
            require(CRC32().apply { update(bytes) }.value == entry.crc) { "Damaged HD entry." }
            return bytes
        }

        private fun pngSize(bytes: ByteArray): Size {
            val b = ByteBuffer.wrap(bytes)
            require(bytes.size >= 45 && b.int == 0x89504E47.toInt() && b.int == 0x0D0A1A0A &&
                b.int == 13 && b.int == 0x49484452) { "Invalid PNG header." }
            return Size(b.int, b.int)
        }
    }
}

internal fun ZipOutputStream.entry(name: String, bytes: ByteArray) {
    putNextEntry(ZipEntry(name).apply { time = 0L })
    write(bytes)
    closeEntry()
}
