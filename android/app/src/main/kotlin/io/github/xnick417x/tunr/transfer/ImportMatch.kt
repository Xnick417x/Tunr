package io.github.xnick417x.tunr.transfer

import io.github.xnick417x.tunr.data.Track
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

// A song as a list from somewhere else names it.
data class WantedSong(
    val title: String,
    val artists: List<String> = emptyList(),
    val album: String? = null,
    // Seconds.
    val duration: Int? = null,
    // Its id on YouTube Music, in a list that has them: it needs no search then.
    val videoId: String? = null,
) {
    val artistLine: String get() = artists.joinToString(", ")
}

// The likeliest result for a song, and whether it is surely the same one.
data class Match(val track: Track, val sure: Boolean)

// Finding another service's song among YouTube Music's results: the desktop app's rules, so both apps find the same songs.
object ImportMatch {
    // What to search for, best first: the plain title and the main artist, as a person types it, then everything the list says.
    fun queries(t: WantedSong): List<String> {
        val plain = "${plainTitle(t.title)} ${t.artists.firstOrNull().orEmpty()}".trim()
        val full = "${t.title} ${t.artists.joinToString(" ")}".trim()
        return listOf(plain, full).distinct()
    }

    // The title without "(feat. ...)", "Remastered" or " - 2011 Remaster".
    fun plainTitle(s: String): String = s.substring(0, cut(s) ?: s.length).trim().ifEmpty { s.trim() }

    // Where the first bracket or " - " of s is.
    private fun cut(s: String): Int? = listOf(s.indexOfFirst { it == '(' || it == '[' }, s.indexOf(" - ")).filter { it >= 0 }.minOrNull()

    // The best of hits, of equals the one YouTube Music has first; null when there are none.
    fun best(hits: List<Track>, t: WantedSong): Match? = hits.maxByOrNull { score(it, t) }?.let { Match(it, matches(it, t)) }

    // Whether a result is surely the song: its title, one of its artists (or, when YouTube Music writes the artist in another script, the same length to a few seconds), and not a recording of a very different length.
    fun matches(hit: Track, t: WantedSong): Boolean {
        val sameLength = gap(hit, t)?.let { it <= 3 } == true
        return titleScore(hit, t) > 0 && !tooLongOrShort(hit, t) && (t.artists.any { sameArtist(hit, it) } || (sameLength && otherScript(hit, t)))
    }

    // 4 for the same title, 3 for one a letter or so off ("Mais Que Nada" for "Mas Que Nada"), 2 when one holds the other.
    private fun titleScore(hit: Track, t: WantedSong): Int {
        val want = baseTitle(t.title)
        return (listOf(hit.title) + hit.title.split(" - ")).maxOf { part ->
            val got = baseTitle(part)
            when {
                want.isEmpty() || got.isEmpty() -> 0
                want == got -> 4
                similar(want, got) -> 3
                got in want || want in got -> 2
                else -> 0
            }
        }
    }

    // At most one edit for every seven letters, for titles of six letters or more.
    fun similar(a: String, b: String): Boolean {
        val longest = maxOf(a.length, b.length)
        if (minOf(a.length, b.length) < 6 || abs(a.length - b.length) * 7 > longest) return false
        val row = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            var diag = row[0]
            row[0] = i + 1
            for (j in b.indices) {
                val next = minOf(diag + (if (a[i] != b[j]) 1 else 0), row[j] + 1, row[j + 1] + 1)
                diag = row[j + 1]
                row[j + 1] = next
            }
        }
        return row[b.length] * 7 <= longest
    }

    // Whether a result credits this artist: by name, give or take "The" and a typo, or as part of a group ("The Miracles" for "Smokey Robinson & The Miracles").
    private fun sameArtist(hit: Track, artist: String): Boolean {
        val want = artistName(artist)
        if (want.isEmpty()) return false
        if (want in norm(hit.artistLine)) return true
        val members = artist.split(" & ", " and ", ", ").map(::artistName)
        return hit.artists.any { a ->
            val got = artistName(a.name)
            similar(want, got) || (members.size > 1 && got in members)
        }
    }

    private fun artistName(s: String): String {
        val t = s.trim()
        return norm(if (t.take(4).equals("the ", ignoreCase = true)) t.drop(4) else t)
    }

    // One side has the artist in Latin letters and the other doesn't, so the names can't be compared.
    private fun otherScript(hit: Track, t: WantedSong): Boolean {
        fun latin(s: String) = s.any { it in 'a'..'z' || it in 'A'..'Z' }
        return latin(t.artistLine) != latin(hit.artistLine)
    }

    // How many seconds apart the two lengths are, when both are known.
    private fun gap(hit: Track, t: WantedSong): Int? {
        return abs((hit.duration ?: return null) - (t.duration ?: return null))
    }

    // A different recording (a live take, an extended mix), not just another master.
    private fun tooLongOrShort(hit: Track, t: WantedSong): Boolean = gap(hit, t)?.let { it > maxOf(30, (t.duration ?: 0) / 5) } == true

    // Letters and digits only, with "(feat. ...)" and " - Remastered" cut off.
    fun baseTitle(title: String): String {
        val s = title.trim()
        val from = if (s.startsWith('(') || s.startsWith('[')) s.indexOfFirst { it == ')' || it == ']' }.let { if (it < 0) s.length else it + 1 } else 0
        return norm(s.substring(0, cut(s.substring(from))?.let { from + it } ?: s.length))
    }

    // Lowercase letters and digits, with accents dropped ("RŮDE" is "rude") and full-width forms made plain.
    fun norm(s: String): String {
        val plain = Normalizer.normalize(s.replace("&", "and"), Normalizer.Form.NFKD)
        val out = StringBuilder(plain.length)
        var i = 0
        while (i < plain.length) {
            val c = plain.codePointAt(i)
            i += Character.charCount(c)
            if (c in 0x300..0x36f) continue
            val kept = Character.isAlphabetic(c) || when (Character.getType(c).toByte()) {
                Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
                else -> false
            }
            if (kept) out.appendCodePoint(Character.toLowerCase(c))
        }
        return out.toString()
    }

    // Versions that aren't the original recording unless the list says so.
    private val VARIANTS = listOf(
        "remix", "edit", "mix", "live", "karaoke", "instrumental", "cover", "sped up", "slowed", "acoustic", "version", "made famous",
        "originally performed", "in the style of", "tribute", "tv size",
    )

    fun score(hit: Track, t: WantedSong): Int {
        val title = titleScore(hit, t)
        var score = title
        t.artists.forEachIndexed { i, artist -> if (sameArtist(hit, artist)) score += if (i == 0) 3 else 1 }
        // The length only says something about a song with the title (or the title in another script).
        val gap = gap(hit, t)
        score += when {
            gap != null && gap <= 3 && title > 0 -> 3
            gap != null && gap <= 10 && title > 0 -> 1
            tooLongOrShort(hit, t) -> -3
            else -> 0
        }
        // A remix asked for should find that remix, and an original shouldn't find one.
        val wanted = t.title.lowercase(Locale.ROOT)
        val got = hit.title.lowercase(Locale.ROOT)
        for (v in VARIANTS) if (v in got) score += if (v in wanted) 1 else -1
        return score
    }
}
