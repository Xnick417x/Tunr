package io.github.xnick417x.tunr.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class Thumb(val url: String, val width: Int = 0, val height: Int = 0)

@Serializable
data class Link(val name: String, val id: String? = null)

@Serializable
data class Track(
    val id: String,
    val title: String,
    val artists: List<Link> = emptyList(),
    val album: Link? = null,
    val duration: Int? = null,
    val thumbs: List<Thumb> = emptyList(),
    @SerialName("track_nr") val number: Int? = null,
    val plays: Long? = null,
    @SerialName("music_video") val musicVideo: Boolean = false,
    val video: Boolean = false,
    val explicit: Boolean = false,
    @SerialName("stands_for") val standsFor: String? = null,
    // "live", or "station" for an artist's own.
    val live: String? = null,
    // When it came out, which only some lists say.
    val year: Int? = null,
) {
    val artist get() = artists.joinToString(", ") { it.name }
    // An episode's show stands where a song's artist does.
    val episode get() = artists.any { it.id?.startsWith("MPSP") == true }
    val moves get() = video || musicVideo
    val url get() = "https://music.youtube.com/watch?v=$id"
}

// How the engine writes a target: one key naming its kind.
@Serializable(TargetSerializer::class)
sealed interface Target {
    data class Song(val track: Track) : Target
    data class Album(val id: String) : Target
    data class Playlist(val id: String) : Target
    data class Artist(val id: String) : Target
}

object TargetSerializer : KSerializer<Target> {
    override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor

    override fun deserialize(decoder: Decoder): Target {
        val json = (decoder as JsonDecoder).json
        val (kind, v) = decoder.decodeJsonElement().jsonObject.entries.first()
        return when (kind) {
            "Song" -> Target.Song(json.decodeFromJsonElement(Track.serializer(), v))
            "Album" -> Target.Album(v.jsonPrimitive.content)
            "Playlist" -> Target.Playlist(v.jsonPrimitive.content)
            else -> Target.Artist(v.jsonPrimitive.content)
        }
    }

    override fun serialize(encoder: Encoder, value: Target) {
        val json = (encoder as JsonEncoder).json
        val (kind, v) = when (value) {
            is Target.Song -> "Song" to json.encodeToJsonElement(Track.serializer(), value.track)
            is Target.Album -> "Album" to JsonPrimitive(value.id)
            is Target.Playlist -> "Playlist" to JsonPrimitive(value.id)
            is Target.Artist -> "Artist" to JsonPrimitive(value.id)
        }
        encoder.encodeJsonElement(JsonObject(mapOf(kind to v)))
    }
}

@Serializable
data class Card(
    val title: String,
    @SerialName("subtitle") val about: String = "",
    val thumbs: List<Thumb> = emptyList(),
    val target: Target,
    val round: Boolean = false,
    @SerialName("album_explicit") val explicit: Boolean = false,
) {
    // The engine calls a podcast's show a playlist too.
    val subtitle get() = if ((target as? Target.Playlist)?.id?.startsWith("MPSP") == true) about.removePrefix("Playlist").removePrefix(" • ") else about
}

@Serializable
data class Songs(val tracks: List<Track>, val rows: Int = 4)

@Serializable
data class ShelfKind(@SerialName("Cards") val cards: List<Card>? = null, @SerialName("Songs") val songs: Songs? = null)

@Serializable
data class Browse(val id: String, val params: String? = null)

@Serializable
data class Shelf(val title: String, val strapline: String? = null, val more: Browse? = null, val kind: ShelfKind, @SerialName("speed_dial") val again: Boolean = false)

@Serializable
data class Chip(val title: String, val params: String? = null, val selected: Boolean = false)

@Serializable
data class HomePage(val chips: List<Chip> = emptyList(), val shelves: List<Shelf> = emptyList(), val continuation: String? = null, val unwanted: List<String> = emptyList())

@Serializable
data class Mood(val title: String, val params: String, val color: Long? = null)

// The covers on a mood's card, and when they were found.
@Serializable
data class MoodArt(val covers: List<Thumb>, val at: Long)

@Serializable
data class MoodGroup(val title: String, val moods: List<Mood>)

@Serializable
data class MoodPage(val title: String = "", val shelves: List<Shelf> = emptyList())

@Serializable
data class Charts(val top: List<Track> = emptyList(), val playlists: List<Card> = emptyList(), val countries: List<JsonElement> = emptyList())

@Serializable
data class Term(val text: String, val forget: String? = null)

// Lyrics in another language, line by line, and the language they turned out to be in.
@Serializable
data class Translated(val lines: List<String?> = emptyList(), val language: String? = null)

@Serializable
data class Suggestions(val terms: List<Term> = emptyList(), val cards: List<Card> = emptyList())

@Serializable
data class SearchLead(
    val top: Card? = null,
    val spelling: String = "",
    val words: String? = null,
    val artists: List<Card> = emptyList(),
    val albums: List<Card> = emptyList(),
    val playlists: List<Card> = emptyList(),
)

@Serializable
data class TrackPage(val tracks: List<Track> = emptyList(), @SerialName("set_ids") val setIds: List<String?> = emptyList(), val continuation: String? = null, @SerialName("signed_in") val mine: Boolean = true)

// Another mix of a radio, such as Discover or 1980s.
@Serializable
data class RadioChip(val title: String, val mix: String, val selected: Boolean = false)

@Serializable
data class RadioPage(val tracks: List<Track> = emptyList(), val chips: List<RadioChip> = emptyList())

@Serializable
data class CardPage(val cards: List<Card> = emptyList(), val continuation: String? = null)

@Serializable
data class Sort(val name: String, val on: Boolean = false, val manual: Boolean = false, val actions: JsonElement? = null)

@Serializable
data class Collection(
    val id: String,
    @SerialName("is_album") val album: Boolean = false,
    @SerialName("save_id") val saveId: String? = null,
    val mix: String? = null,
    val title: String = "",
    val subtitle: String = "",
    val artists: List<Link> = emptyList(),
    val description: String? = null,
    val thumbs: List<Thumb> = emptyList(),
    @SerialName("album_explicit") val explicit: Boolean = false,
    // An album's other editions, such as deluxe or clean ones.
    @SerialName("other_versions") val versions: List<Card> = emptyList(),
    val tracks: List<Track> = emptyList(),
    @SerialName("set_ids") val setIds: List<String?> = emptyList(),
    val count: Int? = null,
    val owned: Boolean = false,
    val continuation: String? = null,
    @SerialName("suggestions_token") val suggestions: String? = null,
    val sorts: List<Sort> = emptyList(),
)

@Serializable
data class Releases(val title: String, val cards: List<Card> = emptyList(), val more: JsonElement? = null)

@Serializable
data class ArtistPage(
    val id: String,
    val name: String,
    val banner: List<Thumb> = emptyList(),
    val subscribers: Long? = null,
    val monthly: Long? = null,
    val subscribed: Boolean = false,
    @SerialName("channel_id") val channelId: String? = null,
    val mix: String? = null,
    val description: String? = null,
    val top: List<Track> = emptyList(),
    @SerialName("top_playlist") val topPlaylist: String? = null,
    val releases: List<Releases> = emptyList(),
    val videos: List<Card> = emptyList(),
    val playlists: List<Card> = emptyList(),
    val similar: List<Card> = emptyList(),
)

@Serializable
data class Credit(val role: String, val names: List<String> = emptyList())

@Serializable
data class LyricPart(val start: Int, val dur: Int, val text: String, val bg: Boolean = false)

@Serializable
data class LyricLine(
    val start: Int = 0,
    val dur: Int = 0,
    val text: String = "",
    val parts: List<LyricPart> = emptyList(),
    val agent: String? = null,
    val instrumental: Boolean = false,
    val translations: List<List<String>> = emptyList(),
    val romanization: String? = null,
)

// Word timing guessed for a line that only has its own: longer words take longer.
fun LyricLine.paced(): List<LyricPart> {
    val whole = Regex("\\s*\\S+\\s*").findAll(text).map { it.value }.toList()
    val words = whole.flatMap { w -> if (w.any { Character.isIdeographic(it.code) || it in '\u3040'..'\u30ff' }) w.map(Char::toString) else listOf(w) }
    val long = words.sumOf { it.trim().length + 1 }
    if (dur <= 0 || long == 0) return emptyList()
    val each = minOf(dur * 0.92f / long, 110f)
    var at = 0
    return words.map { w ->
        val n = w.trim().length + 1
        LyricPart(start + (at * each).toInt(), (n * each).toInt(), w).also { at += n }
    }
}

@Serializable
data class Lyrics(
    val provider: String,
    val sync: String = "None",
    val language: String? = null,
    val songwriters: List<String> = emptyList(),
    val lines: List<LyricLine> = emptyList(),
    val credit: String? = null,
    // Its words are timed by the syllable.
    val syllables: Boolean = false,
    // Of another release: only the times of its words are of use.
    val rhythm: Boolean = false,
    // Found by hand, or from a file on the phone.
    val own: Boolean = false,
    // Its accented letters are lost.
    val garbled: Boolean = false,
    // Its lines started too early, so its words are only about right.
    val rough: Boolean = false,
) {
    // Most sources don't say the language, and some say English of any, but its letters can tell.
    val spoken by lazy { language?.takeWhile(Char::isLetter)?.lowercase()?.ifEmpty { null }.let { told -> if (told in SCRIPTS) told else written() ?: told } }
    val synced get() = sync != "None"
    val timing get() = listOf("None", "Line", "Word").indexOf(sync)
    val duet get() = lines.mapNotNull { it.agent }.filter { it != "v1000" }.distinct().size > 1
}

@Serializable
data class Stream(
    val source: String,
    val url: String? = null,
    val size: Long = 0,
    @SerialName("duration_ms") val durationMs: Long = 0,
    @SerialName("loudness_db") val loudness: Float? = null,
    val opus: Boolean = false,
    val itag: Int = 0,
    val bitrate: Long? = null,
    @SerialName("user_agent") val userAgent: String = "",
    val segments: List<List<JsonPrimitive>> = emptyList(),
    @SerialName("wait_ms") val waitMs: Long = 0,
    val live: Boolean = false,
    // Of a file from one of the listener's own sources.
    val codec: String? = null,
    val depth: Int? = null,
    val rate: Int? = null,
    val mine: String? = null,
    // Of a video.
    val width: Int = 0,
    val height: Int = 0,
)

@Serializable
data class Account(val name: String = "", val photo: String? = null, val premium: Boolean = false, val channel: String? = null)

@Serializable
data class Channel(val name: String, val handle: String? = null, @SerialName("page_id") val pageId: String? = null)

// A cover at about the size it's shown; other hosts' pictures come as they are.
fun List<Thumb>.at(px: Int): String? {
    val best = filter { it.width >= px }.minByOrNull { it.width } ?: maxByOrNull { it.width } ?: return null
    return sized(best.url, px)
}

// The same cover from every address it may be at, the sharpest first: not every song has each of them.
fun List<Thumb>.places(px: Int): List<String> {
    val first = at(px) ?: return emptyList()
    val still = VIDEO.find(first)?.groupValues?.get(1)
    val big = if (still != null && px > 480) listOf("https://i.ytimg.com/vi/$still/maxresdefault.jpg", "https://i.ytimg.com/vi/$still/hq720.jpg") else emptyList()
    val last = if (still != null) listOf("https://i.ytimg.com/vi/$still/hqdefault.jpg") else emptyList()
    return (big + first + sortedByDescending { it.width }.map { it.url } + last).distinct()
}

private val VIDEO = Regex("ytimg\\.com/vi(?:_webp)?/([A-Za-z0-9_-]{11})/")

private val SIZE = Regex("=[wsh]\\d+.*$")

fun sized(url: String, px: Int): String {
    if ("googleusercontent.com" !in url && "ggpht.com" !in url) return url
    return if (SIZE.containsMatchIn(url)) url.replace(SIZE, "=w$px-h$px-l90-rj") else "$url=w$px-h$px-l90-rj"
}

fun clock(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
