package io.github.xnick417x.tunr.play

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.ui.Toasts
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Lyrics
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.Twin
import io.github.xnick417x.tunr.data.behind
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.borrows
import io.github.xnick417x.tunr.data.sung
import io.github.xnick417x.tunr.data.withSingers
import io.github.xnick417x.tunr.data.withWords
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.engine.json
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import io.github.xnick417x.tunr.data.early
import io.github.xnick417x.tunr.data.fitted
import io.github.xnick417x.tunr.data.madeForIt
import io.github.xnick417x.tunr.data.LYRIC_SOURCES
import io.github.xnick417x.tunr.data.follow
import io.github.xnick417x.tunr.data.keptTiming
import io.github.xnick417x.tunr.data.moved
import io.github.xnick417x.tunr.data.shiftFrom
import io.github.xnick417x.tunr.data.preferred
import io.github.xnick417x.tunr.data.source
import io.github.xnick417x.tunr.data.translateInto
import io.github.xnick417x.tunr.data.without
import io.github.xnick417x.tunr.data.trusted
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive

// The playing song's lyrics, from every source that has them, best first.
object Lyric {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var id: String? = null

    var sources by mutableStateOf<List<Lyrics>>(emptyList())
        private set
    var picked by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(false)
        private set
    var problem by mutableStateOf<EngineError?>(null)
        private set

    // This song's own timing correction, in milliseconds.
    var shift by mutableIntStateOf(0)
        private set

    val now get() = sources.getOrNull(picked)

    // What was picked by hand for this song, which stays with it.
    var hand by mutableStateOf<String?>(null)
        private set
    private var own: Lyrics? = null
    private val store by lazy { App.store("lyrics") }
    private val Lyrics.key get() = if (own) "own" else "$provider|$sync"
    private val byHand get() = hand != null && now?.key == hand

    fun pick(i: Int) {
        picked = i
        hand = now?.key
        store.edit().putString("pick $id", hand).apply()
    }

    fun nudge(by: Int) {
        shift += by
        store.edit().apply { if (shift == 0) remove("shift $id") else putInt("shift $id", shift) }.apply()
    }

    // Every lyrics setting as it was at first, and this song's timing. Lyrics picked by hand stay.
    fun normal() {
        nudge(-shift)
        Prefs.lyricsBack()
    }

    // Once, after the update that shows lyrics sooner.
    fun keepTiming() {
        if (Prefs.lyricsSooner) return
        val had = store.all.filter { it.key.startsWith("shift ") && it.value is Int }.mapValues { it.value as Int }
        val (all, songs) = keptTiming(listOf(Prefs.lyricShift, Prefs.wordShift, Prefs.lineShift), had)
        store.edit().apply { songs.forEach { (k, ms) -> if (ms == 0) remove(k) else putInt(k, ms) } }.commit()
        Prefs.lyricShift = all[0]
        Prefs.wordShift = all[1]
        Prefs.lineShift = all[2]
        Prefs.lyricsSooner = true
    }

    // How much later lyrics are shown than their source says.
    fun late(l: Lyrics) = shift + Prefs.lyricShift + if (l.sync == "Word") Prefs.wordShift else Prefs.lineShift

    // Lyrics found by hand or read from a file stay with the song they were picked for.
    fun use(l: Lyrics) {
        val song = id ?: return
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    mine.mkdirs()
                    val part = File(mine, "$song.part")
                    part.writeText(json.encodeToString(Lyrics.serializer(), l.copy(own = true)))
                    if (!part.renameTo(File(mine, "$song.json"))) throw IOException("the lyrics weren't kept")
                }
            } catch (e: IOException) {
                return@launch Toasts.show(App.text(R.string.went_wrong))
            }
            store.edit().putString("pick $song", "own").apply()
            if (song == id) load(Playback.track, again = true)
        }
    }

    fun forget() {
        val song = id ?: return
        store.edit().remove("pick $song").apply()
        File(mine, "$song.json").delete()
        load(Playback.track, again = true)
    }

    private val mine get() = App.folder("own-lyrics")

    suspend fun find(t: Track, song: String, artist: String): List<Lyrics> =
        Engine.ask<List<Lyrics>>("find_lyrics", "id" to t.id, "song" to song, "artist" to artist, "duration" to (t.duration ?: 0), "netease" to ("NetEase Cloud Music" !in Prefs.sourcesOff)).without(Prefs.sourcesOff)

    suspend fun read(text: String): Lyrics? = Engine.ask("read_lyrics", "text" to text, "ms" to Playback.duration)

    // The lines nobody translated, by which lyrics they're of.
    var translated by mutableStateOf<Pair<String, List<String?>>?>(null)
        private set

    fun into(l: Lyrics) = translateInto(l.language, Prefs.translateTo.ifEmpty { phone() }, Prefs.translateBack, Prefs.untranslated)

    fun words(l: Lyrics) = "$id ${l.key} ${into(l)}"

    suspend fun translate(l: Lyrics) {
        val to = into(l) ?: return
        val key = words(l)
        if (!Prefs.translate || !Prefs.translateAll || translated?.first == key || l.lines.any { line -> line.translations.any { it.size == 2 && it[0].startsWith(to.take(2)) } }) return
        val found = try {
            Engine.ask<List<String?>?>("translate_lyrics", "key" to "$id-${l.key.filter(Char::isLetterOrDigit)}", "lines" to l.lines.map { it.text }, "lang" to l.language, "to" to to, "back" to Prefs.translateBack)
        } catch (e: EngineError) {
            null
        }
        if (found?.size == l.lines.size) translated = key to found
        Log.i("Tunr", "translated ${found?.count { it != null } ?: 0} of ${l.lines.size} lines to $to")
    }

    private fun phone() = java.util.Locale.getDefault().let { if (it.language == "zh") if (it.script == "Hant" || it.country in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN" else it.language }

    fun load(asked: Track?, again: Boolean = false) {
        if (asked?.id == id && !again) return
        id = asked?.id
        job?.cancel()
        sources = emptyList()
        picked = 0
        hand = asked?.let { store.getString("pick ${it.id}", null) }
        own = null
        shift = asked?.let { store.getInt("shift ${it.id}", 0) } ?: 0
        problem = null
        loading = asked != null && !asked.episode
        if (asked == null || asked.episode) return
        job = scope.launch {
            own = withContext(Dispatchers.IO) { runCatching { File(mine, "${asked.id}.json").takeIf { it.exists() }?.let { json.decodeFromString(Lyrics.serializer(), it.readText()) } }.getOrNull() }
            if (own != null) {
                show(emptyList(), 0)
                loading = false
            }
            // Looked for while the lyrics load.
            val began = System.nanoTime()
            val start = CompletableDeferred<Twin?>()
            val twin = if (!asked.moves) null else async {
                try {
                    Listen.twin(asked) { start.complete(it) }
                } catch (e: EngineError) {
                    null
                }.also { start.complete(null) }
            }
            val (order, off) = Prefs.sources to Prefs.sourcesOff
            val t = measured(asked)
            val ms = (t.duration ?: 0) * 1000L
            var failed: EngineError? = null
            var found = try {
                first(t).without(off)
            } catch (e: EngineError) {
                failed = e
                emptyList()
            }
            show(found, ms)
            if (sources.isNotEmpty()) loading = false
            // Also when the listener would rather have what only the backup knows.
            val wanted = hand != null && hand != "own" && found.none { it.key == hand } ||
                order != LYRIC_SOURCES && order.indexOf("NetEase Cloud Music") < order.indexOf(found.getOrNull(found.preferred(order, ms))?.source() ?: "YouTube Music")
            if (found.none { it.sync == "Word" } || wanted) {
                found = found.and(backup(t).without(off))
                // Without a connection, those saved with a download can be better than what was answered.
                val saved = if (found.any { it.synced }) null else Downloads.lyrics(t.id)?.without(off)
                if (saved != null && (found.isEmpty() || saved.any { it.synced })) found = saved
                show(found, ms)
            }
            // A video often opens later than the album's version, which most lyrics are made for.
            val told = found
            val made = found.madeForIt()
            val intro = if (made == null) 0 else intro(t)
            if (made != null && intro != 0) {
                found = found.fitted(made, intro)
                show(found, ms)
            }
            if (sources.isEmpty()) problem = failed
            val good = sources.trusted(ms)
            val by = found.find { it.provider == now?.provider && it.sync == now?.sync }?.early(found) ?: 0
            val lent = (if (intro != 0) ", starts $intro ms later" else "") + (if (by != 0) ", moved by $by ms" else "") + now?.let { n -> if (n.sync == "Line") ", words " + (if (n.lines.any { it.parts.isNotEmpty() } && found.any { it.sync == "Word" && n.borrows(it) }) "from another" else "guessed") else "" }.orEmpty() + (if (now?.duet == true) ", singers" else "")
            Log.i("Tunr", "lyrics of ${t.id}: " + sources.withIndex().joinToString { (i, l) -> (if (i == picked) "*" else "") + "${l.provider} ${l.sync}" + (now?.takeIf { it !== l && it.synced && l.synced }?.let(l::behind)?.let { " %+d ms".format(it) } ?: "") + if (i in good) "" else " (doubtful)" }.ifEmpty { "none" } + lent)
            loading = false
            if (twin != null) {
                val by = own
                start.await()?.let { beside(t, it, by, told, ms, "start", began) }
                beside(t, twin.await(), by, told, ms, "version", began)
            }
            listen(t)
        }
    }

    // The singing itself says where the words belong, as the sources can be off by a little.
    // The album's version tells where each part of the song is in a video.
    private suspend fun beside(t: Track, twin: Twin?, by: Lyrics?, found: List<Lyrics>, ms: Long, what: String, began: Long) {
        Log.i("Tunr", "beside the album's $what, ${t.id}: ${twin ?: "none like it"} (after ${(System.nanoTime() - began) / 1_000_000} ms)")
        if (twin == null || twin.most < 150) return
        val (mine, all) = withContext(Dispatchers.Default) { by?.let { twin.fit(it) } to twin.fit(found) }
        own = mine
        show(all, ms)
        Log.i("Tunr", "moved for ${t.id}: " + found.zip(all).filter { it.first.synced }.joinToString { (was, l) -> l.provider + " " + listOf(l.lines.size / 4, l.lines.size * 3 / 4).joinToString("/") { "${l.lines[it].start - was.lines[it].start}" } })
    }

    private suspend fun listen(t: Track) {
        if (sources.none { l -> l.lines.any { it.parts.isNotEmpty() } }) return
        val starts = Listen.starts(t.id) ?: return
        val shown = sources
        val later = withContext(Dispatchers.Default) { shown.map { if (it.own) null else it.sung(starts) } }
        if (sources !== shown) return
        val mine = later.getOrNull(picked)
        val better = if (byHand || Prefs.sources != LYRIC_SOURCES || mine == null || now?.sync != "Word") null else shown.indices.filter { shown[it].sync == "Word" && later[it]?.beats(mine) == true }.maxByOrNull { later[it]!!.sure }
        val ready = withContext(Dispatchers.Default) { shown.follow(later) }
        if (sources !== shown) return
        sources = ready
        if (better != null) picked = better
        Log.i("Tunr", "sung in ${t.id}: " + shown.indices.filter { later[it] != null }.joinToString { "${shown[it].provider} ${later[it]}" }.ifEmpty { "too few words" } + ready.getOrNull(picked)?.let { n -> ready.filter { it !== n && it.synced }.joinToString("", ". Beside the one shown:") { " ${it.provider} ${it.shiftFrom(n)?.let { d -> "%+d ms".format(d) } ?: "?"}" } }.orEmpty() + if (better != null) ", now ${shown[better].provider}" else "")
    }

    // Those timed by the line get the times of their words from the others.
    private suspend fun show(found: List<Lyrics>, ms: Long) {
        val shown = listOfNotNull(own) + found.filter { !it.rhythm }
        val ready = withContext(Dispatchers.Default) { shown.map { l -> runCatching { l.moved(if (l.own) 0 else l.early(found)).withWords(found).withSingers(found) }.onFailure { Log.w("Tunr", "word times of ${l.provider} are no use", it) }.getOrDefault(l) } }
        sources = ready
        picked = shown.indexOfFirst { it.key == hand }.takeIf { it >= 0 } ?: shown.filter { !it.own }.let { if (it.isEmpty()) 0 else shown.size - it.size + it.preferred(Prefs.sources, ms) }
    }

    // Songs from Home come without their length, and most sources can't be asked without it.
    private suspend fun measured(t: Track): Track {
        if ((t.duration ?: 0) > 0) return t
        fun played() = if (Playback.track?.id == t.id && !Playback.live) (Playback.exo.duration / 1000).toInt().takeIf { it > 0 } else null
        var long = played() ?: told(t)
        var tries = 0
        while (long == null && tries++ < 20 && !Playback.live && Playback.track?.id == t.id) {
            delay(200)
            long = played()
        }
        return if (long == null) t else t.copy(duration = long)
    }

    private suspend fun told(t: Track): Int? = try {
        Engine.ask<Track?>("song", "id" to JsonPrimitive(t.id))?.duration?.takeIf { it > 0 }
    } catch (e: EngineError) {
        null
    }

    private suspend fun intro(t: Track): Int = try {
        Engine.ask<Int?>("intro", "track" to json.encodeToJsonElement(Track.serializer(), t)) ?: 0
    } catch (e: EngineError) {
        0
    }

    private suspend fun first(t: Track): List<Lyrics> = Engine.ask("lyrics", "track" to json.encodeToJsonElement(Track.serializer(), t))

    private suspend fun backup(t: Track): List<Lyrics> {
        val found = try {
            Engine.ask<List<Lyrics>>("lyrics", "track" to json.encodeToJsonElement(Track.serializer(), t), "backup" to true, "netease" to ("NetEase Cloud Music" !in Prefs.sourcesOff))
        } catch (e: EngineError) {
            emptyList()
        }
        return withContext(Dispatchers.IO) { if (found.any { it.sync == "Word" }) found.also { keep(t.id, it) } else kept(t.id) ?: found }
    }

    // Word times found once stay on the phone, so a song keeps them when their source is gone.
    private const val MOST = 400
    private val dir get() = App.folder("words")

    private fun kept(id: String): List<Lyrics>? = runCatching { File(dir, "$id.json").takeIf { it.exists() }?.let { json.decodeFromString(list, it.readText()) } }.getOrNull()

    private fun keep(id: String, found: List<Lyrics>) {
        runCatching {
            dir.mkdirs()
            File(dir, "$id.json").writeText(json.encodeToString(list, found))
            val all = dir.listFiles().orEmpty()
            if (all.size > MOST) all.sortedBy { it.lastModified() }.take(all.size - MOST).forEach { it.delete() }
        }.onFailure { Log.w("Tunr", "word times weren't kept: ${it.javaClass.simpleName}") }
    }

    // Those with a time for each word go first, then those for each line, as the sources come.
    private fun List<Lyrics>.and(more: List<Lyrics>) = (this + more).sortedByDescending { it.timing }

    suspend fun fetch(asked: Track): List<Lyrics> = fetched(if ((asked.duration ?: 0) > 0) asked else asked.copy(duration = told(asked)))

    private suspend fun fetched(t: Track): List<Lyrics> = first(t).let { l -> if (l.any { it.sync == "Word" }) l else l.and(backup(t)) }

    val list = ListSerializer(Lyrics.serializer())
}
