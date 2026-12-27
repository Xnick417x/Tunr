package io.github.xnick417x.tunr.data

import kotlin.math.abs
import kotlin.math.sqrt

// A video's sound beside the album version's, both as Onsets gives them: where each part of the album's is in the video's.
class Twin private constructor(private val album: FloatArray, private val video: FloatArray, private val by: IntArray) {
    // How much later the video has what the album has at this time, in milliseconds.
    fun later(ms: Int): Int {
        val at = ms / 10
        val near = at / STEP
        val told = (near - WIDE / STEP..near + 1).mapNotNull { by.getOrNull(it) }.distinct().ifEmpty { listOf(by.last()) }
        return 10 * if (told.size == 1) told[0] else told.maxBy { alike(album, video, at, it, 120) }
    }

    // For the next time the video plays.
    fun save(): ByteArray = java.nio.ByteBuffer.allocate(12 + by.size * 4 + album.size + video.size).run {
        putInt(by.size).putInt(album.size).putInt(video.size)
        by.forEach(::putInt)
        for (a in listOf(album, video)) for (x in a) put((x * 20).toInt().coerceIn(0, 127).toByte())
        array()
    }

    val sound get() = video
    val most get() = by.maxOf(::abs) * 10

    override fun toString() = by.toList().fold(mutableListOf<Int>()) { l, b -> l.also { if (it.isEmpty() || abs(it.last() - b) > 3) it += b } }.joinToString { "%+.2f s".format(it / 100f) }

    // Lyrics with the album's times are moved part by part, and those made for the video stay.
    fun fit(l: Lyrics): Lyrics {
        if (!l.synced) return l
        val told = l.lines.filter { it.text.isNotBlank() && !it.instrumental }.flatMap { x -> listOf(x.start) + x.parts.filter { it.text.isNotBlank() }.map { it.start } }.distinct().filter { it < minOf(album.size, video.size) * 10 - 3_000 }
        if (told.size < 8 || fits(told, album) <= fits(told, video)) return l
        return l.copy(lines = l.lines.map { x -> later(x.start).let { d -> x.copy(start = x.start + d, parts = x.parts.map { it.copy(start = it.start + d) }) } })
    }

    companion object {
        private const val STEP = 200
        private const val WIDE = 800
        private const val ROUGH = 5

        fun read(saved: ByteArray): Twin? = runCatching {
            java.nio.ByteBuffer.wrap(saved).run {
                val (n, a, v) = List(3) { getInt() }
                val by = IntArray(n) { getInt() }
                val album = FloatArray(a) { get() / 20f }
                Twin(album, FloatArray(v) { get() / 20f }, by)
            }
        }.getOrNull()

        // Null when it isn't the same recording.
        fun of(album: FloatArray, video: FloatArray): Twin? {
            if (album.size < 2 * WIDE || video.size < 2 * WIDE) return null
            fun rough(a: FloatArray) = FloatArray(a.size / ROUGH) { i -> (0 until ROUGH).sumOf { a[i * ROUGH + it].toDouble() }.toFloat() }
            val (a, v) = rough(album) to rough(video)
            val wide = WIDE / ROUGH
            // The likeliest places of each piece, as a chorus can be there more than once.
            val places = (0..(album.size - WIDE) / STEP).map { n ->
                val from = n * STEP / ROUGH
                val all = everywhere(a, from, v, wide)
                val found = mutableListOf<Pair<Int, Float>>()
                repeat(5) {
                    val top = all.indices.maxBy { all[it] }
                    val rough = (top - from) * ROUGH
                    val fine = (rough - ROUGH..rough + ROUGH).maxBy { alike(album, video, n * STEP, it, WIDE) }
                    found += fine to alike(album, video, n * STEP, fine, WIDE)
                    for (i in top - 4..top + 4) if (i in all.indices) all[i] = -1f
                }
                found
            }
            // The best way through them that rarely jumps.
            val sums = places.map { FloatArray(it.size) }
            val back = places.map { IntArray(it.size) }
            for (n in places.indices) for ((k, p) in places[n].withIndex()) {
                var best = 0f
                if (n > 0) {
                    fun way(j: Int) = sums[n - 1][j] - if (abs(places[n - 1][j].first - p.first) <= 3) 0f else 0.6f
                    back[n][k] = places[n - 1].indices.maxBy(::way)
                    best = way(back[n][k])
                }
                sums[n][k] = best + p.second
            }
            val picked = IntArray(places.size)
            picked[picked.lastIndex] = sums.last().indices.maxBy { sums.last()[it] }
            for (n in picked.lastIndex downTo 1) picked[n - 1] = back[n][picked[n]]
            val way = places.mapIndexed { n, p -> p[picked[n]] }
            val sure = way.indices.filter { way[it].second >= 0.5f }
            if (sure.size < 4 || sure.size * 2 < way.size) return null
            val runs = mutableListOf<MutableList<Int>>()
            for (n in sure) if (runs.isNotEmpty() && abs(way[runs.last().last()].first - way[n].first) <= 3) runs.last() += n else runs += mutableListOf(n)
            // A video goes on through the song, so a piece that lies before an earlier one only sounds like it.
            fun place(n: Int) = n * STEP + way[n].first
            val worth = FloatArray(runs.size)
            val prior = IntArray(runs.size) { -1 }
            for (k in runs.indices) {
                for (h in 0 until k) if (place(runs[k][0]) >= place(runs[h].last()) && worth[h] - 1.2f > (prior[k].takeIf { it >= 0 }?.let { worth[it] - 1.2f } ?: 0f)) prior[k] = h
                worth[k] = runs[k].sumOf { way[it].second.toDouble() }.toFloat() + if (prior[k] >= 0) worth[prior[k]] - 1.2f else 0f
            }
            val kept = generateSequence(worth.indices.maxBy { worth[it] }) { prior[it].takeIf { h -> h >= 0 } }.toList()
            val good = kept.flatMap { runs[it] }
            // A video has a few scenes. Another recording fits a bit everywhere.
            if (kept.size > 7 || good.size < 4 || good.size * 2 < way.size) return null
            val by = IntArray(way.size) { n -> way[good.minBy { abs(it - n) }].first }
            return Twin(album, video, by)
        }

        // The same as alike(), for one piece at every place of the other.
        private fun everywhere(a: FloatArray, from: Int, v: FloatArray, wide: Int): FloatArray {
            if (from + wide > a.size) return floatArrayOf(0f)
            val sum = DoubleArray(v.size + 1)
            val square = DoubleArray(v.size + 1)
            for (i in v.indices) {
                sum[i + 1] = sum[i] + v[i]
                square[i + 1] = square[i] + v[i] * v[i]
            }
            val piece = a.copyOfRange(from, from + wide)
            val mean = piece.average().toFloat()
            for (i in piece.indices) piece[i] -= mean
            val xx = piece.sumOf { (it * it).toDouble() }
            return FloatArray(v.size - wide + 1) { at ->
                var xy = 0f
                for (i in 0 until wide) xy += piece[i] * v[at + i]
                val y = sum[at + wide] - sum[at]
                val spread = xx * (square[at + wide] - square[at] - y * y / wide)
                if (spread <= 1e-9) 0f else (xy / sqrt(spread)).toFloat()
            }
        }

        // From -1 to 1: how alike a piece of one is to the other that much later.
        private fun alike(a: FloatArray, b: FloatArray, from: Int, by: Int, wide: Int): Float {
            var (x, y, xx, yy, xy) = FloatArray(5)
            var n = 0
            for (i in from until from + wide) {
                val j = i + by
                if (i !in a.indices || j !in b.indices) continue
                val (p, q) = a[i] to b[j]
                x += p; y += q; xx += p * p; yy += q * q; xy += p * q
                n++
            }
            if (n < wide / 2) return -1f
            val spread = (xx - x * x / n) * (yy - y * y / n)
            return if (spread <= 1e-9f) 0f else (xy - x * y / n) / sqrt(spread)
        }

        // How well sounds start where words do, against anywhere near.
        private fun fits(told: List<Int>, starts: FloatArray): Double {
            fun at(by: Int) = told.sumOf { t -> ((t + by) / 10).let { i -> maxOf(starts.getOrElse(i - 1) { 0f }, starts.getOrElse(i) { 0f }, starts.getOrElse(i + 1) { 0f }) }.toDouble() } / told.size
            val all = (-3_000..3_000 step 20).map(::at)
            val mean = all.average()
            val spread = sqrt(all.sumOf { (it - mean) * (it - mean) } / all.size)
            return if (spread < 1e-6) 0.0 else ((-200..340 step 20).maxOf(::at) - mean) / spread
        }
    }
}
