// Copyright (C) 2026 InterTune (github.com/ItzSkyeYT/InterTune), GPL-3.0. Changed for Aeri, then for Tunr.

package io.github.xnick417x.tunr.recognize

import okio.Buffer
import okio.ByteString.Companion.toByteString
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max

// What a fingerprint is made from: 16,000 samples a second of one channel, 16 bits each.
const val SAMPLE_RATE = 16_000

// A loud point in the sound: when it comes (pass, 125 of them a second), how loud it is, and its pitch, in 64ths of a step of 7.8 Hz.
data class Peak(val pass: Int, val magnitude: Int, val bin: Int)

// What Shazam knows a song by: the loud points of a piece of sound, in four bands of pitch (250 to 520 Hz, then up to 1450, 3500 and 5500).
class Fingerprint(val samples: Int, val bands: List<List<Peak>>) {
    val peaks: Int get() = bands.sumOf { it.size }

    val durationMs: Long get() = samples * 1000L / SAMPLE_RATE

    // In Shazam's own format.
    fun toBytes(): ByteArray {
        val chunks = Buffer()
        bands.forEachIndexed { i, peaks ->
            if (peaks.isEmpty()) return@forEachIndexed
            val band = Buffer()
            var at = 0
            for (p in peaks) {
                // Too long after the last for one byte: a mark, and the pass itself.
                if (p.pass - at >= 255) {
                    band.writeByte(0xff)
                    band.writeIntLe(p.pass)
                    at = p.pass
                }
                band.writeByte(p.pass - at)
                band.writeShortLe(p.magnitude)
                band.writeShortLe(p.bin)
                at = p.pass
            }
            val size = band.size.toInt()
            chunks.writeIntLe(BAND + i)
            chunks.writeIntLe(size)
            chunks.writeAll(band)
            repeat((4 - size % 4) % 4) { chunks.writeByte(0) }
        }
        val size = chunks.size.toInt() + 8
        // Everything after the checksum, which is of this.
        val rest = Buffer()
        rest.writeIntLe(size)
        rest.writeIntLe(MAGIC_2)
        repeat(3) { rest.writeIntLe(0) }
        rest.writeIntLe(RATE_16K shl 27)
        repeat(2) { rest.writeIntLe(0) }
        rest.writeIntLe(samples + (SAMPLE_RATE * 0.24f).toInt())
        rest.writeIntLe((15 shl 19) + 0x40000)
        rest.writeIntLe(0x40000000)
        rest.writeIntLe(size)
        rest.writeAll(chunks)
        val bytes = rest.readByteArray()
        val crc = CRC32().apply { update(bytes) }.value.toInt()
        return Buffer().writeIntLe(MAGIC_1).writeIntLe(crc).write(bytes).readByteArray()
    }

    fun toUri(): String = "data:audio/vnd.shazam.sig;base64," + toBytes().toByteString().base64()

    companion object {
        private const val MAGIC_1 = 0xcafe2580.toInt()
        private const val MAGIC_2 = 0x94119c00.toInt()
        private const val BAND = 0x60030040

        // The format's number for 16 kHz.
        private const val RATE_16K = 3

        // Of the first size samples of sound.
        fun of(sound: ShortArray, size: Int = sound.size): Fingerprint {
            val finder = PeakFinder()
            for (at in 0..size - PeakFinder.STEP step PeakFinder.STEP) finder.hear(sound, at)
            return Fingerprint(size, finder.bands.map { it.toList() })
        }
    }
}

// Finds the peaks, STEP samples at a time: the spectrum of the last 2048, spread a little over its neighbors in pitch and in time, and the points that stand above everything around them 46 steps back.
private class PeakFinder {
    val bands = List(4) { ArrayList<Peak>() }

    // The last SIZE samples, the oldest at recentAt.
    private val recent = ShortArray(SIZE)
    private var recentAt = 0
    private val windowed = FloatArray(SIZE)
    private val fft = Fft(SIZE)

    // The last KEPT spectra, as they were and spread, each at its pass's number within KEPT.
    private val spectra = Array(KEPT) { FloatArray(BINS) }
    private val spread = Array(KEPT) { FloatArray(BINS) }
    private var done = 0

    fun hear(sound: ShortArray, at: Int) {
        sound.copyInto(recent, recentAt, at, at + STEP)
        recentAt = (recentAt + STEP) and (SIZE - 1)
        transform()
        spreadOut()
        done++
        if (done >= BACK) pick()
    }

    private fun kept(pass: Int): Int = pass and (KEPT - 1)

    private fun transform() {
        for (i in 0 until SIZE) windowed[i] = recent[(i + recentAt) and (SIZE - 1)] * WINDOW[i]
        val out = spectra[kept(done)]
        fft.power(windowed, out)
        for (i in out.indices) out[i] = max(out[i] / 131_072f, 1e-10f)
    }

    private fun spreadOut() {
        val s = spread[kept(done)]
        spectra[kept(done)].copyInto(s)
        // In pitch: only bins not written yet are read, so it doesn't run on.
        for (i in 0..BINS - 3) s[i] = max(s[i], max(s[i + 1], s[i + 2]))
        // In time, over the passes before.
        for (before in EARLIER) {
            val f = spread[kept(done - before)]
            for (i in f.indices) f[i] = max(f[i], s[i])
        }
    }

    private fun pick() {
        val now = spectra[kept(done - BACK)]
        val around = spread[kept(done - 49)]
        for (bin in 10..1014) {
            val v = now[bin]
            if (v < 1f / 64f || v < around[bin - 1]) continue
            var most = 0f
            for (o in PITCH_NEIGHBORS) most = max(most, around[bin + o])
            if (v <= most) continue
            for (o in TIME_NEIGHBORS) most = max(most, spread[kept(done + o)][bin - 1])
            if (v <= most) continue
            // Where the peak is between the bins, from how loud the ones beside it are.
            val loud = loudness(v)
            val before = loudness(now[bin - 1])
            val after = loudness(now[bin + 1])
            val bend = loud * 2f - before - after
            // Too flat to place.
            if (bend <= 0f) continue
            val at = (bin * 64 + ((after - before) * 32f / bend).toInt()) and 0xffff
            val band = when ((at * (SAMPLE_RATE / 2f / 1024f / 64f)).toInt()) {
                in 250..519 -> 0
                in 520..1449 -> 1
                in 1450..3499 -> 2
                in 3500..5500 -> 3
                else -> continue
            }
            bands[band] += Peak(done - BACK, loud.toInt().coerceIn(0, 0xffff), at)
        }
    }

    private fun loudness(v: Float): Float = max(ln(v), 1f / 64f) * 1477.3f + 6144f

    companion object {
        const val STEP = 128
        private const val SIZE = 2048
        private const val BINS = SIZE / 2 + 1
        private const val KEPT = 256

        // How many passes back a peak is picked: what comes after it is known by then.
        private const val BACK = 46

        private val EARLIER = intArrayOf(1, 3, 6)
        private val PITCH_NEIGHBORS = intArrayOf(-10, -7, -4, -3, 1, 2, 5, 8)
        private val TIME_NEIGHBORS = intArrayOf(-53, -45, 165, 172, 179, 186, 193, 200, 214, 221, 228, 235, 242, 249)

        // A Hann window of 2050 points without its zero ends.
        private val WINDOW = FloatArray(SIZE) { (0.5 - 0.5 * cos(2.0 * PI * (it + 1) / (SIZE + 1))).toFloat() }
    }
}

// A Fourier transform of size samples (a power of two), in single precision as the fingerprint's format is.
internal class Fft(private val size: Int) {
    private val levels = Integer.numberOfTrailingZeros(size)
    private val cosines = FloatArray(size / 2) { cos(2.0 * PI * it / size).toFloat() }
    private val sines = FloatArray(size / 2) { kotlin.math.sin(2.0 * PI * it / size).toFloat() }
    private val re = FloatArray(size)
    private val im = FloatArray(size)

    init {
        require(size > 1 && size and (size - 1) == 0) { "$size is no power of two" }
    }

    // The power (the magnitude squared) in input's bins 0 to size / 2, into out.
    fun power(input: FloatArray, out: FloatArray) {
        for (i in 0 until size) re[Integer.reverse(i) ushr (32 - levels)] = input[i]
        im.fill(0f)
        var half = 1
        while (half < size) {
            val step = size / (half * 2)
            for (start in 0 until size step half * 2) {
                var k = 0
                for (a in start until start + half) {
                    val b = a + half
                    val r = re[b] * cosines[k] + im[b] * sines[k]
                    val i = im[b] * cosines[k] - re[b] * sines[k]
                    re[b] = re[a] - r
                    im[b] = im[a] - i
                    re[a] += r
                    im[a] += i
                    k += step
                }
            }
            half *= 2
        }
        for (i in out.indices) out[i] = re[i] * re[i] + im[i] * im[i]
    }
}
