package io.github.xnick417x.tunr.data

import kotlin.math.abs
import kotlin.math.sqrt

// A video's sound beside the album version's, both as Onsets gives them: where each part of the album's is in the video's.
class Twin private constructor(private val album: FloatArray, private val video: FloatArray, private val by: IntArray) {
    // The album's version itself.
    var song: Track? = null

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

    // Where a video starts much later, the lyrics themselves tell which have the album's times: nobody sings before the music
    // begins or after the album's version is over, and those made for the video are later by just that much. What's left goes by how it sounds.
    fun fit(all: List<Lyrics>): List<Lyrics> {
        fun off(l: Lyrics) = l.lines.getOrNull(l.lines.size / 2)?.let { later(it.start) } ?: 0
        val far = all.indices.filter { all[it].synced && abs(off(all[it])) >= 3_000 }
        val steady = by.max() - by.min() <= 150
        fun sung(l: Lyrics) = l.lines.filter { it.text.isNotBlank() && !it.instrumental }.map { it.start }
        val over = far.filterTo(mutableSetOf()) { i -> steady && later(0) > 0 && (sung(all[i]).lastOrNull() ?: 0) > this.album.size * 10 + 1_000 }
        val album = far.filterTo(mutableSetOf()) { i -> i !in over && steady && (sung(all[i]).firstOrNull() ?: Int.MAX_VALUE) < later(0) - 1_000 }
        val video = mutableSetOf<Int>()
        // Lines can be timed unevenly, so it's the middle of how far they are apart that counts.
        val pairs = far.flatMap { i -> far.filter { it != i && it !in album && i !in over && abs((all[it].apart(all[i]) ?: return@filter false) - off(all[i])) <= 1_500 }.map { i to it } }
        fun near(l: Lyrics, those: Set<Int>) = those.any { abs(l.apart(all[it]) ?: 9_999) <= 1_500 }
        // One that goes with what others say is the video's isn't the album's, even if yet another is later still.
        val good = pairs.filter { (i, j) -> pairs.none { (h, k) -> h != i && k != j && near(all[i], setOf(k)) } }
        for ((i, j) in good) {
            album += i
            video += j
        }
        val torn = album intersect video
        album -= torn
        video += over
        val known = album + video
        // Those that go together are heard together, as one alone is often misheard.
        val heard = far.associateWith { ear(all[it]) }
        fun albums(i: Int) = far.filter { it !in known && near(all[i], setOf(it)) || it == i }.sumOf { heard[it] ?: 0.0 } > 0
        return all.mapIndexed { i, l ->
            when {
                i !in far -> fit(l)
                i in album -> moved(l)
                i in video || near(l, video) -> l
                near(l, album) -> moved(l)
                // It has the same words at times of its own, so there is nothing to move it by.
                known.any { l.shiftFrom(all[it]) != null } -> l
                else -> if (albums(i)) moved(l) else l
            }
        }
    }

    // The lyrics of the album's version are sure to have its times, while a video's can be of any recording. Of those, only what goes with them stays.
    fun fit(found: List<Lyrics>, albums: List<Lyrics>): List<Lyrics> {
        val sure = albums.filter { it.synced }.map(::moved)
        if (sure.none { !it.rhythm }) return fit(found)
        fun goes(l: Lyrics) = sure.none { it.provider == l.provider } && sure.all { l.apart(it) == null || abs(l.shiftFrom(it) ?: 9_999) <= 1_500 }
        return (sure + fit(found).filter { !it.synced || goes(it) }).sortedByDescending { it.timing }
    }

    private fun moved(l: Lyrics) = l.copy(lines = l.lines.map { x -> later(x.start).let { d -> x.copy(start = x.start + d, parts = x.parts.map { it.copy(start = it.start + d) }) } })

    // Lyrics with the album's times are moved part by part, and those made for the video stay.
    fun fit(l: Lyrics): Lyrics = if (l.synced && (ear(l) ?: 0.0) > 0) moved(l) else l

    // Above zero when its words start where the album's sounds do, rather than the video's.
    private fun ear(l: Lyrics): Double? {
        val told = l.lines.filter { it.text.isNotBlank() && !it.instrumental }.flatMap { x -> listOf(x.start) + x.parts.filter { it.text.isNotBlank() }.map { it.start } }.distinct().filter { it < minOf(album.size, video.size) * 10 - 3_000 }
        return if (told.size < 8) null else fits(told, album) - fits(told, video)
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
            // An even beat fits in many places, so each piece is also tried where the ones beside it fit.
            fun beside(n: Int, other: Int) = places[other].toList().forEach { (by, _) ->
                val fine = (by - 3..by + 3).maxBy { alike(album, video, n * STEP, it, WIDE) }
                val much = alike(album, video, n * STEP, fine, WIDE)
                if (much >= 0.5f && places[n].none { abs(it.first - fine) <= 3 }) {
                    places[n] += fine to much
                    if (places[n].size > 12) places[n].remove(places[n].minBy { it.second })
                }
            }
            for (n in 1..places.lastIndex) beside(n, n - 1)
            for (n in places.lastIndex - 1 downTo 0) beside(n, n + 1)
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

        // How well sounds start where words do, against anywhere near. Sources are often half a second off.
        private fun fits(told: List<Int>, starts: FloatArray): Double {
            fun at(by: Int) = told.sumOf { t -> ((t + by) / 10).let { i -> maxOf(starts.getOrElse(i - 1) { 0f }, starts.getOrElse(i) { 0f }, starts.getOrElse(i + 1) { 0f }) }.toDouble() } / told.size
            val all = (-8_000..8_000 step 20).map(::at)
            val mean = all.average()
            val spread = sqrt(all.sumOf { (it - mean) * (it - mean) } / all.size)
            return if (spread < 1e-6) 0.0 else ((-600..600 step 20).maxOf(::at) - mean) / spread
        }
    }
}
