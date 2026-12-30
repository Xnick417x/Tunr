package io.github.xnick417x.tunr.play

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.data.Ear
import io.github.xnick417x.tunr.data.Levels
import io.github.xnick417x.tunr.data.Onsets
import io.github.xnick417x.tunr.data.Stream
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.TrackPage
import io.github.xnick417x.tunr.data.Twin
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Finds where the sounds start in a song's first minutes, once they're on the phone, so its lyrics can be checked against it.
object Listen {
    private const val SECONDS = 130
    private const val START = 88
    private var last: Pair<String, FloatArray>? = null

    // Debug builds can have it take this much longer (ms).
    @Volatile var slower = 0L

    suspend fun starts(id: String): FloatArray? {
        if (slower > 0) delay(slower)
        last?.let { (of, had) -> if (of == id) return had }
        var tries = 0
        while (tries++ < 120) {
            val file = withContext(Dispatchers.IO) { runCatching { Streams.opening(id, SECONDS) }.getOrNull() }
            if (file != null) return heard(file, 0, SECONDS)?.also { last = id to it }
            delay(1_000)
        }
        return null
    }

    // A video beside the album's version of its song, which lyrics are made for. A video can have scenes between the verses.
    // Its start is compared first, so that the first lines needn't wait for all of it.
    suspend fun twin(t: Track, onStart: (Twin) -> Unit): Twin? {
        val kept = File(dir, t.id)
        val song = File(dir, "${t.id}.song")
        val had = withContext(Dispatchers.IO) {
            val of = runCatching { json.decodeFromString(Track.serializer(), song.readText()) }.getOrNull()
            if (of != null && kept.exists()) Twin.read(kept.readBytes())?.also { twin ->
                twin.song = of
                listOf(kept, song).forEach { it.setLastModified(System.currentTimeMillis()) }
            } else null
        }
        if (had != null) return had.also { last = t.id to it.sound }
        return compared(t, onStart)?.also {
            withContext(Dispatchers.IO) {
                // A full phone only costs the next time.
                try {
                    dir.mkdirs()
                    kept.writeBytes(it.save())
                    it.song?.let { s -> song.writeText(json.encodeToString(Track.serializer(), s)) }
                    dir.listFiles()?.sortedByDescending(File::lastModified)?.drop(400)?.forEach(File::delete)
                } catch (e: IOException) {
                    kept.delete()
                }
            }
        }
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private val dir get() = App.folder("twins")

    private suspend fun compared(t: Track, onStart: (Twin) -> Unit): Twin? = coroutineScope {
        var tries = 0
        while (Streams.known[t.id] == null) if (tries++ < 300) delay(100) else return@coroutineScope null
        val stream = Streams.known[t.id] ?: return@coroutineScope null
        val start = async {
            // The player goes first, for a moment. It leaves out openings without music, so they may never come by themselves.
            var left = 6
            while (left-- > 0 && withContext(Dispatchers.IO) { runCatching { Streams.opening(t.id, START) }.getOrNull() } == null) delay(150)
            again { sound(t.id, stream, null, START) }
        }
        val songs = again { Engine.ask<TrackPage>("search_tracks", "query" to "${t.title.replace(Regex("[(\\[].*?[)\\]]"), " ")} ${t.artists.firstOrNull()?.name.orEmpty()}", "quiet" to true).tracks.ifEmpty { null } }.orEmpty()
        val names = "${t.title} ${t.artist}".lowercase()
        // Covers have the same title, so one of the singers has to be named too.
        val likely = songs.filter { s -> s.id != t.id && !s.moves && s.artists.any { it.name.lowercase() in names } }.take(3)
        Log.i("Tunr", "the album's version of ${t.id}: ${likely.joinToString { "${it.id} ${it.duration}" }.ifEmpty { "none of ${songs.size}" }}")
        if (likely.isEmpty()) return@coroutineScope null.also { start.cancel() }
        var all: FloatArray? = null
        likely.firstNotNullOfOrNull { s ->
            val its = again { Streams.resolve(s.id, false, false) } ?: return@firstNotNullOfOrNull null
            val opening = again { sound(s.id, its, null, START / 2) } ?: return@firstNotNullOfOrNull null
            val shown = start.await() ?: return@firstNotNullOfOrNull null
            withContext(Dispatchers.Default) { Twin.of(opening, shown) }?.also { it.song = s }?.let(onStart)
            val album = async { again { sound(s.id, its, opening, null) } }
            val video = all ?: again { sound(t.id, stream, shown, null) }
            all = video
            val whole = album.await()
            if (video == null || whole == null) return@firstNotNullOfOrNull null
            last = t.id to video
            withContext(Dispatchers.Default) { Twin.of(whole, video) }?.also { it.song = s }
        }
    }

    // Where a song's music ends and for how long it fades out before that, and where its first sound is, in seconds. Null when it can't be told.
    suspend fun ending(id: String): Pair<Float, Float>? = edge(id) { file, s ->
        val long = (s.durationMs / 1000).toInt() + 1
        val from = (long - TAIL).coerceAtLeast(0)
        section(file(long) ?: return@edge null, from, long - from, ::Levels)?.takeIf { it.isNotEmpty() }?.let { from + Levels.end(it) to Levels.fade(it) }
    }

    suspend fun beginning(id: String): Float? = edge(id) { file, _ -> section(file(HEAD) ?: return@edge null, 0, HEAD, ::Levels)?.let(Levels::start) }

    private suspend fun <T> edge(id: String, look: suspend (suspend (Int) -> ByteArray?, Stream) -> T?): T? {
        var tries = 0
        while (Streams.known[id] == null) if (tries++ < 100) delay(100) else return null
        val s = Streams.known[id]?.takeIf { !it.live && it.durationMs in 1..900_000 } ?: return null
        return try {
            look({ Streams.file(id, s, it) }, s)
        } catch (e: java.io.IOException) {
            null
        }
    }

    private const val TAIL = 40
    private const val HEAD = 15

    // A connection can fail for a moment, and a search can come back empty.
    private suspend fun <T> again(ask: suspend () -> T?): T? {
        repeat(3) { n ->
            try {
                ask()?.let { return it }
            } catch (e: EngineError) {
                Log.w("Tunr", "comparing with the album's version: ${e.message}")
            }
            if (n < 2) delay(700L * (n + 1))
        }
        return null
    }

    // Where sounds start in this many seconds, or in all of it, after what is known already.
    private suspend fun sound(id: String, s: Stream, had: FloatArray?, seconds: Int?): FloatArray? {
        if (s.live || s.durationMs !in 1..900_000) return null
        val long = (s.durationMs / 1000).toInt() + 1
        val until = minOf(seconds ?: long, long)
        val from = (had?.size ?: 0) / 100
        if (from >= until - 1) return had
        val file = try {
            Streams.file(id, s, until)
        } catch (e: java.io.IOException) {
            Log.w("Tunr", "$id didn't load: ${e.javaClass.simpleName} ${e.message}")
            null
        } ?: return null
        val rest = heard(file, from, until - from) ?: return null
        return if (had == null) rest else had.copyOf(from * 100) + rest
    }

    // In four sections at the same time, as decoding is what takes long.
    private suspend fun heard(file: ByteArray, from: Int, seconds: Int): FloatArray? = coroutineScope {
        val part = (seconds + 3) / 4
        val all = (0 until 4).map { n -> async { section(file, from + n * part, part) } }.awaitAll()
        if (all[0] == null) return@coroutineScope null
        val got = all.takeWhile { it != null }.filterNotNull()
        // A section ends early only where the song does.
        FloatArray(got.sumOf { it.size }).also { out -> got.fold(0) { at, a -> at + a.size.also { a.copyInto(out, at) } } }
    }

    private suspend fun section(file: ByteArray, from: Int, seconds: Int, ear: (Int, Int) -> Ear = ::Onsets): FloatArray? = withContext(Dispatchers.Default) {
        val x = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            x.setDataSource(Bytes(file))
            val track = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return@withContext null
            x.selectTrack(track)
            if (from > 0) x.seekTo(from * 1_000_000L - 200_000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val format = x.getTrackFormat(track)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).apply { configure(format, null, null, 0); start() }
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var onsets: Ear? = null
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var sum = 0f
            var held = 0
            var all = ShortArray(0)
            var fed = false
            val info = MediaCodec.BufferInfo()
            while (onsets?.full != true) {
                ensureActive()
                // It's kept full, as it decodes much faster than one piece at a time.
                while (!fed) {
                    val n = codec.dequeueInputBuffer(0)
                    if (n < 0) break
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
                val into = onsets ?: ear(rate / 4, seconds).also { onsets = it }
                val sound = codec.getOutputBuffer(n)!!.position(info.offset).limit(info.offset + info.size).let { (it as java.nio.ByteBuffer).slice().order(java.nio.ByteOrder.nativeOrder()).asShortBuffer() }
                val many = sound.remaining()
                if (all.size < many) all = ShortArray(many)
                sound.get(all, 0, many)
                // What comes before the section is only there to get the decoder going.
                val early = if (from == 0) 0 else ((from * 1_000_000L - info.presentationTimeUs) * rate / 1_000_000).coerceIn(0, many.toLong() / channels).toInt() * channels
                for (i in early until many) {
                    sum += all[i]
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
