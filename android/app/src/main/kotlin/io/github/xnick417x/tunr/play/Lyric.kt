package io.github.xnick417x.tunr.play

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.xnick417x.tunr.data.Lyrics
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.behind
import io.github.xnick417x.tunr.data.best
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.engine.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import io.github.xnick417x.tunr.data.trusted
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer

// The playing song's lyrics, from every source that has them, best first.
object Lyric {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var id: String? = null

    var sources by mutableStateOf<List<Lyrics>>(emptyList())
        private set
    var picked by mutableIntStateOf(0)
    var loading by mutableStateOf(false)
        private set
    var problem by mutableStateOf<EngineError?>(null)
        private set

    // This song's own timing correction, in milliseconds.
    var shift by mutableIntStateOf(0)

    val now get() = sources.getOrNull(picked)

    fun load(t: Track?, again: Boolean = false) {
        if (t?.id == id && !again) return
        id = t?.id
        job?.cancel()
        sources = emptyList()
        picked = 0
        shift = 0
        problem = null
        loading = t != null && !t.episode
        if (t == null || t.episode) return
        job = scope.launch {
            val ms = (t.duration ?: 0) * 1000L
            var failed: EngineError? = null
            try {
                sources = first(t)
            } catch (e: EngineError) {
                failed = e
            }
            picked = sources.best(ms)
            val chosen = now
            if (sources.isNotEmpty()) loading = false
            if (sources.none { it.sync == "Word" }) {
                // Without a connection, those saved with a download can be better than what was answered.
                val found = sources.and(backup(t))
                val saved = if (found.any { it.synced }) null else Downloads.lyrics(t.id)
                val all = if (saved != null && (found.isEmpty() || saved.any { it.synced })) saved else found
                val at = if (now === chosen) all.best(ms) else all.indexOf(now).coerceAtLeast(0)
                sources = all
                picked = at
            }
            if (sources.isEmpty()) problem = failed
            val good = sources.trusted(ms)
            Log.i("Tunr", "lyrics of ${t.id}: " + sources.withIndex().joinToString { (i, l) -> (if (i == picked) "*" else "") + "${l.provider} ${l.sync}" + (now?.takeIf { it !== l && it.synced && l.synced }?.let(l::behind)?.let { " %+d ms".format(it) } ?: "") + if (i in good) "" else " (doubtful)" }.ifEmpty { "none" })
            loading = false
        }
    }

    private suspend fun first(t: Track): List<Lyrics> = Engine.ask("lyrics", "track" to json.encodeToJsonElement(Track.serializer(), t))

    private suspend fun backup(t: Track): List<Lyrics> = try {
        Engine.ask("lyrics", "track" to json.encodeToJsonElement(Track.serializer(), t), "backup" to true)
    } catch (e: EngineError) {
        emptyList()
    }

    // Those with a time for each word go first, then those for each line, as the sources come.
    private fun List<Lyrics>.and(more: List<Lyrics>) = (this + more).sortedByDescending { it.timing }

    suspend fun fetch(t: Track): List<Lyrics> = first(t).let { l -> if (l.any { it.sync == "Word" }) l else l.and(backup(t)) }

    val list = ListSerializer(Lyrics.serializer())
}
