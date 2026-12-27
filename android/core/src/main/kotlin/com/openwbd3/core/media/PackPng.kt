package com.openwbd3.core.media

import com.openwbd3.core.dcr.DecodedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/** Straight RGBA on both targets. Passing a text mask through a premultiplied bitmap loses color. */
internal fun DecodedImage.packPng(): ByteArray {
    require(width > 0 && height > 0 && width.toLong() * height == argb.size.toLong())
    val pixels = ByteArrayOutputStream()
    DeflaterOutputStream(pixels).use { stream ->
        val row = ByteArray(1 + width * 4) // filter 0
        var index = 0
        repeat(height) {
            var i = 1
            repeat(width) {
                val color = argb[index++]
                row[i++] = (color ushr 16).toByte()
                row[i++] = (color ushr 8).toByte()
                row[i++] = color.toByte()
                row[i++] = (color ushr 24).toByte()
            }
            stream.write(row)
        }
    }
    val bytes = ByteArrayOutputStream()
    val out = DataOutputStream(bytes)
    fun chunk(type: String, payload: ByteArray) {
        val tag = type.toByteArray(Charsets.US_ASCII)
        out.writeInt(payload.size)
        out.write(tag)
        out.write(payload)
        out.writeInt(CRC32().apply { update(tag); update(payload) }.value.toInt())
    }
    out.writeInt(0x89504E47.toInt())
    out.writeInt(0x0D0A1A0A)
    chunk("IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height)
        .put(8).put(6).put(0).put(0).put(0).array())
    chunk("IDAT", pixels.toByteArray())
    chunk("IEND", ByteArray(0))
    return bytes.toByteArray()
}
