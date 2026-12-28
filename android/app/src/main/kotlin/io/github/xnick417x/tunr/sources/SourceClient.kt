package io.github.xnick417x.tunr.sources

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import okhttp3.Call
import okhttp3.ConnectionSpec
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.IOException
import java.net.Proxy
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// Why a source gave nothing.
enum class Why(internal val said: String) {
    // An address the rules don't allow, or too many redirects.
    Refused("the source pointed somewhere it may not"),

    // No connection.
    Unreachable("the source can't be reached"),

    // No answer in time.
    Slow("the source didn't answer in time"),

    // An answer that isn't a source's: an error status, too much, not the JSON expected.
    Unusable("the source's answer can't be used"),

    // Turned away: HTTP 401 or 403.
    Declined("the source declined the request"),

    // Not now: an error of the server's own (5xx).
    Busy("the source can't answer just now"),

    // Asked too much: HTTP 429.
    TooMany("the source is asked too much just now"),

    // A file that isn't served: it's gone, or its address ran out.
    Gone("the source's file isn't served"),
}

// A request to a source that came to nothing.
class SourceFail(val why: Why, val after: Long? = null) : IOException(why.said)

// How long everything may take, in milliseconds.
class SourceTimes(
    // All sources together, for one song.
    val budget: Long = 60_000,
    // One answer.
    val request: Long = 45_000,
    val connect: Long = 4_000,
    // The whole check of an address before it's added.
    val adding: Long = 10_000,
    // The longest a play waits out a source that's asked too much, to ask it once more.
    val short: Long = 2_000,
    // How long a download leaves be a source that can't answer just now, and didn't say for how long.
    val rest: Long = 5_000,
    // How long an audio file's server may send nothing.
    val quiet: Long = 5_000,
)

// What a request in the making can be stopped by, from any thread.
class Stop {
    @Volatile private var call: Call? = null

    @Volatile var stopped = false
        private set

    fun stop() {
        stopped = true
        call?.cancel()
    }

    internal fun run(next: Call): Response {
        call = next
        if (stopped) next.cancel()
        return next.execute()
    }
}

// Every request made to a source, or to where one points.
class SourceClient(http: OkHttpClient, version: String, internal val times: SourceTimes = SourceTimes(), dns: Dns = Dns.SYSTEM, internal val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val agent = "Tunr/${version.filter { it in ' '..'~' }.ifEmpty { "0" }}"
    private val names = Names(dns, times.connect)

    // Where "https" names lead (whereIs), each with when that stops counting.
    private val places = Kept<Place>(now)

    private val local by lazy { client(http, setOf(Place.Local)).build() }
    private val public by lazy { client(http, setOf(Place.Public)).build() }
    private val localAudio by lazy { audio(http, setOf(Place.Local, Place.Public)) }
    private val publicAudio by lazy { audio(http, setOf(Place.Public)) }

    private fun client(http: OkHttpClient, kinds: Set<Place>): OkHttpClient.Builder = http.newBuilder()
        .apply {
            interceptors().clear()
            networkInterceptors().clear()
        }
        .dns(SourceDns(kinds, names))
        // Connected to directly: a proxy would look the names up itself, unchecked.
        .proxy(Proxy.NO_PROXY)
        // Plain http is for the home network alone.
        .connectionSpecs(if (Place.Local in kinds) listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT) else listOf(ConnectionSpec.MODERN_TLS))
        .followRedirects(false)
        .followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES)
        .cache(null)
        .connectTimeout(times.connect, TimeUnit.MILLISECONDS)
        // Only so that nothing hangs for good: what asks has a shorter limit of its own.
        .readTimeout(times.budget, TimeUnit.MILLISECONDS)
        // Before a byte of the request (its address may hold a token) goes out: the other end is of a kind it may be.
        .addNetworkInterceptor { chain ->
            val at = chain.connection()?.route()?.socketAddress?.address ?: throw SourceFail(Why.Refused)
            val place = placeOf(at)
            if (place !in kinds || (place != Place.Local && !chain.request().isHttps)) throw SourceFail(Why.Refused)
            chain.proceed(chain.request())
        }

    private fun audio(http: OkHttpClient, kinds: Set<Place>): OkHttpClient = client(http, kinds)
        .readTimeout(times.quiet, TimeUnit.MILLISECONDS)
        .addInterceptor { chain ->
            var at = chain.request().url
            repeat(REDIRECTS + 1) {
                permitted(at, fromLocal = Place.Local in kinds)
                val answer = chain.proceed(asked(chain.request().newBuilder(), at))
                if (answer.code !in 300..399) return@addInterceptor answer
                at = onward(at, answer)
            }
            throw SourceFail(Why.Refused)
        }
        .build()

    fun audio(fromLocal: Boolean): OkHttpClient = if (fromLocal) localAudio else publicAudio

    // request for at, as the app and not as anyone, but for a name and password written in the address itself.
    private fun asked(request: Request.Builder, at: HttpUrl): Request = request.url(at).header("User-Agent", agent).apply {
        if (at.username.isNotEmpty() || at.password.isNotEmpty()) header("Authorization", Credentials.basic(at.username, at.password, Charsets.UTF_8))
    }.build()

    // Where the redirect answer leads from at.
    private fun onward(at: HttpUrl, answer: Response): HttpUrl {
        val to = answer.use { it.header("Location") } ?: throw SourceFail(Why.Unusable)
        return addressFrom(at, to) ?: throw SourceFail(Why.Refused)
    }

    internal fun whereIs(url: HttpUrl): Place {
        val place = placeOf(url)
        val name = tidy(url.host)
        if (place != Place.Public || !url.isHttps || name.all { it in '0'..'9' || it == '.' } || ':' in name) return place
        places[name]?.let { return it }
        val found = try {
            placeOf(names.lookup(name))
        } catch (_: IOException) {
            // Not found, or not in time: the request that follows says so.
            return Place.Public
        }
        places.keep(name, REMEMBER, found)
        return found
    }

    // Remembers where a name leads, for tests.
    internal fun known(name: String, place: Place) = places.keep(name, REMEMBER, place)

    // GETs url, following up to three redirects, each held to the rules.
    internal fun fetch(url: HttpUrl, fromLocal: Boolean, headers: List<Pair<String, String>>, stop: Stop): Response {
        var at = url
        repeat(REDIRECTS + 1) {
            var place = permitted(at, fromLocal)
            // A local source's own name, or one it points at, may lead home.
            if (fromLocal && place == Place.Public) place = whereIs(at)
            if (place == Place.Never) throw SourceFail(Why.Refused)
            val request = Request.Builder().apply { headers.forEach { (k, v) -> header(k, v) } }
            val answer = try {
                stop.run((if (place == Place.Local) local else public).newCall(asked(request, at)))
            } catch (e: SourceFail) {
                throw e
            } catch (_: IOException) {
                throw SourceFail(Why.Unreachable)
            }
            if (answer.code !in 300..399) return answer
            at = onward(at, answer)
        }
        throw SourceFail(Why.Refused)
    }

    // GETs an address a source pointed at, for the audio itself: fetch, of SourceAudio.url.
    fun get(url: String, fromLocal: Boolean, headers: List<Pair<String, String>>, stop: Stop): Response =
        fetch(addressOf(url) ?: throw SourceFail(Why.Refused), fromLocal, headers, stop)

    // Up to BODY_CAP of what's at url as text (a manifest), and where it was in the end.
    fun read(url: String, fromLocal: Boolean, stop: Stop): Pair<String, String> =
        get(url, fromLocal, emptyList(), stop).use { r -> bounded(r, stop) to r.request.url.toString() }

    private fun bounded(answer: Response, stop: Stop): String {
        when (answer.code) {
            401, 403 -> throw SourceFail(Why.Declined)
            429 -> throw SourceFail(Why.TooMany, retryAfter(answer.header("Retry-After")))
            in 500..599 -> throw SourceFail(Why.Busy)
        }
        if (!answer.isSuccessful) throw SourceFail(Why.Unusable)
        // Counted as it's read (and unpacked): the length it says it has is only its word.
        val body = Buffer()
        try {
            val from = answer.body.source()
            while (body.size <= BODY_CAP) {
                if (stop.stopped) throw SourceFail(Why.Unreachable)
                if (from.read(body, 64 * 1024) < 0) return body.readUtf8()
            }
        } catch (e: SourceFail) {
            throw e
        } catch (_: IOException) {
            throw SourceFail(Why.Unreachable)
        }
        throw SourceFail(Why.Unusable)
    }

    // A source's JSON answer, within wait milliseconds.
    internal suspend fun json(url: HttpUrl, fromLocal: Boolean, wait: Long): JsonElement = withTimeoutOrNull(wait) {
        stoppable { stop -> fetch(url, fromLocal, listOf("Accept" to "application/json"), stop).use { bounded(it, stop) }.let(::parseAnswer) ?: throw SourceFail(Why.Unusable) }
    } ?: throw SourceFail(Why.Slow)

    internal suspend fun jsonPatient(url: HttpUrl, fromLocal: Boolean, wait: Long, turn: Turn): JsonElement {
        val first = try {
            return json(url, fromLocal, wait)
        } catch (e: SourceFail) {
            e
        }
        val after = first.after
        if (first.why != Why.TooMany || after == null || !turn.play || after > times.short || after >= turn.until - now() || turn.waited) throw first
        turn.waited = true
        delay(after)
        // Cut off by the time being up, it's still one that did answer, and not a slow one.
        return withTimeoutOrNull((turn.until - now()).coerceAtLeast(0)) { json(url, fromLocal, wait) } ?: throw first
    }

    internal companion object {
        // The most JSON read from a source, and the most of a DASH manifest.
        const val BODY_CAP = 2L * 1024 * 1024
        const val REDIRECTS = 3

        // How long a manifest, what a search found and where a name leads are remembered.
        const val REMEMBER = 10 * 60_000L

        // What a "Retry-After" header asks for, in milliseconds: a number of seconds, or a date to wait until.
        fun retryAfter(value: String?, wall: Long = System.currentTimeMillis()): Long? {
            val v = value?.trim() ?: return null
            v.toULongOrNull()?.let { return it.coerceAtMost(1_000_000_000uL).toLong() * 1000 }
            val parts = v.substringAfter(", ", "").split(' ')
            if (parts.size < 4) return null
            val day = parts[0].toLongOrNull()?.takeIf { it in 1..31 } ?: return null
            val month = MONTHS.indexOf(parts[1]).takeIf { it >= 0 } ?: return null
            val year = parts[2].toIntOrNull()?.takeIf { it in 1970..9999 } ?: return null
            val clock = parts[3].split(':').map { it.toLongOrNull()?.takeIf { n -> n in 0..60 } ?: return null }
            if (clock.size < 3) return null
            val days = LocalDate.of(year, month + 1, 1).toEpochDay() + day - 1
            return ((days * 86_400 + clock[0] * 3_600 + clock[1] * 60 + clock[2]) - wall / 1000).coerceAtLeast(0) * 1000
        }

        private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    }
}

// One source's turn in a lookup: until when there's time for it, whether it's for a play (a download has waits of its own), and whether it has had its wait.
internal class Turn(val until: Long, val play: Boolean) {
    @Volatile var waited = false
}

// Runs block, which blocks, off this thread; cancelling the coroutine stops its request.
suspend fun <T> stoppable(block: (Stop) -> T): T = suspendCancellableCoroutine { cont ->
    val stop = Stop()
    cont.invokeOnCancellation { stop.stop() }
    IO.execute {
        val result = try {
            Result.success(block(stop))
        } catch (_: CancellationException) {
            Result.failure(SourceFail(Why.Unreachable))
        } catch (e: Exception) {
            Result.failure(e)
        }
        // (Resumed after it was cancelled, a continuation takes no notice.)
        result.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
    }
}

private val IO = Dispatchers.IO.asExecutor()

// What's kept under a name until it stops counting.
class Kept<T : Any>(private val now: () -> Long) {
    private val map = HashMap<Any, Pair<Long, T>>()

    @Synchronized operator fun get(key: Any): T? = map[key]?.takeIf { it.first > now() }?.second

    // Keeps value for ms, and drops what no longer counts.
    @Synchronized fun keep(key: Any, ms: Long, value: T) {
        val at = now()
        map.values.removeAll { it.first <= at }
        map[key] = at + ms to value
    }

    // When what's kept under key stops counting.
    @Synchronized fun until(key: Any): Long? = map[key]?.first?.takeIf { it > now() }

    @Synchronized fun remove(key: Any) {
        map.remove(key)
    }

    @Synchronized fun clear() = map.clear()

    operator fun contains(key: Any): Boolean = until(key) != null

    @get:Synchronized internal val size: Int get() = map.size
}
