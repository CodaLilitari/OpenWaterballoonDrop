package com.openwbd3.app

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.SoundPool
import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.game.SoundId
import java.io.File

/**
 * Decodes and caches Android Bitmaps and SoundPool MP3 clips on demand directly
 * from the user-provided waterballoon3.dcr archive.
 */
class DcrAndroidAssets(
    context: Context,
    val archive: DcrArchive,
) {
    private val opaqueBitmaps = HashMap<Int, Bitmap>()
    private val transparentBitmaps = HashMap<Int, Bitmap>()
    private val richTextBitmaps = HashMap<Int, Bitmap>()

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val soundIdMap = HashMap<SoundId, Int>()
    private val sfxCacheDir = File(context.cacheDir, "wbd3_sfx_${archive.sha256.take(12)}")

    @Volatile
    var muted: Boolean = false

    init {
        preloadSounds()
    }

    private fun preloadSounds() {
        sfxCacheDir.mkdirs()
        for (sid in SoundId.values()) {
            val mnum = archive.memberNumberByName(sid.castName) ?: continue
            if (!archive.sounds.containsKey(mnum)) continue
            val mp3File = File(sfxCacheDir, "snd_$mnum.mp3")
            if (!mp3File.exists() || mp3File.length() == 0L) {
                val mp3Bytes = archive.extractSoundMp3(mnum)
                if (mp3Bytes.isNotEmpty()) {
                    mp3File.writeBytes(mp3Bytes)
                }
            }
            if (mp3File.exists() && mp3File.length() > 0L) {
                val spId = soundPool.load(mp3File.absolutePath, 1)
                if (spId != 0) soundIdMap[sid] = spId
            }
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

    fun playSound(soundId: SoundId) {
        if (muted) return
        val spId = soundIdMap[soundId] ?: return
        soundPool.play(spId, 1.0f, 1.0f, 1, 0, 1.0f)
    }

    fun release() {
        soundPool.release()
        opaqueBitmaps.values.forEach { it.recycle() }
        transparentBitmaps.values.forEach { it.recycle() }
        richTextBitmaps.values.forEach { it.recycle() }
        opaqueBitmaps.clear()
        transparentBitmaps.clear()
        richTextBitmaps.clear()
    }
}
