package io.github.xnick417x.tunr.transfer

import io.github.xnick417x.tunr.sources.bool
import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.items
import io.github.xnick417x.tunr.sources.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

// A playlist in somebody's Spotify library, or their Liked Songs. songs is how many it has, where Spotify says.
data class SpotifyList(val id: String, val name: String, val owner: String? = null, val songs: Int? = null) {
    val liked: Boolean get() = id == LIKED

    companion object {
        // The id Liked Songs have here, the same in every account.
        const val LIKED = "liked"
    }
}

// account tells one account from another; null when Spotify didn't say. name is shown.
class SpotifyLibrary(val account: String?, val name: String?, val lists: List<SpotifyList>)

// One list's songs. others are podcasts and the person's own files; skipped had no song in them; unread could not be had.
class SpotifySongs(val songs: List<WantedSong>, val others: Int = 0, val skipped: Int = 0, val unread: Int = 0)

// Reads the library of whoever is signed in to Spotify.
interface SpotifyReader {
    suspend fun library(): SpotifyLibrary

    // Null when Spotify doesn't give this list (gone, or no longer shared).
    suspend fun songs(list: SpotifyList): SpotifySongs?

    // Lets go of all that is held for the sign-in there was, once a read that is under way has ended.
    suspend fun forget()
}

// The Spotify account of signIn, read the way Spotify's own web player does, one request at a time.
class SpotifyAccount internal constructor(
    http: OkHttpClient,
    private val signIn: SpotifySignIn,
    private val now: () -> Long,
    private val wait: suspend (Long) -> Unit,
) : SpotifyReader {
    constructor(http: OkHttpClient, signIn: SpotifySignIn) : this(http, signIn, System::currentTimeMillis, { delay(it) })

    // For what anybody may ask: the page, its script and the time.
    private val plain = http.newBuilder().cookieJar(CookieJar.NO_COOKIES).cache(null).build()

    // For what carries the sign-in or a pass: sent on to no other address, whatever the answer says.
    internal val direct: OkHttpClient = plain.newBuilder().followRedirects(false).followSslRedirects(false).build()

    private val lock = Mutex()

    // All of these are used under the lock only.
    private var session: Session? = null
    private var secret = SpotifyWebPlayer.SECRET
    private var hashes = SpotifyWebPlayer.HASHES
    private var lastMs: Long? = null

    // A visit to the web player as cookie.
    private class Session(val cookie: String, val home: SpotifyWebPlayer.Home) {
        // Null until there is one, and again when it was turned down.
        var pass: String? = null
        var clientPass = ""

        // When the pass runs out, a little early.
        var untilMs = Long.MAX_VALUE
        var scriptRead = false
    }

    // waitS is how long Spotify wants to be left alone, if it says so; sentTo is where it sends a request on to.
    private class Answer(val code: Int, val text: String, val cookies: List<String>, val waitS: Long?, val sentTo: String?) {
        val ok: Boolean get() = code in 200..299
        val json: JsonElement? by lazy { TrackJson.read(text) }
    }

    // A part of a list, as Spotify gives it; total is how many the whole list has.
    private class Page(val total: Int, val rows: List<JsonElement>)

    override suspend fun library(): SpotifyLibrary = alone { cookie ->
        val lists = LinkedHashMap<String, SpotifyList>()
        var from = 0
        do {
            val answer = query(cookie, SpotifyWebPlayer.LIBRARY, libraryFrom(from), mine = true)
            val page = page("library", answer, answer["data"]["me"]["libraryV3"])
            val rows = page.rows
            for (row in rows) {
                val list = SpotifyWebPlayer.list(row) ?: continue
                if (list.id !in lists) lists[list.id] = list
            }
            from += rows.size
        } while (rows.isNotEmpty() && from < page.total && from < MAX_LISTS)
        val liked = lists.remove(SpotifyList.LIKED) ?: likedCount(cookie).takeIf { it > 0 }?.let { SpotifyList(SpotifyList.LIKED, SpotifyWebPlayer.LIKED_NAME, songs = it) }
        val who = profile(cookie)
        SpotifyLibrary(
            account = who["username"].str?.ifEmpty { null } ?: who["uri"].str?.ifEmpty { null },
            name = who["name"].str?.ifEmpty { null },
            lists = listOfNotNull(liked) + lists.values,
        )
    }

    override suspend fun songs(list: SpotifyList): SpotifySongs? = alone { cookie ->
        val songs = ArrayList<WantedSong>()
        var others = 0
        var skipped = 0
        var from = 0
        var total = 0
        do {
            val page = if (list.liked) likedPage(cookie, from, LIBRARY_STEP) else playlistPage(cookie, list.id, from)
            if (page == null) {
                // Half a list would look like the whole one.
                if (from > 0) throw refused("playlist", "cut")
                return@alone null
            }
            total = page.total
            val rows = page.rows
            val read = SpotifyWebPlayer.rows(rows)
            songs += read.songs
            others += read.others
            skipped += read.skipped
            from += rows.size
        } while (rows.isNotEmpty() && from < total && from < SpotifyPlaylist.MAX_SONGS)
        SpotifySongs(songs, others, skipped, unread = (total - from).coerceAtLeast(0))
    }

    override suspend fun forget() = lock.withLock { session = null }

    // ------------------------------------------------------------------ what is asked

    private fun libraryFrom(from: Int): JsonObject = buildJsonObject {
        put("filters", JsonArray(listOf(JsonPrimitive("Playlists"))))
        put("order", JsonNull)
        put("textFilter", JsonNull)
        put("features", JsonArray(listOf(JsonPrimitive("LIKED_SONGS"))))
        put("limit", LIBRARY_STEP)
        put("offset", from)
        // What is in folders comes with the rest.
        put("flatten", true)
        put("folderUri", JsonNull)
        put("includeFoldersWhenFlattening", true)
    }

    // The part of an answer that has the rows.
    private fun page(step: String, answer: JsonElement?, part: JsonElement?): Page =
        Page(part["totalCount"].long?.toInt() ?: throw refused(step, listOfNotNull("count", SpotifyWebPlayer.instead(part)).joinToString(" "), answer), part["items"].items)

    private suspend fun likedPage(cookie: String, from: Int, limit: Int): Page {
        val variables = buildJsonObject {
            put("offset", from)
            put("limit", limit)
        }
        val answer = query(cookie, SpotifyWebPlayer.LIKED, variables, mine = true)
        return page("liked", answer, answer["data"]["me"]["library"]["tracks"])
    }

    // How many Liked Songs there are; none when Spotify won't say, so that the playlists can be read all the same.
    private suspend fun likedCount(cookie: String): Int = try {
        likedPage(cookie, 0, 1).total
    } catch (e: ImportError) {
        if (e.problem != ImportProblem.SpotifyRefused) throw e
        0
    }

    // Null when Spotify doesn't give the playlist, or says that something is wrong with this one: the others may be fine.
    private suspend fun playlistPage(cookie: String, id: String, from: Int): Page? {
        val variables = buildJsonObject {
            put("uri", "spotify:playlist:$id")
            put("offset", from)
            put("limit", PLAYLIST_STEP)
            put("enableWatchFeedEntrypoint", false)
        }
        val answer = query(cookie, SpotifyWebPlayer.PLAYLIST, variables, mine = false) ?: return null
        val data = answer["data"] as? JsonObject ?: throw refused("playlist", "data", answer)
        val playlist = data["playlistV2"]
        val content = playlist["content"] as? JsonObject
        return if (playlist["__typename"].str == "Playlist" && content != null) page("playlist", answer, content) else null
    }

    // Who it is, for show: null when Spotify doesn't say.
    private suspend fun profile(cookie: String): JsonElement? = try {
        query(cookie, SpotifyWebPlayer.PROFILE, JsonObject(emptyMap()), mine = true)["data"]["me"]["profile"]
    } catch (e: ImportError) {
        if (e.problem == ImportProblem.SpotifySignedOut) throw e
        null
    }

    // Asks one of the web player's questions as cookie.
    private suspend fun query(cookie: String, name: String, variables: JsonObject, mine: Boolean): JsonElement? {
        val step = STEPS.getValue(name)
        var renewed = false
        while (true) {
            val s = session(cookie)
            val body = buildJsonObject {
                put("operationName", name)
                put("variables", variables)
                putJsonObject("extensions") {
                    putJsonObject("persistedQuery") {
                        put("version", 1)
                        put("sha256Hash", hashes[name])
                    }
                }
            }
            val answer = ask(
                step, direct,
                post("https://api-partner.spotify.com/pathfinder/v2/query", body)
                    .header("Authorization", "Bearer ${s.pass}").header("Client-Token", s.clientPass)
                    .header("Spotify-App-Version", s.home.version).header("Accept-Language", "en"),
            )
            val v = if (answer.ok || answer.code == 400) answer.json else null
            val there = answer.ok && !(if (mine) v["data"]["me"] else v["data"]).isNull
            if (answer.code == 412 || (!there && SpotifyWebPlayer.trouble(v) == SpotifyWebPlayer.OLD_HASH)) {
                // The question has another hash by now.
                val turnedDown = "$step ${answer.code}"
                if (name !in learn(s, turnedDown).hashes) throw refused(turnedDown, "no hash")
                continue
            }
            // Any other refusal may be meant for every question.
            if (!mine && (answer.code == 404 || answer.code == 410)) return null
            if (answer.code != 401 && !answer.ok) throw refused(step, "${answer.code}", v)
            if (answer.ok && v == null) throw refused(step, "text")
            if (there || (answer.ok && !mine)) return v
            // The pass is no good any more: a new one, once.
            if (renewed) {
                val out = answer.code == 401 || v["errors"].items.any { "not authorized" in it["message"].str.orEmpty() }
                throw if (out) signedOut() else refused(step, "nobody", v)
            }
            renewed = true
            s.pass = null
        }
    }

    // ------------------------------------------------------------------ the way in

    // Runs what with the sign-in there is now, by itself: one made meanwhile is for the next time.
    private suspend fun <T> alone(what: suspend (String) -> T): T = lock.withLock {
        val cookie = signIn.cookie()
        if (session?.cookie != cookie) session = null
        if (cookie == null) throw signedOut()
        withContext(Dispatchers.IO) { what(cookie) }
    }

    private suspend fun session(cookie: String): Session {
        val old = session?.takeIf { it.cookie == cookie && now() < it.untilMs }
        if (old != null && old.pass != null) return old
        session = null
        val s = old ?: Session(cookie, home())
        enter(s)
        session = s
        return s
    }

    private suspend fun home(): SpotifyWebPlayer.Home {
        val page = ask("page", plain, Request.Builder().url("https://open.spotify.com/").header("Accept", "text/html"))
        if (!page.ok) throw refused("page", "${page.code}")
        return SpotifyWebPlayer.home(page.text, page.cookies) ?: throw refused("page", "config")
    }

    // Gets a pass for the sign-in, and one for the program that asks.
    private suspend fun enter(s: Session) {
        // The code asked for goes by Spotify's clock; the phone's may be off.
        val aheadMs = serverMs()?.let { it - now() } ?: 0L
        var answer = token(s, now() + aheadMs)
        if (answer.code == 400) {
            // A wrong code: they are made with another secret by now.
            if (learn(s, "token 400").secret == null) throw refused("token 400", "no secret")
            answer = token(s, now() + aheadMs)
            if (answer.code == 400) throw refused("token 400", "v${secret.version}")
        }
        // A sign-in that ran out is sent round again, with a word about it in the address.
        val over = answer.code in 300..399 && (SpotifyWebPlayer.signInOver(answer.sentTo) || SpotifyWebPlayer.signInOver(answer.text))
        if (answer.code == 401 || over) throw signedOut(s.cookie)
        if (!answer.ok) throw refused("token", "${answer.code}")
        val v = answer.json as? JsonObject ?: throw refused("token", "text")
        // A pass for a visitor. An answer that doesn't say whose it is says nothing about the sign-in.
        if (v["isAnonymous"].bool ?: throw refused("token", "whose")) throw signedOut(s.cookie)
        val pass = SpotifyWebPlayer.plain(v["accessToken"].str) ?: throw refused("token", "pass")
        val leftMs = v["accessTokenExpirationTimestampMs"].long?.let { it - (now() + aheadMs) } ?: UNKNOWN_LIFE_MS
        s.untilMs = now() + (leftMs - EARLY_MS).coerceAtLeast(LEAST_LIFE_MS)
        s.clientPass = clientToken(s, v["clientId"].str.orEmpty())
        s.pass = pass
    }

    // The only request with the sign-in in it.
    private suspend fun token(s: Session, ms: Long): Answer {
        val code = SpotifyWebPlayer.code(secret, ms / 1000)
        val url = TOKEN.newBuilder()
            .addQueryParameter("reason", "init").addQueryParameter("productType", "web-player")
            .addQueryParameter("totp", code).addQueryParameter("totpServer", code).addQueryParameter("totpVer", secret.version.toString())
            .build()
        return ask("token", direct, Request.Builder().url(url).header("Accept", "application/json").header("Cookie", "sp_t=${s.home.device}; sp_dc=${s.cookie}"))
    }

    private suspend fun clientToken(s: Session, clientId: String): String {
        val body = buildJsonObject {
            putJsonObject("client_data") {
                put("client_version", s.home.version)
                put("client_id", clientId)
                putJsonObject("js_sdk_data") {
                    put("device_brand", "unknown")
                    put("device_model", "unknown")
                    put("os", "windows")
                    put("os_version", "NT 10.0")
                    put("device_id", s.home.device)
                    put("device_type", "computer")
                }
            }
        }
        val answer = ask("client", direct, post("https://clienttoken.spotify.com/v1/clienttoken", body))
        if (!answer.ok) throw refused("client", "${answer.code}")
        // Instead of giving one it can want proof that a browser is asking.
        return SpotifyWebPlayer.plain(answer.json["granted_token"]["token"].str)
            ?: throw refused("client", if ("CHALLENGE" in answer.json["response_type"].str.orEmpty()) "challenge" else "pass")
    }

    // Spotify's clock; null when it doesn't say.
    private suspend fun serverMs(): Long? = try {
        ask("time", plain, Request.Builder().url("https://open.spotify.com/api/server-time"), timeoutMs = 5_000, tries = 1).takeIf { it.ok }?.json["serverTime"].long?.takeIf { it > 0 }?.let { it * 1000 }
    } catch (_: ImportError) {
        null
    }

    private class Learned(val secret: SpotifyWebPlayer.Secret?, val hashes: Map<String, String>)

    // Reads the secret and the hashes from today's web player and uses them from now on.
    private suspend fun learn(s: Session, step: String): Learned {
        if (s.scriptRead) throw refused(step, "again")
        val address = s.home.script ?: throw refused(step, "no script")
        s.scriptRead = true
        val script = ask("$step script", plain, Request.Builder().url(address), timeoutMs = 60_000, most = MAX_SCRIPT)
        if (!script.ok) throw refused("$step script", "${script.code}")
        val found = Learned(SpotifyWebPlayer.secretIn(script.text), SpotifyWebPlayer.hashesIn(script.text))
        found.secret?.let { secret = it }
        hashes = hashes + found.hashes
        return found
    }

    // ------------------------------------------------------------------ requests

    // The body goes as bytes: a text's type would get a charset added, and the address for the client's pass turns that down.
    private fun post(url: String, body: JsonObject): Request.Builder =
        Request.Builder().url(url).header("Accept", "application/json").post(TrackJson.write(body).toByteArray().toRequestBody(JSON))

    // Sends request when it is time for the next one, and again a while later when Spotify is busy or there is no answer. step is what it is for.
    private suspend fun ask(step: String, client: OkHttpClient, request: Request.Builder, timeoutMs: Long = 20_000, most: Long = MAX_ANSWER, tries: Int = TRIES): Answer {
        val r = request.header("User-Agent", WEB_UA).build()
        var tried = 0
        while (true) {
            lastMs?.let { last ->
                val left = last + GAP_MS - now()
                // More than the gap: the clock was set back.
                if (left in 1..GAP_MS) wait(left)
            }
            val pauseMs = try {
                val answer = client.newCall(r).answer(step, timeoutMs, most)
                if (!busy(answer.code)) return answer
                // Nobody waits that long.
                if (answer.waitS != null && answer.waitS > LONGEST_WAIT_S) throw refused(step, "${answer.code} wait ${answer.waitS.coerceAtMost(LONGEST_SAID_S)}")
                if (++tried >= tries) throw if (answer.code == 429) refused(step, "429") else ImportError(ImportProblem.Offline)
                (answer.waitS ?: tried.toLong()) * 1000
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImportError) {
                throw e
            } catch (e: IOException) {
                if (++tried >= tries) throw ImportError(ImportProblem.Offline, e)
                tried * 1000L
            } finally {
                lastMs = now()
            }
            wait(pauseMs)
        }
    }

    // The whole answer, its text too, read on OkHttp's own threads: cancelled, this ends at once, wherever the answer has got to.
    private suspend fun Call.answer(step: String, timeoutMs: Long, most: Long): Answer {
        timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { cancel() }
            enqueue(object : Callback {
                override fun onResponse(call: Call, response: Response) = cont.resumeWith(runCatching { response.use { read(step, it, most) } })

                override fun onFailure(call: Call, e: IOException) = cont.resumeWith(Result.failure(e))
            })
        }
    }

    private fun read(step: String, r: Response, most: Long): Answer =
        Answer(r.code, if (busy(r.code)) "" else text(step, r, most), cookies(r), r.header("Retry-After")?.trim()?.toLongOrNull()?.coerceAtLeast(0), r.header("Location"))

    // Not a real answer: to be asked again a while later.
    private fun busy(code: Int): Boolean = code == 429 || code >= 500

    private fun text(step: String, r: Response, most: Long): String {
        val source = r.body.source()
        if (source.request(most + 1)) throw refused(step, "size")
        return source.readUtf8()
    }

    // Those of a page it was sent on from count too.
    private fun cookies(r: Response): List<String> = generateSequence(r) { it.priorResponse }.flatMap { it.headers("Set-Cookie") }.toList()

    // step was turned down for reason; for a question, a word for what its answer says is added.
    private fun refused(step: String, reason: String, answer: JsonElement? = null) =
        ImportError(ImportProblem.SpotifyRefused, code = listOfNotNull(step, reason, SpotifyWebPlayer.trouble(answer)).joinToString(" "))

    private fun signedOut() = ImportError(ImportProblem.SpotifySignedOut)

    // Spotify doesn't take cookie any more: it is forgotten.
    private suspend fun signedOut(cookie: String): ImportError {
        session = null
        signIn.refused(cookie)
        return signedOut()
    }

    private companion object {
        val TOKEN = "https://open.spotify.com/api/token".toHttpUrl()
        val JSON = "application/json".toMediaType()

        // What the web player's questions are called in a code.
        val STEPS = mapOf(SpotifyWebPlayer.LIBRARY to "library", SpotifyWebPlayer.LIKED to "liked", SpotifyWebPlayer.PLAYLIST to "playlist", SpotifyWebPlayer.PROFILE to "profile")

        // Rows asked for at once: the most the web player asks for.
        const val LIBRARY_STEP = 50
        const val PLAYLIST_STEP = 343

        // More rows than any library has.
        const val MAX_LISTS = 20_000
        const val GAP_MS = 250L
        const val TRIES = 3
        const val LONGEST_WAIT_S = 30L

        // The longest wait a code tells of.
        const val LONGEST_SAID_S = 86_400L
        const val MAX_ANSWER = 8L * 1024 * 1024
        const val MAX_SCRIPT = 16L * 1024 * 1024

        // A new pass is asked for this long before the old one runs out.
        const val EARLY_MS = 60_000L

        // How long a pass is used at least, and one that doesn't say
        const val LEAST_LIFE_MS = 60_000L
        const val UNKNOWN_LIFE_MS = 30 * 60_000L
    }
}
