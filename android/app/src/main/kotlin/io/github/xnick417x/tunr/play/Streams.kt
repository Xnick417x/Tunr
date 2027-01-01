package io.github.xnick417x.tunr.play

import io.github.xnick417x.tunr.App
import android.net.ConnectivityManager
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import io.github.xnick417x.tunr.Fixes
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Stream
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.sources.Kept
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.float
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

class Refused(val status: Int) : IOException("The stream was refused ($status)")

// An address that only answers over IPv6, where IPv6 leads nowhere.
class Unreached(cause: IOException) : IOException("IPv6 doesn't reach the stream", cause)

// Where a song's sound comes from: a download, the cache or YouTube.
object Streams {
    lateinit var cache: SimpleCache
        private set
    private lateinit var kept: File

    // Debug builds can act as if YouTube cut files off, as it does on some networks.
    @Volatile var segmentsOnly = false

    // Or as if it refused files past their first part, as it does on others.
    @Volatile var cutFiles = false

    // Or as if it refused every stream that isn't the account's.
    @Volatile var accountOnly = false

    // And as if each part of a picture took this long to come (ms).
    @Volatile var slowPicture = 0L

    // On mobile data with the data saver on.
    val saving get() = Prefs.dataSaver && App.system(ConnectivityManager::class.java).isActiveNetworkMetered

    // The smallest files YouTube has of a song.
    private val Stream.small get() = itag in setOf(139, 249, 250)

    suspend fun resolve(id: String, download: Boolean, high: Boolean, small: Boolean = false): Stream {
        return ask(id, download, high && !small, small).also { held(it) }
    }

    suspend fun held(s: Stream) {
        // YouTube holds some songs back as long as the ads its TV app would play first.
        val until = SystemClock.elapsedRealtime() + s.waitMs
        while (SystemClock.elapsedRealtime() < until && !withContext(Dispatchers.IO) { Fetch.opens(s) }) delay(500)
    }

    // An answer is good for a while, so a song that's made ready twice is only looked up once.
    private val fresh = Kept<Deferred<Stream>> { SystemClock.elapsedRealtime() }
    private val asking = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun answer(id: String): Stream {
        val small = saving
        val key = "$id/${if (small) "small" else Prefs.highQuality}"
        val one = synchronized(fresh) {
            fresh[key]?.takeIf { !(it.isCompleted && it.getCompletionExceptionOrNull() != null) }
                ?: asking.async { resolve(id, false, Prefs.highQuality, small) }.also { fresh.keep(key, 10 * 60_000L, it) }
        }
        return one.await()
    }

    private suspend fun ask(id: String, download: Boolean, high: Boolean, small: Boolean): Stream {
        val s = try {
            Engine.ask<Stream>("resolve", "id" to id, "download" to download, "high" to high, "small" to small)
        } catch (e: EngineError) {
            if (e.offline || e.signIn || !Fixes.look(failing = true)) throw e
            Engine.ask("resolve", "id" to id, "download" to download, "high" to high, "small" to small)
        }
        if (!segmentsOnly || s.live || s.segments.isNotEmpty()) return s
        Engine.call("stream_refused", "id" to id, "source" to s.source, "for_good" to true)
        return Engine.ask("resolve", "id" to id, "download" to download, "high" to high, "small" to small)
    }

    // How long a song waits for the listener's sources (ms).
    private const val HEAD_START = 3_000L

    // The last stream each song got, for its loudness and for telling who refused it.
    val known = ConcurrentHashMap<String, Stream>()

    fun init(context: Context) {
        val limit = LeastRecentlyUsedCacheEvictor(Prefs.cacheMb * 1024L * 1024L)
        cache = SimpleCache(context.cacheDir.resolve("songs"), limit, StandaloneDatabaseProvider(context))
        kept = context.cacheDir.resolve("streams").apply { mkdirs() }
    }

    suspend fun open(id: String, track: Track? = null): Stream {
        Downloads.stream(id)?.let { return it.also { s -> known[id] = s } }
        val mine = track?.let { runCatching { json.decodeFromString(Stream.serializer(), kept.resolve("$id.mine.json").readText()) }.getOrNull() }
        if (mine != null && Sources.trusted(mine) && whole(id, mine)) return mine.also { known[id] = it }
        val look = track?.let { Sources.look(it) } ?: return youtube(id)
        // YouTube Music is asked meanwhile, to fall back on and for how loud the song is.
        return supervisorScope {
            val other = async { youtube(id) }
            val theirs = withTimeoutOrNull(HEAD_START) { runCatching { look.await() }.getOrNull() }
                ?: if (runCatching { other.await() }.isSuccess) null else runCatching { look.await() }.getOrNull()
            if (theirs == null) return@supervisorScope other.await()
            val loud = withTimeoutOrNull(HEAD_START) { runCatching { other.await().loudness }.getOrNull() }
            other.cancel()
            theirs.copy(loudness = loud).also { s ->
                known[id] = s
                runCatching { kept.resolve("$id.mine.json").writeText(json.encodeToString(Stream.serializer(), s)) }
            }
        }
    }

    private suspend fun youtube(id: String): Stream {
        val old = runCatching { json.decodeFromString(Stream.serializer(), kept.resolve("$id.json").readText()) }.getOrNull()
        // A small one is only good enough while data is saved.
        if (old != null && (!old.small || saving) && whole(id, old)) return old.also { known[id] = it }
        val s = try {
            answer(id)
        } catch (e: EngineError) {
            // The part heard before still plays without a connection.
            if (e.offline && old != null) old else throw e
        }
        known[id] = s
        if (s.source != "feed" && !s.live) runCatching { kept.resolve("$id.json").writeText(json.encodeToString(Stream.serializer(), s)) }
        return s
    }

    fun forget(id: String) {
        synchronized(fresh) { listOf(true, false, "small").forEach { fresh.remove("$id/$it") } }
        kept.resolve("$id.json").delete()
        kept.resolve("$id.mine.json").delete()
    }

    fun clear(except: String?) {
        cache.keys.filter { except == null || !it.startsWith("$except/") }.forEach { cache.removeResource(it) }
        kept.listFiles()?.filter { except == null || it.name.substringBefore('.') != except }?.forEach { it.delete() }
    }

    // The files don't say what a song is called, so its name is kept beside them once it was heard.
    fun heard(t: Track) {
        asking.launch { runCatching { kept.resolve("${t.id}.song.json").writeText(json.encodeToString(Track.serializer(), t.copy(number = null, plays = null))) } }
    }

    // The songs heard that are here whole, the last one first, and how much room they take. Older ones have their names from the history.
    fun played(history: List<Track>): Pair<List<Track>, Long> {
        val names = history.associateBy { it.id }
        val here = cache.keys.mapTo(HashSet()) { it.substringBefore('/') }
        val found = kept.listFiles().orEmpty().map { it.name.substringBefore('.') }.distinct().mapNotNull { id ->
            val name = kept.resolve("$id.song.json")
            if (id !in here) return@mapNotNull null.also { name.delete() }
            if (listOf("$id.mine.json", "$id.json").none { f -> stream(f)?.let { whole(id, it) } == true }) return@mapNotNull null
            val t = runCatching { json.decodeFromString(Track.serializer(), name.readText()) }.getOrNull() ?: names[id] ?: return@mapNotNull null
            (if (name.exists()) name else kept.resolve("$id.json")).lastModified() to t
        }.sortedByDescending { it.first }.map { it.second }
        val ids = found.mapTo(HashSet()) { it.id }
        return found to cache.keys.filter { it.substringBefore('/') in ids }.sumOf { k -> cache.getCachedSpans(k).sumOf { it.length } }
    }

    private fun stream(file: String) = runCatching { json.decodeFromString(Stream.serializer(), kept.resolve(file).readText()) }.getOrNull()

    private fun whole(id: String, s: Stream): Boolean =
        if (s.segments.isEmpty()) s.size > 0 && cache.isCached(key(id, s, "/"), 0, s.size) else s.segments.indices.all { kept(id, s, it) }

    private fun kept(id: String, s: Stream, piece: Int): Boolean {
        val key = key(id, s, "/$piece.aac")
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return length > 0 && cache.isCached(key, 0, length)
    }

    // The first part of the song's file, or null until that is on the phone.
    fun opening(id: String, seconds: Int): ByteArray? {
        val s = known[id]?.takeIf { !it.live } ?: return null
        if (s.segments.isNotEmpty()) return pieces(s, seconds).takeIf { l -> s.source == "saved" || l.all { kept(id, s, it) } }?.map { piece(id, s, it) }?.let(::joined)
        val file = Downloads.folder(id).resolve("audio").takeIf { s.source == "saved" }
        val size = file?.length() ?: s.size
        if (size <= 0 || s.durationMs <= 0) return null
        // A little more, as a song isn't equally dense all through.
        val part = minOf(size, size * seconds * 1_200L / s.durationMs)
        if (file == null && !cache.isCached(key(id, s, "/"), 0, part)) return null
        val from = source(id, s).createDataSource()
        return try {
            from.open(DataSpec(Uri.parse("tunr://$id/"), 0, part))
            ByteArray(part.toInt()).also { b ->
                var at = 0
                while (at < b.size) at += from.read(b, at, b.size - at).also { if (it < 0) return null }
            }
        } finally {
            from.close()
        }
    }

    // A file's first seconds, or all of it, in parts at the same time. What isn't on the phone yet is loaded, and kept for playing it.
    suspend fun file(id: String, s: Stream, seconds: Int): ByteArray? = withContext(Dispatchers.IO) {
        if (s.segments.isNotEmpty()) return@withContext pieces(s, seconds).chunked(4).flatMap { l -> l.map { async { piece(id, s, it) } }.awaitAll() }.let(::joined)
        val size = Downloads.folder(id).resolve("audio").takeIf { s.source == "saved" }?.length() ?: s.size
        if (size !in 1..40_000_000) return@withContext null
        val all = ByteArray(minOf(size, size * seconds * 1_200L / s.durationMs).toInt())
        val part = all.size / 4 + 1
        (0 until 4).map { n -> async { fill(id, s, all, n * part, minOf(all.size, (n + 1) * part)) } }.awaitAll()
        all
    }

    // Which pieces of a song hold its first seconds.
    internal fun pieces(s: Stream, seconds: Int) = s.segments.indices.filter { s.segments[it][0].float < seconds }

    private fun piece(id: String, s: Stream, n: Int): ByteArray {
        val from = source(id, s).createDataSource()
        try {
            from.open(DataSpec(Uri.parse("tunr://$id/$n.aac")))
            return DataSourceUtil.readToEnd(from)
        } finally {
            from.close()
        }
    }

    // One file again. Each piece starts with a tag that says when it plays, which a file can't have in its middle.
    internal fun joined(pieces: List<ByteArray>): ByteArray? {
        val tags = pieces.map(CoverTag::id3Length)
        val all = ByteArray(pieces.indices.sumOf { pieces[it].size - tags[it] })
        var at = 0
        for ((n, b) in pieces.withIndex()) {
            b.copyInto(all, at, tags[n])
            at += b.size - tags[n]
        }
        return all.takeIf { it.isNotEmpty() }
    }

    private fun fill(id: String, s: Stream, all: ByteArray, start: Int, end: Int) {
        if (start >= end) return
        val from = source(id, s).createDataSource()
        try {
            from.open(DataSpec(Uri.parse("tunr://$id/"), start.toLong(), (end - start).toLong()))
            var at = start
            while (at < end) at += from.read(all, at, end - at).also { if (it < 0) throw IOException("the file ended early") }
        } finally {
            from.close()
        }
    }

    private fun key(id: String, s: Stream, path: String) = "$id/${s.mine ?: s.itag}$path"

    fun reader(s: Stream): DataSource = if (s.source == Sources.MINE) SourceData(s) else Fetch(s)

    fun source(id: String, s: Stream): DataSource.Factory {
        // A live stream's parts are soon gone, so none are kept.
        if (s.live) return DataSource.Factory { Fetch(s) }
        val saved = Downloads.folder(id).takeIf { s.source == "saved" }
        val cached = CacheDataSource.Factory()
            .setCache(cache)
            // A piece can only be read once it's whole, and the lyrics wait for the song's opening.
            .setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(cache).setFragmentSize(512 * 1024L))
            .setCacheKeyFactory(CacheKeyFactory { key(id, s, it.uri.path.orEmpty().ifEmpty { "/" }) })
            .setUpstreamDataSourceFactory { reader(s) }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return DataSource.Factory { SongData(s, saved, cached) }
    }

    // The song's segments as the playlist the player expects.
    fun playlist(s: Stream, kind: String = "aac"): ByteArray {
        val starts = s.segments.map { it[0].float }
        val total = maxOf(s.durationMs / 1000f, (starts.lastOrNull() ?: 0f) + 0.1f)
        val lengths = starts.indices.map { (starts.getOrElse(it + 1) { total }) - starts[it] }
        return buildString {
            append("#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-TARGETDURATION:${(lengths.maxOrNull() ?: 10f).toInt() + 1}\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXT-X-MEDIA-SEQUENCE:0\n")
            lengths.forEachIndexed { i, l -> append("#EXTINF:%.5f,\n$i.$kind\n".format(java.util.Locale.ROOT, l)) }
            append("#EXT-X-ENDLIST\n")
        }.encodeToByteArray()
    }
}

// Picks the reader for each part of a song: the playlist, a saved file or the cache.
private class SongData(private val stream: Stream, private val saved: File?, private val cached: DataSource.Factory) : DataSource {
    private var open: DataSource? = null
    private val listeners = mutableListOf<TransferListener>()

    override fun addTransferListener(l: TransferListener) {
        listeners += l
    }

    override fun open(spec: DataSpec): Long {
        val path = spec.uri.path.orEmpty().trim('/')
        val (source, at) = when {
            stream.segments.isNotEmpty() && path == "song.m3u8" -> ByteArrayDataSource(Streams.playlist(stream)) to spec
            saved != null -> FileDataSource() to spec.withUri(Uri.fromFile(saved.resolve(path.ifEmpty { "audio" })))
            else -> cached.createDataSource() to spec
        }
        listeners.forEach(source::addTransferListener)
        open = source
        return source.open(at)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int) = open!!.read(buffer, offset, length)

    override fun getUri() = open?.uri

    override fun close() {
        open?.close()
        open = null
    }
}

// Reads a song from YouTube: a file in ranges named in its address, or one segment.
class Fetch(private val stream: Stream) : BaseDataSource(true) {
    private var spec: DataSpec? = null
    private var response: Response? = null
    private var body: InputStream? = null
    private var at = 0L
    private var end = 0L
    private var left = 0L
    private var started = false

    override fun open(spec: DataSpec): Long {
        this.spec = spec
        transferInitializing(spec)
        at = spec.position
        if (Streams.accountOnly && stream.source in setOf("file", "hls", "kids", "added")) throw Refused(403)
        if (stream.segments.isEmpty() && stream.size > 0) {
            if (at > stream.size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            end = if (spec.length == C.LENGTH_UNSET.toLong()) stream.size else minOf(stream.size, at + spec.length)
            left = 0
            if (at < end) next()
            begun(spec)
            return end - at
        }
        val url = if (stream.live) spec.uri.toString() else if (stream.segments.isEmpty()) stream.url!! else stream.segments[spec.uri.lastPathSegment!!.substringBefore('.').toInt()][1].content
        val got = get(url, if (at > 0) "bytes=$at-" else null)
        if (at > 0 && got.code != 206) got.body.source().skip(at)
        val length = got.body.contentLength().let { if (it >= 0 && at > 0 && got.code != 206) it - at else it }
        left = when {
            spec.length != C.LENGTH_UNSET.toLong() -> spec.length
            length >= 0 -> length
            else -> Long.MAX_VALUE
        }
        end = -1
        begun(spec)
        return if (left == Long.MAX_VALUE) C.LENGTH_UNSET.toLong() else left
    }

    private fun begun(spec: DataSpec) {
        started = true
        transferStarted(spec)
    }

    private fun next() {
        val to = minOf(end, at + CHUNK)
        if (Streams.cutFiles && stream.source == "file" && at >= CHUNK) throw Refused(403)
        if (stream.source == "video" && Streams.slowPicture > 0) Thread.sleep(Streams.slowPicture)
        get("${stream.url}&range=$at-${to - 1}", null)
        left = to - at
    }

    private fun get(url: String, range: String?): Response {
        response?.close()
        val req = Request.Builder().url(url).header("User-Agent", stream.userAgent)
        if (range != null) req.header("Range", range)
        val way = client(url)
        val got = try {
            way.newCall(req.build()).execute()
        } catch (e: IOException) {
            throw if (way === v6 && lost(e)) Unreached(e) else e
        }
        if (!got.isSuccessful) {
            got.close()
            throw Refused(got.code)
        }
        response = got
        body = got.body.byteStream()
        return got
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) {
            if (end < 0 || at >= end) return C.RESULT_END_OF_INPUT
            next()
        }
        val n = body!!.read(buffer, offset, minOf(length.toLong(), left).toInt())
        if (n < 0) {
            if (left == Long.MAX_VALUE) return C.RESULT_END_OF_INPUT
            throw IOException("the stream ended early")
        }
        at += n
        if (left != Long.MAX_VALUE) left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri() = spec?.uri

    override fun close() {
        response?.close()
        response = null
        body = null
        spec = null
        // A refused one never started, and saying it ended would hide the refusal.
        if (started) {
            started = false
            transferEnded()
        }
    }

    companion object {
        private const val CHUNK = 1L shl 20

        val http: OkHttpClient = OkHttpClient.Builder().connectionSpecs(listOf(ConnectionSpec.MODERN_TLS)).connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
        private val v4 = over<Inet4Address>()
        private val v6 = over<Inet6Address>().newBuilder().connectTimeout(4, TimeUnit.SECONDS).build()
        private val six = Regex("[?&/]ip[=/][0-9a-fA-F]*(:|%3A)", RegexOption.IGNORE_CASE)

        private inline fun <reified T : InetAddress> over() = http.newBuilder().dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val all = Dns.SYSTEM.lookup(hostname)
                return all.filterIsInstance<T>().ifEmpty { all }
            }
        }).build()

        internal fun lost(e: IOException) = generateSequence<Throwable>(e) { it.cause }.any { it is ConnectException || it is NoRouteToHostException || (it is SocketTimeoutException && it.message.orEmpty().contains("connect")) }

        fun opens(s: Stream) = runCatching {
            val req = Request.Builder().url("${s.url}&range=0-0").header("User-Agent", s.userAgent).build()
            client(s.url!!).newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)

        // An address only answers the kind of connection it was made for.
        fun client(url: String) = if (six.containsMatchIn(url)) v6 else v4
    }
}
