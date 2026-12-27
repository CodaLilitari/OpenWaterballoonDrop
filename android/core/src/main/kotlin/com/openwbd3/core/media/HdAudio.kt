package com.openwbd3.core.media

import com.openwbd3.core.dcr.DcrArchive
import com.openwbd3.core.game.SoundId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Offline per-effect processing. No filtering, sample conversion or disk access in the game tick. */
object HdAudio {
    const val RATE = 48000
    private const val RADIUS = 32
    private const val PEAK = 30934f // -0.5 dBFS, with the same gain applied to both channels
    // A game's cast normally shares a rate. Keep one immutable table, never a clip or archive.
    @Volatile private var lastKernel: Pair<Int, Array<FloatArray>>? = null

    fun frames(source: Pcm) = ((source.frames.toLong() * RATE + source.rate / 2) / source.rate).toInt().coerceAtLeast(1)

    fun upscale(source: Pcm): Pcm {
        val n = frames(source)
        val channels = source.channels
        require(n <= Pcm.MAX_BYTES / (channels * 2)) { "Effect too long for HD playback" }
        val data = FloatArray(n * channels)
        val kernel = if (source.rate != RATE) kernel(source.rate) else null
        for (ch in 0 until channels) {
            var first = 0
            var last = source.frames - 1
            while (first <= last && source.sample(first * channels + ch) == 0) first++
            if (first > last) continue
            while (source.sample(last * channels + ch) == 0) last--
            // Don't let symmetric filters anticipate a hit in the original silence.
            val start = (first.toLong() * RATE / source.rate).toInt()
            val end = min(n, ((last + 1L) * RATE + source.rate - 1).div(source.rate).toInt())
            for (i in start until end) {
                if (kernel == null) {
                    data[i * channels + ch] = source.sample(i * channels + ch).toFloat()
                    continue
                }
                val pos = i.toLong() * source.rate
                val base = (pos / RATE).toInt() - RADIUS + 1
                val coeffs = kernel[((pos % RATE) * kernel.size / RATE).toInt()]
                var sum = 0f
                for (k in max(0, -base) until min(coeffs.size, source.frames - base)) {
                    sum += coeffs[k] * source.sample((base + k) * channels + ch)
                }
                data[i * channels + ch] = sum
            }
        }
        if (source.rate in 11025..24000 && n >= 256) extendBand(data, channels, source.rate)
        val gain = min(1f, PEAK / max(1f, peak(data, channels)))
        val bytes = ByteArray(data.size * 2)
        for (i in data.indices) {
            val value = (data[i] * gain).roundToInt()
            bytes[2 * i] = value.toByte()
            bytes[2 * i + 1] = (value shr 8).toByte()
        }
        return Pcm(RATE, channels, bytes)
    }

    /** Rational sample positions, unity-gain Blackman-windowed sinc, no accumulated phase drift. */
    private fun kernel(rate: Int): Array<FloatArray> {
        lastKernel?.let { if (it.first == rate) return it.second }
        tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        val phases = min(1024, RATE / gcd(rate, RATE))
        val cutoff = min(1.0, RATE.toDouble() / rate) * 0.955
        return Array(phases) { phase ->
            val coeffs = FloatArray(RADIUS * 2) { k ->
                val x = k - RADIUS + 1 - phase.toDouble() / phases
                val window = 0.42 + 0.5 * cos(PI * x / RADIUS) + 0.08 * cos(2 * PI * x / RADIUS)
                (window * lowPass(cutoff, x)).toFloat()
            }
            val norm = coeffs.sum()
            for (k in coeffs.indices) coeffs[k] /= norm
            coeffs
        }.also { lastKernel = rate to it }
    }

    private fun lowPass(cutoff: Double, x: Double) =
        if (x == 0.0) cutoff else sin(PI * cutoff * x) / (PI * x)

    /**
     * Synthesize a quiet third harmonic from the upper midrange of low-rate clips.
     * Restrict it to the missing band, link the channels and keep its energy at
     * least 26 dB below the original. No inferred detail for silence or a low tone.
     */
    private fun extendBand(x: FloatArray, channels: Int, rate: Int) {
        val nyquist = rate / 2.0
        val harmonics = bandPass(x, channels, 0.36 * nyquist, 0.615 * nyquist)
        var peak = 0f
        for (v in harmonics) peak = max(peak, abs(v))
        if (peak < 96f) return
        val scale = 0.17f / (peak * peak)
        for (i in harmonics.indices) {
            val v = harmonics[i]
            harmonics[i] = v * v * v * scale
        }
        val air = bandPass(harmonics, channels, nyquist * 1.1, min(19000.0, nyquist * 1.83))
        var bodyPower = 0.0
        var airPower = 0.0
        for (i in x.indices) {
            bodyPower += x[i] * x[i]
            airPower += air[i] * air[i]
        }
        val gain = min(1.0, 0.05 * sqrt(bodyPower / max(airPower, 1.0))).toFloat()
        for (i in x.indices) if (x[i] != 0f) x[i] += gain * air[i]
    }

    /** Symmetric FIR, centered on the input sample so transients stay in sync. */
    private fun bandPass(x: FloatArray, channels: Int, low: Double, high: Double): FloatArray {
        val radius = 24
        val weights = FloatArray(radius + 1) { k ->
            val window = 0.5 + 0.5 * cos(PI * k / radius)
            (window * (lowPass(2 * high / RATE, k.toDouble()) - lowPass(2 * low / RATE, k.toDouble()))).toFloat()
        }
        return FloatArray(x.size) { i ->
            var sum = weights[0] * x[i]
            for (k in 1..radius) {
                val delta = k * channels
                if (i >= delta) sum += weights[k] * x[i - delta]
                if (i + delta < x.size) sum += weights[k] * x[i + delta]
            }
            sum
        }
    }

    /** Check sample peaks and three cubic interpolants per interval before quantizing. */
    private fun peak(x: FloatArray, stride: Int): Float {
        var peak = 0f
        for (i in x.indices) {
            val b = x[i]
            peak = max(peak, abs(b))
            if (i < stride || i + 2 * stride >= x.size) continue
            val a = x[i - stride]
            val c = x[i + stride]
            val d = x[i + stride * 2]
            peak = max(peak, abs((9 * (b + c) - a - d) / 16))
            peak = max(peak, abs((-9 * a + 111 * b + 29 * c - 3 * d) / 128))
            peak = max(peak, abs((-3 * a + 29 * b + 111 * c - 9 * d) / 128))
        }
        return peak
    }
}

/** Bound memory per movie. Empty placeholders are not effects. Aliases share one processed clip. */
class EnhancedEffects private constructor(
    private val archive: DcrArchive,
    private val clips: Map<Int, Pcm>,
    val skipped: Int,
) {
    val count get() = clips.size
    internal fun byKey(key: Int) = clips[key]
    operator fun get(id: SoundId): Pcm? = archive.soundKeyByName(id.castName)?.let(clips::get)

    companion object {
        fun prepare(archive: DcrArchive, pack: HdPack? = null): EnhancedEffects {
            val clips = mutableMapOf<Int, Pcm>()
            var remaining = 24 * 1024 * 1024
            var skipped = 0
            for ((key, info) in archive.sounds) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                if (info.isPlaceholder) continue
                val pcm = try {
                    pack?.sound(key) ?: Pcm.decode(archive.extractSoundAudio(key))?.let {
                        if (HdAudio.frames(it) * 2L * it.channels <= remaining) HdAudio.upscale(it) else null
                    }
                } catch (_: Exception) { null }
                if (pcm == null || pcm.bytes.size > remaining) {
                    skipped++
                    continue
                }
                remaining -= pcm.bytes.size
                clips[key] = pcm
            }
            return EnhancedEffects(archive, clips, skipped)
        }
    }
}
