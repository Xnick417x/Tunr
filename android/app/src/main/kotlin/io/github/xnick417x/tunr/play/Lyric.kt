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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import io.github.xnick417x.tunr.data.early
import io.github.xnick417x.tunr.data.eased
import io.github.xnick417x.tunr.data.fitted
import io.github.xnick417x.tunr.data.madeForIt
import io.github.xnick417x.tunr.data.LYRIC_SOURCES
import io.github.xnick417x.tunr.data.follow
import io.github.xnick417x.tunr.data.holding
import io.github.xnick417x.tunr.data.keptTiming
import io.github.xnick417x.tunr.data.moved
import io.github.xnick417x.tunr.data.shiftFrom
import io.github.xnick417x.tunr.data.preferred
import io.github.xnick417x.tunr.data.source
import io.github.xnick417x.tunr.data.Translated
import io.github.xnick417x.tunr.data.leftAlone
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
import kotlinx.serialization.Serializable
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
    // What Tunr made of the lyrics, and which it would show. They stay ready while the listener's own timing is seen.
    private var ready: List<Lyrics> = emptyList()
    private var best = 0

    // The lyrics as they were when the listener set this song's timing. Nothing moves or switches them.
    private var held: Lyrics? = null

    private fun put(list: List<Lyrics>, at: Int) {
        ready = list
        best = at
        val (all, i) = list.holding(held, at) { it.key }
        sources = all
        picked = i
        now?.takeIf { it.synced }?.let { l -> Log.i("Tunr", "shown for $id: ${l.provider}, its middle line at ${l.lines[l.lines.size / 2].start} ms" + if (held != null) ", held" else "") }
    }

    fun pick(i: Int) {
        val to = sources.getOrNull(i) ?: return
        if (i != picked) {
            // By its place, as the same lyrics loaded again are another copy. Held ones that no source has are first.
            val at = i - (sources.size - ready.size)
            release()
            put(ready, at.coerceIn(ready.indices))
        }
        hand = to.key
        store.edit().putString("pick $id", hand).apply()
    }

    fun nudge(by: Int) {
        val song = id ?: return
        shift += by
        store.edit().putInt("shift $song", shift).apply()
        val l = now?.takeIf { held == null } ?: return
        held = l
        scope.launch(disk) { runCatching { written(File(holds, "$song.json"), json.encodeToString(Lyrics.serializer(), l).encodeToByteArray()) }.onFailure { Log.w("Tunr", "the timing wasn't kept: ${it.javaClass.simpleName}") } }
    }

    private fun release(song: String? = id) {
        if (song == null) return
        if (song == id) {
            shift = 0
            held = null
        }
        store.edit().remove("shift $song").apply()
        scope.launch(disk) { File(holds, "$song.json").delete() }
    }

    // Every lyrics setting as it was at first, and Tunr's own timing for this song. Lyrics picked by hand stay.
    fun normal() {
        normalTiming()
        Prefs.lyricsBack()
    }

    // Only this song's timing, as Tunr has it.
    fun normalTiming() {
        release()
        put(ready, best)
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
            release(song)
            withContext(disk) { }
            if (song == id) load(Playback.track, again = true)
        }
    }

    fun forget() {
        val song = id ?: return
        store.edit().remove("pick $song").apply()
        File(mine, "$song.json").delete()
        release()
        scope.launch {
            withContext(disk) { }
            if (song == id) load(Playback.track, again = true)
        }
    }

    private val mine get() = App.folder("own-lyrics")
    private val holds get() = App.folder("held-lyrics")

    // One at a time, in the order they were asked for.
    private val disk = Dispatchers.IO.limitedParallelism(1)

    private fun written(to: File, bytes: ByteArray) {
        to.parentFile?.mkdirs()
        val part = File(to.path + ".part")
        part.writeBytes(bytes)
        if (!part.renameTo(to)) throw IOException("the file wasn't kept")
    }

    // Lyrics that were checked against the singing open right the next time, without all of that again.
    @Serializable
    private class Checked(val at: Long, val order: List<String>, val off: List<String>, val shown: String, val lyrics: List<Lyrics>, val way: Int = 0)

    // Goes up when lyrics are matched in a better way, so that those checked before are checked again.
    private const val WAY = 3

    private val checked get() = App.folder("checked-lyrics")

    private fun remembered(id: String): Checked? = runCatching {
        val f = File(checked, "$id.gz").takeIf { it.exists() } ?: return null
        val c = json.decodeFromString(Checked.serializer(), GZIPInputStream(f.inputStream()).use { it.readBytes() }.decodeToString())
        c.takeIf { it.way == WAY && System.currentTimeMillis() - it.at in 0..GOOD_FOR && it.order == Prefs.sources && it.off == Prefs.sourcesOff.sorted() && it.lyrics.isNotEmpty() }
    }.getOrNull()

    private suspend fun remember(id: String) {
        val c = Checked(System.currentTimeMillis(), Prefs.sources, Prefs.sourcesOff.sorted(), ready.getOrNull(best)?.key ?: return, ready, WAY)
        withContext(disk) {
            runCatching {
                val out = ByteArrayOutputStream()
                GZIPOutputStream(out).use { it.write(json.encodeToString(Checked.serializer(), c).encodeToByteArray()) }
                written(File(checked, "$id.gz"), out.toByteArray())
                checked.listFiles()?.sortedByDescending(File::lastModified)?.drop(MOST)?.forEach(File::delete)
            }.onFailure { Log.w("Tunr", "checked lyrics weren't kept: ${it.javaClass.simpleName}") }
        }
    }

    fun clear() {
        checked.listFiles()?.forEach { it.delete() }
    }

    // Sources get better lyrics now and then, so they're asked again after a month.
    private const val GOOD_FOR = 30L * 24 * 3_600_000

    suspend fun find(t: Track, song: String, artist: String): List<Lyrics> =
        Engine.ask<List<Lyrics>>("find_lyrics", "id" to t.id, "song" to song, "artist" to artist, "duration" to (t.duration ?: 0), "netease" to ("NetEase Cloud Music" !in Prefs.sourcesOff)).without(Prefs.sourcesOff)

    suspend fun read(text: String): Lyrics? = Engine.ask("read_lyrics", "text" to text, "ms" to Playback.duration)

    // The lines nobody translated, by which lyrics they're of.
    var translated by mutableStateOf<Pair<String, List<String?>>?>(null)
        private set

    // The language found while translating, by which lyrics it's of.
    private var heard by mutableStateOf<Pair<String, String>?>(null)

    fun spoken(l: Lyrics) = l.language?.takeIf { it.isNotBlank() }?.let { l.spoken } ?: heard?.takeIf { it.first == "$id ${l.key}" }?.second ?: l.spoken

    fun into(l: Lyrics) = translateInto(l.language, Prefs.translateTo.ifEmpty { phone() }, Prefs.translateBack, Prefs.untranslated)

    fun words(l: Lyrics) = "$id ${l.key} ${into(l)}" + if (l.language == null) " ${Prefs.untranslated.sorted()}" else ""

    suspend fun translate(l: Lyrics) {
        val to = into(l) ?: return
        val key = words(l)
        val song = id
        if (!Prefs.translate || !Prefs.translateAll || translated?.first == key || l.lines.any { line -> line.translations.any { it.size == 2 && it[0].startsWith(to.take(2)) } }) return
        val found = try {
            Engine.ask<Translated?>("translate_lyrics", "key" to "$id-${l.key.filter(Char::isLetterOrDigit)}", "lines" to l.lines.map { it.text }, "lang" to l.language, "to" to to, "back" to Prefs.translateBack, "detect" to (l.language == null && Prefs.untranslated.isNotEmpty()))
        } catch (e: EngineError) {
            null
        }
        found?.language?.let { heard = "$song ${l.key}" to it.substringBefore('-').lowercase() }
        // Most sources don't say the language, so what was found while translating counts too.
        val stays = l.language == null && leftAlone(found?.language, Prefs.untranslated)
        val lines = if (stays) l.lines.map { null } else found?.lines
        if (lines?.size == l.lines.size) translated = key to lines
        Log.i("Tunr", "translated ${lines?.count { it != null } ?: 0} of ${l.lines.size} lines to $to, from ${l.language ?: "${found?.language}, found"}")
    }

    private fun phone() = java.util.Locale.getDefault().let { if (it.language == "zh") if (it.script == "Hant" || it.country in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN" else it.language }

    fun load(asked: Track?, again: Boolean = false) {
        if (asked?.id == id && !again) return
        id = asked?.id
        job?.cancel()
        held = null
        put(emptyList(), 0)
        hand = asked?.let { store.getString("pick ${it.id}", null) }
        own = null
        shift = asked?.let { store.getInt("shift ${it.id}", 0) } ?: 0
        problem = null
        loading = asked != null && !asked.episode
        if (asked == null || asked.episode) return
        job = scope.launch {
            own = withContext(Dispatchers.IO) { runCatching { File(mine, "${asked.id}.json").takeIf { it.exists() }?.let { json.decodeFromString(Lyrics.serializer(), it.readText()) } }.getOrNull() }
            held = withContext(disk) { runCatching { File(holds, "${asked.id}.json").takeIf { it.exists() }?.let { json.decodeFromString(Lyrics.serializer(), it.readText()) } }.getOrNull() }
            if (own != null || held != null) {
                show(emptyList(), 0)
                loading = false
            }
            val before = if (own != null) null else withContext(disk) { remembered(asked.id) }
            val at = before?.lyrics?.indexOfFirst { it.key == (hand ?: before.shown) } ?: -1
            if (before != null && at >= 0) {
                put(before.lyrics, at)
                loading = false
                Log.i("Tunr", "lyrics of ${asked.id}: ${now?.provider} ${now?.sync}, checked before" + if (held != null) ", held" else "")
                return@launch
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
            if (found.none { it.sync == "Word" && !it.rough } || wanted) {
                found = found.and(backup(t).without(off))
                // Without a connection, those saved with a download can be better than what was answered.
                val saved = if (found.any { it.synced }) null else Downloads.lyrics(t.id)?.without(off)?.map(Lyrics::eased)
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
            val mine = ready.getOrNull(best)
            val good = ready.trusted(ms)
            val by = found.find { it.provider == mine?.provider && it.sync == mine?.sync }?.early(found) ?: 0
            val lent = (if (intro != 0) ", starts $intro ms later" else "") + (if (by != 0) ", moved by $by ms" else "") + mine?.let { n -> if (n.sync == "Line") ", words " + (if (n.lines.any { it.parts.isNotEmpty() } && found.any { it.sync == "Word" && n.borrows(it) }) "from another" else "guessed") else "" }.orEmpty() + (if (mine?.duet == true) ", singers" else "")
            Log.i("Tunr", "lyrics of ${t.id}: " + ready.withIndex().joinToString { (i, l) -> (if (i == best) "*" else "") + "${l.provider} ${l.sync}" + (mine?.takeIf { it !== l && it.synced && l.synced }?.let(l::behind)?.let { " %+d ms".format(it) } ?: "") + if (i in good) "" else " (doubtful)" }.ifEmpty { "none" } + lent + if (held != null) ", held" else "")
            loading = false
            if (twin != null) {
                val by = own
                val albums = mutableMapOf<String, List<Lyrics>>()
                start.await()?.let { beside(t, it, by, told, albums, ms, "start", began) }
                beside(t, twin.await(), by, told, albums, ms, "version", began)
            }
            listen(t, failed == null)
        }
    }

    // The singing itself says where the words belong, as the sources can be off by a little.
    // The album's version tells where each part of the song is in a video.
    private suspend fun beside(t: Track, twin: Twin?, by: Lyrics?, found: List<Lyrics>, albums: MutableMap<String, List<Lyrics>>, ms: Long, what: String, began: Long) {
        Log.i("Tunr", "beside the album's $what, ${t.id}: ${twin ?: "none like it"} (after ${(System.nanoTime() - began) / 1_000_000} ms)")
        if (twin == null || twin.most < 150) return
        val theirs = twin.song?.let { s ->
            albums[s.id] ?: try {
                fetched(s).without(Prefs.sourcesOff).also { albums[s.id] = it }
            } catch (e: EngineError) {
                null
            }
        }.orEmpty()
        val (mine, all) = withContext(Dispatchers.Default) { by?.let { twin.fit(it) } to twin.fit(found, theirs) }
        own = mine
        show(all, ms)
        Log.i("Tunr", "moved for ${t.id}: " + all.filter { it.synced }.joinToString { l -> "${l.provider} ${l.sync}" + (found.find { it.provider == l.provider && it.sync == l.sync && it.lines.size == l.lines.size }?.let { was -> " " + listOf(l.lines.size / 4, l.lines.size * 3 / 4).joinToString("/") { "${l.lines[it].start - was.lines[it].start}" } } ?: "") } + if (theirs.any { it.synced }) ", with those of ${twin.song?.id}" else "")
    }

    private suspend fun listen(t: Track, whole: Boolean) {
        if (ready.none { l -> l.lines.any { it.parts.isNotEmpty() } }) return
        val starts = Listen.starts(t.id) ?: return
        val shown = ready
        val later = withContext(Dispatchers.Default) { shown.map { if (it.own) null else it.sung(starts) } }
        if (ready !== shown) return
        val mine = later.getOrNull(best)
        val better = if (hand != null && shown.getOrNull(best)?.key == hand || Prefs.sources != LYRIC_SOURCES || mine == null || shown.getOrNull(best)?.sync != "Word") null else shown.indices.filter { shown[it].sync == "Word" && later[it]?.beats(mine) == true }.maxByOrNull { later[it]!!.sure }
        val moved = withContext(Dispatchers.Default) { shown.follow(later) }
        if (ready !== shown) return
        put(moved, better ?: best)
        Log.i("Tunr", "sung in ${t.id}: " + shown.indices.filter { later[it] != null }.joinToString { "${shown[it].provider} ${later[it]}" }.ifEmpty { "too few words" } + moved.getOrNull(best)?.let { n -> moved.filter { it !== n && it.synced }.joinToString("", ". Beside the one shown:") { " ${it.provider} ${it.shiftFrom(n)?.let { d -> "%+d ms".format(d) } ?: "?"}" } }.orEmpty() + if (better != null) ", now ${shown[better].provider}" else "")
        // One that can't be told for sure is tried again the next time.
        if (whole && own == null && later.any { it?.clear == true }) remember(t.id)
    }

    // Those timed by the line get the times of their words from the others.
    private suspend fun show(found: List<Lyrics>, ms: Long) {
        val shown = listOfNotNull(own) + found.filter { !it.rhythm }
        val done = withContext(Dispatchers.Default) { shown.map { l -> runCatching { l.moved(if (l.own) 0 else l.early(found)).withWords(found).withSingers(found) }.onFailure { Log.w("Tunr", "word times of ${l.provider} are no use", it) }.getOrDefault(l) } }
        val at = shown.indexOfFirst { it.key == hand }.takeIf { it >= 0 } ?: shown.filter { !it.own }.let { if (it.isEmpty()) 0 else shown.size - it.size + it.preferred(Prefs.sources, ms) }
        put(done, at)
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

    private suspend fun first(t: Track): List<Lyrics> = Engine.ask<List<Lyrics>>("lyrics", "track" to json.encodeToJsonElement(Track.serializer(), t)).map(Lyrics::eased)

    private suspend fun backup(t: Track): List<Lyrics> {
        val found = try {
            Engine.ask<List<Lyrics>>("lyrics", "track" to json.encodeToJsonElement(Track.serializer(), t), "backup" to true, "netease" to ("NetEase Cloud Music" !in Prefs.sourcesOff))
        } catch (e: EngineError) {
            emptyList()
        }.map(Lyrics::eased)
        return withContext(Dispatchers.IO) { if (found.any { it.sync == "Word" }) found.also { keep(t.id, it) } else kept(t.id)?.map(Lyrics::eased) ?: found }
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

    private suspend fun fetched(t: Track): List<Lyrics> = first(t).let { l -> if (l.any { it.sync == "Word" && !it.rough }) l else l.and(backup(t)) }

    val list = ListSerializer(Lyrics.serializer())
}
