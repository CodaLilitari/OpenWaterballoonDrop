package com.openwbd3.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.openwbd3.core.media.Pcm
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * SoundPool truncates decoded effects at 1 MB. Give each HD voice its full PCM buffer.
 * Calls come from the UI thread, while one worker owns the native tracks.
 */
internal class HdPlayer : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val worker = ThreadPoolExecutor(
        1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(6),
        { task -> Thread(task, "wbd-hd-effects").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy(),
    )
    private val voices = ArrayDeque<AudioTrack>()
    @Volatile private var generation = 0

    fun play(effect: Pcm, fallback: () -> Unit) {
        if (worker.isShutdown) return
        val ticket = generation
        worker.execute {
            if (generation != ticket) return@execute
            var track: AudioTrack? = null
            try {
                if (voices.size >= 6) voices.removeFirst().release()
                val channels = if (effect.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
                track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder()
                        .setSampleRate(effect.rate).setChannelMask(channels)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(effect.bytes.size)
                    .build()
                check(track.write(effect.bytes, 0, effect.bytes.size) == effect.bytes.size)
                if (ticket == generation) {
                    track.play()
                    voices.addLast(track)
                    track = null
                }
            } catch (_: Exception) {
                main.post { if (ticket == generation) fallback() }
            } finally {
                track?.release()
            }
        }
    }

    fun stop() {
        generation++
        if (worker.isShutdown || worker.poolSize == 0) return
        worker.queue.clear()
        worker.execute {
            while (voices.isNotEmpty()) voices.removeFirst().release()
        }
    }

    override fun close() {
        stop()
        worker.shutdown()
    }
}
