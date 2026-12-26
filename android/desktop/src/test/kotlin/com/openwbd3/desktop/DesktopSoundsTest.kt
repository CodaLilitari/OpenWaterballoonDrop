package com.openwbd3.desktop

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.game.SoundId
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
        val decoded = checkNotNull(decodeEffect(frame + frame))
        assertEquals(22050, decoded.format.sampleRate.toInt())
        assertEquals(1, decoded.format.channels)
        assertEquals(16, decoded.format.sampleSizeInBits)
        assertFalse(decoded.format.isBigEndian)
        assertEquals(2 * 576 * 2, decoded.bytes.size)
        assertTrue(decoded.bytes.all { it == 0.toByte() })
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
        val keysToCheck = listOf("WBD2_DCR", "WBD3_DCR", "WBD4_DCR").filter { !System.getenv(it).isNullOrBlank() }
        org.junit.Assume.assumeTrue(keysToCheck.isNotEmpty())
        for (name in keysToCheck) {
            val file = File(System.getenv(name))
            val archive = DcrArchive(file.readBytes())
            val keys = SoundId.values().mapNotNull { archive.soundKeyByName(it.castName) }.distinct()
            assertTrue("$name has no mapped effects", keys.isNotEmpty())
            for (key in keys) {
                val sample = decodeEffect(archive.extractSoundMp3(key))
                assertTrue("$name sound $key", sample != null && sample.bytes.isNotEmpty())
            }
        }
    }
}
