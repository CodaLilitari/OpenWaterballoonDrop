package com.openwbd3.core.media

import com.openwbd3.core.dcr.ExtractedSound
import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.SampleBuffer
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Interleaved signed 16-bit little-endian samples in the source channel layout. */
class Pcm(val rate: Int, val channels: Int, val bytes: ByteArray) {
    init {
        require(rate in 8000..96000 && channels in 1..2)
        require(bytes.size in 1..MAX_BYTES && bytes.size % (2 * channels) == 0)
    }

    val frames = bytes.size / (2 * channels)
    fun sample(index: Int) = (bytes[index * 2].toInt() and 255) or (bytes[index * 2 + 1].toInt() shl 8)

    companion object {
        const val MAX_BYTES = 4 * 1024 * 1024

        fun decode(audio: ExtractedSound): Pcm? = try {
            when (audio.format) {
                "mp3" -> decodeMp3(audio.bytes)
                "wav" -> decodeWav(audio.bytes)
                else -> null
            }
        } catch (_: Exception) {
            null // A damaged effect must not interrupt an otherwise playable movie.
        }

        /** Director's wrapped Macintosh PCM and standard PCM WAV replacements. */
        internal fun decodeWav(bytes: ByteArray, replacement: Boolean = false): Pcm? {
            if (bytes.size < 44 || bytes.size > MAX_BYTES + 65536) return null
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (b.int != 0x46464952 || b.int != bytes.size - 8 || b.int != 0x45564157) return null
            var rate = 0
            var channels = 0
            var bits = 0
            while (b.remaining() >= 8) {
                val tag = b.int
                val size = b.int
                if (size !in 0..b.remaining()) return null
                val start = b.position()
                when (tag) {
                    0x20746D66 -> { // fmt
                        if (size < 16 || b.short.toInt() != 1 || rate != 0) return null
                        channels = b.short.toInt()
                        rate = b.int
                        val byteRate = b.int
                        val align = b.short.toInt()
                        bits = b.short.toInt()
                        if (channels !in 1..2 || rate !in 8000..96000 || (bits != 8 && bits != 16)) return null
                        if (align != channels * bits / 8 || byteRate != rate * align) return null
                        if (replacement && (bits != 16 || rate != HdAudio.RATE)) return null
                    }
                    0x61746164 -> { // data
                        if (rate == 0 || size == 0 || size % (channels * bits / 8) != 0) return null
                        if (size > MAX_BYTES / (16 / bits)) return null
                        val pcm = if (bits == 16) {
                            bytes.copyOfRange(start, start + size)
                        } else {
                            ByteArray(size * 2).also {
                                for (i in 0 until size) it[i * 2 + 1] = (bytes[start + i].toInt() xor 128).toByte()
                            }
                        }
                        return Pcm(rate, channels, pcm)
                    }
                }
                val next = start + size + (size and 1)
                if (next > bytes.size) return null
                b.position(next)
            }
            return null
        }

        private fun decodeMp3(bytes: ByteArray): Pcm? {
            val stream = Bitstream(bytes.inputStream())
            val decoder = Decoder()
            val pcm = ByteArrayOutputStream()
            var rate = 0
            var channels = 0
            try {
                while (true) {
                    val header = stream.readFrame() ?: break
                    val frame = decoder.decodeFrame(header, stream) as SampleBuffer
                    if (rate == 0) {
                        rate = frame.sampleFrequency
                        channels = frame.channelCount
                    }
                    if (frame.channelCount != channels || frame.sampleFrequency != rate) return null
                    if (pcm.size() + frame.bufferLength * 2 > MAX_BYTES) return null
                    for (i in 0 until frame.bufferLength) {
                        val sample = frame.buffer[i].toInt()
                        pcm.write(sample)
                        pcm.write(sample ushr 8)
                    }
                    stream.closeFrame()
                }
            } finally {
                stream.close()
            }
            return if (pcm.size() == 0) null else Pcm(rate, channels, pcm.toByteArray())
        }
    }
}
