package io.github.xnick417x.tunr.sources

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// What a source says, read leniently: numbers as text, text as numbers, lists or single names.

private val NUMBER = Regex("""[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?""")

private fun number(s: String): Double? = s.takeIf { it.length <= 64 && NUMBER.matches(it) }?.toDouble()

// A JSON number's value (not a boolean, nor a number in quotes).
private val JsonElement?.number: Double? get() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.let { number(it.content) }

// Text, or a number where text was meant.
internal fun text(v: JsonElement?, key: String): String? {
    val p = v[key] as? JsonPrimitive ?: return null
    return if (p.isString) p.content.trim().ifEmpty { null } else p.content.takeIf { p.number != null }
}

// A positive number, written as one or as text.
internal fun num(v: JsonElement?, key: String): Long? {
    val p = v[key] as? JsonPrimitive ?: return null
    return number(p.content.trim())?.takeIf { it in 1.0..4294967295.0 }?.toLong()
}

// How long a track runs, in seconds: a number or text, in seconds or in milliseconds, or as a clock has it ("3:45", "1:02:03").
internal fun seconds(v: JsonElement?, key: String): Int? {
    val clock = (v[key] as? JsonPrimitive)?.takeIf { it.isString && ':' in it.content }?.content?.trim()
    if (clock == null) return num(v, key)?.let { (if (it >= 30_000) it / 1000 else it).toInt() }
    // "3:45.5": only the last may have a part of a second, which is left out.
    val whole = clock.substringBefore('.')
    val rest = clock.substringAfter('.', "")
    val parts = whole.split(':').map { p -> p.takeIf { it.length in 1..9 && it.all { c -> c in '0'..'9' } }?.toLong() ?: return null }
    if (parts.size > 3 || parts.drop(1).any { it >= 60 } || rest.any { it !in '0'..'9' }) return null
    return parts.fold(0L) { sum, p -> sum * 60 + p }.takeIf { it in 1..Int.MAX_VALUE }?.toInt()
}

// Who a track is by, as one line: "artist", or "artists" without it, each a name, something with a "name", or a list of either.
internal fun artistLine(v: JsonElement?): String {
    fun line(e: JsonElement?): String = when (e) {
        is JsonArray -> e.map(::line).filter { it.isNotEmpty() }.joinToString(", ")
        is JsonObject -> text(e, "name").orEmpty()
        is JsonPrimitive -> if (e.isString) e.content.trim() else e.content.takeIf { e.number != null }.orEmpty()
        null -> ""
    }
    return line(v["artist"]).ifEmpty { line(v["artists"]) }
}

// Yes or no, written as true/false, 1/0 or either as text.
internal fun flag(v: JsonElement?): Boolean? {
    val p = v as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    if (!p.isString) return p.number?.let { it != 0.0 } ?: when (p.content) {
        "true" -> true
        "false" -> false
        else -> null
    }
    return when (asciiLower(p.content.trim())) {
        "1", "true", "yes" -> true
        "0", "false", "no", "" -> false
        else -> null
    }
}

// A short word for a codec or container ("flac"), or nothing if it isn't one.
internal fun hint(s: String?): String? = s?.let(::asciiLower)?.takeIf { it.length <= 16 && it.all { c -> c in 'a'..'z' || c in '0'..'9' || c in "-_." } }

// What a source says of itself.
internal data class Manifest(
    val id: String,
    val name: String,
    // Whether it gives audio addresses at "/stream": unsaid counts as yes.
    val stream: Boolean,
    // Its settings and their defaults, which go along with a search and a "/stream".
    val settings: List<Pair<String, String>>,
    val allowDownloads: Boolean,
) {
    // What goes along: the settings, and the quality where it has none of its own for that, which some won't answer without.
    fun along(): List<Pair<String, String>> = if (settings.any { asciiLower(it.first) == "quality" }) settings else settings + ("quality" to "LOSSLESS")
}

// Reads "manifest.json".
internal fun parseManifest(v: JsonElement?): Manifest {
    val said = text(v, "id") ?: throw AddFailed(AddError.NotASource)
    val id = buildString {
        var i = 0
        while (i < said.length && length < 64) {
            val c = said[i]
            append(if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-_.") c else '_')
            i += Character.charCount(said.codePointAt(i))
        }
    }
    val resources = v["resources"].items.mapNotNull { r -> (r as? JsonPrimitive)?.takeIf { it.isString }?.content ?: text(r, "name") }.map { asciiLower(it.trim()) }
    fun has(what: String) = resources.isEmpty() || what in resources
    if (!has("search")) throw AddFailed(AddError.NoSearch)
    val settings = v["settings"].items.mapNotNull { s ->
        val k = text(s, "key") ?: return@mapNotNull null
        val d = text(s, "default") ?: return@mapNotNull null
        (k to d).takeIf { k != "q" && k != "title" && k != "artist" }
    }.take(16)
    val downloads = v["allowDownloads"].let { if (it == null || it is JsonNull) true else flag(it) ?: false }
    return Manifest(id, shown(text(v, "name").orEmpty(), 60).ifEmpty { id }, has("stream"), settings, downloads)
}

// A track a search found for the song.
internal data class Hit(
    val id: String,
    // The audio's address, when the search gave it outright.
    val inline: String?,
    val format: String?,
    // How long the source says it runs (seconds).
    val duration: Int?,
) {
    override fun toString(): String = "Hit"
}

// What became of the tracks a song's searches gave, each counted once, for the log to say why none is the song.
internal class Tally {
    val seen = HashSet<String>()
    var blank = 0
    var title = 0
    var artist = 0
    var length = 0

    // Whether an answer had a list of tracks in it.
    var listed = false

    override fun toString(): String = when {
        !listed -> "its answer has no list of tracks"
        seen.isEmpty() -> "no tracks came back"
        else -> "${seen.size} tracks came back: $title of another title or version, $artist by another artist, $length of another length, $blank without an id or a title"
    }
}

// A search's tracks that are the song, the nearest first, the source's order deciding ties; what was wrong with the others goes to tally.
internal fun parseSearch(v: JsonElement?, want: SourceSong, tally: Tally): List<Hit> {
    val tracks = v["tracks"] as? JsonArray ?: return emptyList()
    tally.listed = true
    val hits = ArrayList<Pair<Int, Hit>>()
    for (t in tracks.take(50)) {
        val id = text(t, "id")
        val title = text(t, "title")
        val new = if (tally.seen.add(id ?: t.toString())) 1 else 0
        if (id == null || title == null) {
            tally.blank += new
            continue
        }
        val duration = seconds(t, "duration")
        val verdict = judge(want, title, artistLine(t), duration)
        when (verdict.miss) {
            null -> hits += verdict.fit to Hit(id, text(t, "streamURL"), hint(text(t, "format")), duration)
            Miss.Title -> tally.title += new
            Miss.Artist -> tally.artist += new
            Miss.Length -> tally.length += new
        }
    }
    return hits.sortedByDescending { it.first }.map { it.second }
}

// Where a track's audio is, and what the source says about it.
data class SourceAudio(
    val url: String,
    // url is a DASH manifest, and not the file itself.
    val dash: Boolean = false,
    val codec: String? = null,
    val container: String? = null,
    val sampleRate: Long? = null,
    val bitDepth: Long? = null,
    val bitrate: Long? = null,
    // Milliseconds since 1970.
    val expires: Long? = null,
) {
    override fun toString(): String = "SourceAudio"
}

private val DASH = setOf("dash", "mpd", "application/dash+xml")

// A "/stream" answer, unless it's something that can't be played: encrypted, a playlist (other than DASH), an error, or no address.
internal fun parseStream(v: JsonElement?, fromLocal: Boolean): SourceAudio? {
    val encrypted = v["encrypted"].let { if (it == null || it is JsonNull) false else flag(it) != false }
    val manifest = text(v, "manifest")?.let(::asciiLower)
    val dash = manifest in DASH
    if (encrypted || !(dash || manifest == null || manifest == "none") || text(v, "error") != null) return null
    val url = audioAddress(text(v, "url") ?: return null, fromLocal) ?: return null
    val format = hint(text(v, "format"))
    // Seconds since 1970; some write milliseconds.
    val expires = (v["expiresAt"] as? JsonPrimitive)?.let { number(it.content.trim()) }?.takeIf { it.isFinite() && it >= 1.0 }
    return SourceAudio(
        url = url.toString(),
        dash = dash,
        codec = hint(text(v, "codec")) ?: format,
        container = hint(text(v, "container")) ?: format,
        sampleRate = num(v, "sampleRate"),
        bitDepth = num(v, "bitDepth"),
        bitrate = num(v, "bitrate"),
        expires = expires?.let { (if (it > 1e11) it else it * 1000).toLong() },
    )
}

// How deep a source's JSON may nest: several times what any answer does.
private const val DEPTH = 64

// A source's answer as JSON; null for anything else (a page, say) and for one nested past any use.
internal fun parseAnswer(body: String): JsonElement? {
    var depth = 0
    var quoted = false
    var i = 0
    while (i < body.length) {
        when (body[i]) {
            '\\' -> if (quoted) i++
            '"' -> quoted = !quoted
            '[', '{' -> if (!quoted && ++depth > DEPTH) return null
            ']', '}' -> if (!quoted) depth--
            else -> Unit
        }
        i++
    }
    return try {
        Json.parseToJsonElement(body).takeIf { it is JsonObject || it is JsonArray }
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
