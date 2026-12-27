package io.github.xnick417x.tunr.sources

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

// Whether a track one of the user's sources lists is the song that's wanted. "No" rather than

// Words that make a title another recording of its song.
internal val VARIANTS = listOf(
    "remix", "edit", "mix", "live", "karaoke", "instrumental", "cover", "sped up", "slowed", "acoustic", "version", "made famous", "originally performed", "in the style of", "tribute", "tv size",
)

// Letters (vowel signs of Thai, Hindi and others too, which "isLetter" leaves out) and numbers of any script.
private fun alphanumeric(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
    Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
    else -> Character.isAlphabetic(cp)
}

private inline fun String.codePoints(each: (Int) -> Unit) {
    var i = 0
    while (i < length) {
        val cp = codePointAt(i)
        each(cp)
        i += Character.charCount(cp)
    }
}

// "A" to "Z" in small letters and nothing else changed, so places in one are places in the other.
internal fun asciiLower(s: String): String = buildString(s.length) { for (c in s) append(if (c in 'A'..'Z') c + 32 else c) }

private fun lower(s: String): String = s.lowercase(Locale.ROOT)

// Small letters and digits, with accents dropped and full-width forms made plain; "&" is "and".
internal fun norm(s: String): String {
    val plain = Normalizer.normalize(s.replace("&", "and"), Normalizer.Form.NFKD)
    return lower(buildString { plain.codePoints { if (it !in 0x300..0x36f && alphanumeric(it)) appendCodePoint(it) } })
}

// norm, or for text that is nothing but symbols (which norm leaves nothing of) the text itself.
internal fun key(s: String): String = norm(s).ifEmpty { "\u0000" + lower(s.trim()) }

// A name as names are compared: as norm has it, less a leading "The".
internal fun name(s: String): String {
    val t = s.trim()
    return key(if (asciiLower(t.take(4)) == "the ") t.substring(4) else t)
}

// s in small letters, a word at a time.
internal fun wordsOf(s: String): List<String> =
    buildString { lower(s).codePoints { if (alphanumeric(it)) appendCodePoint(it) else append(' ') } }.split(' ').filter { it.isNotEmpty() }

// The version words in a title, as whole words: "Alive" isn't live.
internal fun versions(title: String): List<String> {
    val words = wordsOf(title).joinToString(" ", " ", " ")
    return VARIANTS.filter { " $it " in words }
}

// The dashes written for " - " made one.
private fun dashed(title: String): String = title.replace(" \u2013 ", " - ").replace(" \u2014 ", " - ")

// A title's main part, and what it adds to it in brackets and after " - ".
internal fun takeApart(title: String): Pair<String, List<String>> {
    val t = dashed(title.trim())
    val kept = if (t.startsWith('(') || t.startsWith('[')) t.indexOfAny(charArrayOf(')', ']')).let { if (it < 0) t.length else it + 1 } else 0
    val main = StringBuilder(t.substring(0, kept))
    val added = ArrayList<String>()
    var inside: StringBuilder? = null
    for (c in t.substring(kept)) {
        val open = inside
        when {
            open == null && (c == '(' || c == '[') -> inside = StringBuilder()
            open == null -> main.append(c)
            c == ')' || c == ']' -> {
                added += open.toString()
                inside = null
            }
            else -> open.append(c)
        }
    }
    // A bracket never closed: the rest of the title.
    inside?.let { added += it.toString() }
    val parts = main.split(" - ")
    added += parts.drop(1)
    // "Title feat. Someone", written without brackets.
    val lower = asciiLower(parts[0])
    val cut = listOf(" feat. ", " feat ", " ft. ", " ft ", " featuring ").map { lower.indexOf(it) }.filter { it >= 0 }.minOrNull()
    return (if (cut != null) parts[0].substring(0, cut) else parts[0]) to added
}

// Who an addition says is on the song too; with when it says so by "with", which may as well be about what it's played on.
internal data class Guests(val with: Boolean, val who: String)

internal fun guests(added: String): Guests? {
    val t = added.trim()
    val word = t.takeWhile { !it.isWhitespace() }
    val rest = t.substring(word.length).trim()
    val with = when (lower(word.trimEnd('.'))) {
        "feat", "ft", "featuring" -> false
        "with" -> true
        else -> return null
    }
    return if (rest.isEmpty()) null else Guests(with, rest)
}

private val REMASTER = setOf("remaster", "remastered", "remaster version", "remastered version", "digital remaster", "digitally remastered")
private val SAME = setOf(
    "explicit", "explicit version", "album version", "original", "original mix", "original version", "single version", "deluxe", "deluxe edition", "deluxe version", "bonus", "bonus track",
)
private val UPLOAD = setOf("official audio", "audio", "official video", "official music video", "official lyric video", "lyric video", "lyrics", "official visualizer", "visualizer")

internal fun benign(added: String): Boolean {
    guests(added)?.let { return !it.with }
    val (years, others) = wordsOf(added).partition { w -> w.length == 4 && w.all { it in '0'..'9' } }
    val rest = others.joinToString(" ")
    // A year goes with a remaster, and with nothing else.
    return rest in REMASTER || (years.isEmpty() && (rest in SAME || rest in UPLOAD))
}

private val KIND = setOf("the", "original", "motion", "picture", "film", "movie", "soundtrack", "album")
private val ALBUM = setOf("album", "soundtrack", "original soundtrack", "motion picture soundtrack", "original motion picture soundtrack", "soundtrack version")
private val PLAYED = setOf(
    "desk", "session", "sessions", "single", "singles", "vault", "radio", "show", "lounge", "tonight", "late", "later", "kexp", "take", "takes", "unplugged", "concert", "tour", "stage", "festival", "performance", "performed",
    "room", "rehearsal", "demo", "demos", "outtake", "reprise", "mono", "stripped", "piano", "orchestral", "acapella", "cappella", "remixed", "recorded", "extended", "nightcore", "ver",
)

// What says, after a film's name with no quotes to end it, that it's another take.
private val TAKE = setOf("clean", "pt", "part", "score", "alternate", "sing", "cast", "spanish")
private val QUOTES = listOf('"' to '"', '\u201c' to '\u201d', '\u201e' to '\u201c', '\u00ab' to '\u00bb')

internal fun film(added: String): String? {
    val t = added.trim()
    if (asciiLower(t.take(5)) != "from ") return null
    val rest = t.substring(5).trim()
    if (versions(t).any { it != "version" } || wordsOf(t).any { it in PLAYED }) return null
    fun album(text: String) = wordsOf(text).joinToString(" ").removePrefix("the ") in ALBUM
    val opened = QUOTES.mapNotNull { (open, close) -> rest.indexOf(open).takeIf { it >= 0 }?.let { it to close } }.minByOrNull { it.first }
    val colon = rest.lastIndexOf(':')
    val named = if (opened != null) {
        val (at, close) = opened
        val end = rest.indexOf(close, at + 1)
        if (end < 0) return null
        val said = rest.substring(at + 1, end)
        val after = rest.substring(end + 1)
        if (wordsOf(rest.substring(0, at)).any { it !in KIND } || said.isBlank() || !(after.isBlank() || album(after))) return null
        said
    } else if (colon >= 0 && rest.substring(0, colon).isNotBlank() && album(rest.substring(colon + 1))) {
        rest.substring(0, colon)
    } else {
        // "The film X", or "X soundtrack".
        val words = wordsOf(rest).dropWhile { it == "the" || it == "original" }
        val said = words.take(2) == listOf("motion", "picture") || words.firstOrNull() in setOf("film", "movie", "soundtrack") || words.lastOrNull() == "soundtrack"
        if (!said || words.any { it in TAKE } || rest.any { it in "/;,:" }) return null
        rest
    }
    val words = wordsOf(named)
    // "Taylor's Version" is whose recording it is, whatever it's put among.
    return if ("version" in words) null else words.filter { it !in KIND }.joinToString("") { norm(it) }
}

// A title as a source is searched for it: without what it adds that says nothing of the recording, which the source may well not have in its own.
internal fun searched(title: String): String {
    val (main, added) = takeApart(title)
    val kept = added.map { it.trim() }.filter { it.isNotEmpty() && !benign(it) && film(it) == null && guests(it) == null }
    val plain = (listOf(main.trim()) + kept).joinToString(" ")
    return if (norm(plain).isEmpty()) title.trim() else plain
}

private val JOIN_WORDS = listOf(" feat. ", " feat ", " ft. ", " ft ", " featuring ", " and ", " x ", " with ", " vs. ", " vs ")

// Where an artist line is joined, as lines of several artists are, each as where it starts and ends; ones that share a space overlap.
internal fun joins(line: String): List<Pair<Int, Int>> {
    val lower = asciiLower(line)
    val out = ArrayList<Pair<Int, Int>>()
    lower.forEachIndexed { at, c -> if (c in ",&/;") out += at to at + 1 }
    for (word in JOIN_WORDS) {
        // One may start at the space another ends with: "Lil Nas X x Someone".
        var at = lower.indexOf(word)
        while (at >= 0) {
            out += at to at + word.length
            at = lower.indexOf(word, at + 1)
        }
    }
    return out.sortedWith(compareBy({ it.first }, { it.second })).take(24)
}

// The names an artist line lists, one by one: what's between its joins.
internal fun split(line: String): List<String> {
    val out = ArrayList<String>()
    var from = 0
    for ((start, end) in joins(line) + (line.length to line.length)) {
        if (start >= from) out += line.substring(from, start)
        from = maxOf(from, end)
    }
    return out.filter { it.isNotBlank() }.map(::name)
}

// The longest start of s that's no more than bytes long as UTF-8.
private fun startOf(s: String, bytes: Int): String {
    var used = 0
    var i = 0
    while (i < s.length) {
        val cp = s.codePointAt(i)
        used += if (cp < 0x80) 1 else if (cp < 0x800) 2 else if (cp < 0x10000) 3 else 4
        if (used > bytes) return s.substring(0, i)
        i += Character.charCount(cp)
    }
    return s
}

// Every name an artist line may be crediting: the line as it is, and each stretch of it from one of its joins (or its start) to another (or its end).
internal fun listed(line: String): Set<String> {
    val start = startOf(line, 1000)
    val used = if (start.length == line.length) line else joins(start).lastOrNull()?.let { start.substring(0, it.first) }.orEmpty()
    val at = joins(used)
    val starts = listOf(0) + at.map { it.second }
    val ends = at.map { it.first } + used.length
    val out = HashSet<String>()
    out += name(used)
    for (from in starts) for (to in ends) {
        if (to > from) used.substring(from, to).takeIf { it.isNotBlank() }?.let { out += name(it) }
    }
    return out
}

// Whether a source's artist line credits want: by the whole name, never by one that only holds it.
internal fun sameArtist(got: String, want: String): Boolean = name(want) in listed(got)

// Whether a source's artist line starts with the first of two artists YouTube Music has as one name ("A & B"), where the source may credit only that one.
internal fun firstArtist(got: String, want: String): Boolean {
    val at = want.indexOf(" & ")
    if (at < 0 || ',' in want) return false
    val first = want.substring(0, at)
    return first.isNotBlank() && (joins(got).map { got.substring(0, it.first) } + got).any { name(it) == name(first) }
}

// One side of a comparison: a title, and who the song is by on that side.
private class Side(val title: String, val by: List<String>) {
    // Everyone this side credits: its artists, and whoever its title says is on the song.
    fun credited(added: List<String>): Set<String> = (by + added.mapNotNull { guests(it)?.who }).flatMapTo(HashSet()) { listed(it) }
}

private fun sameTitle(got: Side, want: Side): Boolean? {
    asTitled(got, want)?.let { return it }
    val title = dashed(got.title)
    val at = title.indexOf(" - ")
    if (at < 0) return null
    val artist = name(title.substring(0, at))
    if ((got.by + want.by).none { artist in listed(it) }) return null
    return asTitled(Side(title.substring(at + 3), got.by), want)
}

private fun asTitled(got: Side, want: Side): Boolean? {
    val (gotMain, gotAdded) = takeApart(got.title)
    val (wantMain, wantAdded) = takeApart(want.title)
    val a = norm(gotMain)
    val b = norm(wantMain)
    // Titles that are nothing but symbols have to be written the same.
    if (a.isEmpty() || b.isEmpty()) return if (got.title.trim() == want.title.trim() && got.title.isNotBlank()) false else null
    if (a != b) return null
    val gotFilms = gotAdded.mapNotNull { film(it) }
    val wantFilms = wantAdded.mapNotNull { film(it) }
    val gotFilm = gotFilms.joinToString("")
    val wantFilm = wantFilms.joinToString("")
    if (gotFilm != wantFilm && gotFilm.isNotEmpty() && wantFilm.isNotEmpty()) return null
    fun kept(added: List<String>, others: Set<String>): List<String> = added.map { it.trim() }.filter { text ->
        val credited = guests(text)?.let { g -> name(g.who) in others || split(g.who).all { it in others } } ?: false
        text.isNotEmpty() && !benign(text) && film(text) == null && !credited
    }.map(::key).sorted()
    // Version words in the main part itself ("Song Live") count too.
    if (kept(gotAdded, want.credited(wantAdded)) != kept(wantAdded, got.credited(gotAdded)) || versions(gotMain) != versions(wantMain)) return null
    return gotFilm != wantFilm || gotFilms.isEmpty() != wantFilms.isEmpty()
}

// The song being looked for.
data class SourceSong(val title: String, val artists: List<String>, val duration: Int?)

// What's wrong with a track that isn't the song: the first of these that is.
internal enum class Miss { Title, Artist, Length }

// What judge says: how near the length is (higher is nearer), or what's wrong.
internal data class Verdict(val fit: Int, val miss: Miss? = null)

// The shortest a track may be when it's the source alone that says how long the song is: a preview isn't the song.
internal const val SHORTEST = 60

// How far (seconds) a track may be from the song's length: one release's silence more or less than another's.
const val NEAR = 5

// How near it has to be for a track that's less sure to be the song.
private const val NEARER = 3

// Whether a source's track, with title, artistLine and duration, is the song.
internal fun judge(want: SourceSong, title: String, artistLine: String, duration: Int?): Verdict {
    val unsure = sameTitle(Side(title, listOf(artistLine)), Side(want.title, want.artists)) ?: return Verdict(0, Miss.Title)
    val wanted = want.duration
    val near = wanted != null && duration != null && abs(wanted - duration) <= NEARER
    if (want.artists.none { sameArtist(artistLine, it) || (near && firstArtist(artistLine, it)) }) return Verdict(0, Miss.Artist)
    if (unsure && !near) return Verdict(0, Miss.Length)
    if (wanted != null && duration != null) {
        val off = abs(wanted - duration)
        return if (off <= NEAR) Verdict(NEAR - off) else Verdict(0, Miss.Length)
    }
    if (wanted == null && (duration == null || duration < SHORTEST)) return Verdict(0, Miss.Length)
    // Only one side says how long it is: the artist has to be the same outright, or all of them.
    val got = norm(artistLine)
    val same = want.artists.any { norm(it) == got } || want.artists.flatMap(::split).sorted() == split(artistLine).sorted()
    return if (same) Verdict(0) else Verdict(0, Miss.Artist)
}
