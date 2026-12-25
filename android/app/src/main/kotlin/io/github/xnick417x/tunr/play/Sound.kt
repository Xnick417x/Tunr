package io.github.xnick417x.tunr.play

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tanh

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

    // How far to turn down so the curve's highest point doesn't clip.
    fun headroom(coefs: List<Coefs>, rate: Double): Double {
        val peak = (0..480).maxOf { curve(coefs, 10 * (rate / 20.0).pow(it / 480.0), rate) }
        return if (peak > 0) -(peak + 0.1) else 0.0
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
    private var gain = 1.0
    private val rest = 1.0 / (0.25 * rate)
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

    // What it lifts past full scale is turned down at once, and comes back slowly.
    fun process(frame: DoubleArray) {
        if (at == 0) {
            if (step < 1) {
                step = min(1.0, step + 32 / (0.15 * rate))
                db = from + (target - from) * step
                k = shelf()
            } else if (db == 0.0 && gain == 1.0 && state.all { z -> z.all { abs(it) < 1e-7 } }) {
                on = false
                return
            }
        }
        at = (at + 1) % 32
        var peak = 0.0
        for (c in frame.indices) {
            val (x, z) = frame[c] to state[c]
            val y = k.b0 * x + z[0]
            z[0] = k.b1 * x - k.a1 * y + z[1]
            z[1] = k.b2 * x - k.a2 * y
            frame[c] = y
            peak = max(peak, abs(y))
        }
        gain = min(1.0, gain + rest)
        if (peak * gain > 0.9) gain = 0.9 / peak
        for (c in frame.indices) frame[c] *= gain
    }
}

// Loudness, equalizer and bass on everything played, gliding so changes don't click.
class SoundProcessor : BaseAudioProcessor() {
    private class Want(val gain: Float, val eq: FloatArray?, val bass: Int)

    @Volatile private var want = Want(1f, null, 0)
    private var made: Want? = null
    private var coefs: List<EqMath.Coefs> = emptyList()
    private var goal = 1.0
    private var level = 1.0
    private var state = Array(0) { DoubleArray(20) }
    private var frame = DoubleArray(0)
    private var bass: Bass? = null
    private var step = 0.001

    fun set(gainDb: Float, eq: FloatArray?, bass: Int = 0) {
        want = Want(10f.pow(gainDb / 20), eq?.takeIf { g -> g.any { it != 0f } }, bass.coerceIn(0, 100))
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        state = Array(inputAudioFormat.channelCount) { DoubleArray(20) }
        frame = DoubleArray(inputAudioFormat.channelCount)
        bass = Bass(inputAudioFormat.sampleRate.toDouble(), inputAudioFormat.channelCount, want.bass)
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
        goal = w.gain * if (coefs.isEmpty()) 1.0 else 10.0.pow(EqMath.headroom(coefs, rate) / 20)
        bass?.set(w.bass)
        made = w
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        prepare()
        val out = replaceOutputBuffer(size)
        val low = bass?.takeIf { it.on }
        if (coefs.isEmpty() && goal == 1.0 && level == 1.0 && low == null) {
            out.put(inputBuffer)
        } else {
            val channels = inputAudioFormat.channelCount
            while (inputBuffer.remaining() >= 2 * channels) {
                level = if (level < goal) min(goal, level + step) else max(goal, level - step)
                for (c in 0 until channels) frame[c] = filter(inputBuffer.short / 32768.0, state[c]) * level
                low?.process(frame)
                for (x in frame) out.putShort(limit(x))
            }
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

    // Untouched up to 90 %, then rounded off instead of cut.
    private fun limit(x: Double): Short {
        val a = abs(x)
        val y = if (a <= 0.9) a else 0.9 + 0.1 * tanh((a - 0.9) / 0.1)
        return ((if (x < 0) -y else y) * 32767).toInt().toShort()
    }
}
