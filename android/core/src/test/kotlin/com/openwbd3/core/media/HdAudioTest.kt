package com.openwbd3.core.media

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.ExtractedSound
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import com.openwbd3.core.game.SoundId
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class HdAudioTest {
    private fun pcm(rate: Int, frames: Int, channels: Int = 1, sample: (Int, Int) -> Int): Pcm {
        val data = ByteArray(frames * channels * 2)
        repeat(frames * channels) { i ->
            val n = sample(i / channels, i % channels)
            data[i * 2] = n.toByte()
            data[i * 2 + 1] = (n shr 8).toByte()
        }
        return Pcm(rate, channels, data)
    }

    private fun amplitude(p: Pcm, hz: Int): Double {
        var x = 0.0
        var y = 0.0
        val start = 480
        val end = p.frames - start
        for (i in start until end) {
            val a = 2 * PI * hz * i / p.rate
            val s = p.sample(i * p.channels)
            x += s * cos(a)
            y += s * sin(a)
        }
        return 2 * hypot(x, y) / (end - start)
    }

    @Test fun exactTimingSilenceAndStereoPolarity() {
        for (rate in listOf(8000, 11025, 22050, 32000, 44100, 48000)) {
            val frames = rate / 5 + 13
            val source = pcm(rate, frames, 2) { i, c ->
                if (i < 73 || i > frames - 61) 0 else
                    ((if (c == 0) 1 else -1) * sin(i * 1.3) * 32670).roundToInt()
            }
            val original = source.bytes.copyOf()
            val hd = HdAudio.upscale(source)
            assertArrayEquals(original, source.bytes)
            assertEquals(48000, hd.rate)
            assertEquals(2, hd.channels)
            assertEquals((frames * 48000.0 / rate).roundToInt(), hd.frames)
            assertTrue(hd.bytes.take(4 * (73 * hd.rate / rate)).all { it == 0.toByte() })
            assertTrue(hd.bytes.takeLast(4 * (58 * hd.rate / rate)).all { it == 0.toByte() })
            assertTrue((0 until hd.frames).all {
                abs(hd.sample(it * 2) + hd.sample(it * 2 + 1)) <= 1 && abs(hd.sample(it * 2)) <= 31000
            })
        }
    }

    @Test fun keepsBodyAndPitchRejectsImagesAndLimitsAddedHarmonics() {
        fun tone(hz: Int) = pcm(22050, 22050 / 5) { i, _ -> (16000 * sin(2 * PI * i * hz / 22050)).roundToInt() }
        val baseline = HdAudio.upscale(tone(1000))
        assertEquals(16000.0, amplitude(baseline, 1000), 16.0)
        assertTrue(amplitude(baseline, 21050) < 4.0)
        val upper = HdAudio.upscale(tone(5000))
        assertEquals(16000.0, amplitude(upper, 5000), 24.0)
        assertTrue(amplitude(upper, 15000) in 30.0..810.0)
        assertTrue(amplitude(upper, 17050) < 5.0)
    }

    @Test fun preservesOnsetAndDoesNotTurnSilenceIntoNoise() {
        val silence = HdAudio.upscale(pcm(22050, 248) { _, _ -> 0 })
        assertTrue(silence.bytes.all { it == 0.toByte() })
        val hit = HdAudio.upscale(pcm(22050, 2205) { i, _ -> if (i == 441) 32767 else 0 })
        assertEquals(960, (0 until hit.frames).maxBy { abs(hit.sample(it)) })
        assertTrue(hit.bytes.take(960 * 2).all { it == 0.toByte() })
        assertEquals(4800, hit.frames)
    }

    @Test fun decodesBothDirectorFormatsAndRoutesByMovieKey() {
        for (stereo in listOf(false, true)) {
            val arc = DcrArchive(SyntheticDcrBuilder.build(true, variant = GameVariant.WBD1, stereo = stereo))
            val bank = EnhancedEffects.prepare(arc)
            val sample = checkNotNull(bank[SoundId.MISS])
            assertEquals(48000, sample.rate)
            assertEquals(if (stereo) 2 else 1, sample.channels)
            assertEquals(if (stereo) 4 else 9, sample.frames)
            assertNull(bank[SoundId.AIRPLANE])
        }
        val frame = byteArrayOf(-1, -13, 0x40, -60) + ByteArray(100)
        val decoded = checkNotNull(Pcm.decode(ExtractedSound("mp3", frame + frame)))
        val hd = HdAudio.upscale(decoded)
        assertEquals(2508, hd.frames)
        assertTrue(hd.bytes.all { it == 0.toByte() })
        assertNull(Pcm.decode(ExtractedSound("wav", byteArrayOf(1))))
        assertNull(Pcm.decode(ExtractedSound("bin", ByteArray(164))))
    }
}
