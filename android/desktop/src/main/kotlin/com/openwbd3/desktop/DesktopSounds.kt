package com.openwbd3.desktop

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.dcr.ExtractedSound
import com.openwbd3.core.game.SoundId
import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.SampleBuffer
import java.io.ByteArrayOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip

private const val MAX_VOICES = 6
private const val MAX_PCM_BYTES = 1 shl 20

/** Decoding, opening lines and releasing the mixer all happen off the UI thread. */
class DesktopSounds internal constructor(
    private val load: (SoundId) -> SoundSample?,
    private val acquire: () -> Clip,
) : AutoCloseable {
    constructor(archive: DcrArchive) : this(
        { id -> archive.soundKeyByName(id.castName)?.let { decodeEffect(archive.extractSoundAudio(it)) } },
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

internal fun decodeEffect(audio: ExtractedSound): SoundSample? = when (audio.format) {
    "wav" -> decodeWave(audio.bytes)
    "mp3" -> decodeMp3(audio.bytes)
    else -> null
}

/** Normalize the Director 5 effect to the signed little-endian format used by the mixer. */
private fun decodeWave(bytes: ByteArray): SoundSample? {
    AudioSystem.getAudioInputStream(bytes.inputStream()).use { stream ->
        val f = stream.format
        if (f.channels !in 1..2 || stream.frameLength !in 1L..(MAX_PCM_BYTES / (2 * f.channels)).toLong()) return null
        val unsigned = f.encoding == AudioFormat.Encoding.PCM_UNSIGNED && f.sampleSizeInBits == 8
        val signed = f.encoding == AudioFormat.Encoding.PCM_SIGNED && f.sampleSizeInBits == 16 && !f.isBigEndian
        if ((!unsigned && !signed) || f.frameSize != f.channels * (f.sampleSizeInBits / 8)) return null
        val size = stream.frameLength.toInt() * f.frameSize
        val raw = stream.readNBytes(size)
        if (raw.size != size) return null
        if (signed) return SoundSample(f, raw)
        val pcm = ByteArray(raw.size * 2)
        for (i in raw.indices) pcm[i * 2 + 1] = (raw[i].toInt() xor 0x80).toByte()
        return SoundSample(AudioFormat(f.sampleRate, 16, f.channels, true, false), pcm)
    }
}

/** JLayer returns interleaved signed 16-bit samples. Respect the stream's rate and channel count. */
private fun decodeMp3(mp3: ByteArray): SoundSample? {
    val stream = Bitstream(mp3.inputStream())
    val decoder = Decoder()
    val pcm = ByteArrayOutputStream()
    var format: AudioFormat? = null
    try {
        while (true) {
            val header = stream.readFrame() ?: break
            val frame = decoder.decodeFrame(header, stream) as SampleBuffer
            if (format == null) format = AudioFormat(frame.sampleFrequency.toFloat(), 16, frame.channelCount, true, false)
            if (pcm.size() + frame.bufferLength * 2 > MAX_PCM_BYTES) return null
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
    return format?.let { SoundSample(it, pcm.toByteArray()) }
}
