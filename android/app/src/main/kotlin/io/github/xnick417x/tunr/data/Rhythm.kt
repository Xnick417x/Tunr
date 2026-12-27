package io.github.xnick417x.tunr.data

import java.text.Normalizer
import kotlin.math.abs

private class Word(val text: String, val start: Int, val dur: Int)

private fun plain(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFKD).filter(Char::isLetterOrDigit)

// The parts of a line by whole words, as some sources time its syllables.
private fun LyricLine.words(): List<Word> {
    val all = mutableListOf<Word>()
    var open = false
    for (p in parts) {
        // Some sources have parts with nothing in them.
        if (p.bg || p.text.isEmpty()) continue
        val last = all.lastOrNull()
        if (open && last != null && !p.text.first().isWhitespace()) all[all.lastIndex] = Word(last.text + p.text, last.start, p.start + p.dur - last.start) else all += Word(p.text, p.start, p.dur)
        open = !p.text.last().isWhitespace()
    }
    return all.map { Word(plain(it.text), it.start, it.dur) }.filter { it.text.isNotEmpty() }
}

// Which word of the second list each of the first one's is, in order, by the longest run of equal ones.
private fun match(a: List<String>, b: List<String>): IntArray {
    val best = Array(a.size + 1) { IntArray(b.size + 1) }
    for (i in a.indices.reversed()) for (j in b.indices.reversed()) best[i][j] = if (a[i] == b[j]) best[i + 1][j + 1] + 1 else maxOf(best[i + 1][j], best[i][j + 1])
    val to = IntArray(a.size) { -1 }
    var i = 0
    var j = 0
    while (i < a.size && j < b.size) when {
        a[i] == b[j] -> to[i++] = j++
        best[i + 1][j] >= best[i][j + 1] -> i++
        else -> j++
    }
    return to
}

// Lyrics timed by the line, with the times of their words from another source or release, moved to where this one's lines start.
fun Lyrics.withWords(others: List<Lyrics>): Lyrics {
    if (sync != "Line") return this
    val pieces = lines.map { l -> if (l.instrumental || l.parts.isNotEmpty()) emptyList() else l.paced() }
    val mine = pieces.flatMapIndexed { n, l -> l.indices.map { n to it } }.filter { (n, i) -> plain(pieces[n][i].text).isNotEmpty() }
    val names = mine.map { (n, i) -> plain(pieces[n][i].text) }
    if (names.size !in 1..3000) return this
    val (from, to) = others.filter { it.sync == "Word" }.map { o -> o.lines.flatMap { it.words() } }.filter { it.size in 1..3000 }
        .map { it to match(names, it.map(Word::text)) }.maxByOrNull { (_, to) -> to.count { it >= 0 } } ?: return guessed(pieces)
    // Too few in common is another song's.
    if (to.count { it >= 0 } < names.size * 0.6f) return guessed(pieces)
    val real = HashMap<Pair<Int, Int>, Word>()
    mine.forEachIndexed { k, at -> if (to[k] >= 0) real[at] = from[to[k]] }
    // How much later this one's lines start, evened out over the lines around, as each start is a little off.
    val late = lines.indices.mapNotNull { n -> pieces[n].indices.firstOrNull { plain(pieces[n][it].text).isNotEmpty() }?.let { real[n to it] }?.let { n to lines[n].start - it.start } }
    if (late.size < 4) return guessed(pieces)
    return copy(lines = lines.mapIndexed { n, line ->
        val near = late.sortedBy { abs(it.first - n) }.take(5).map { it.second }.sorted()
        val by = near[near.size / 2]
        val end = lines.getOrNull(n + 1)?.start?.takeIf { it > line.start } ?: (Int.MAX_VALUE / 2)
        val told = pieces[n].indices.mapNotNull { i -> real[n to i]?.let { i to it.start + by } }
        // One that isn't near its line belongs to another time the words are sung.
        if (told.size * 2 < pieces[n].size || told.any { (_, at) -> at < line.start - 1_500 || at > end + 1_500 }) return@mapIndexed if (pieces[n].isEmpty()) line else line.copy(parts = pieces[n])
        val starts = IntArray(pieces[n].size)
        for (i in starts.indices) {
            val exact = told.find { it.first == i }
            val before = told.lastOrNull { it.first < i }
            val after = told.firstOrNull { it.first > i }
            starts[i] = when {
                exact != null -> exact.second
                before != null && after != null -> before.second + (after.second - before.second) * (i - before.first) / (after.first - before.first)
                before != null -> before.second + (pieces[n][i].start - pieces[n][before.first].start)
                else -> after!!.second - (pieces[n][after.first].start - pieces[n][i].start)
            }.coerceAtLeast(if (i == 0) 0 else starts[i - 1])
        }
        line.copy(parts = pieces[n].mapIndexed { i, p ->
            val next = starts.getOrNull(i + 1) ?: Int.MAX_VALUE
            val dur = (real[n to i]?.dur ?: p.dur).coerceAtMost(next - starts[i]).coerceAtLeast(1)
            p.copy(start = starts[i], dur = dur)
        })
    })
}

// Who sings each line, from another source that says so, for lyrics that don't.
fun Lyrics.withSingers(others: List<Lyrics>): Lyrics {
    if (duet) return this
    fun words(l: Lyrics) = l.lines.flatMapIndexed { n, line -> line.text.split(Regex("\\s+")).map(::plain).filter { it.isNotEmpty() }.map { n to it } }
    val mine = words(this)
    if (mine.size !in 1..3000) return this
    for (o in others.filter { it.duet }) {
        val from = words(o)
        if (from.size !in 1..3000) continue
        val to = match(mine.map { it.second }, from.map { it.second })
        if (to.count { it >= 0 } < mine.size * 0.6f) continue
        val said = mine.indices.filter { to[it] >= 0 }.groupBy({ mine[it].first }, { o.lines[from[to[it]].first].agent })
        var last: String? = null
        return copy(lines = lines.mapIndexed { n, line ->
            // A line the other lacks is most likely sung by whoever sang before.
            said[n]?.let { s -> last = s.groupingBy { it }.eachCount().maxBy { it.value }.key }
            line.copy(agent = last)
        })
    }
    return this
}

// Whether another's word times fit these lines, for the log.
fun Lyrics.borrows(o: Lyrics): Boolean {
    val bare = copy(lines = lines.map { it.copy(parts = emptyList()) })
    return bare.withWords(listOf(o)) != bare.withWords(emptyList())
}

// Nobody has the words' own times, so they're spread over the line.
private fun Lyrics.guessed(pieces: List<List<LyricPart>>) = copy(lines = lines.mapIndexed { n, l -> if (pieces[n].isEmpty()) l else l.copy(parts = pieces[n]) })
