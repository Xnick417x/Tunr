package io.github.xnick417x.tunr.play

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

val CROSSFEEDS = listOf("off", "light", "medium", "strong")
val ROOMS = listOf("room", "hall", "big_hall")

private fun toward(v: Double, to: Double, by: Double) = if (abs(to - v) <= by) to else if (to > v) v + by else v - by

// Aeri's mono, balance and crossfeed (audio/stereo.rs), with the filters of libbs2b by Boris Mikhaylov.
class Stereo(private val rate: Double) {
    data class Want(val crossfeed: String = "off", val mono: Boolean = false, val balance: Int = 0)

    private class Filter(cut: Double, feed: Double, rate: Double) {
        private val low = feed * -5 / 6 - 3
        private val gLow = 10.0.pow(low / 20)
        private val gHigh = 1 - 10.0.pow((feed / 6 - 3) / 20)
        private val xLow = exp(-2 * PI * cut / rate)
        private val xHigh = exp(-2 * PI * cut * 2.0.pow((low - 20 * log10(gHigh)) / 12) / rate)
        private val gain = 1 / (1 - gHigh + gLow)
        private val lo = DoubleArray(2)
        private val hi = DoubleArray(2)
        private val last = DoubleArray(2)

        fun run(l: Double, r: Double, out: DoubleArray) {
            for (i in 0..1) {
                val x = if (i == 0) l else r
                lo[i] = gLow * (1 - xLow) * x + xLow * lo[i]
                hi[i] = (1 - gHigh * (1 - xHigh)) * x - xHigh * last[i] + xHigh * hi[i]
                last[i] = x
            }
            out[0] = (hi[0] + lo[1]) * gain
            out[1] = (hi[1] + lo[0]) * gain
        }
    }

    private val step = 1 / (0.02 * rate)
    private var want = Want()
    private var kind = "off"
    private var filter: Filter? = null
    private val wet = DoubleArray(2)
    private var mix = 0.0
    private var mono = 0.0
    private var pan = 0.0
    private var left = 1.0
    private var right = 1.0

    val on get() = want != Want() || mix > 0 || mono > 0 || pan != 0.0

    // Crossfeed and balance can take a peak past where it was.
    val boosts get() = mix > 0 || pan != 0.0

    // A stream that starts takes the settings as they are, without gliding.
    fun set(w: Want, now: Boolean = false) {
        want = w
        if (now) {
            change()
            mix = if (filter != null && !w.mono) 1.0 else 0.0
            mono = if (w.mono) 1.0 else 0.0
            pan = w.balance / 100.0
            sides()
        }
    }

    private fun change() {
        kind = want.crossfeed
        filter = when (kind) {
            "light" -> Filter(650.0, 9.5, rate)
            "medium" -> Filter(700.0, 6.0, rate)
            "strong" -> Filter(700.0, 4.5, rate)
            else -> null
        }
    }

    // As loud as before in all: one side comes up a little as the other goes.
    private fun sides() {
        val t = (pan.coerceIn(-1.0, 1.0) + 1) * PI / 4
        left = if (pan == 0.0) 1.0 else sqrt(2.0) * cos(t)
        right = if (pan == 0.0) 1.0 else sqrt(2.0) * sin(t)
    }

    fun process(frame: DoubleArray) {
        if (frame.size < 2 || !on) return
        if (mix == 0.0 && kind != want.crossfeed) change()
        mix = toward(mix, if (filter != null && kind == want.crossfeed && !want.mono) 1.0 else 0.0, step)
        mono = toward(mono, if (want.mono) 1.0 else 0.0, step)
        if (pan != want.balance / 100.0) {
            pan = toward(pan, want.balance / 100.0, step * 2)
            sides()
        }
        var l = frame[0]
        var r = frame[1]
        filter?.let {
            it.run(l, r, wet)
            l += mix * (wet[0] - l)
            r += mix * (wet[1] - r)
        }
        val mid = (l + r) / 2
        frame[0] = (l + mono * (mid - l)) * left
        frame[1] = (r + mono * (mid - r)) * right
    }
}

// Aeri's reverb (audio/reverb.rs): the plate of J. Dattorro's "Effect Design, Part 1".
class Reverb(private val rate: Double) {
    data class Want(val amount: Int = 0, val room: String = "room")

    private class Shape(val size: Double, val decay: Double, val damping: Double, val pre: Int, val gain: Double)

    private class Line(val len: Int, spare: Int = 0) {
        private val buf = FloatArray((len + spare + 1).let { n -> if (Integer.bitCount(n) == 1) n else Integer.highestOneBit(n) shl 1 })
        private val mask = buf.size - 1
        private var at = 0

        fun push(v: Double) {
            at = (at - 1) and mask
            buf[at] = v.toFloat()
        }

        fun get(n: Int) = buf[(at + n) and mask].toDouble()

        fun between(n: Double): Double {
            val i = n.toInt()
            return get(i) + (get(i + 1) - get(i)) * (n - i)
        }

        fun last() = get(len - 1)
    }

    private class Smear(len: Int, spare: Int, private val g: Double) {
        val line = Line(len, spare)

        fun run(x: Double, swing: Double = 0.0): Double {
            val late = if (swing == 0.0) line.last() else line.between(line.len - 1 + swing)
            val w = x - g * late
            line.push(w)
            return late + g * w
        }
    }

    private inner class Half(n: Int, private val size: Double) {
        private fun len(n: Int) = this@Reverb.len(n, size)
        private val swing = 12 * scale * size
        private val drift = Smear(len(HALVES[n][0]), (swing * 2).toInt() + 2, -0.7)
        private val first = Line(len(HALVES[n][1]))
        private val second = Smear(len(HALVES[n][2]), 0, 0.5)
        val last = Line(len(HALVES[n][3]))
        private var damped = 0.0
        private val turn = 2 * PI * DRIFT[n] / rate
        private var angle = n * PI / 2

        fun run(x: Double, s: Shape) {
            angle = (angle + turn) % (2 * PI)
            val late = first.last()
            first.push(drift.run(x, swing * (1 + sin(angle)) + 1e-9))
            damped += (1 - s.damping) * (late - damped)
            last.push(second.run(damped * s.decay))
        }

        fun stage(n: Int) = when (n) {
            1 -> first
            2 -> second.line
            else -> last
        }
    }

    // What the room adds is read from seven places for each side, and loses its lows.
    private inner class Side(places: Array<IntArray>, halves: List<Half>, size: Double) {
        private val lines = places.map { halves[it[0]].stage(it[1]) }.toTypedArray()
        private val back = IntArray(places.size) { (places[it][2] * scale * size).toInt() }
        private val sign = IntArray(places.size) { places[it][3] }
        private val keep = exp(-2 * PI * 180 / rate)
        private var last = 0.0
        private var out = 0.0

        fun read(): Double {
            var x = 0.0
            for (i in lines.indices) x += sign[i] * lines[i].get(back[i])
            out = keep * (out + x - last) + 1e-20
            last = x
            return out
        }
    }

    private inner class Plate(size: Double) {
        private val pre = Line((0.06 * rate).toInt() + 1)
        private var band = 0.0
        private val smears = listOf(142 to 0.75, 107 to 0.75, 379 to 0.625, 277 to 0.625).map { (n, g) -> Smear(len(n, size), 0, g) }.toTypedArray()
        private val halves = List(2) { Half(it, size) }
        private val one = halves[0]
        private val two = halves[1]
        private val sides = Array(2) { Side(PLACES[it], halves, size) }

        fun run(input: Double, s: Shape) {
            pre.push(input)
            band += 0.72 * (pre.get(s.pre) - band)
            var x = band
            for (d in smears) x = d.run(x)
            val (a, b) = two.last.last() * s.decay to one.last.last() * s.decay
            one.run(x + a, s)
            two.run(x + b, s)
        }

        fun side(n: Int) = sides[n].read()
    }

    private val scale = rate / 29_761
    private fun len(n: Int, size: Double) = (n * scale * size).roundToInt().coerceAtLeast(1)

    private val step = MOST / (0.05 * rate)
    private var want = Want()
    private var room = "room"
    private var shape = shape(room)
    private var plate: Plate? = null
    private var goal = 0.0
    private var mix = 0.0

    val on get() = mix > 0 || goal > 0

    // They differ in size and not only in how long they ring, or music hides which one it is.
    private fun shape(room: String) = when (room) {
        "hall" -> Shape(1.0, 0.55, 0.3, (0.026 * rate).toInt(), 0.68)
        "big_hall" -> Shape(1.5, 0.68, 0.2, (0.055 * rate).toInt(), 0.85)
        else -> Shape(0.35, 0.3, 0.3, (0.002 * rate).toInt(), 0.6)
    }

    fun set(w: Want, now: Boolean = false) {
        want = w
        goal = w.amount.coerceIn(0, 100) / 100.0 * MOST
        if (now) mix = goal
    }

    fun process(frame: DoubleArray) {
        if (!on) return
        // Another room comes in once the old one is silent, so nothing jumps.
        val other = goal > 0 && room != want.room
        if (other && (mix == 0.0 || plate == null)) {
            room = want.room
            shape = shape(room)
            plate = null
        }
        mix = toward(mix, if (other && plate != null) 0.0 else goal, step)
        if (mix == 0.0) {
            plate = null
            return
        }
        val p = plate ?: Plate(shape.size).also { plate = it }
        val two = frame.size > 1
        p.run((frame[0] + (if (two) frame[1] else frame[0])) / 2, shape)
        val dry = 1 - 0.25 * mix / MOST
        val (l, r) = p.side(0) * shape.gain * mix to p.side(1) * shape.gain * mix
        if (two) {
            frame[0] = frame[0] * dry + l
            frame[1] = frame[1] * dry + r
        } else {
            frame[0] = frame[0] * dry + (l + r) / 2
        }
    }

    private companion object {
        const val MOST = 0.6
        val HALVES = arrayOf(intArrayOf(672, 4453, 1800, 3720), intArrayOf(908, 4217, 2656, 3163))
        val DRIFT = doubleArrayOf(0.53, 0.71)

        // Which half, which of its stages, how far back, and the sign.
        val PLACES = arrayOf(
            arrayOf(intArrayOf(1, 1, 266, 1), intArrayOf(1, 1, 2974, 1), intArrayOf(1, 2, 1913, -1), intArrayOf(1, 3, 1996, 1), intArrayOf(0, 1, 1990, -1), intArrayOf(0, 2, 187, -1), intArrayOf(0, 3, 1066, -1)),
            arrayOf(intArrayOf(0, 1, 353, 1), intArrayOf(0, 1, 3627, 1), intArrayOf(0, 2, 1228, -1), intArrayOf(0, 3, 2673, 1), intArrayOf(1, 1, 2111, -1), intArrayOf(1, 2, 335, -1), intArrayOf(1, 3, 121, -1)),
        )
    }
}
