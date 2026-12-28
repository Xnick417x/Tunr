package io.github.xnick417x.tunr.data

import kotlin.math.log10
import kotlin.math.sqrt

// What the decoded sound of a part of a song is given to.
interface Ear {
    val full: Boolean

    fun add(x: Float)

    fun starts(): FloatArray
}

// How loud it is, in dB, every 50 ms.
class Levels(rate: Int, seconds: Int) : Ear {
    private val each = rate / 20
    private val out = FloatArray(seconds * 20)
    private var n = 0
    private var held = 0
    private var sum = 0.0

    override val full get() = n >= out.size

    override fun add(x: Float) {
        if (full) return
        val v = x / 32768.0
        sum += v * v
        if (++held < each) return
        out[n++] = (20 * log10(sqrt(sum / held) + 1e-6)).toFloat()
        held = 0
        sum = 0.0
    }

    override fun starts() = out.copyOf(n)

    companion object {
        private fun loud(a: FloatArray, part: Int = 90) = a.sorted().let { it[it.size * part / 100] }

        // Where the music is over, with its last notes: only silence comes after it, as Aeri has it. In seconds, of a part that goes to the song's end.
        fun end(a: FloatArray): Float {
            if (a.isEmpty()) return 0f
            val floor = minOf(loud(a, 95) - 50, -60f)
            return (a.indexOfLast { it > floor } + 1) / 20f
        }

        // For how long it was getting quieter before that, since it was last near its loudest.
        fun fade(a: FloatArray): Float {
            if (a.isEmpty()) return 0f
            val near = loud(a, 95) - 6
            return (end(a) - (a.indexOfLast { it >= near } + 1) / 20f).coerceAtLeast(0f)
        }

        // Where the first sound is, however quiet: only silence is left out.
        fun start(a: FloatArray): Float {
            if (a.isEmpty()) return 0f
            val floor = maxOf(loud(a) - 45, -60f)
            return (a.indexOfFirst { it > floor }.coerceAtLeast(0) / 20f - 0.1f).coerceAtLeast(0f)
        }
    }
}
