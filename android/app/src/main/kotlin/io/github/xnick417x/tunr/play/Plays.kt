package io.github.xnick417x.tunr.play

import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.BuildConfig
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.listens.LastFm
import io.github.xnick417x.tunr.listens.ListenLog
import io.github.xnick417x.tunr.listens.Play
import io.github.xnick417x.tunr.listens.PlayEnd
import io.github.xnick417x.tunr.listens.Scrobbler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.TimeZone

// Every play on this phone, for the statistics, and those that Last.fm and ListenBrainz get.
object Plays {
    val log = ListenLog({ App.files("local") })
    val scrobbler by lazy {
        val key = runCatching { LastFm.unmask(BuildConfig.LASTFM_MASKED.hexToByteArray(), BuildConfig.LASTFM_PAD.hexToByteArray()) }.getOrNull()
        Scrobbler(Fetch.http, { App.folder("scrobbles").apply { mkdirs() } }, SignIns, BuildConfig.VERSION_NAME, key) { service, what ->
            if (service == Scrobbler.LASTFM) Prefs.lastFmTrouble = what else Prefs.listenBrainzTrouble = what
        }
    }
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var open: Play? = null
    private var count = 0L
    private var at = 0L
    private var savedMs = 0L

    // Called while a song really plays, with the milliseconds since the last time.
    fun tick(t: Track, stepMs: Long, position: Long, duration: Long, live: Boolean) {
        if (t.episode) return over()
        val now = System.currentTimeMillis()
        val before = open?.takeIf { it.song.id == t.id } ?: run {
            over()
            count++
            savedMs = 0
            Play(t, now, TimeZone.getDefault().getOffset(now) / 60_000, 0, null, PlayEnd.Stopped)
        }
        val p = before.copy(heardMs = before.heardMs + stepMs, lengthMs = duration.takeIf { it > 0 }, endedMs = now)
        open = p
        at = position
        if (p.heardMs - savedMs >= 15_000) {
            savedMs = p.heardMs
            writer.launch { log.saveOpen(p) }
        }
        // A broadcast has no end, so no half of it can be heard.
        if (!live) scrobbler.tick(count, t, p.heardMs, duration, 1f)
    }

    // The song that played is over. Close to its end it was played through, however the next one came.
    fun over(ended: PlayEnd = PlayEnd.Stopped) {
        val p = open ?: return
        open = null
        val through = p.lengthMs?.let { at >= it - 15_000 } == true
        writer.launch { if (p.heardMs >= 1_000) log.finish(p.copy(ended = if (through) PlayEnd.Done else ended)) else log.dropOpen() }
    }

    // Read once all that was heard so far is in.
    suspend fun read(): List<Play> {
        val now = open
        return kotlinx.coroutines.withContext(writer.coroutineContext) { log.read().plays + listOfNotNull(now) }
    }

    // How often each song was played, by its id.
    suspend fun counts(): Map<String, Int> = kotlinx.coroutines.withContext(Dispatchers.Default) { read().filter { it.counts }.groupingBy { it.song.id }.eachCount() }

    suspend fun change(run: ListenLog.() -> Unit) = kotlinx.coroutines.withContext(writer.coroutineContext) { log.run() }

    fun forgetOpen() {
        open = null
    }
}
