package io.github.xnick417x.tunr.play

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.xnick417x.tunr.data.Lyrics
import io.github.xnick417x.tunr.data.Track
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
            try {
                sources = fetch(t)
                problem = null
            } catch (e: EngineError) {
                sources = Downloads.lyrics(t.id).orEmpty()
                if (sources.isEmpty()) problem = e
            }
            val ms = (t.duration ?: 0) * 1000L
            picked = sources.best(ms)
            val good = sources.trusted(ms)
            Log.i("Tunr", "lyrics of ${t.id}: " + sources.withIndex().joinToString { (i, l) -> (if (i == picked) "*" else "") + "${l.provider} ${l.sync}" + if (i in good) "" else " (doubtful)" }.ifEmpty { "none" })
            loading = false
        }
    }

    suspend fun fetch(t: Track): List<Lyrics> = Engine.ask("lyrics", "track" to json.encodeToJsonElement(Track.serializer(), t))

    val list = ListSerializer(Lyrics.serializer())
}
