package com.openwbd3.core.media

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.DecodedImage
import com.openwbd3.core.game.RenderSprite
import kotlin.math.floor

data class Enhancements(
    val hdTextures: Boolean = false,
    val picture: Picture = Picture.CLASSIC,
    val hdSound: Boolean = false,
)

enum class Picture(val label: String) {
    CLASSIC("Classic"), SMOOTH("Smooth"), INTEGER("Integer");

    fun scale(fit: Double) = if (this == INTEGER && fit >= 1.0) floor(fit) else fit

    /** At small sizes, sampling only one HD subpixel can drop a line or shift a diagonal. */
    fun filter(hd: Boolean, width: Double, height: Double, pixelsWide: Int, pixelsHigh: Int) =
        this == SMOOTH || hd && (width + 0.001 < pixelsWide || height + 0.001 < pixelsHigh)
    override fun toString() = label

    companion object {
        fun parse(value: String?) = entries.firstOrNull { it.name == value } ?: CLASSIC
    }
}

/** All geometry is in Director pixels, independent of the resolution of the backing image. */
data class Texture<T>(val image: T, val width: Int, val height: Int, val regX: Int, val regY: Int)

internal data class Size(val width: Int, val height: Int)

internal fun DcrArchive.memberSize(id: Int): Size? {
    bitmaps[id]?.let { return Size(it.width, it.height) }
    richTexts[id]?.let { return Size(it.width, it.height) }
    val gif = embeddedGifs[id] ?: return null
    if (gif.size < 10) return null
    fun word(i: Int) = (gif[i].toInt() and 255) or ((gif[i + 1].toInt() and 255) shl 8)
    return Size(word(6), word(8))
}

/**
 * A per-movie cache, confined to the render thread. Decode, scale and upload only on a miss.
 * Keep transparent and opaque Director ink separate even for the same cast member.
 */
class TextureBank<T>(
    private val archive: DcrArchive,
    private val decode: (ByteArray) -> DecodedImage?,
    private val upload: (DecodedImage) -> T,
    private val pixelBudget: Int = 8 * 1024 * 1024,
) {
    private data class Entry<T>(val texture: Texture<T>, val pixels: Int)
    private val cache = LinkedHashMap<Int, Entry<T>>(64, 0.75f, true)
    private var used = 0
    private var enabled = false
    private var pack: HdPack? = null
    private val dithered by lazy(LazyThreadSafetyMode.NONE) {
        if (archive.sha256 in DcrArchive.KNOWN_RETAIL_HASHES) HdRecipe.forMovie(archive).dithered else emptySet()
    }

    fun configure(hdTextures: Boolean, pack: HdPack?) {
        val selected = if (hdTextures) pack else null
        if (enabled == hdTextures && this.pack === selected) return
        clear()
        enabled = hdTextures
        this.pack = selected
    }

    fun clear() {
        cache.clear()
        used = 0
    }

    fun get(sprite: RenderSprite): Texture<T>? {
        val id = sprite.memberNum
        val key = id * 2 + if (sprite.transparentBg) 1 else 0
        cache[key]?.let { return it.texture }
        val size = archive.memberSize(id) ?: return null
        val w = size.width
        val h = size.height
        if (w !in 1..4096 || h !in 1..4096 || w.toLong() * h > MAX_PIXELS) return null
        val info = archive.bitmaps[id]
        val override = pack?.texture(id, sprite.transparentBg)?.let(decode)
        val pixels = override ?: run {
            val source = when {
                info != null -> archive.decodeBitmapArgb(id, sprite.transparentBg)
                id in archive.richTexts -> archive.decodeRichTextArgb(id)
                else -> decode(archive.embeddedGifs[id] ?: return null) ?: return null
            }
            // RTE2 is already a coverage mask. Corner reconstruction deforms one-pixel glyphs.
            if (enabled && source.argb.size <= MAX_PIXELS / 4) {
                upscale2x(source, id in archive.richTexts, id in dithered)
            } else source
        }
        val value = Texture(upload(pixels), w, h, info?.regX ?: 0, info?.regY ?: 0)
        val count = pixels.argb.size
        val oldest = cache.values.iterator()
        while (used + count > pixelBudget && oldest.hasNext()) {
            used -= oldest.next().pixels
            oldest.remove()
        }
        cache[key] = Entry(value, count)
        used += count
        return value
    }

    companion object {
        const val MAX_PIXELS = 4 * 1024 * 1024
    }
}

/** Palette-preserving 2x corner reconstruction. Transparent keys compare as a single color. */
internal fun upscale2x(source: DecodedImage, coverageMask: Boolean = false, dedither: Boolean = false): DecodedImage {
    val colors = if (dedither && !coverageMask) softenDither(source) else source.argb
    val w = source.width
    val h = source.height
    val stride = 2 * w
    val output = IntArray(stride * 2 * h)
    fun pixel(i: Int): Int {
        val value = colors[i]
        return if (value ushr 24 == 0) 0 else value
    }
    for (y in 0 until h) {
        for (x in 0 until w) {
            val i = y * w + x
            val c = pixel(i)
            val n = if (y > 0) pixel(i - w) else c
            val s = if (y + 1 < h) pixel(i + w) else c
            val l = if (x > 0) pixel(i - 1) else c
            val r = if (x + 1 < w) pixel(i + 1) else c
            val edge = !coverageMask && n != s && l != r
            val j = (y * stride + x) * 2
            output[j] = if (edge && n == l) n else c
            output[j + 1] = if (edge && n == r) n else c
            output[j + stride] = if (edge && s == l) s else c
            output[j + stride + 1] = if (edge && s == r) s else c
        }
    }
    return DecodedImage(stride, h * 2, output)
}
