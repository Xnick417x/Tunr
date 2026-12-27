package io.github.xnick417x.tunr.play

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import io.github.xnick417x.tunr.data.Onsets
import io.github.xnick417x.tunr.data.Stream
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.TrackPage
import io.github.xnick417x.tunr.data.Twin
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Finds where the sounds start in a song's first minutes, once they're on the phone, so its lyrics can be checked against it.
object Listen {
    private const val SECONDS = 130
    private var last: Pair<String, FloatArray>? = null

    suspend fun starts(id: String): FloatArray? {
        last?.let { (of, had) -> if (of == id) return had }
        var tries = 0
        while (tries++ < 120) {
            val file = withContext(Dispatchers.IO) { runCatching { Streams.opening(id, SECONDS) }.getOrNull() }
            if (file != null) return heard(file, SECONDS)?.also { last = id to it }
            delay(1_000)
        }
        return null
    }

    // A video beside the album's version of its song, which lyrics are made for. A video can have scenes between the verses.
    suspend fun twin(t: Track): Twin? = coroutineScope {
        var tries = 0
        while (Streams.known[t.id] == null) if (tries++ < 60) delay(500) else return@coroutineScope null
        val video = async {
            // The player goes first, for a while. It leaves out openings without music, so they may never come by themselves.
            var left = 6
            while (left-- > 0 && withContext(Dispatchers.IO) { runCatching { Streams.opening(t.id, 100) }.getOrNull() } == null) delay(500)
            again { Streams.known[t.id]?.let { whole(t.id, it) } }?.also { last = t.id to it }
        }
        val songs = again { Engine.ask<TrackPage>("search_tracks", "query" to "${t.title.replace(Regex("[(\\[].*?[)\\]]"), " ")} ${t.artists.firstOrNull()?.name.orEmpty()}", "quiet" to true).tracks }.orEmpty()
        val names = "${t.title} ${t.artist}".lowercase()
        // Covers have the same title, so one of the singers has to be named too.
        songs.filter { s -> s.id != t.id && !s.moves && s.artists.any { it.name.lowercase() in names } }.take(3).also { Log.i("Tunr", "the album's version of ${t.id}: ${it.joinToString { s -> "${s.id} ${s.duration}" }.ifEmpty { "none of ${songs.size}" }}") }.firstNotNullOfOrNull { s ->
            val album = again { whole(s.id, Streams.resolve(s.id, false, false)) }
            val mine = video.await()
            if (album == null || mine == null) Log.w("Tunr", "no sound of ${if (mine == null) t.id else s.id} to compare")
            if (album == null || mine == null) null else withContext(Dispatchers.Default) { Twin.of(album, mine) }
        }
    }

    // A connection can fail for a moment.
    private suspend fun <T> again(ask: suspend () -> T?): T? {
        repeat(3) { n ->
            try {
                ask()?.let { return it }
            } catch (e: EngineError) {
                Log.w("Tunr", "comparing with the album's version: ${e.message}")
            }
            if (n < 2) delay(1_500L * (n + 1))
        }
        return null
    }

    private suspend fun whole(id: String, s: Stream): FloatArray? {
        if (s.live || s.segments.isNotEmpty() || s.durationMs !in 1..900_000) return null
        val file = withContext(Dispatchers.IO) { runCatching { Streams.file(id, s) }.onFailure { Log.w("Tunr", "$id didn't load whole: ${it.javaClass.simpleName} ${it.message}") }.getOrNull() } ?: return null
        return heard(file, (s.durationMs / 1000).toInt() + 1)
    }

    private suspend fun heard(file: ByteArray, seconds: Int): FloatArray? = withContext(Dispatchers.Default) {
        val x = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            x.setDataSource(Bytes(file))
            val track = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return@withContext null
            x.selectTrack(track)
            val format = x.getTrackFormat(track)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).apply { configure(format, null, null, 0); start() }
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var onsets: Onsets? = null
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var sum = 0f
            var held = 0
            var fed = false
            val info = MediaCodec.BufferInfo()
            while (onsets?.full != true) {
                ensureActive()
                if (!fed) codec.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { n ->
                    val size = x.readSampleData(codec.getInputBuffer(n)!!, 0)
                    fed = size < 0
                    codec.queueInputBuffer(n, 0, size.coerceAtLeast(0), x.sampleTime.coerceAtLeast(0), if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    x.advance()
                }
                val n = codec.dequeueOutputBuffer(info, 5_000)
                if (n == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                }
                if (n < 0) continue
                // A quarter of the samples is enough for a voice.
                val into = onsets ?: Onsets(rate / 4, seconds).also { onsets = it }
                val sound = codec.getOutputBuffer(n)!!.position(info.offset).limit(info.offset + info.size).let { (it as java.nio.ByteBuffer).slice().order(java.nio.ByteOrder.nativeOrder()).asShortBuffer() }
                while (sound.hasRemaining()) {
                    sum += sound.get()
                    if (++held == channels * 4) {
                        into.add(sum / held)
                        sum = 0f
                        held = 0
                    }
                }
                codec.releaseOutputBuffer(n, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            onsets?.starts()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Tunr", "a song couldn't be listened to: ${e.javaClass.simpleName}")
            null
        } finally {
            runCatching { codec?.release() }
            x.release()
        }
    }

    private class Bytes(private val all: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= all.size) return -1
            val n = minOf(size.toLong(), all.size - position).toInt()
            all.copyInto(buffer, offset, position.toInt(), position.toInt() + n)
            return n
        }

        override fun getSize() = all.size.toLong()

        override fun close() = Unit
    }
}
