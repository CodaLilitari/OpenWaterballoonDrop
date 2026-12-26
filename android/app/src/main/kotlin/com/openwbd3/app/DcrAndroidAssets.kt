package com.openwbd3.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.SoundPool
import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.game.SoundId
import java.io.File

/**
 * Decodes images on demand and preloads SoundPool effects (PCM WAV or MP3)
 * from the player's own Director movie.
 */
class DcrAndroidAssets(
    context: Context,
    val archive: DcrArchive,
) {
    private val opaqueBitmaps = HashMap<Int, Bitmap>()
    private val transparentBitmaps = HashMap<Int, Bitmap>()
    private val richTextBitmaps = HashMap<Int, Bitmap>()
    private val embeddedGifBitmaps = HashMap<Int, Bitmap>()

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
        try {
            preloadSounds()
        } catch (e: Exception) {
            soundPool.release()
            throw e
        }
    }

    private fun preloadSounds() {
        sfxCacheDir.mkdirs()
        val loaded = mutableMapOf<Int, Int>()
        for (sid in SoundId.entries) {
            val skey = archive.soundKeyByName(sid.castName) ?: continue
            if (!archive.sounds.containsKey(skey)) continue
            val spId = loaded.getOrPut(skey) {
                val extracted = archive.extractSoundAudio(skey)
                if (extracted.bytes.isEmpty() || extracted.format !in listOf("mp3", "wav")) return@getOrPut 0
                val sndFile = File(sfxCacheDir, "snd_$skey.${extracted.format}")
                if (sndFile.length() != extracted.bytes.size.toLong()) sndFile.writeBytes(extracted.bytes)
                soundPool.load(sndFile.absolutePath, 1)
            }
            if (spId != 0) soundIdMap[sid] = spId
        }
    }

    fun getBitmap(memberNum: Int, transparentBg: Boolean): Bitmap? {
        val cache = if (transparentBg) transparentBitmaps else opaqueBitmaps
        cache[memberNum]?.let { return it }
        if (!archive.bitmaps.containsKey(memberNum)) return null
        val decoded = archive.decodeBitmapArgb(memberNum, transparentBg)
        val bmp = Bitmap.createBitmap(decoded.argb, decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
        cache[memberNum] = bmp
        return bmp
    }

    fun getRichTextBitmap(memberNum: Int): Bitmap? {
        richTextBitmaps[memberNum]?.let { return it }
        if (!archive.richTexts.containsKey(memberNum)) return null
        val decoded = archive.decodeRichTextArgb(memberNum)
        val bmp = Bitmap.createBitmap(decoded.argb, decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
        richTextBitmaps[memberNum] = bmp
        return bmp
    }

    fun getEmbeddedGif(memberNum: Int): Bitmap? {
        embeddedGifBitmaps[memberNum]?.let { return it }
        val raw = archive.embeddedGifs[memberNum] ?: return null
        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return null
        embeddedGifBitmaps[memberNum] = bmp
        return bmp
    }

    fun playSound(soundId: SoundId) {
        if (muted) return
        val spId = soundIdMap[soundId] ?: return
        // Stop an older, possibly long-running effect before losing its stream ID.
        if (streams.size == MAX_STREAMS) soundPool.stop(streams.removeFirst())
        val stream = soundPool.play(spId, 1.0f, 1.0f, 1, 0, 1.0f)
        if (stream != 0) streams.addLast(stream)
    }

    fun stopSounds() {
        streams.forEach { soundPool.stop(it) }
        streams.clear()
    }

    fun release() {
        soundPool.release()
        // A hardware display list can still hold these bitmaps after the view detaches.
        opaqueBitmaps.clear()
        transparentBitmaps.clear()
        richTextBitmaps.clear()
        embeddedGifBitmaps.clear()
    }

    private companion object {
        const val MAX_STREAMS = 6
    }
}
