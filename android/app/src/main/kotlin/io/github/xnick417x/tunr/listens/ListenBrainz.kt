package io.github.xnick417x.tunr.listens

import io.github.xnick417x.tunr.transfer.fitsHeader
import io.github.xnick417x.tunr.transfer.wholeText

import io.github.xnick417x.tunr.transfer.Credentials
import io.github.xnick417x.tunr.transfer.Stored
import io.github.xnick417x.tunr.transfer.await
import io.github.xnick417x.tunr.transfer.long

import io.github.xnick417x.tunr.sources.bool
import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException

// A play for ListenBrainz.
data class Listen(
    val artist: String,
    val track: String,
    val album: String? = null,
    // Seconds.
    val duration: Int? = null,
    // Unix seconds when the song started playing.
    val timestamp: Long,
    val videoId: String,
)

// ListenBrainz listens, as the desktop app sends them (`listenbrainz.rs`): "playing now" when a song starts, and a listen once it has played half its length or 4 minutes (ScrobbleRule).
class ListenBrainz(
    http: OkHttpClient,
    dir: () -> File,
    private val credentials: Credentials,
    private val version: String,
) {
    // A server at home often has no https. Only an address typed with http:// goes without it.
    private val http = http.newBuilder().connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT)).build()

    private class Session(val name: String, val token: String, /** The API root; null is ListenBrainz itself. */ val root: String?)

    private val file = QueueFile({ File(dir(), "listenbrainz_queue.json") }, ::encode, ::decode)
    private val lock = Any()
    private var session: Session? = null

    // Whether it is known who is signed in: the saved sign-in was read, or replaced by a new one or a sign-out.
    private var known = false
    private var queue = ArrayList<Listen>()

    // One send at a time, so a queued listen never goes out twice.
    private val sending = Mutex()

    @Volatile private var revoked = false

    // Whether listens are refused though the token is fine, as while the account's email isn't confirmed. Null until one was sent.
    @Volatile var held: Boolean? = null
        private set

    // Whether the token was refused for good since the last call.
    fun takeRevoked(): Boolean = revoked.also { revoked = false }

    // Loads the saved sign-in and any listens still waiting.
    fun load(): Boolean {
        synchronized(lock) { if (known) return true }
        val saved = when (val r = credentials.get(VAULT)) {
            Stored.Unreadable -> return false
            Stored.None -> null
            is Stored.Found -> String(r.value)
        }
        val s = saved?.let { text ->
            val parts = text.split('\n', limit = 3)
            val name = parts.getOrNull(0).orEmpty()
            val token = parts.getOrNull(1).orEmpty()
            // A token that can't be sent would throw at each listen: signed out, too.
            if (name.isBlank() || token.isBlank() || !token.fitsHeader()) return@let null
            // A saved address is checked again; one that no longer passes means signed out.
            val root = when (val r = parts.getOrNull(2)) {
                null -> null
                else -> (runCatching { apiRoot(r) }.getOrNull() ?: return@let null)
            }
            Session(name, token, root)
        }
        val restored = file.restore(s?.let(::owner))
        synchronized(lock) {
            // Signed in or out while this was read: that stands.
            if (known) return true
            known = true
            session = s
            queue = ArrayList(restored)
        }
        return true
    }

    // The signed-in ListenBrainz user.
    fun user(): String? = synchronized(lock) { session?.name }

    // The server listens go to, when it is not ListenBrainz itself.
    fun server(): String? = synchronized(lock) { session?.root }

    // How many listens wait to be sent.
    fun waiting(): Int = synchronized(lock) { queue.size }

    fun signOut() = synchronized(lock) {
        known = true
        queue.clear()
        persist()
        session = null
        credentials.delete(VAULT)
    }

    private fun persist() {
        session?.let { file.save(owner(it), queue) }
    }

    // Checks token with the server at server (empty for ListenBrainz itself) and signs in as the account it belongs to.
    suspend fun connect(token: String, server: String): String {
        val t = token.trim()
        if (t.isEmpty()) throw ScrobbleError.TokenMissing()
        if (!t.fitsHeader()) throw ScrobbleError.TokenRefused()
        val root = apiRoot(server)
        val v = valid(t, root) ?: throw ScrobbleError.NotAServer()
        if (v["valid"].bool != true) throw ScrobbleError.TokenRefused()
        val name = v["user_name"].str.orEmpty()
        if (name.isBlank()) throw ScrobbleError.NotAServer()
        val s = Session(name, t, root)
        // A queue that is not this account's goes before a later start could send it as theirs.
        val saved = file.prepare(owner(s))
        val secret = listOfNotNull(name, t, root).joinToString("\n")
        if (!credentials.set(VAULT, secret.toByteArray())) throw ScrobbleError.NotSaved()
        synchronized(lock) {
            // The same account again (a new token) keeps what is waiting.
            if (session?.let(::owner) != owner(s)) queue = ArrayList(saved)
            known = true
            session = s
            held = null
        }
        return name
    }

    suspend fun nowPlaying(l: Listen) {
        val mine = synchronized(lock) { session } ?: return
        val body = buildJsonObject {
            put("listen_type", "playing_now")
            put("payload", JsonArray(listOf(buildJsonObject { put("track_metadata", metadata(l, version)) })))
        }
        try {
            send(mine, body)
        } catch (e: ScrobbleApiError) {
            if (e.code == 401) refused(mine)
        } catch (_: IOException) {
            // Offline: the next song says so again.
        }
    }

    // Submits l, along with any earlier listens still waiting.
    suspend fun submit(l: Listen) {
        // The session now, before this waits its turn: work for a replaced one is dropped.
        val mine = synchronized(lock) {
            val cur = session ?: return
            queue.add(l)
            persist()
            cur
        }
        sending.withLock {
            while (true) {
                val batch = synchronized(lock) {
                    if (session !== mine) return
                    queue.take(BATCH)
                }
                if (batch.isEmpty()) break
                val error = try {
                    send(mine, listensBody(batch, version))
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e
                }
                if ((error as? ScrobbleApiError)?.code == 401) return refused(mine)
                synchronized(lock) {
                    if (session !== mine) return
                    val status = (error as? ScrobbleApiError)?.code
                    when {
                        error == null -> {
                            repeat(batch.size) { queue.removeAt(0) }
                            persist()
                        }
                        // The server will never take this batch: drop it rather than block the rest.
                        status == 400 -> {
                            repeat(batch.size) { queue.removeAt(0) }
                            persist()
                        }
                        // Offline or server trouble: keep them for next time.
                        else -> return
                    }
                }
            }
        }
    }

    // Only a token that isn't valid any more signs out. What waits stays for when the same account is back.
    private suspend fun refused(s: Session) {
        val valid = try {
            valid(s.token, s.root)
        } catch (_: IOException) {
            return
        }
        synchronized(lock) {
            if (session !== s) return
            if (valid["valid"].bool == true) held = true
            if (valid["valid"].bool != false) return
            persist()
            queue.clear()
            session = null
            credentials.delete(VAULT)
            held = null
            revoked = true
        }
    }

    private suspend fun valid(token: String, root: String?): JsonElement? {
        val request = Request.Builder().url((root ?: ROOT) + "validate-token").header("Authorization", "Token $token").build()
        val (code, text) = http.newCall(request).await(TIMEOUT_MS).use { it.code to it.body.wholeText() }
        // ListenBrainz answers this with JSON, whatever the token.
        return if (code == 404) null else runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
    }

    private suspend fun send(s: Session, body: JsonElement) {
        val request = Request.Builder()
            .url((s.root ?: ROOT) + "submit-listens")
            .header("Authorization", "Token ${s.token}")
            .post(body.toString().toRequestBody(JSON))
            .build()
        http.newCall(request).await(TIMEOUT_MS).use { r ->
            if (r.isSuccessful) {
                held = false
                return
            }
            val text = r.body.wholeText()
            val detail = runCatching { Json.parseToJsonElement(text)["error"].str }.getOrNull() ?: text.take(200)
            throw ScrobbleApiError(SERVICE, r.code, detail)
        }
    }

    companion object {
        const val ROOT = "https://api.listenbrainz.org/1/"
        private const val SERVICE = "ListenBrainz"
        private const val VAULT = "listenbrainz"

        // Listens per request: well under the API's limits for how many and how big.
        const val BATCH = 100
        private const val TIMEOUT_MS = 20_000L
        private val JSON = "application/json".toMediaType()

        // The page where the person finds their user token.
        const val SETTINGS_URL = "https://listenbrainz.org/settings/"

        private fun owner(s: Session): String = if (s.root == null) s.name else "${s.name} ${s.root}"

        // The API root for what was typed in the server field: null for ListenBrainz itself (the field left empty, or its own address).
        fun apiRoot(input: String): String? {
            val t = input.trim()
            if (t.isEmpty()) return null
            val url = (if ("://" in t) t else "https://$t").toHttpUrlOrNull() ?: throw ScrobbleError.ServerInvalid()
            if (url.query != null || url.fragment != null || url.host.isEmpty()) throw ScrobbleError.ServerInvalid()
            if ("://" in t && !t.startsWith("http://", true) && !t.startsWith("https://", true)) throw ScrobbleError.ServerInvalid()
            var root = url.toString()
            if (!root.endsWith('/')) root += "/"
            return if (root == ROOT) null else root
        }

        // A song as the API wants it described.
        fun metadata(l: Listen, version: String): JsonObject = buildJsonObject {
            put("artist_name", l.artist)
            put("track_name", l.track)
            l.album?.let { put("release_name", it) }
            put(
                "additional_info",
                buildJsonObject {
                    put("media_player", "Aeri")
                    put("submission_client", "Aeri")
                    put("submission_client_version", version)
                    put("music_service", "music.youtube.com")
                    put("music_service_name", "YouTube Music")
                    put("origin_url", "https://music.youtube.com/watch?v=${l.videoId}")
                    l.duration?.let { put("duration_ms", it.toLong() * 1000) }
                },
            )
        }

        // A request's body for these listens: one is "single", more are an "import".
        fun listensBody(batch: List<Listen>, version: String): JsonObject = buildJsonObject {
            put("listen_type", if (batch.size == 1) "single" else "import")
            put(
                "payload",
                JsonArray(
                    batch.map { l ->
                        buildJsonObject {
                            put("listened_at", l.timestamp)
                            put("track_metadata", metadata(l, version))
                        }
                    },
                ),
            )
        }

        internal fun encode(l: Listen): JsonElement = buildJsonObject {
            put("artist", l.artist)
            put("track", l.track)
            l.album?.let { put("album", it) }
            l.duration?.let { put("duration", it) }
            put("timestamp", l.timestamp)
            put("video_id", l.videoId)
        }

        internal fun decode(v: JsonElement): Listen? {
            val artist = v["artist"].str ?: return null
            val track = v["track"].str ?: return null
            val at = v["timestamp"].long ?: return null
            return Listen(artist, track, v["album"].str, v["duration"].long?.toInt(), at, v["video_id"].str.orEmpty())
        }
    }
}
