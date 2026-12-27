package com.openwbd3.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.SoundPool
import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.DecodedImage
import com.openwbd3.core.game.SoundId
import com.openwbd3.core.media.MediaState
import com.openwbd3.core.media.TextureBank
import java.io.File

internal fun decodeImage(data: ByteArray): DecodedImage? {
    val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    bitmap.recycle() // A temporary decode only, never passed to a view or display list.
    return DecodedImage(w, h, pixels)
}

/**
 * Decodes images on demand and preloads SoundPool effects (PCM WAV or MP3)
 * from the player's own Director movie.
 */
class DcrAndroidAssets(
    context: Context,
    val archive: DcrArchive,
) {
    internal val textures = TextureBank(archive, ::decodeImage, {
        Bitmap.createBitmap(it.argb, it.width, it.height, Bitmap.Config.ARGB_8888)
    }, pixelBudget = (Runtime.getRuntime().maxMemory() / 32).coerceIn(2L shl 20, 8L shl 20).toInt())
    internal var media = MediaState.classic
        private set
    private val hdPlayer = HdPlayer()

    internal fun configure(next: MediaState) {
        stopSounds()
        textures.configure(next.options.hdTextures, next.pack)
        media = next
    }

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(MAX_STREAMS)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val soundIdMap = HashMap<SoundId, Int>()
    private val sfxCacheDir = File(context.cacheDir, "wbd_sfx_${archive.sha256.take(12)}")

    private val streams = ArrayDeque<Int>()
    var muted: Boolean = false
        set(value) {
            field = value
            if (value) stopSounds()
        }

    init {
        preloadSounds()
    }

    private fun preloadSounds() {
        sfxCacheDir.mkdirs()
        val loaded = mutableMapOf<Int, Int>()
        for (sid in SoundId.entries) {
            val skey = archive.soundKeyByName(sid.castName) ?: continue
            if (!archive.sounds.containsKey(skey)) continue
            val spId = loaded.getOrPut(skey) {
                try {
                    val extracted = archive.extractSoundAudio(skey)
                    if (extracted.bytes.isEmpty() || extracted.format !in listOf("mp3", "wav")) return@getOrPut 0
                    val sndFile = File(sfxCacheDir, "snd_$skey.${extracted.format}")
                    if (sndFile.length() != extracted.bytes.size.toLong()) sndFile.writeBytes(extracted.bytes)
                    soundPool.load(sndFile.absolutePath, 1)
                } catch (_: Exception) {
                    0 // A missing cache file or damaged effect must not disable every other sound.
                }
            }
            if (spId != 0) soundIdMap[sid] = spId
        }
    }

    fun playSound(soundId: SoundId) {
        if (muted) return
        val hd = media.effects?.get(soundId)
        if (hd != null) {
            hdPlayer.play(hd) { playOriginal(soundId) }
        } else playOriginal(soundId)
    }

    private fun playOriginal(soundId: SoundId) {
        if (muted) return
        val spId = soundIdMap[soundId] ?: return
        // Stop an older, possibly long-running effect before losing its stream ID.
        if (streams.size == MAX_STREAMS) soundPool.stop(streams.removeFirst())
        val stream = soundPool.play(spId, 1.0f, 1.0f, 1, 0, 1.0f)
        if (stream != 0) streams.addLast(stream)
    }

    fun stopSounds() {
        hdPlayer.stop()
        streams.forEach { soundPool.stop(it) }
        streams.clear()
    }

    fun release() {
        hdPlayer.close()
        soundPool.release()
        // A hardware display list can still hold these bitmaps after the view detaches.
        textures.clear()
        media = MediaState.classic
    }

    private companion object {
        const val MAX_STREAMS = 6
    }
}
