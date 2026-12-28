package io.github.xnick417x.tunr.listens

import io.github.xnick417x.tunr.transfer.unmaskText
import io.github.xnick417x.tunr.transfer.wholeText

import io.github.xnick417x.tunr.transfer.Credentials
import io.github.xnick417x.tunr.transfer.Stored
import io.github.xnick417x.tunr.transfer.await
import io.github.xnick417x.tunr.transfer.long

import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.str
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

// A play for Last.fm.
data class Scrobble(
    val artist: String,
    val track: String,
    val album: String? = null,
    // Seconds.
    val duration: Int? = null,
    // Unix seconds when the song started playing.
    val timestamp: Long,
)

// Last.fm scrobbling, as the desktop app does it (`lastfm.rs`): "now playing" when a song starts, and a scrobble once it has played half its length or 4 minutes (ScrobbleRule).
class LastFm(
    private val http: OkHttpClient,
    dir: () -> File,
    private val credentials: Credentials,
    private val api: Pair<String, String>?,
    private val root: String = ROOT,
) {
    private class Session(val name: String, val key: String)

    private val file = QueueFile({ File(dir(), "lastfm_queue.json") }, ::encode, ::decode)
    private val lock = Any()
    private var session: Session? = null

    // Whether it is known who is signed in: the saved sign-in was read, or replaced by a new one or a sign-out.
    private var known = false
    private var queue = ArrayList<Scrobble>()

    // One send at a time, so a queued scrobble never goes out twice.
    private val sending = Mutex()

    @Volatile private var revoked = false

    // Whether this build has an API key, so Last.fm can be used at all.
    val available: Boolean get() = api != null

    // Whether Last.fm signed the person out since the last call: the session was revoked, or belongs to an older API key.
    fun takeRevoked(): Boolean {
        val r = revoked
        revoked = false
        return r
    }

    // Loads the saved session and any scrobbles still waiting.
    fun load(): Boolean {
        if (!available) return true
        synchronized(lock) { if (known) return true }
        val saved = when (val r = credentials.get(VAULT)) {
            Stored.Unreadable -> return false
            Stored.None -> null
            is Stored.Found -> String(r.value)
        }
        val s = saved?.let { text ->
            val i = text.indexOf('\n')
            if (i < 0) return@let null
            val (name, key) = text.substring(0, i) to text.substring(i + 1)
            if (name.isBlank() || key.isBlank()) null else Session(name, key)
        }
        val restored = file.restore(s?.name)
        synchronized(lock) {
            // Signed in or out while this was read: that stands.
            if (known) return true
            known = true
            session = s
            queue = ArrayList(restored)
        }
        return true
    }

    // The signed-in Last.fm user.
    fun user(): String? = synchronized(lock) { session?.name }

    // How many scrobbles wait to be sent.
    fun waiting(): Int = synchronized(lock) { queue.size }

    fun signOut() = synchronized(lock) {
        known = true
        queue.clear()
        persist()
        session = null
        credentials.delete(VAULT)
    }

    private fun persist() {
        session?.let { file.save(it.name, queue) }
    }

    // Keeps a new sign-in: a same-account reconnect keeps the live queue.
    private fun use(s: Session) {
        if (s.name.isBlank() || s.key.isBlank()) throw ScrobbleError.NotSaved()
        // A queue that is not this account's goes before a later start could send it as theirs.
        val saved = file.prepare(s.name)
        if (!credentials.set(VAULT, "${s.name}\n${s.key}".toByteArray())) throw ScrobbleError.NotSaved()
        synchronized(lock) {
            if (session?.name != s.name) queue = ArrayList(saved)
            known = true
            session = s
        }
    }

    // Asks the person to allow the app on last.fm (open gets the page's address, for their browser) and waits until they do, asking every pollMs for at most waitMs.
    suspend fun signIn(open: (String) -> Unit, pollMs: Long = POLL_MS, waitMs: Long = SIGN_IN_WAIT_MS): String {
        val (key, _) = api ?: throw ScrobbleError.Unavailable()
        val token = call("auth.getToken", emptyList(), null, post = false)["token"].str
            ?: throw ScrobbleApiError(SERVICE, 0, "no token from Last.fm")
        open(authUrl(key, token))
        var waited = 0L
        while (true) {
            delay(pollMs)
            waited += pollMs
            try {
                val v = call("auth.getSession", listOf("token" to token), null, post = false)
                val name = v["session"]["name"].str.orEmpty()
                val sk = v["session"]["key"].str ?: throw ScrobbleApiError(SERVICE, 0, "no session key from Last.fm")
                use(Session(name, sk))
                return name
            } catch (e: ScrobbleApiError) {
                // 14: not allowed yet.
                if (e.code != 14) throw e
                if (waited >= waitMs) throw ScrobbleError.NotAllowed()
            }
        }
    }

    suspend fun nowPlaying(s: Scrobble) {
        val mine = synchronized(lock) { session } ?: return
        try {
            val params = ArrayList<Pair<String, String>>()
            params += "artist" to s.artist
            params += "track" to s.track
            s.album?.let { params += "album" to it }
            s.duration?.let { params += "duration" to it.toString() }
            call("track.updateNowPlaying", params, mine.key, post = true)
        } catch (e: ScrobbleApiError) {
            if (e.code == 9) synchronized(lock) { revoke(mine) }
        } catch (_: java.io.IOException) {
            // Offline: the next song says so again.
        }
    }

    // Scrobbles s, along with any earlier ones still waiting.
    suspend fun scrobble(s: Scrobble) {
        // The session now, before this waits its turn: work for a replaced one is dropped.
        val mine = synchronized(lock) {
            val cur = session ?: return
            queue.add(s)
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
                val result = runCatching { call("track.scrobble", batchParams(batch), mine.key, post = true) }
                val error = result.exceptionOrNull()
                if (error is kotlinx.coroutines.CancellationException) throw error
                synchronized(lock) {
                    if (session !== mine) return
                    when {
                        error == null -> {
                            repeat(batch.size) { queue.removeAt(0) }
                            persist()
                        }
                        (error as? ScrobbleApiError)?.code == 9 -> {
                            revoke(mine)
                            return
                        }
                        // Offline or Last.fm trouble (11, 16, 29): keep them for next time.
                        else -> return
                    }
                }
            }
        }
    }

    // Error 9: the session was revoked on last.fm, or was made with an older API key.
    private fun revoke(s: Session) {
        if (session !== s) return
        persist()
        queue.clear()
        session = null
        credentials.delete(VAULT)
        revoked = true
    }

    private suspend fun call(method: String, params: List<Pair<String, String>>, sk: String?, post: Boolean): JsonElement {
        val (key, secret) = api ?: throw ScrobbleError.Unavailable()
        val all = ArrayList<Pair<String, String>>()
        all += "method" to method
        all += "api_key" to key
        all += params
        if (sk != null) all += "sk" to sk
        all += "api_sig" to signature(all, secret)
        all += "format" to "json"
        val request = if (post) {
            val form = FormBody.Builder().apply { for ((k, v) in all) add(k, v) }.build()
            Request.Builder().url(root).post(form).build()
        } else {
            val url = root.toHttpUrl().newBuilder().apply { for ((k, v) in all) addQueryParameter(k, v) }.build()
            Request.Builder().url(url).build()
        }
        val text = http.newCall(request).await(TIMEOUT_MS).use { it.body.wholeText() }
        val v = try {
            Json.parseToJsonElement(text)
        } catch (_: Exception) {
            throw java.io.IOException("Last.fm did not answer with JSON")
        }
        v["error"].long?.let { throw ScrobbleApiError(SERVICE, it.toInt(), v["message"].str.orEmpty()) }
        return v
    }

    companion object {
        const val ROOT = "https://ws.audioscrobbler.com/2.0/"
        private const val SERVICE = "Last.fm"
        private const val VAULT = "lastfm"

        // Last.fm takes up to 50 scrobbles per request.
        const val BATCH = 50

        // How long to wait for the person to allow access in the browser, and how often to ask.
        const val SIGN_IN_WAIT_MS = 300_000L
        const val POLL_MS = 3_000L
        private const val TIMEOUT_MS = 20_000L

        // The page where the person allows the app, for token.
        fun authUrl(apiKey: String, token: String): String = "https://www.last.fm/api/auth/?api_key=$apiKey&token=$token"

        // md5 of every parameter as name+value, sorted by name, then the secret.
        fun signature(params: List<Pair<String, String>>, secret: String): String {
            val md = MessageDigest.getInstance("MD5")
            for ((k, v) in params.sortedBy { it.first }) {
                md.update(k.toByteArray())
                md.update(v.toByteArray())
            }
            md.update(secret.toByteArray())
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        // A batch's form fields: `artist0`, `track0`, `timestamp0`, and the album and duration where known.
        fun batchParams(batch: List<Scrobble>): List<Pair<String, String>> = batch.flatMapIndexed { i, s ->
            listOfNotNull(
                "artist[$i]" to s.artist,
                "track[$i]" to s.track,
                "timestamp[$i]" to s.timestamp.toString(),
                s.album?.let { "album[$i]" to it },
                s.duration?.let { "duration[$i]" to it.toString() },
            )
        }

        // The key and secret back from how the build keeps them (masked xor pad, as `key\nsecret`).
        fun unmask(masked: ByteArray, pad: ByteArray): Pair<String, String>? {
            val plain = unmaskText(masked, pad) ?: return null
            val i = plain.indexOf('\n')
            if (i <= 0 || i == plain.length - 1) return null
            return plain.substring(0, i) to plain.substring(i + 1)
        }

        internal fun encode(s: Scrobble): JsonElement = buildJsonObject {
            put("artist", s.artist)
            put("track", s.track)
            s.album?.let { put("album", it) }
            s.duration?.let { put("duration", it) }
            put("timestamp", s.timestamp)
        }

        internal fun decode(v: JsonElement): Scrobble? {
            val artist = v["artist"].str ?: return null
            val track = v["track"].str ?: return null
            val at = (v["timestamp"] as? JsonPrimitive)?.let { v["timestamp"].long } ?: return null
            return Scrobble(artist, track, v["album"].str, v["duration"].long?.toInt(), at)
        }
    }
}
