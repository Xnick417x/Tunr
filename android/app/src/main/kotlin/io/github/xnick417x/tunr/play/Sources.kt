package io.github.xnick417x.tunr.play

import android.net.ConnectivityManager
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.BuildConfig
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Safe
import io.github.xnick417x.tunr.data.Stream
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.sources.FoundAudio
import io.github.xnick417x.tunr.sources.Kept
import io.github.xnick417x.tunr.sources.Purpose
import io.github.xnick417x.tunr.sources.SourceClient
import io.github.xnick417x.tunr.sources.SourceFail
import io.github.xnick417x.tunr.sources.SourceFinder
import io.github.xnick417x.tunr.sources.Stop
import io.github.xnick417x.tunr.sources.UserSource
import io.github.xnick417x.tunr.sources.Why
import io.github.xnick417x.tunr.sources.asSourceSong
import io.github.xnick417x.tunr.sources.head
import io.github.xnick417x.tunr.sources.mayPass
import io.github.xnick417x.tunr.sources.open
import io.github.xnick417x.tunr.sources.rightLength
import io.github.xnick417x.tunr.sources.stoppable
import io.github.xnick417x.tunr.sources.unreached
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// The listener's own places for music, asked for a song before YouTube Music. An address can hold a key, so it's only
// kept encrypted, and never logged or shown.
object Sources {
    const val MINE = "mine"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock = { System.nanoTime() / 1_000_000 }
    val finder by lazy { SourceFinder(SourceClient(Fetch.http, BuildConfig.VERSION_NAME)) { Log.i("Tunr", it) } }
    var list by mutableStateOf<List<UserSource>>(emptyList())
        private set

    private class Opened(val found: FoundAudio, val url: String)

    private val files = ConcurrentHashMap<String, Opened>()
    private val ready = Kept<Stream>(clock)
    private val passed = Kept<Unit>(clock)
    private val looking = LinkedHashMap<String, Deferred<Stream?>>()

    fun init() {
        list = runCatching { Safe.unseal(file.readBytes())?.let(UserSource::read) }.getOrNull() ?: emptyList()
    }

    private val file get() = App.folder("sources")

    fun change(edit: (List<UserSource>) -> List<UserSource>): Boolean {
        val new = edit(list).distinctBy { it.url }
        val sealed = Safe.seal(UserSource.write(new).encodeToByteArray()) ?: return false
        if (runCatching { file.writeBytes(sealed) }.isFailure) return false
        list = new
        synchronized(looking) {
            looking.values.forEach { it.cancel() }
            looking.clear()
        }
        ready.clear()
        passed.clear()
        finder.clear()
        return true
    }

    private val on get() = list.any { it.enabled } && !Streams.saving && (Prefs.sourcesMobile || !App.system(ConnectivityManager::class.java).isActiveNetworkMetered)

    fun mayHave(t: Track) = on && t.asSourceSong() != null && finder.left(list) { "${t.id}/$it" in passed } > 0

    // What a file of theirs is named by: the source, the track there and its size.
    fun name(s: Stream) = list.find { mark(it) == s.mine?.substringBefore('/') }?.name

    fun trusted(s: Stream) = list.any { it.enabled && mark(it) == s.mine?.substringBefore('/') }

    private fun mark(s: UserSource) = java.lang.Long.toHexString(s.mark)

    // Goes on by itself, so that what comes too late for this time is there for the next.
    fun look(t: Track): Deferred<Stream?>? {
        if (!mayHave(t)) return null
        return synchronized(looking) {
            looking[t.id]?.takeIf { it.isActive }?.let { return it }
            while (looking.size >= 3) looking.remove(looking.keys.first())?.cancel()
            scope.async { ready[t.id] ?: find(t, Purpose.Play)?.also { ready.keep(t.id, 5 * 60_000L, it) } }.also { looking[t.id] = it }
        }
    }

    suspend fun download(t: Track): Stream? {
        if (!Prefs.sourcesDownload || !mayHave(t) || t.duration == null) return null
        return find(t, Purpose.Download)
    }

    private suspend fun find(t: Track, purpose: Purpose): Stream? {
        val song = t.asSourceSong() ?: return null
        val tried = HashSet<Long>()
        while (true) {
            val found = finder.find(list, song, purpose, { it in tried || "${t.id}/$it" in passed }) ?: return null
            try {
                // One in pieces can't be played yet.
                if (found.audio.dash) throw SourceFail(Why.Unusable)
                return withTimeoutOrNull(15_000) { opened(t, found) } ?: throw SourceFail(Why.Slow)
            } catch (e: SourceFail) {
                Log.i("Tunr", "${t.id}: not from the source ${found.source.host} (${e.message})")
                pass(t.id, found, e)
                tried += found.source.mark
            }
        }
    }

    // Only a file that serves its parts, sounds on this phone and is as long as the song is taken.
    private suspend fun opened(t: Track, found: FoundAudio): Stream {
        val head = finder.client.head(found.audio.url, found.local)
        val look = stoppable { stop -> looked(head.size) { finder.client.open(head.url, found.local, it, stop) } }
        val f = look.format
        val mime = f.sampleMimeType ?: throw SourceFail(Why.Unusable)
        if (!rightLength(found.song.duration, found.duration, look.ms) || MediaCodecUtil.getDecoderInfos(mime, false, false).isEmpty()) throw SourceFail(Why.Unusable)
        val key = "${mark(found.source)}/${java.lang.Long.toHexString(found.trackMark)}/${head.size}"
        files[key] = Opened(found, head.url)
        val codec = CODECS[mime] ?: mime.substringAfter('/').uppercase()
        Log.i("Tunr", "${t.id}: $codec, ${head.size} bytes from the source ${found.source.host}")
        val depth = found.audio.bitDepth?.toInt() ?: f.pcmEncoding.let { DEPTHS[it] }
        return Stream(MINE, size = head.size, durationMs = look.ms!!, bitrate = head.size * 8_000 / look.ms, codec = codec, depth = depth?.takeIf { codec in LOSSLESS }, rate = f.sampleRate.takeIf { it > 0 }, mine = key)
    }

    private fun pass(id: String, found: FoundAudio, e: SourceFail?) {
        ready.remove(id)
        finder.forget(found)
        if (e?.unreached == true) finder.coolOff(found)
        passed.keep("$id/${found.source.mark}", if (e?.mayPass != false) 60_000L else 10 * 60_000L, Unit)
    }

    // The player couldn't go on with it, so the song comes from elsewhere for now.
    fun failed(id: String, s: Stream, e: Throwable) {
        val o = files.remove(s.mine ?: return)
        ready.remove(id)
        if (o != null) pass(id, o.found, generateSequence(e) { it.cause }.firstNotNullOfOrNull { it as? SourceFail })
    }

    fun read(s: Stream, at: Long, stop: Stop): InputStream {
        val o = files[s.mine] ?: throw SourceFail(Why.Gone)
        return finder.client.open(o.url, o.found.local, at, stop)
    }

    private val CODECS = mapOf("audio/flac" to "FLAC", "audio/mpeg" to "MP3", "audio/mp4a-latm" to "AAC", "audio/opus" to "Opus", "audio/vorbis" to "Vorbis", "audio/alac" to "ALAC", "audio/raw" to "WAV")
    private val LOSSLESS = setOf("FLAC", "ALAC", "WAV")
    private val DEPTHS = mapOf(C.ENCODING_PCM_16BIT to 16, C.ENCODING_PCM_24BIT to 24, C.ENCODING_PCM_32BIT to 32)
}

private class Look(val ms: Long?, val format: Format)

// Reads only as much of a file as says what it is. From Aeri's app.
private fun looked(size: Long, open: (Long) -> InputStream): Look {
    var stream = open(0)
    try {
        val reader = DataReader { b, off, n -> stream.read(b, off, n) }
        var input = DefaultExtractorInput(reader, 0, size)
        val kind = DefaultExtractorsFactory().createExtractors().firstOrNull {
            try {
                it.sniff(input)
            } catch (_: EOFException) {
                false
            } finally {
                input.resetPeekPosition()
            }
        } ?: throw SourceFail(Why.Unusable)
        var format: Format? = null
        var ms: Long? = null
        var tracks = false
        var length = false
        kind.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = if (type != C.TRACK_TYPE_AUDIO) DiscardingTrackOutput() else object : TrackOutput by DiscardingTrackOutput() {
                override fun format(f: Format) {
                    if (format == null) format = f
                }
            }

            override fun endTracks() {
                tracks = true
            }

            override fun seekMap(m: SeekMap) {
                ms = m.durationUs.takeIf { it != C.TIME_UNSET && it > 0 }?.let { it / 1000 }
                length = true
            }
        })
        val jump = PositionHolder()
        var jumps = 0
        var read = 0L
        while (!(tracks && length && format != null)) {
            val from = input.position
            when (kind.read(input, jump)) {
                Extractor.RESULT_END_OF_INPUT -> break
                Extractor.RESULT_SEEK -> {
                    if (++jumps > 100) throw SourceFail(Why.Unusable)
                    stream.close()
                    stream = open(jump.position)
                    input = DefaultExtractorInput(reader, jump.position, size)
                }
                else -> read += input.position - from
            }
            if (read > 16L shl 20) throw SourceFail(Why.Unusable)
        }
        return Look(ms, format ?: throw SourceFail(Why.Unusable))
    } catch (e: SourceFail) {
        throw e
    } catch (_: IOException) {
        throw SourceFail(Why.Unusable)
    } finally {
        stream.close()
    }
}

// Reads a song from one of the listener's sources.
class SourceData(private val stream: Stream) : BaseDataSource(true) {
    private var body: InputStream? = null
    private var stop: Stop? = null
    private var uri: Uri? = null
    private var left = 0L
    private var started = false

    override fun open(spec: DataSpec): Long {
        uri = spec.uri
        transferInitializing(spec)
        left = if (spec.length == C.LENGTH_UNSET.toLong()) stream.size - spec.position else minOf(spec.length, stream.size - spec.position)
        if (left > 0) body = Sources.read(stream, spec.position, Stop().also { stop = it })
        started = true
        transferStarted(spec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val n = try {
            body!!.read(buffer, offset, minOf(length.toLong(), left).toInt())
        } catch (_: IOException) {
            throw SourceFail(Why.Unreachable)
        }
        if (n < 0) throw SourceFail(Why.Unreachable)
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri() = uri

    override fun close() {
        // Stopped first, or closing would read on to the end of a large file.
        stop?.stop()
        runCatching { body?.close() }
        body = null
        stop = null
        if (started) {
            started = false
            transferEnded()
        }
    }
}
