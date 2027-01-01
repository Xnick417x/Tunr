package io.github.xnick417x.tunr.play

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.app.NotificationCompat
import androidx.media3.datasource.DataSpec
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.xnick417x.tunr.MainActivity
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Lyrics
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Stream
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.places
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.sources.SourceFail
import io.github.xnick417x.tunr.ui.Toasts
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.Request

@Serializable
data class Saved(val track: Track, val stream: Stream? = null, val at: Long = 0, val bytes: Long = 0)

// "part" is how far it is from 0 to 1, below 0 while it waits.
data class Download(val track: Track, val at: Long, val part: Float, val bytes: Long = 0, val failed: String? = null) {
    val done get() = part >= 1f
}

// Songs kept on the phone: one folder each, with its sound, cover, lyrics and details.
object Downloads {
    private lateinit var app: Context
    private lateinit var root: File
    val all = mutableStateMapOf<String, Download>()

    fun init(context: Context) {
        app = context
        root = context.filesDir.resolve("downloads").apply { mkdirs() }
        root.listFiles()?.forEach { dir ->
            val s = read(dir) ?: return@forEach
            all[s.track.id] = Download(s.track, s.at, if (s.stream != null) 1f else -1f, s.bytes)
        }
        if (all.values.any { !it.done }) start()
    }

    fun folder(id: String): File = root.resolve(id)

    private fun read(dir: File) = runCatching { json.decodeFromString(Saved.serializer(), dir.resolve("song.json").readText()) }.getOrNull()

    fun write(s: Saved) {
        val dir = folder(s.track.id).apply { mkdirs() }
        val part = dir.resolve("song.part")
        part.writeText(json.encodeToString(Saved.serializer(), s))
        if (!part.renameTo(dir.resolve("song.json"))) throw IOException("can't save ${s.track.id}")
    }

    fun stream(id: String): Stream? = if (all[id]?.done == true) read(folder(id))?.stream else null

    fun cover(id: String): File? = if (all[id]?.done == true) folder(id).resolve("cover.jpg").takeIf { it.exists() } else null

    fun lyrics(id: String): List<Lyrics>? = runCatching { json.decodeFromString(Lyric.list, folder(id).resolve("lyrics.json").readText()) }.getOrNull()

    fun has(id: String) = all[id]?.done == true

    val songs get() = all.values.filter { it.done }.sortedByDescending { it.at }
    val waiting get() = all.values.filter { !it.done }.sortedBy { it.at }

    fun add(tracks: List<Track>) {
        val now = System.currentTimeMillis()
        val new = tracks.filter { all[it.id].let { d -> d == null || d.failed != null } }.distinctBy { it.id }
        if (new.isEmpty()) return
        new.forEachIndexed { i, t ->
            write(Saved(t, at = now + i))
            all[t.id] = Download(t, now + i, -1f)
        }
        start()
    }

    fun retry(id: String) {
        all[id]?.let { add(listOf(it.track)) }
    }

    fun remove(ids: List<String>) {
        ids.forEach {
            all.remove(it)
            folder(it).deleteRecursively()
        }
        SongFiles.changed(app)
    }

    fun start() {
        val net = if (Prefs.downloadMobile) NetworkType.CONNECTED else NetworkType.UNMETERED
        val work = OneTimeWorkRequestBuilder<DownloadWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(net).build()).build()
        WorkManager.getInstance(app).enqueueUniqueWork("downloads", ExistingWorkPolicy.APPEND_OR_REPLACE, work)
    }
}

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val notes = context.getSystemService(NotificationManager::class.java)

    override suspend fun getForegroundInfo() = info(null, 0, 0)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        var done = 0
        while (true) {
            val d = Downloads.waiting.firstOrNull { it.failed == null } ?: break
            // Android may refuse this in the background; the download still runs.
            runCatching { setForeground(info(d.track, done, done + Downloads.waiting.count { it.failed == null })) }
            try {
                get(d)
                done++
            } catch (e: Refused) {
                fail(d, applicationContext.getString(R.string.download_failed))
            } catch (e: EngineError) {
                if (e.offline) return@withContext Result.retry()
                // Asking again never helps here, so it leaves the list at once.
                if (e.kind == "live") {
                    Downloads.remove(listOf(d.track.id))
                    withContext(Dispatchers.Main) { Toasts.show(e) }
                    continue
                }
                fail(d, e.message.orEmpty())
            } catch (e: IOException) {
                Log.w("Tunr", "download stopped", e)
                if (runAttemptCount < 5) return@withContext Result.retry()
                fail(d, applicationContext.getString(R.string.download_failed))
            }
        }
        Result.success()
    }

    private fun fail(d: Download, why: String) {
        if (d.track.id in Downloads.all) Downloads.all[d.track.id] = d.copy(failed = why)
    }

    private val LAST_TRY = 3

    private suspend fun get(d: Download) {
        val id = d.track.id
        val dir = Downloads.folder(id)
        var s: Stream? = null
        // The engine asks for the same file as someone else before it gives the song in parts.
        for (attempt in 0..LAST_TRY) {
            val found = (if (attempt == 0) runCatching { Sources.download(d.track) }.getOrNull() else null) ?: Streams.resolve(id, true, true)
            try {
                sound(d, found, dir)
                s = found
                break
            } catch (e: SourceFail) {
                Sources.failed(id, found, e)
                dir.resolve("audio.part").delete()
            } catch (e: Refused) {
                Engine.call("stream_refused", "id" to id, "source" to found.source)
                if (attempt == LAST_TRY) throw e
            }
        }
        d.track.thumbs.places(1200).any { url ->
            runCatching {
                Fetch.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (r.isSuccessful) dir.resolve("cover.jpg").writeBytes(r.body.bytes())
                    r.isSuccessful
                }
            }.getOrDefault(false)
        }
        runCatching { Lyric.fetch(d.track) }.onSuccess { if (it.isNotEmpty()) dir.resolve("lyrics.json").writeText(json.encodeToString(Lyric.list, it)) }
        // Removed while it was downloading.
        if (id !in Downloads.all) {
            dir.deleteRecursively()
            return
        }
        val kept = repack(d.track, s!!, dir)
        val bytes = dir.listFiles()?.sumOf { it.length() } ?: 0
        Downloads.write(Saved(d.track, kept.copy(source = "saved", url = null, segments = kept.segments.map { it.take(1) }), d.at, bytes))
        Downloads.all[id] = d.copy(part = 1f, bytes = bytes)
        SongFiles.changed(applicationContext)
    }

    // Into .opus or .m4a, which hold a cover. If that doesn't work out, the song stays as it came.
    private fun repack(t: Track, s: Stream, dir: File): Stream {
        val made = dir.resolve("made.part")
        val audio = dir.resolve("audio")
        val parts = s.segments.indices.map { dir.resolve("$it.aac") }
        try {
            if (parts.isNotEmpty()) Repack.m4a(parts, made)
            else if (webm(audio)) Repack.opus(audio, made, mapOf("TITLE" to t.title, "ARTIST" to t.artist), CoverTag.picture(dir.resolve("cover.jpg")))
            else return s
            if (!made.renameTo(audio)) throw IOException("can't save ${made.name}")
        } catch (e: Exception) {
            Log.w("Tunr", "kept as it came", e)
            made.delete()
            return s
        }
        parts.forEach { it.delete() }
        return s.copy(segments = emptyList(), size = audio.length())
    }

    private suspend fun sound(d: Download, s: Stream, dir: File) {
        val names = if (s.segments.isEmpty()) listOf("audio") else s.segments.indices.map { "$it.aac" }
        val buffer = ByteArray(1 shl 16)
        names.forEachIndexed { i, name ->
            val file = dir.resolve(name)
            if (s.segments.isNotEmpty() && file.exists()) return@forEachIndexed
            val part = dir.resolve("$name.part")
            val from = Streams.reader(s)
            try {
                val total = from.open(DataSpec(Uri.parse("tunr://${d.track.id}/$name"))).coerceAtLeast(1)
                var got = 0L
                part.outputStream().use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (d.track.id !in Downloads.all) return
                        val n = from.read(buffer, 0, buffer.size)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        got += n
                        if (names.size == 1) show(d, got.toFloat() / total)
                    }
                }
                if (got == 0L || (total > 1 && got < total)) throw IOException("short download")
            } finally {
                from.close()
            }
            if (!part.renameTo(file)) throw IOException("can't save $name")
            if (names.size > 1) show(d, (i + 1f) / names.size)
        }
    }

    private fun show(d: Download, part: Float) {
        val now = Downloads.all[d.track.id] ?: return
        if (part - now.part >= 0.01f) Downloads.all[d.track.id] = d.copy(part = part.coerceIn(0f, 0.99f))
    }

    private fun info(t: Track?, done: Int, total: Int): ForegroundInfo {
        notes.createNotificationChannel(NotificationChannel("downloads", applicationContext.getString(R.string.settings_downloads), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(applicationContext, 1, Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note: Notification = NotificationCompat.Builder(applicationContext, "downloads")
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(if (total > 0) applicationContext.getString(R.string.ui_download_progress, "${done + 1}", "$total") else applicationContext.getString(R.string.settings_downloads))
            .setContentText(t?.title)
            .setContentIntent(open)
            .setOngoing(true)
            .setProgress(total, done, total == 0)
            .build()
        return ForegroundInfo(2, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }
}
