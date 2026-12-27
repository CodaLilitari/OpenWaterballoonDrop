package com.openwbd3.desktop

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.ExtractedSound
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import com.openwbd3.core.game.SoundId
import com.openwbd3.core.media.EnhancedEffects
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.Clip
import javax.sound.sampled.LineUnavailableException

class DesktopSoundsTest {
    @Test
    fun decodesSilentMpeg2Layer3Frames() {
        // Two empty 32 kb/s, 22.05 kHz mono frames, 576 samples each.
        val frame = byteArrayOf(0xFF.toByte(), 0xF3.toByte(), 0x40, 0xC4.toByte()) + ByteArray(100)
        val decoded = checkNotNull(decodeEffect(ExtractedSound("mp3", frame + frame)))
        assertEquals(22050, decoded.format.sampleRate.toInt())
        assertEquals(1, decoded.format.channels)
        assertEquals(16, decoded.format.sampleSizeInBits)
        assertFalse(decoded.format.isBigEndian)
        assertEquals(2 * 576 * 2, decoded.bytes.size)
        assertTrue(decoded.bytes.all { it == 0.toByte() })
    }

    @Test
    fun decodesDirector5PcmForTheMixerWithoutAudioHardware() {
        for (stereo in listOf(false, true)) {
            val arc = DcrArchive(SyntheticDcrBuilder.build(variant = GameVariant.WBD1, stereo = stereo))
            val sample = checkNotNull(decodeEffect(arc.extractSoundAudio(arc.sounds.keys.single())))
            assertEquals(22050, sample.format.sampleRate.toInt())
            assertEquals(if (stereo) 2 else 1, sample.format.channels)
            assertEquals(AudioFormat.Encoding.PCM_SIGNED, sample.format.encoding)
            assertEquals(16, sample.format.sampleSizeInBits)
            assertFalse(sample.format.isBigEndian)
            val expected = if (stereo) byteArrayOf(0x34, 0x12, -2, -1, 0, 0, 2, 1)
                else byteArrayOf(0, -128, 0, 0, 0, 127, 0, -64)
            assertArrayEquals(expected, sample.bytes)
        }
    }

    @Test
    fun muteCancelsLoadingAndQueuedHitsAndUnavailableMixerCanRecover() {
        val loading = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val played = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val attempts = AtomicInteger()
        val loads = AtomicInteger()
        val sample = SoundSample(AudioFormat(22050f, 16, 1, true, false), ByteArray(2))
        val sounds = DesktopSounds(
            load = {
                loads.incrementAndGet()
                loading.countDown()
                check(finish.await(5, TimeUnit.SECONDS))
                sample
            },
            acquire = {
                if (attempts.incrementAndGet() == 1) throw LineUnavailableException()
                Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Clip::class.java)) { _, method, _ ->
                    when (method.name) {
                        "start" -> played.countDown()
                        "close" -> closed.countDown()
                        "isRunning" -> true
                        "open" -> Unit
                        else -> error("Unexpected clip call ${method.name}")
                    }
                } as Clip
            },
        )
        sounds.use {
            sounds.play(SoundId.MISS)
            assertTrue(loading.await(5, TimeUnit.SECONDS))
            sounds.play(SoundId.AIRPLANE)
            sounds.muted = true
            sounds.play(SoundId.SHOOT)
            sounds.muted = false
            sounds.play(SoundId.MISS)
            sounds.play(SoundId.MISS)
            finish.countDown()
            assertTrue(played.await(5, TimeUnit.SECONDS))
        }
        sounds.close()
        sounds.play(SoundId.SHOOT)
        assertTrue(closed.await(5, TimeUnit.SECONDS))
        assertEquals(1, loads.get())
        assertEquals(2, attempts.get())
    }

    @Test
    fun decodesNamedEffectsFromOptionalLocalArchivesWithoutAnAudioDevice() {
        val keysToCheck = GameVariant.entries.map { "${it.name}_DCR" }.filter { !System.getenv(it).isNullOrBlank() }
        org.junit.Assume.assumeTrue(keysToCheck.isNotEmpty())
        for (name in keysToCheck) {
            val file = File(System.getenv(name))
            val archive = DcrArchive(file.readBytes())
            assertTrue("$name does not match a retail archive", archive.sha256 in DcrArchive.KNOWN_RETAIL_HASHES)
            assertEquals(name.removeSuffix("_DCR"), archive.detectGameVariant().name)
            val effects = EnhancedEffects.prepare(archive)
            val active = archive.sounds.values.count { !it.isPlaceholder }
            assertEquals("$name HD effects skipped", 0, effects.skipped)
            assertEquals("$name HD effects", active, effects.count)
            val keys = SoundId.values().mapNotNull { archive.soundKeyByName(it.castName) }.distinct()
            assertTrue("$name has no mapped effects", keys.isNotEmpty())
            for (key in keys) {
                val sample = decodeEffect(archive.extractSoundAudio(key))
                assertTrue("$name sound $key", sample != null && sample.bytes.isNotEmpty())
            }
        }
    }
}
