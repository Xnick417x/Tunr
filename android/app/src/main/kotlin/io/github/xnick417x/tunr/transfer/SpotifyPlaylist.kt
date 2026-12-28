package io.github.xnick417x.tunr.transfer

import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.items
import io.github.xnick417x.tunr.sources.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

// A public Spotify playlist, by its link: no account and no key.
class SpotifyPlaylist(private val http: OkHttpClient) {
    // Reads the playlist link goes to.
    suspend fun read(link: String): ReadLists {
        val id = idIn(link) ?: SHORT.find(link)?.let { followed("https://" + it.value) } ?: throw ImportError(ImportProblem.NotALink)
        val page = page(ask(Request.Builder().url("https://open.spotify.com/embed/playlist/$id").header("Accept", "text/html")) { if (it.code == 404) null else text(it) } ?: throw ImportError(ImportProblem.NotPublic))
            ?: throw ImportError(ImportProblem.NotPublic)
        val pass = page.pass
        // With the pass every song has its artists apart and its album; without it there are only the first hundred.
        val whole = if (pass == null) null else all(id, pass)
        val songs = whole?.songs ?: page.songs
        if (songs.isEmpty()) throw ImportError(ImportProblem.NoSongs)
        val unread = when {
            whole != null -> whole.unread
            page.songs.size >= PAGE_SONGS -> UNKNOWN
            else -> 0
        }
        return ReadLists(listOf(WantedList(page.name, songs)), skipped = whole?.skipped ?: page.skipped, unread = unread, others = whole?.others ?: page.others)
    }

    // Where a short link from the app's Share button goes.
    private suspend fun followed(link: String): String? = ask(Request.Builder().url(link)) { r ->
        idIn(r.request.url.toString()) ?: idIn(text(r))
    }

    private class All(val songs: List<WantedSong>, val unread: Int, val others: Int, val skipped: Int)

    // Every song, a page at a time; null when not even the first page came.
    private suspend fun all(id: String, pass: String): All? {
        val songs = ArrayList<WantedSong>()
        var others = 0
        var skipped = 0
        var from = 0
        var total = 0
        do {
            val body = buildJsonObject {
                put("operationName", "fetchPlaylistContents")
                putJsonObject("variables") {
                    put("uri", "spotify:playlist:$id")
                    put("offset", from)
                    put("limit", STEP)
                    put("includeEpisodeContentRatingsV2", true)
                }
                putJsonObject("extensions") {
                    putJsonObject("persistedQuery") {
                        put("version", 1)
                        put("sha256Hash", CONTENTS)
                    }
                }
            }
            val got = try {
                ask(
                    Request.Builder().url("https://api-partner.spotify.com/pathfinder/v2/query")
                        .header("Authorization", "Bearer $pass").header("Accept", "application/json")
                        .header("Origin", "https://open.spotify.com").header("Referer", "https://open.spotify.com/")
                        .post(TrackJson.write(body).toRequestBody(JSON)),
                ) { part(TrackJson.read(text(it))) }
            } catch (_: ImportError) {
                null
            }
            if (got == null) return if (from == 0) null else All(songs, (total - from).coerceAtLeast(0), others, skipped)
            total = got.total
            songs += got.songs
            others += got.others
            skipped += got.skipped
            from += got.rows
            if (got.rows == 0) break
            if (from < total) delay(GAP_MS)
        } while (from < total && from < MAX_SONGS)
        return All(songs, (total - from).coerceAtLeast(0), others, skipped)
    }

    // Sends request, again a moment later when it is turned down.
    private suspend fun <T> ask(request: Request.Builder, read: (Response) -> T): T {
        val r = request.header("User-Agent", WEB_UA).build()
        var tries = 0
        while (true) {
            val wait = try {
                http.newCall(r).await(15_000).use { res ->
                    if (res.isSuccessful || res.code == 404) return read(res)
                    if (res.code != 429 && res.code < 500) throw ImportError(ImportProblem.NotPublic)
                    (res.header("Retry-After")?.toLongOrNull() ?: 2L).coerceIn(1, 10)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImportError) {
                throw e
            } catch (e: IOException) {
                if (tries >= 2) throw ImportError(ImportProblem.Offline, e)
                1L
            }
            if (++tries > 2) throw ImportError(ImportProblem.Offline)
            delay(wait * 1000)
        }
    }

    // What the page shown on other sites has. pass is its visitor's, good for an hour. others and skipped as in ReadLists.
    internal class Page(val name: String, val songs: List<WantedSong>, val pass: String?, val others: Int, val skipped: Int)

    internal class Part(val songs: List<WantedSong>, val rows: Int, val total: Int, val others: Int, val skipped: Int)

    companion object {
        // ReadLists.unread when there are more songs, but nobody knows how many.
        const val UNKNOWN = -1
        const val MAX_SONGS = 20_000
        private const val PAGE_SONGS = 100
        private const val STEP = 100
        private const val GAP_MS = 250L
        private const val MAX_BYTES = 8L * 1024 * 1024

        // Which of the web player's questions is asked: its own name for "what is in this playlist".
        private const val CONTENTS = "e4b2953f160e58e38ac025d79b5a9b3aceee5c4c716598e9830bfceb69faff5f"
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val LINK = Regex("""(?:open\.spotify\.com/(?:intl-[a-z-]+/)?(?:embed/)?(?:user/[^/\s]+/)?playlist/|spotify:(?:user:[^:\s]+:)?playlist:)([A-Za-z0-9]{22})(?![A-Za-z0-9])""")
        private val SHORT = Regex("""(?:spotify\.link|spotify\.app\.link)/[A-Za-z0-9]+""")

        // The playlist's id in text, a link or a text with one in it.
        internal fun idIn(text: String): String? = LINK.find(text)?.let { it.groupValues[1] }

        // Whether text has a link to a playlist in it.
        fun isLink(text: String): Boolean = idIn(text) != null || SHORT.containsMatchIn(text)

        private fun text(r: Response): String {
            val source = r.body.source()
            if (source.request(MAX_BYTES + 1)) throw ImportError(ImportProblem.TooBig)
            return source.readUtf8()
        }

        // Null when there is no playlist in it
        internal fun page(html: String): Page? {
            val state = TrackJson.read(between(html, "<script id=\"__NEXT_DATA__\"", "</script>")?.substringAfter('>') ?: return null)["props"]["pageProps"]["state"]
            val list = state["data"]["entity"]
            val name = list["name"].str ?: list["title"].str ?: return null
            val (podcasts, tracks) = list["trackList"].items.partition { it["entityType"].str == "episode" }
            val songs = tracks.mapNotNull { t ->
                val title = t["title"].str?.trim()?.ifEmpty { null } ?: return@mapNotNull null
                // The artists in one line, parted by a comma and a space that does not break.
                WantedSong(title, t["subtitle"].str.orEmpty().split(",\u00A0").map { it.trim() }.filter { it.isNotEmpty() }, duration = SpotifyWebPlayer.seconds(t["duration"]))
            }
            return Page(name, songs, state["settings"]["session"]["accessToken"].str?.ifEmpty { null }, others = podcasts.size, skipped = tracks.size - songs.size)
        }

        // One page of a playlist's songs; null when the answer has none.
        internal fun part(v: JsonElement?): Part? {
            val content = v["data"]["playlistV2"]["content"]
            val total = content["totalCount"].long?.toInt() ?: return null
            val rows = content["items"].items
            val read = SpotifyWebPlayer.rows(rows)
            return Part(read.songs, rows.size, total, read.others, read.skipped)
        }
    }
}
