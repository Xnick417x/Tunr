package io.github.xnick417x.tunr.listens

import io.github.xnick417x.tunr.transfer.long

import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.sources.bool
import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.items
import io.github.xnick417x.tunr.sources.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// How a play ended, by the word it is kept under (the desktop app's words).
enum class PlayEnd(val word: String) {
    // Played to its end.
    Done("done"),

    // Another song was started before it ended
    Changed("changed"),

    // Playback stopped with nothing after it.
    Stopped("stopped"),

    // The player was closed while it played, or was paused in it.
    Quit("quit"),

    // The app was killed, or the phone went off: noted the next time the log is used.
    Crash("crash");

    companion object {
        fun of(word: String?): PlayEnd = entries.firstOrNull { it.word == word } ?: Stopped
    }
}

// What a play was started from: a kind word (PlayFrom), the page it opens and its name, where it has them.
data class PlayContext(val kind: String, val id: String? = null, val name: String? = null)

// The kinds of PlayContext.
object PlayFrom {
    const val ALBUM = "album"
    const val PLAYLIST = "playlist"
    const val ARTIST = "artist"

    // Added with Play next or Add to queue.
    const val QUEUE = "queue"

    // Put on by autoplay, a radio or Smart shuffle.
    const val RADIO = "radio"

    // Picked by itself, with its radio after it.
    const val SONG = "song"

    // Any other list of songs (downloads, uploads, a search, a shelf).
    const val SONGS = "songs"

    // Heard as a guest in someone's jam.
    const val JAM = "jam"
}

// What a play is told apart by, on this phone and on any other device it is copied to.
data class PlayKey(val startedMs: Long, val songId: String)

// One play of a song: when, how much of it was heard and how it ended.
data class Play(
    val song: Track,
    val startedMs: Long,
    // How far ahead of UTC the phone's clock was as it started, in minutes: a play at 23:30 stays in that evening wherever the phone goes later.
    val utcOffsetMin: Int,
    // How much of the song was heard, in the song's own time: no pauses, nothing seeked over.
    val heardMs: Long,
    val lengthMs: Long?,
    val ended: PlayEnd,
    val endedMs: Long? = null,
    val context: PlayContext? = null,
    // The account and channel it was played under, as a short hash; null while signed out.
    val account: String? = null,
) {
    val key: PlayKey get() = PlayKey(startedMs, song.id)

    // Whether it counts as a play, the way scrobbles do (PlayRule.counts).
    val counts: Boolean get() = PlayRule.counts(heardMs, lengthMs)

    val skipped: Boolean get() = PlayRule.skipped(heardMs, ended)

    // When it started by the clock on the wall there and then, as if that were UTC.
    val localMs: Long get() = startedMs + utcOffsetMin * 60_000L

    // The day it started on, there and then: days since 1970.
    val day: Long get() = Math.floorDiv(localMs, DAY_MS)

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}

// What counts, worked out when reading and never kept: the desktop app's rules.
object PlayRule {
    private const val MIN_LENGTH_MS = 30_000L
    private const val ENOUGH_MS = 240_000L
    private const val SKIP_MS = 30_000L

    // A song of at least 30 seconds, heard for half its length or four minutes, whichever is less.
    fun counts(heardMs: Long, lengthMs: Long?): Boolean =
        if (lengthMs != null && lengthMs > 0) {
            lengthMs >= MIN_LENGTH_MS && heardMs >= minOf(lengthMs / 2, ENOUGH_MS)
        } else {
            heardMs >= ENOUGH_MS
        }

    // Moved on from within 30 seconds of hearing it.
    fun skipped(heardMs: Long, ended: PlayEnd): Boolean = ended == PlayEnd.Changed && heardMs < SKIP_MS
}

// A play as one line of JSON, under the names the desktop app exports its history with (`started_ms`, `video_id`, `heard_ms`...), so that one reads the other's.
object PlayJson {
    fun encode(p: Play): JsonObject = buildJsonObject {
        put("started_ms", p.startedMs)
        put("utc_offset_min", p.utcOffsetMin)
        put("video_id", p.song.id)
        put("title", p.song.title)
        put("artists", JsonArray(p.song.artists.map { JsonPrimitive(it.name) }))
        if (p.song.artists.any { it.id != null }) {
            put("artist_ids", JsonArray(p.song.artists.map { a -> a.id?.let(::JsonPrimitive) ?: JsonNull }))
        }
        p.song.album?.let { a ->
            put("album", a.name)
            a.id?.let { put("album_id", it) }
        }
        p.song.thumbs.firstOrNull()?.let { put("art", it.url) }
        if (p.song.explicit) put("explicit", true)
        if (p.song.video) put("video", true)
        put("heard_ms", p.heardMs)
        p.lengthMs?.let { put("length_ms", it) }
        put("ended", p.ended.word)
        p.endedMs?.let { put("ended_ms", it) }
        p.context?.let { c ->
            put("context", c.kind)
            c.id?.let { put("context_id", it) }
            c.name?.let { put("context_name", it) }
        }
        p.account?.let { put("account", it) }
    }

    // The play encode or the desktop's export wrote, or null when it is not one.
    fun decode(v: JsonElement?): Play? {
        val started = v["started_ms"].long ?: return null
        val id = v["video_id"].str?.takeIf { it.isNotEmpty() } ?: return null
        val ids = v["artist_ids"].items
        val length = v["length_ms"].long?.takeIf { it > 0 }
        return Play(
            song = Track(
                id = id,
                title = v["title"].str.orEmpty(),
                artists = v["artists"].items.mapIndexedNotNull { i, a -> a.str?.let { Link(it, ids.getOrNull(i).str) } },
                album = v["album"].str?.let { Link(it, v["album_id"].str) },
                duration = length?.let { (it / 1000).toInt() },
                thumbs = listOfNotNull(v["art"].str?.let { Thumb(it, ART, ART) }),
                video = v["video"].bool ?: false,
                explicit = v["explicit"].bool ?: false,
            ),
            startedMs = started,
            utcOffsetMin = v["utc_offset_min"].long?.toInt()?.coerceIn(-MAX_OFFSET, MAX_OFFSET) ?: 0,
            heardMs = (v["heard_ms"].long ?: 0).coerceAtLeast(0),
            lengthMs = length,
            ended = PlayEnd.of(v["ended"].str),
            endedMs = v["ended_ms"].long,
            context = v["context"].str?.let { PlayContext(it, v["context_id"].str, v["context_name"].str) },
            account = v["account"].str,
        )
    }

    // The size a queue's cover is kept in (toMediaItem).
    private const val ART = 1200
    private const val MAX_OFFSET = 18 * 60
}
