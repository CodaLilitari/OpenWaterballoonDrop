package com.openwbd3.desktop

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.ExtractedSound
import com.openwbd3.core.game.SoundId
import com.openwbd3.core.media.EnhancedEffects
import com.openwbd3.core.media.Pcm
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip

private const val MAX_VOICES = 6

/** Decoding, opening lines and releasing the mixer all happen off the UI thread. */
class DesktopSounds internal constructor(
    private val load: (SoundId) -> SoundSample?,
    private val acquire: () -> Clip,
) : AutoCloseable {
    constructor(archive: DcrArchive, enhanced: EnhancedEffects? = null) : this(
        { id -> enhanced?.get(id)?.forMixer()
            ?: archive.soundKeyByName(id.castName)?.let { decodeEffect(archive.extractSoundAudio(it)) } },
        { AudioSystem.getClip() },
    )

    // Drop excess requests instead of playing a backlog of stale hits.
    private val worker = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(MAX_VOICES),
        { task -> Thread(task, "wbd-sound").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy(),
    )
    private val samples = mutableMapOf<SoundId, SoundSample?>()
    private val voices = ArrayList<Clip>(MAX_VOICES)

    @Volatile private var generation = 0
    @Volatile var muted = false
        @Synchronized set(value) {
            if (field == value || worker.isShutdown) return
            field = value
            if (value) silence()
        }

    @Synchronized
    fun play(id: SoundId) {
        if (muted || worker.isShutdown) return
        val request = generation
        worker.execute {
            if (id !in samples) {
                samples[id] = try {
                    load(id)
                } catch (_: Exception) {
                    null // A damaged or unavailable effect should not interrupt gameplay.
                }
            }
            val sample = samples[id] ?: return@execute
            if (generation != request) return@execute
            try {
                voices.removeAll { voice ->
                    if (voice.isRunning) false else {
                        voice.close()
                        true
                    }
                }
                if (voices.size == MAX_VOICES) voices.removeAt(0).close()
                val voice = acquire()
                try {
                    voice.open(sample.format, sample.bytes, 0, sample.bytes.size)
                    if (generation == request) {
                        voice.start()
                        voices.add(voice)
                    } else {
                        voice.close()
                    }
                } catch (e: Exception) {
                    voice.close()
                    throw e
                }
            } catch (_: Exception) {
                // No mixer, unsupported format or disconnected audio device. Retry on the next hit.
            }
        }
    }

    private fun silence(release: Boolean = false) {
        generation++
        worker.queue.clear()
        worker.execute {
            voices.forEach { runCatching { it.close() } }
            voices.clear()
            if (release) samples.clear()
        }
    }

    @Synchronized
    override fun close() {
        if (worker.isShutdown) return
        silence(release = true)
        worker.shutdown()
    }
}

internal class SoundSample(val format: AudioFormat, val bytes: ByteArray)

private fun Pcm.forMixer() = SoundSample(AudioFormat(rate.toFloat(), 16, channels, true, false), bytes)

internal fun decodeEffect(audio: ExtractedSound): SoundSample? = Pcm.decode(audio)?.forMixer()
