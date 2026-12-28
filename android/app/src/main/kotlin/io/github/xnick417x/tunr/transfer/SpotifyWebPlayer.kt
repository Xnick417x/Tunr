package io.github.xnick417x.tunr.transfer

import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.items
import io.github.xnick417x.tunr.sources.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.nio.ByteBuffer
import java.util.Base64
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToInt

// What there is to know of Spotify's web player: how it asks for things, and what its answers look like.
internal object SpotifyWebPlayer {
    // What the web player makes its codes from.
    class Secret(val version: Int, val bytes: IntArray)

    // The one it had in December 2026.
    val SECRET = Secret(61, intArrayOf(44, 55, 47, 42, 70, 40, 34, 114, 76, 74, 50, 111, 120, 97, 75, 76, 94, 102, 43, 69, 49, 120, 118, 80, 64, 78))

    const val PLAYLIST = "fetchPlaylist"
    const val LIKED = "fetchLibraryTracks"
    const val LIBRARY = "libraryV3"
    const val PROFILE = "profileAttributes"

    // Its questions by name, as they were in December 2026
    val HASHES = mapOf(
        PLAYLIST to "5c94045b048151be305a86df3e5c339309cbe07082e2f7975dbf14b055b06e6b",
        LIKED to "087278b20b743578a6262c2b0b4bcd20d879c503cc359a2285baf083ef944240",
        LIBRARY to "83c39c86ce0bd2f045ba068154ef1bf7a75483951fa1c7f1bf28a77b9540f38c",
        PROFILE to "08ffb4730af3746e04a8301396f20875dbbce10c75243803091a9274eacc8ac0",
    )

    // The six digits asked for along with a sign-in, at seconds since 1970: the usual kind (RFC 6238), with a key made from secret.
    fun code(secret: Secret, seconds: Long): String {
        val key = secret.bytes.withIndex().joinToString("") { (i, b) -> (b xor (i % 33 + 9)).toString() }.toByteArray(Charsets.US_ASCII)
        val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(key, "HmacSHA1")) }
        val hash = mac.doFinal(ByteBuffer.allocate(8).putLong(seconds / 30).array())
        val at = hash[19].toInt() and 0xf
        val n = ByteBuffer.wrap(hash, at, 4).int and 0x7fffffff
        return "%06d".format(Locale.ROOT, n % 1_000_000)
    }

    // ------------------------------------------------------------------ its page and its script

    // What its page says. device is the id it gave this visit, script the address of the web player itself.
    class Home(val device: String, val version: String, val script: String?)

    private val DEVICE = Regex("""^sp_t=([A-Za-z0-9-]{1,100})(?:;|$)""")
    private val SCRIPT = Regex("""src="(https://[a-z0-9.-]+\.spotifycdn\.com/[^"\s]*/web-player/web-player\.[^"/\s]+\.js)"""")

    // Null when the page is another one than the web player's.
    fun home(html: String, cookies: List<String>): Home? {
        val config = between(html, "id=\"appServerConfig\"", "</script>")?.substringAfter('>') ?: return null
        val text = try {
            String(Base64.getMimeDecoder().decode(config.trim()))
        } catch (_: IllegalArgumentException) {
            return null
        }
        return Home(
            device = cookies.firstNotNullOfOrNull { DEVICE.find(it) }?.let { it.groupValues[1] }.orEmpty(),
            version = plain(TrackJson.read(text)["clientVersion"].str) ?: return null,
            script = SCRIPT.find(html)?.let { it.groupValues[1] },
        )
    }

    // text if it can go in a request's header as it is.
    fun plain(text: String?): String? = text?.takeIf { t -> t.isNotEmpty() && t.all { it in '!'..'~' } }

    // `{secret:'...',version:61}`, or with a list of numbers.
    private val SECRETS = Regex("""\{secret:(?:'((?:[^'\\]|\\.){8,200})'|"((?:[^"\\]|\\.){8,200})"|\[([0-9, ]{8,900})\]),version:([0-9]{1,6})\}""")

    // The newest secret in the web player's script; null when it is not there in a form known here.
    fun secretIn(script: String): Secret? {
        val newest = SECRETS.findAll(script).maxByOrNull { it.groupValues[4].toInt() } ?: return null
        val (single, double, numbers, version) = newest.destructured
        val bytes = if (numbers.isNotEmpty()) {
            numbers.split(',').map { it.trim().toIntOrNull() ?: return null }
        } else {
            (unescaped(single.ifEmpty { double }) ?: return null).map { it.code }
        }
        return Secret(version.toInt(), bytes.toIntArray())
    }

    // The hashes of the questions asked here that the web player's script has.
    fun hashesIn(script: String): Map<String, String> = HASHES.keys.mapNotNull { name ->
        Regex("\"$name\",\"query\",\"([0-9a-f]{64})\"").find(script)?.let { name to it.groupValues[1] }
    }.toMap()

    // A text as a script writes it between quotes; null for what is not understood.
    private fun unescaped(text: String): String? {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i++]
            if (c != '\\') {
                out.append(c)
                continue
            }
            when (val e = text.getOrNull(i++) ?: return null) {
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'v' -> out.append('\u000B')
                'x', 'u' -> {
                    val size = if (e == 'x') 2 else 4
                    if (i + size > text.length) return null
                    out.append((text.substring(i, i + size).toIntOrNull(16) ?: return null).toChar())
                    i += size
                }
                in '0'..'9' -> return null
                else -> out.append(e)
            }
        }
        return out.toString()
    }

    // ------------------------------------------------------------------ its answers

    const val LIKED_NAME = "Liked Songs"

    // What trouble says when Spotify doesn't know the hash of a question any more.
    const val OLD_HASH = "hash"

    // One word for what an answer says went wrong; null when it says nothing of the kind.
    fun trouble(answer: JsonElement?): String? {
        val errors = answer["errors"].items
        if (errors.isEmpty()) return null
        val said = errors.flatMap { listOf(it["message"].str.orEmpty(), it["extensions"]["code"].str.orEmpty()) }
        fun says(vararg words: String) = said.any { s -> words.any { s.contains(it, ignoreCase = true) } }
        return when {
            says("PersistedQueryNotFound", "PERSISTED_QUERY_NOT_FOUND") -> OLD_HASH
            says("missing variable") || errors.any { it["extensions"]["code"].str.orEmpty().startsWith("VALIDATION") } -> "variable"
            says("internal") -> "internal"
            says("timeout", "timed out") -> "timeout"
            says("forbidden", "denied", "not authorized") -> "denied"
            says("exception while fetching") -> "fetching"
            else -> "error"
        }
    }

    // One word for what stands in the place of a list's rows; null when it isn't one of these.
    fun instead(place: JsonElement?): String? = when (place["__typename"].str) {
        "LibraryInvalidFilterIdError" -> "filter"
        "LibraryInvalidSortOrderIdError" -> "order"
        "NotFound" -> "gone"
        else -> if (place.isNull) "null" else null
    }

    private val SIGN_IN_OVER = Regex("""[?&]_authfailed=1(?=[&#"'<]|\.?(?:\s|$))""")

    // Whether the address in text, where a request for a pass is sent on to, says that the sign-in was not taken.
    fun signInOver(text: String?): Boolean = text != null && SIGN_IN_OVER.containsMatchIn(text)

    // A row of the library as a list to pick; null for a folder, whose playlists have rows of their own, and for what is gone.
    fun list(row: JsonElement): SpotifyList? {
        val item = row["item"]
        val data = item["data"] as? JsonObject ?: item
        val kind = data["__typename"].str
        val uri = data["uri"].str ?: item["_uri"].str.orEmpty()
        val name = data["name"].str.orEmpty()
        return when {
            kind == "PseudoPlaylist" || item["__typename"].str == "LibraryPseudoPlaylistResponseWrapper" ->
                // The other one of these has saved podcasts in it.
                if (uri.endsWith(":collection") || uri.endsWith(":collection:tracks") || name == LIKED_NAME) {
                    SpotifyList(SpotifyList.LIKED, name.ifEmpty { LIKED_NAME }, songs = data["count"].long?.toInt())
                } else {
                    null
                }
            kind == "Playlist" -> uri.substringAfterLast("playlist:", "").ifEmpty { null }?.let { SpotifyList(it, name, data["ownerV2"]["data"]["name"].str?.ifEmpty { null }) }
            else -> null
        }
    }

    // Songs, and how many rows were something else: others podcasts or somebody's own files, skipped nothing at all.
    class Rows(val songs: List<WantedSong>, val others: Int, val skipped: Int)

    // Podcasts, and songs from the listener's own files: there is nothing to look for.
    private val OTHERS = setOf(
        "LocalTrack", "LocalTrackResponseWrapper", "Episode", "Chapter", "EpisodeOrChapterResponseWrapper", "EpisodeResponseWrapper", "PodcastOrAudiobookResponseWrapper",
    )

    // Reads the rows of a playlist, or of Liked Songs, which are put together a little differently.
    fun rows(rows: List<JsonElement>): Rows {
        val songs = ArrayList<WantedSong>()
        var others = 0
        var skipped = 0
        for (row in rows) {
            val item = row["itemV2"] ?: row["track"]
            val t = item["data"]
            val kind = t["__typename"].str
            val song = if (kind == "Track" || kind == null) song(t) else null
            when {
                kind in OTHERS || item["__typename"].str in OTHERS -> others++
                song != null -> songs.add(song)
                else -> skipped++
            }
        }
        return Rows(songs, others, skipped)
    }

    private fun song(t: JsonElement?): WantedSong? = WantedSong(
        title = t["name"].str?.trim()?.ifEmpty { null } ?: return null,
        artists = t["artists"]["items"].items.mapNotNull { a -> a["profile"]["name"].str?.trim()?.ifEmpty { null } },
        album = t["albumOfTrack"]["name"].str?.ifEmpty { null },
        duration = seconds(t["trackDuration"]["totalMilliseconds"]) ?: seconds(t["duration"]["totalMilliseconds"]),
    )

    fun seconds(ms: JsonElement?): Int? = ms.long?.takeIf { it > 0 }?.let { (it / 1000.0).roundToInt() }
}
