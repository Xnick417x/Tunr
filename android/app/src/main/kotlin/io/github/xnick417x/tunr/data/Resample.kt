package io.github.xnick417x.tunr.data

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// Stereo sound from one rate to another, through a windowed sinc.
class Resample(from: Int, to: Int) {
    private val step = from.toDouble() / to
    private val same = from == to
    private val cutoff = minOf(1.0, 1 / step) * 0.95
    private val width = 16 / cutoff
    private val half = ceil(width).toInt()
    private val table = FloatArray((width * FINE).toInt() + 3) { i ->
        val x = i / FINE.toDouble()
        if (x >= width) 0f else {
            val u = PI * x / width
            val s = PI * cutoff * x
            (cutoff * (if (x == 0.0) 1.0 else sin(s) / s) * (0.42 + 0.5 * cos(u) + 0.08 * cos(2 * u))).toFloat()
        }
    }
    private val ring = FloatArray(2 * SIZE)
    private var came = 0L
    private var at = 0.0

    var out = ShortArray(8192)
        private set
    var size = 0

    fun put(left: Short, right: Short) {
        if (same) return add(left, right)
        push(left.toFloat(), right.toFloat())
        while (at + half < came) {
            mix()
            at += step
        }
    }

    // The end of the music, for which nothing comes after.
    fun finish() {
        if (same) return
        val end = came
        while (at < end) {
            while (at + half >= came) push(0f, 0f)
            mix()
            at += step
        }
    }

    private fun push(left: Float, right: Float) {
        val i = (came++ and MASK).toInt() * 2
        ring[i] = left
        ring[i + 1] = right
    }

    private fun mix() {
        val base = at.toLong()
        var (l, r) = 0f to 0f
        var sum = 0f
        for (k in maxOf(0, base - half + 1)..base + half) {
            val p = abs(k - at) * FINE
            val n = p.toInt()
            if (n + 1 >= table.size) continue
            val w = table[n] + (table[n + 1] - table[n]) * (p - n).toFloat()
            val i = (k and MASK).toInt() * 2
            l += w * ring[i]
            r += w * ring[i + 1]
            sum += w
        }
        if (base < half) sum = 1f
        add(whole(l / sum), whole(r / sum))
    }

    private fun whole(x: Float) = x.roundToInt().coerceIn(-32768, 32767).toShort()

    private fun add(l: Short, r: Short) {
        if (size + 2 > out.size) out = out.copyOf(out.size * 2)
        out[size++] = l
        out[size++] = r
    }

    private companion object {
        const val FINE = 128
        const val SIZE = 1024
        const val MASK = SIZE - 1L
    }
}
