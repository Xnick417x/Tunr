package io.github.xnick417x.tunr.data

import kotlin.math.abs

// Where the song is, by the screen's clock: the player's own answer jumps, so only its middle is followed.
class Clock {
    private val off = ArrayDeque<Double>()
    private var last = 0L
    private var at = 0.0
    var frames = 0
        private set
    var backward = 0
        private set
    var worst = 0.0
        private set
    private var told = 0L

    fun at(now: Long, real: Long, playing: Boolean, speed: Float): Long {
        val gone = (now - last) / 1e6 * speed
        val first = last == 0L
        last = now
        if (first || !playing || gone > 1_000) {
            if (first || gone > 1_000 || abs(real - at) > 400) at = real.toDouble()
            off.clear()
            told = real
            return at.toLong()
        }
        frames++
        at += gone
        val by = real - at
        off.addLast(by)
        if (off.size > 90) off.removeFirst()
        // Someone moved to another place in the song.
        if (abs(by) > 1_500 || off.size >= 8 && off.takeLast(8).let { l -> l.all { it > 400 } || l.all { it < -400 } }) {
            at = real.toDouble()
            off.clear()
        } else {
            if (real < told) backward++
            if (frames > 90) worst = maxOf(worst, abs(by))
            at += (off.sorted()[off.size / 2] * 0.04).coerceIn(-gone * 0.3, gone * 0.3)
        }
        told = real
        return at.toLong()
    }
}
