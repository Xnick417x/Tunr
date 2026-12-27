package io.github.xnick417x.tunr.play

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

val BANDS = floatArrayOf(31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
const val MAX_DB = 12f

// The desktop app's ten band equalizer: the curve meets every slider.
object EqMath {
    class Coefs(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        fun power(phi: Double) = half(b0, b1, b2, phi) / half(1.0, a1, a2, phi)

        private fun half(b0: Double, b1: Double, b2: Double, phi: Double) =
            (b0 + b1 + b2).pow(2) - phi * (b0 * b1 + b1 * b2 + 4 * b0 * b2) + phi * phi * b0 * b2
    }

    private val identity = Coefs(1.0, 0.0, 0.0, 0.0, 0.0)

    private fun bandsAt(rate: Double) = BANDS.count { it < rate * 0.45 }

    private fun design(i: Int, db: Double, rate: Double): Coefs {
        if (i >= bandsAt(rate)) return identity
        val a = 10.0.pow(db / 40)
        val w0 = 2 * PI * BANDS[i] / rate
        val (s, c) = sin(w0) to cos(w0)
        val alpha = s * sinh(asinh(0.5) * w0 / s)
        val a0 = 1 + alpha / a
        return Coefs((1 + alpha * a) / a0, -2 * c / a0, (1 - alpha * a) / a0, -2 * c / a0, (1 - alpha / a) / a0)
    }

    private fun phi(f: Double, rate: Double) = sin(PI * f / rate).let { 4 * it * it }

    fun curve(coefs: List<Coefs>, f: Double, rate: Double): Double {
        val p = phi(f, rate)
        return 10 * log10(coefs.fold(1.0) { v, c -> v * c.power(p) })
    }

    // Neighbors spill into each other, so each band's own gain is solved for.
    fun design(sliders: FloatArray, rate: Double): List<Coefs> {
        val n = bandsAt(rate)
        val out = DoubleArray(10)
        if (n > 0 && sliders.any { it != 0f }) {
            val at = DoubleArray(10) { 17.0 }
            repeat(3) {
                val a = Array(10) { DoubleArray(10) }
                val b = DoubleArray(10)
                val coefs = List(10) { design(it, at[it], rate) }
                for (k in 0 until 2 * n - 1) {
                    val (i, j) = k / 2 to (k + 1) / 2
                    val f = sqrt(BANDS[i].toDouble() * BANDS[j])
                    val t = (sliders[i] + sliders[j]) / 2.0
                    val w = if (k % 2 == 0) 30.0 else 1.0
                    val p = phi(f, rate)
                    val row = DoubleArray(10) { m -> if (m < n) 10 * log10(coefs[m].power(p)) / at[m] else 0.0 }
                    for (r in 0 until n) {
                        b[r] += w * row[r] * t
                        for (c in 0 until n) a[r][c] += w * row[r] * row[c]
                    }
                }
                val x = solve(a, b, n)
                for (m in 0 until n) {
                    out[m] = x[m].coerceIn(-36.0, 36.0)
                    at[m] = abs(x[m]).coerceIn(1.0, 36.0)
                }
            }
        }
        return List(10) { design(it, out[it], rate) }
    }

    private fun solve(a: Array<DoubleArray>, b: DoubleArray, n: Int): DoubleArray {
        for (c in 0 until n) {
            val p = (c until n).maxBy { abs(a[it][c]) }
            a[c] = a[p].also { a[p] = a[c] }
            b[c] = b[p].also { b[p] = b[c] }
            for (r in c + 1 until n) {
                val k = a[r][c] / a[c][c]
                for (m in c until n) a[r][m] -= k * a[c][m]
                b[r] -= k * b[c]
            }
        }
        val x = DoubleArray(10)
        for (c in n - 1 downTo 0) x[c] = (b[c] - (c + 1 until n).sumOf { a[c][it] * x[it] }) / a[c][c]
        return x
    }
}

// The desktop app's bass boost: a low shelf at 100 Hz on top of the equalizer, up to 10 dB.
class Bass(private val rate: Double, channels: Int, amount: Int) {
    private var from = 0.0
    private var target = amount / 10.0
    private var db = target
    private var step = 1.0
    private var at = 0
    private var k = shelf()
    private val state = Array(channels) { DoubleArray(2) }
    var on = amount > 0
        private set

    fun set(amount: Int) {
        if (amount / 10.0 == target) return
        from = db
        target = amount / 10.0
        step = 0.0
        on = true
    }

    private fun shelf(): EqMath.Coefs {
        val a = 10.0.pow(db / 40)
        val w = 2 * PI * 100 / rate
        val slope = 2 * sqrt(a) * sin(w) * sqrt(0.5)
        val (up, down, c) = Triple(a + 1, a - 1, cos(w))
        val a0 = up + down * c + slope
        return EqMath.Coefs(a * (up - down * c + slope) / a0, 2 * a * (down - up * c) / a0, a * (up - down * c - slope) / a0, -2 * (down + up * c) / a0, (up + down * c - slope) / a0)
    }

    fun process(frame: DoubleArray) {
        if (at == 0) {
            if (step < 1) {
                step = min(1.0, step + 32 / (0.15 * rate))
                db = from + (target - from) * step
                k = shelf()
            } else if (db == 0.0 && state.all { z -> z.all { abs(it) < 1e-7 } }) {
                on = false
                return
            }
        }
        at = (at + 1) % 32
        for (c in frame.indices) {
            val (x, z) = frame[c] to state[c]
            val y = k.b0 * x + z[0]
            z[0] = k.b1 * x - k.a1 * y + z[1]
            z[1] = k.b2 * x - k.a2 * y
            frame[c] = y
        }
    }
}

// The desktop app's limiter: what is boosted keeps its strength, and only peaks past -1 dB are turned down.
// It looks 5 ms ahead, so it's down before a peak comes out. The sound is always that much behind.
class Limiter(rate: Int, private val channels: Int) {
    private val ahead = max(2, rate / 200)
    private val delay = DoubleArray(ahead * channels)
    val held get() = min(n, ahead.toLong()).toInt()
    // The loudest of the frames still to come out, in falling order: each one's number and height.
    private val numbers = LongArray(ahead + 1)
    private val heights = DoubleArray(ahead + 1)
    private var first = 0
    private var count = 0
    private var n = 0L
    private var gain = 1.0
    private val attack = 1 - exp(-6.0 / (ahead - 1))
    private val release = 1 - exp(-1.0 / (0.1 * rate))

    // Off, it only lets go of what it still holds.
    fun process(frame: DoubleArray, on: Boolean) {
        var peak = 0.0
        val at = (n % ahead).toInt() * channels
        for (c in 0 until channels) {
            val x = frame[c]
            peak = max(peak, abs(x))
            frame[c] = delay[at + c] * gain
            delay[at + c] = x
        }
        if (!on) peak = 0.0
        while (count > 0 && heights[(first + count - 1) % heights.size] <= peak) count--
        val end = (first + count++) % heights.size
        numbers[end] = n
        heights[end] = peak
        while (numbers[first] + ahead <= n) {
            first = (first + 1) % heights.size
            count--
        }
        n++
        val want = if (heights[first] > CEILING) CEILING / heights[first] else 1.0
        gain += (want - gain) * if (want < gain) attack else release
        if (want == 1.0 && gain > 0.99999) gain = 1.0
    }

    companion object {
        const val CEILING = 0.891
    }
}

// Loudness, equalizer, bass, reverb and the two sides on everything played, gliding so changes don't click.
class SoundProcessor : BaseAudioProcessor() {
    private class Want(val gain: Float, val eq: FloatArray?, val bass: Int, val reverb: Reverb.Want, val stereo: Stereo.Want)

    @Volatile private var want = Want(1f, null, 0, Reverb.Want(), Stereo.Want())
    private var made: Want? = null
    private var coefs: List<EqMath.Coefs> = emptyList()
    private var goal = 1.0
    private var level = 1.0
    private var state = Array(0) { DoubleArray(20) }
    private var frame = DoubleArray(0)
    private var bass: Bass? = null
    private var limiter: Limiter? = null
    private var reverb: Reverb? = null
    private var stereo: Stereo? = null
    private var step = 0.001

    fun set(gainDb: Float, eq: FloatArray?, bass: Int = 0, reverb: Reverb.Want = Reverb.Want(), stereo: Stereo.Want = Stereo.Want()) {
        want = Want(10f.pow(gainDb / 20), eq?.takeIf { g -> g.any { it != 0f } }, bass.coerceIn(0, 100), reverb, stereo)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        state = Array(inputAudioFormat.channelCount) { DoubleArray(20) }
        frame = DoubleArray(inputAudioFormat.channelCount)
        bass = Bass(inputAudioFormat.sampleRate.toDouble(), inputAudioFormat.channelCount, want.bass)
        limiter = Limiter(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        reverb = Reverb(inputAudioFormat.sampleRate.toDouble()).also { it.set(want.reverb, true) }
        stereo = Stereo(inputAudioFormat.sampleRate.toDouble()).also { it.set(want.stereo, true) }
        step = 1.0 / (0.05 * inputAudioFormat.sampleRate)
        made = null
        prepare()
        level = goal
    }

    private fun prepare() {
        val w = want
        if (w === made) return
        val rate = inputAudioFormat.sampleRate.toDouble()
        coefs = w.eq?.let { EqMath.design(it, rate) }.orEmpty()
        goal = w.gain.toDouble()
        bass?.set(w.bass)
        reverb?.set(w.reverb)
        stereo?.set(w.stereo)
        made = w
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        prepare()
        val out = replaceOutputBuffer(size)
        val channels = inputAudioFormat.channelCount
        while (inputBuffer.remaining() >= 2 * channels) {
            level = if (level < goal) min(goal, level + step) else max(goal, level - step)
            for (c in 0 until channels) frame[c] = filter(inputBuffer.short / 32768.0, state[c]) * level
            val low = bass?.takeIf { it.on }
            low?.process(frame)
            val room = reverb?.takeIf { it.on }
            room?.process(frame)
            val sides = stereo?.takeIf { it.on }
            sides?.process(frame)
            limiter?.process(frame, coefs.isNotEmpty() || low != null || room != null || sides?.boosts == true || level > 1)
            for (x in frame) out.putShort(whole(x))
        }
        out.flip()
    }

    private fun filter(sample: Double, z: DoubleArray): Double {
        var x = sample
        for (i in coefs.indices) {
            val k = coefs[i]
            val y = k.b0 * x + z[2 * i]
            z[2 * i] = k.b1 * x - k.a1 * y + z[2 * i + 1]
            z[2 * i + 1] = k.b2 * x - k.a2 * y
            x = y
        }
        return x
    }

    // What was held back in the limiter at the end of the music.
    override fun onQueueEndOfStream() {
        val l = limiter ?: return
        val out = replaceOutputBuffer(l.held * 2 * inputAudioFormat.channelCount)
        repeat(l.held) {
            frame.fill(0.0)
            l.process(frame, true)
            for (x in frame) out.putShort(whole(x))
        }
        out.flip()
    }

    // Exactly what came in, when nothing was changed.
    private fun whole(x: Double): Short = (x * 32768).roundToInt().coerceIn(-32768, 32767).toShort()
}
