package io.github.xnick417x.tunr.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import io.github.xnick417x.tunr.engine.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File

@Serializable
data class SavedQueue(
    val tracks: List<Track> = emptyList(),
    val order: List<Int> = emptyList(),
    val index: Int = 0,
    val position: Long = 0,
    val from: String = "",
    // Which songs smart shuffle mixed in.
    val mixed: List<Int> = emptyList(),
    // Which ones were queued by hand, and the page they all play from.
    val queued: List<Int> = emptyList(),
    val origin: String = "",
    // Which ones autoplay added.
    val auto: List<Int> = emptyList(),
)

// What this phone remembers by itself: played songs, searches, likes, the queue.
object Local {
    val history = mutableStateListOf<Track>()
    val searches = mutableStateListOf<String>()
    val likes = mutableStateListOf<Track>()

    // What the account said about a song this session: "like", "dislike" or "none".
    val ratings = mutableStateMapOf<String, String>()

    // Where each podcast episode was left, in milliseconds.
    private val places = LinkedHashMap<String, Long>()
    private val spots = MapSerializer(String.serializer(), Long.serializer())

    fun place(id: String) = places[id] ?: 0

    fun leave(id: String, at: Long?) {
        places.remove(id)
        if (at != null) places[id] = at
        while (places.size > 200) places.remove(places.keys.first())
        write("places", spots, places.toMap())
    }

    private lateinit var dir: File
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val tracks = ListSerializer(Track.serializer())
    private val words = ListSerializer(String.serializer())

    fun init(context: Context) {
        dir = context.filesDir.resolve("local").apply { mkdirs() }
        history += read("history", tracks).orEmpty()
        searches += read("searches", words).orEmpty()
        likes += read("likes", tracks).orEmpty()
        places += read("places", spots).orEmpty()
        Hidden.init()
    }

    fun played(t: Track) {
        history.removeAll { it.id == t.id }
        history.add(0, t)
        while (history.size > 300) history.removeAt(history.lastIndex)
        write("history", tracks, history.toList())
    }

    fun forgetPlayed(t: Track) {
        history.removeAll { it.id == t.id }
        write("history", tracks, history.toList())
    }

    fun clearHistory() {
        history.clear()
        write("history", tracks, emptyList())
    }

    fun searched(query: String) {
        searches.removeAll { it.equals(query, ignoreCase = true) }
        searches.add(0, query)
        while (searches.size > 20) searches.removeAt(searches.lastIndex)
        write("searches", words, searches.toList())
    }

    fun forgetSearch(query: String) {
        searches.remove(query)
        write("searches", words, searches.toList())
    }

    fun like(t: Track, on: Boolean) {
        likes.removeAll { it.id == t.id }
        if (on) likes.add(0, t)
        write("likes", tracks, likes.toList())
    }

    fun saveQueue(q: SavedQueue) = write("queue", SavedQueue.serializer(), q)

    fun loadQueue(): SavedQueue? = read("queue", SavedQueue.serializer())

    fun saveHidden(l: HiddenList) = write("hidden", HiddenList.serializer(), l)

    fun loadHidden(): HiddenList? = read("hidden", HiddenList.serializer())

    private val arts = MapSerializer(String.serializer(), MoodArt.serializer())

    fun saveMoods(m: Map<String, MoodArt>) = write("moods", arts, m)

    fun loadMoods(): Map<String, MoodArt> = read("moods", arts).orEmpty()

    private fun <T> read(name: String, s: KSerializer<T>): T? {
        val f = AtomicFile(dir.resolve("$name.json"))
        if (!f.baseFile.exists()) return null
        return runCatching { json.decodeFromString(s, f.readFully().decodeToString()) }.onFailure { Log.w("Tunr", "can't read $name", it) }.getOrNull()
    }

    private fun <T> write(name: String, s: KSerializer<T>, value: T) {
        writer.launch {
            val f = AtomicFile(dir.resolve("$name.json"))
            runCatching {
                val out = f.startWrite()
                try {
                    out.write(json.encodeToString(s, value).encodeToByteArray())
                    f.finishWrite(out)
                } catch (e: Exception) {
                    f.failWrite(out)
                    throw e
                }
            }.onFailure { Log.w("Tunr", "can't save $name", it) }
        }
    }
}
