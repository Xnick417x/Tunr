package io.github.xnick417x.tunr.data

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

// How strongly a sound starts at each hundredth of a second, summed over the bands a voice is in.
class Onsets(private val rate: Int, seconds: Int) : Ear {
    private class Filter(rate: Int, at: Float, high: Boolean) {
        private val w = 2 * PI * at / rate
        private val alpha = sin(w) / sqrt(2.0)
        private val b = ((if (high) 1 + cos(w) else 1 - cos(w)) / 2 / (1 + alpha)).toFloat()
        private val mid = if (high) -2 * b else 2 * b
        private val a1 = (-2 * cos(w) / (1 + alpha)).toFloat()
        private val a2 = ((1 - alpha) / (1 + alpha)).toFloat()
        private var z1 = 0f
        private var z2 = 0f

        fun of(x: Float): Float {
            val y = b * x + z1
            z1 = mid * x - a1 * y + z2
            z2 = b * x - a2 * y
            return y
        }
    }

    private val hop = rate / 100
    private val bands = listOf(250f to 600f, 600f to 1200f, 1200f to 2400f, 2400f to 4800f).map { (lo, hi) -> arrayOf(Filter(rate, lo, true), Filter(rate, lo, true), Filter(rate, hi, false), Filter(rate, hi, false)) }
    private val power = Array(bands.size) { FloatArray(seconds * 100) }
    private var heard = 0
    override val full get() = heard >= power[0].size * hop

    override fun add(sample: Float) {
        if (full) return
        val slot = heard++ / hop
        for (n in bands.indices) {
            var x = sample
            for (f in bands[n]) x = f.of(x)
            power[n][slot] += x * x
        }
    }

    override fun starts(): FloatArray {
        val size = heard / hop
        val out = FloatArray(size)
        for (p in power) {
            val loud = FloatArray((size - 1).coerceAtLeast(0)) { ln(20 + sqrt((p[it] + p[it + 1]) / (2 * hop))) }
            for (i in 5 until loud.size - 3) out[i] += ((loud[i + 1] + loud[i + 2] + loud[i + 3] - loud[i - 1] - loud[i - 2] - loud[i - 3]) / 3).coerceIn(0f, 1.2f)
        }
        return out
    }
}

// Where a word is told to start and where its sound is found differ by this much when both are right.
private const val USUAL = 70

// How much later the words are sung than told, in milliseconds, how clear that is, and how clear the next best place is.
class Sung(private val at: Int, val sure: Double, private val next: Double) {
    val clear get() = sure >= 3.8 && sure - next >= 1.0
    val later get() = if (clear && abs(at) >= 50) at else 0

    // Uneven times fit nowhere well, so another source that does fit, and about where it says, is better.
    fun beats(other: Sung) = !other.clear && sure - other.sure >= 0.4 && sure - next >= 0.8 && abs(at) <= 300

    override fun toString() = "%+d ms (%.1f, %.1f)".format(at, sure, next) + if (clear) "" else " unclear"
}

// Moved to where they're sung. Those that aren't clear go by the clearest, or by three that agree, where they're the same all through.
fun List<Lyrics>.follow(told: List<Sung?>): List<Lyrics> {
    val moved = mapIndexed { i, l -> l.moved(told[i]?.later ?: 0) }
    val best = indices.filter { told[it]?.clear == true }.maxByOrNull { told[it]!!.sure } ?: moved.agreed() ?: return moved
    return moved.mapIndexed { i, l -> if (l.own || !l.synced || told[i]?.clear == true) l else l.shiftFrom(moved[best])?.takeIf { abs(it) in 350..15_000 }?.let { l.moved(-it) } ?: l }
}

// The one two other sources time the same.
private fun List<Lyrics>.agreed(): Int? = indices.filter { this[it].synced && !this[it].own }.map { i ->
    i to indices.filter { this[it].source() != this[i].source() && this[it].synced && abs(this[it].shiftFrom(this[i]) ?: 9_999) < 350 }.distinctBy { this[it].source() }.size
}.maxByOrNull { it.second }?.takeIf { it.second >= 2 }?.first

fun Lyrics.sung(starts: FloatArray): Sung? {
    val told = lines.flatMap { l -> l.parts.filter { it.text.isNotBlank() }.map { it.start } }.distinct().filter { it < starts.size * 10 - 3_000 }
    if (told.size < 40) return null
    val peak = FloatArray(starts.size) { i -> maxOf(starts[i], starts.getOrElse(i - 1) { 0f }, starts.getOrElse(i + 1) { 0f }) }
    val moves = (-3_000..3_000 step 10).toList()
    val fit = moves.map { by ->
        var sum = 0.0
        var n = 0
        for (t in told) peak.getOrNull(Math.floorDiv(t + by, 10))?.let { sum += it; n++ }
        if (n == 0) 0.0 else sum / n
    }
    val middle = fit.sorted()[fit.size / 2]
    val mean = fit.average()
    val spread = sqrt(fit.sumOf { (it - mean) * (it - mean) } / fit.size)
    if (spread < 1e-6) return null
    val best = fit.indices.maxBy { fit[it] }
    val next = fit.indices.filter { abs(it - best) > 15 }.maxOf { fit[it] }
    return Sung(moves[best] - USUAL, (fit[best] - middle) / spread, (next - middle) / spread)
}
