package com.openwbd3.core.media

import com.openwbd3.core.dcr.DecodedImage
import kotlin.math.abs

/**
 * Blend palette dots on recipe-selected backgrounds before doubling them. Work in integer RGB
 * on both targets. Keep the source, alpha boundaries and any straight one-pixel rules intact.
 */
internal fun softenDither(image: DecodedImage): IntArray {
    val w = image.width
    val h = image.height
    val source = image.argb
    val guide = source.copyOf()
    val result = source.copyOf()

    // A 1-2-1 binomial filter in each direction cancels alternating colors in flat regions.
    for (y in 1 until h - 1) for (x in 1 until w - 1) {
        val i = y * w + x
        var r = 0
        var g = 0
        var b = 0
        var total = 0
        for (dy in -1..1) for (dx in -1..1) {
            val pixel = source[i + dy * w + dx]
            if (pixel ushr 24 != 255) continue
            val gain = (2 - abs(dx)) * (2 - abs(dy))
            r += ((pixel ushr 16) and 255) * gain
            g += ((pixel ushr 8) and 255) * gain
            b += (pixel and 255) * gain
            total += gain
        }
        if (total == 16) {
            guide[i] = (255 shl 24) or (((r + 8) / 16) shl 16) or (((g + 8) / 16) shl 8) or ((b + 8) / 16)
        }
    }

    fun distance(a: Int, b: Int): Int =
        (abs((a and 255) - (b and 255)) + abs((a ushr 8 and 255) - (b ushr 8 and 255)) +
            abs((a ushr 16 and 255) - (b ushr 16 and 255))) / 3

    fun rule(i: Int, step: Int, across: Int): Boolean {
        val c = source[i]
        return source[i - step] == c && source[i + step] == c &&
            distance(c, source[i - across]) > 28 && distance(c, source[i + across]) > 28
    }

    for (y in 1 until h - 1) for (x in 1 until w - 1) {
        val i = y * w + x
        val c = source[i]
        val mean = guide[i]
        if (mean == c || rule(i, 1, w) || rule(i, w, 1)) continue
        // Estimate contrast from the guide, so individual dither dots do not count as edges.
        val edge = maxOf(
            maxOf(distance(mean, guide[i - 1]), distance(mean, guide[i + 1])),
            maxOf(distance(mean, guide[i - w]), distance(mean, guide[i + w])),
        )
        val weight = ((38 - edge) * 11).coerceIn(0, 226)
        if (weight == 0) continue
        val d = if (x > 1 && y > 1 && x < w - 2 && y < h - 2) 2 else 1
        val l = guide[i - d]
        val r = guide[i + d]
        val top = guide[i - d * w]
        val bottom = guide[i + d * w]
        if ((l and r and top and bottom) ushr 24 != 255) continue
        // Restore broad detail from two pixels away, with a cap on halos near dark brick lines.
        var color = 255 shl 24
        for (shift in 0..16 step 8) {
            val original = (c ushr shift) and 255
            val smooth = (mean ushr shift) and 255
            val mixed = (original * (256 - weight) + smooth * weight + 128) / 256
            val neighbors = (l ushr shift and 255) + (r ushr shift and 255) +
                (top ushr shift and 255) + (bottom ushr shift and 255)
            val detail = ((smooth - (neighbors + 2) / 4) * 5 / 8).coerceIn(-20, 20)
            color = color or ((mixed + detail).coerceIn(0, 255) shl shift)
        }
        result[i] = color
    }
    return result
}
