package com.openwbd3.app

import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioFormat
import android.media.AudioTrack
import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.GameVariant
import com.openwbd3.core.dcr.SyntheticDcrBuilder
import com.openwbd3.core.game.RenderSprite
import com.openwbd3.core.game.SoundId
import com.openwbd3.core.media.Enhancements
import com.openwbd3.core.media.MediaState
import com.openwbd3.core.media.Pcm
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowAudioTrack
import java.io.ByteArrayOutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HdPlaybackTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val archive = DcrArchive(SyntheticDcrBuilder.build(true, variant = GameVariant.WBD1))

    // Robolectric's stock audio listener only observes the ByteBuffer overload.
    // Tap the byte[] transfer just above the native boundary without replacing track setup.
    @Implements(AudioTrack::class)
    class RecordingTrack : ShadowAudioTrack() {
        @RealObject private lateinit var track: AudioTrack

        @Implementation
        override fun native_write_byte(data: ByteArray, offset: Int, size: Int, format: Int, blocking: Boolean): Int {
            val count = super.native_write_byte(data, offset, size, format, blocking)
            if (count > 0) writes.add(data.copyOfRange(offset, offset + count) to track.format)
            return count
        }

        companion object {
            val writes = LinkedBlockingQueue<Pair<ByteArray, AudioFormat>>()
        }
    }

    @Config(shadows = [RecordingTrack::class])
    @Test fun effectsReachAudioTrackAtFullLengthAndRespectMute() {
        val writes = RecordingTrack.writes
        writes.clear()
        val assets = DcrAndroidAssets(app, archive)
        val player = HdPlayer()
        try {
            assets.configure(MediaState.classic.change(archive, Enhancements(hdSound = true)))
            assets.muted = true
            assets.playSound(SoundId.MISS)
            assertNull(writes.poll(100, TimeUnit.MILLISECONDS))
            assets.muted = false
            assets.playSound(SoundId.MISS)
            val (hit, format) = checkNotNull(writes.poll(5, TimeUnit.SECONDS))
            assertEquals(48000, format.sampleRate)
            assertEquals(AudioFormat.ENCODING_PCM_16BIT, format.encoding)
            assertEquals(1, format.channelCount)
            assertArrayEquals(assets.media.effects!![SoundId.MISS]!!.bytes, hit)

            // Longer than one megabyte of decoded audio. The last frame must arrive too.
            val full = Pcm(48000, 2, ByteArray(1152000) { (it * 17).toByte() })
            player.play(full) { fail("Unexpected fallback to the original effect") }
            val (bytes, stereo) = checkNotNull(writes.poll(5, TimeUnit.SECONDS))
            assertEquals(2, stereo.channelCount)
            assertEquals(48000, stereo.sampleRate)
            assertArrayEquals(full.bytes, bytes)
        } finally {
            player.close()
            assets.release()
            writes.clear()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun installedPngPreservesAlphaAndUsesTheOriginalRegistration() {
        val assets = DcrAndroidAssets(app, archive)
        val packs = HdPacks(app.filesDir)
        try {
            val art = Bitmap.createBitmap(6, 6, Bitmap.Config.ARGB_8888)
            art.setPixel(1, 4, Color.CYAN)
            val data = ByteArrayOutputStream()
            ZipOutputStream(data).use { zip ->
                zip.putNextEntry(ZipEntry("movie.sha256"))
                zip.write(archive.sha256.toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("textures/2.png"))
                check(art.compress(Bitmap.CompressFormat.PNG, 100, zip))
                zip.closeEntry()
            }
            val input = data.toByteArray()
            val state = packs.install(input.inputStream(), archive, Enhancements())
            assertEquals(Enhancements(hdTextures = true), state.options)
            val saved = checkNotNull(packs.load(archive))
            val sprite = RenderSprite(2, 10, 10, true)
            assets.configure(MediaState.classic.change(archive, state.options, saved))
            val texture = checkNotNull(assets.textures.get(sprite))
            assertEquals(6, texture.image.width)
            assertEquals(2, texture.width)
            assertEquals(1, texture.regX)
            assertEquals(1, texture.regY)
            assertEquals(Color.CYAN, texture.image.getPixel(1, 4))
            assertEquals(Color.TRANSPARENT, texture.image.getPixel(2, 4))
            assets.configure(state.change(archive, Enhancements()))
            assertEquals(2, assets.textures.get(sprite)!!.image.width)
            assertEquals(1, packs.load(archive)?.textureCount)
        } finally {
            packs.detach(archive)
            assets.release()
        }
    }
}
