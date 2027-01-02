package io.github.xnick417x.tunr.data

import io.github.xnick417x.tunr.sources.norm
import java.lang.Character.UnicodeScript
import kotlin.math.abs

private val unspaced = setOf(UnicodeScript.HAN, UnicodeScript.THAI, UnicodeScript.LAO, UnicodeScript.KHMER, UnicodeScript.MYANMAR)
private val alphabets = setOf(UnicodeScript.LATIN, UnicodeScript.CYRILLIC, UnicodeScript.GREEK)

// Japanese mixes three, which count as one.
private fun scriptOf(c: Char) = UnicodeScript.of(c.code).let { if (it == UnicodeScript.HIRAGANA || it == UnicodeScript.KATAKANA) UnicodeScript.HAN else it }

private val languages = mapOf(
    UnicodeScript.HANGUL to "ko", UnicodeScript.HAN to "zh", UnicodeScript.CYRILLIC to "ru", UnicodeScript.DEVANAGARI to "hi", UnicodeScript.ARABIC to "ar",
    UnicodeScript.THAI to "th", UnicodeScript.GREEK to "el", UnicodeScript.HEBREW to "he", UnicodeScript.BENGALI to "bn", UnicodeScript.TAMIL to "ta",
    UnicodeScript.TELUGU to "te", UnicodeScript.MALAYALAM to "ml", UnicodeScript.KANNADA to "kn", UnicodeScript.GUJARATI to "gu", UnicodeScript.GURMUKHI to "pa",
    UnicodeScript.SINHALA to "si", UnicodeScript.MYANMAR to "my", UnicodeScript.GEORGIAN to "ka", UnicodeScript.KHMER to "km", UnicodeScript.LAO to "lo", UnicodeScript.ARMENIAN to "hy",
)

// Languages that aren't written in Latin letters.
internal val SCRIPTS = "ar be bg bn el fa gu he hi hy ja ka kk km kn ko ky lo mk ml mn mr my ne pa ru sr ta te th uk ur yue zh".split(' ')

// The language the lines that aren't in Latin letters are most likely in, by the letters most of them have.
internal fun Lyrics.written(): String? = lines.filter { !it.instrumental }.mapNotNull { line ->
    val seen = line.text.filter(Char::isLetter).map { UnicodeScript.of(it.code) }
    if (UnicodeScript.HIRAGANA in seen || UnicodeScript.KATAKANA in seen) "ja"
    else seen.mapNotNull(languages::get).groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
}.groupingBy { it }.eachCount().let { n ->
    // Japanese lines can be all in Chinese characters.
    if ("ja" in n && "zh" in n) n - "zh" + ("ja" to n.getValue("ja") + n.getValue("zh")) else n
}.maxByOrNull { it.value }?.key

// Most sources find lyrics by a song's names, so one can have another song's or another version's.
private class Heard(l: Lyrics) {
    private val sung = l.lines.filter { !it.instrumental && it.text.isNotBlank() }
    val script = sung.flatMap { l -> l.text.filter(Char::isLetter).map(::scriptOf) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

    // Short words are in every song, and some scripts don't put spaces between theirs.
    private val joined = script in unspaced
    private val least = if (script in alphabets) 4 else 2
    val words = sung.flatMap { line ->
        plain(line.text).split(' ').flatMap { w -> if (joined && w.length > 2) w.windowed(2) else listOf(w) }
    }.filterTo(HashSet()) { it.length >= least }
    val starts = sung.groupBy { plain(it.text) }.filterValues { it.size == 1 }.mapValues { it.value[0].start }
    val last = sung.maxOfOrNull { it.start } ?: 0

    private fun plain(s: String) = s.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").replace("  ", " ").trim()
}

// Whether both have the same song's words. Null: it can't be told.
private fun same(a: Heard, b: Heard): Boolean? {
    val few = minOf(a.words.size, b.words.size)
    if (few < 8 || a.script != b.script) return null
    val part = a.words.count { it in b.words }.toFloat() / few
    return if (part >= 0.6f) true else if (part <= 0.35f) false else null
}

// How much later the lines of one start than the same lines of the other, in milliseconds, where they're furthest apart.
private fun later(a: Heard, b: Heard): Int? {
    val off = a.starts.entries.sortedBy { it.value }.mapNotNull { (k, at) -> b.starts[k]?.let { at - it } }
    fun mid(l: List<Int>) = l.sorted()[l.size / 2]
    // By halves, as another version can start the same and drift off later.
    return if (off.size < 4) null else listOf(off.take(off.size / 2), off.drop(off.size / 2)).map(::mid).maxByOrNull(::abs)
}

// How much later the others say these lines start, in the middle of what they and this one say. One alone isn't enough.
fun Lyrics.early(others: List<Lyrics>): Int {
    if (!synced) return 0
    val me = Heard(this)
    val said = others.filter { it.synced && !it.rhythm && it.provider != provider }.groupBy { it.provider }.values.mapNotNull { l ->
        l.map(::Heard).filter { same(me, it) == true }.mapNotNull { o ->
            me.starts.mapNotNull { (k, at) -> o.starts[k]?.let { it - at } }.sorted().takeIf { it.size >= 4 }?.let { it[it.size / 2] }
        }.minByOrNull(::abs)
    }.filter { abs(it) <= 1_000 }
    if (said.size < 2) return 0
    val all = (said + 0).sorted()
    val mid = (all[(all.size - 1) / 2] + all[all.size / 2]) / 2
    return if (abs(mid) < 400) 0 else mid
}

// How much later this one's lines start than another's, when it's the same all through.
fun Lyrics.shiftFrom(o: Lyrics): Int? {
    val (a, b) = Heard(this) to Heard(o)
    if (same(a, b) != true) return null
    val off = a.starts.entries.sortedBy { it.value }.mapNotNull { (k, at) -> b.starts[k]?.let { at - it } }
    if (off.size < 4) return null
    fun mid(l: List<Int>) = l.sorted()[l.size / 2]
    val (x, y) = mid(off.take(off.size / 2)) to mid(off.drop(off.size / 2))
    return mid(off).takeIf { abs(x - y) <= 700 }
}

// The same, also when it isn't: in the middle of all lines.
fun Lyrics.apart(o: Lyrics): Int? {
    val (a, b) = Heard(this) to Heard(o)
    if (same(a, b) != true) return null
    return a.starts.mapNotNull { (k, at) -> b.starts[k]?.let { at - it } }.sorted().takeIf { it.size >= 4 }?.let { it[it.size / 2] }
}

// The one made for this length of the song, when it starts at another time than one found by name.
fun List<Lyrics>.madeForIt(): Lyrics? = find { it.provider == "LRCLib" && it.synced }?.takeIf { mine -> any { it.byName && it.synced && abs(mine.shiftFrom(it) ?: 0) in 700..15_000 } }

private val Lyrics.byName get() = provider != "LRCLib" && provider != "YouTube Music"

// Those made for the usual version, moved by how much later this one starts.
fun List<Lyrics>.fitted(mine: Lyrics, intro: Int) = map { l -> if (l.byName && l.synced && abs((mine.shiftFrom(l) ?: return@map l) - intro) <= 800) l.moved(intro) else l }

fun Lyrics.moved(by: Int) = if (by == 0) this else copy(lines = lines.map { l -> l.copy(start = l.start + by, parts = l.parts.map { it.copy(start = it.start + by) }) })

fun Lyrics.behind(other: Lyrics) = later(Heard(this), Heard(other))

// Those the other sources don't speak against: with other words, or with the same ones at another time.
fun List<Lyrics>.trusted(songMs: Long = 0): List<Int> {
    val heard = map(::Heard)
    return indices.filter { i ->
        val me = heard[i]
        // A source can have a song's lyrics twice, and still has one say.
        val others = indices.filter { this[it].provider != this[i].provider }.groupBy { this[it].provider }
        val by = others.mapValues { (_, l) -> l.map { same(me, heard[it]) }.let { s -> if (true in s) true else s.find { it == false } } }
        val against = by.filterValues { it == false }.keys
        if (against.size > by.values.count { it == true } && (against.size > 1 || "YouTube Music" in against)) return@filter false
        if (!this[i].synced) return@filter true
        if (songMs > 0 && me.last > songMs + 1_500) return@filter false
        val off = others.values.mapNotNull { l -> l.filter { this[it].synced && same(me, heard[it]) == true }.mapNotNull { later(me, heard[it]) }.minByOrNull(::abs) }
        val far = off.filter { abs(it) > 800 }.sorted()
        !(far.size >= 2 && far.size > off.size - far.size && far.last() - far.first() <= 700)
    }
}

// Lyrics that lost letters are only shown when nobody else has times.
private fun List<Lyrics>.legible(good: List<Int>) = good.filter { !this[it].garbled }.takeIf { l -> l.any { this[it].synced } } ?: good

// Which lyrics to show: the first to trust, or the first timed as well that also say who sings what.
fun List<Lyrics>.best(songMs: Long = 0): Int {
    val good = legible(trusted(songMs).ifEmpty { indices.toList() })
    val top = good.firstOrNull() ?: return 0
    fun near(i: Int, ms: Int) = abs(this[i].behind(this[top]) ?: Int.MAX_VALUE) <= ms
    // Times for each word are worth more than the order, where the lines start together, and exact lines more than rough words.
    val first = when {
        this[top].rough -> good.filter { !this[it].rough && this[it].synced && near(it, 1_500) }.maxByOrNull { this[it].timing } ?: top
        this[top].sync != "Line" -> top
        else -> good.firstOrNull { this[it].sync == "Word" && !this[it].rough && near(it, 500) } ?: top
    }
    return good.firstOrNull { this[it].duet && !this[it].rough && this[it].timing >= this[first].timing } ?: first
}

val LYRIC_SOURCES = listOf("Better Lyrics", "Unison", "BiniLyrics", "QQ Music", "KuGou", "LRCLib", "NetEase Cloud Music", "YouTube Music")

// Which of them lyrics come from. LRCLib also has those timed from the original.
fun Lyrics.source() = LYRIC_SOURCES.find { provider.startsWith(it) } ?: "LRCLib".takeIf { provider == "Timed from the original" }

fun List<Lyrics>.without(off: Set<String>) = if (off.isEmpty()) this else filter { it.source() !in off }

// By the listener's own order: the first source to trust that has a time for each line, with its finest.
fun List<Lyrics>.preferred(order: List<String>, songMs: Long = 0): Int {
    if (order == LYRIC_SOURCES) return best(songMs)
    val good = legible(trusted(songMs).ifEmpty { indices.toList() }).sortedWith(compareBy({ i -> order.indexOf(this[i].source()).let { if (it < 0) order.size else it } }, { -this[it].timing }))
    return good.firstOrNull { this[it].synced } ?: good.firstOrNull() ?: 0
}

private fun base(code: String) = code.substringBefore('-').lowercase()

// Whether the listener wants no translation from this language.
fun leftAlone(from: String?, skip: Set<String>) = from != null && base(from) in skip.map(::base)

// What lyrics are translated into, if at all: another language when they're already in the first.
fun translateInto(from: String?, to: String, back: String, skip: Set<String>): String? {
    val of = from?.let(::base)
    if (leftAlone(from, skip)) return null
    return if (of != base(to)) to else back.takeIf { it.isNotEmpty() && base(it) != of }
}

// The words in Latin letters, in place of a line's own and lit up over the same time.
fun LyricLine.romanized(roman: String): LyricLine {
    val sung = parts.filterNot { it.bg || it.text.isBlank() }
    if (sung.isEmpty()) return copy(text = roman, parts = emptyList())
    val from = sung.first().start
    return copy(text = roman, parts = LyricLine(from, sung.maxOf { it.start + it.dur } - from, roman).paced())
}

// The list with the listener's own lyrics in their place, or first when no source has them, and which one is shown.
internal fun List<Lyrics>.holding(held: Lyrics?, at: Int, key: (Lyrics) -> String): Pair<List<Lyrics>, Int> {
    if (held == null) return this to at
    val i = indexOfFirst { key(it) == key(held) }
    return if (i < 0) listOf(held) + this to 0 else mapIndexed { n, l -> if (n == i) held else l } to i
}

// Whether a video's title or artists have one of the song's singers. "Derez Deshon" is also "Derez De'Shon".
internal fun Track.names(song: Track): Boolean {
    val (told, plain) = "$title $artist".let { it.lowercase() to norm(it) }
    return song.artists.any { it.name.lowercase() in told || norm(it.name).let { n -> n.length > 4 && n in plain } }
}
