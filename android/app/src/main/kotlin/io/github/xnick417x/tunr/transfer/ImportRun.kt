package io.github.xnick417x.tunr.transfer

import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.sources.bool
import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.items
import io.github.xnick417x.tunr.sources.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile

// Where an import has got to.
enum class ImportStep {
    // Nothing is being imported.
    None,

    // The file or the page is being read.
    Reading,

    // The listener picks which of their Spotify playlists to read.
    Picking,

    // Read: which playlists, and where to, is the listener's to say.
    Choosing,
    Searching,

    // The doubtful songs are looked for once more, with videos.
    Checking,

    // The listener goes through what is still doubtful.
    Review,
    Saving,
    Done,
}

// Where the playlists go.
enum class ImportTo { Account, Phone }

// What the listener said about a doubtful song.
sealed interface Decision {
    data class Use(val track: Track) : Decision
    data object LeaveOut : Decision
}

// What is known about one song. candidates are what it may be, for one that is doubtful.
data class Answer(val match: Match?, val candidates: List<Candidate> = emptyList(), val checked: Boolean = false, val decision: Decision? = null) {
    val sure: Boolean get() = match?.sure == true

    // The song that goes in the playlist; null when none does (yet).
    val track: Track? get() = when (decision) {
        is Decision.Use -> decision.track
        Decision.LeaveOut -> null
        null -> match?.takeIf { it.sure }?.track
    }
}

// A list of the import: the places of its songs among ImportRun.songs, each once.
class ImportList(val name: String, val songs: List<Int>, val whole: Boolean)

// An import under way, and the file it is kept in, so that it goes on after the app was closed.
class ImportRun private constructor(
    private val file: File,
    val songs: List<WantedSong>,
    val lists: List<ImportList>,
    // These four as in ReadLists.
    val skipped: Int,
    val unread: Int,
    val others: Int,
    val missed: Int,
) {
    private val answers = arrayOfNulls<Answer>(songs.size)

    // The lists that are imported, by their places, and where to.
    var chosen: Set<Int> = emptySet()
        private set
    var to: ImportTo = ImportTo.Phone
        private set

    // Which account, when it is the account's.
    var account: String? = null
        private set
    var step: ImportStep = ImportStep.Choosing
        private set

    // The listener stopped it: it does not go on by itself.
    var held: Boolean = false
        private set

    // The playlists made so far for each list (more than one for a very long one), by id, and how many songs are in them.
    private val made = HashMap<Int, List<String>>()
    private val added = HashMap<Int, Int>()

    // The places of the songs that are imported, each once.
    val wanted: List<Int> get() = lists.filterIndexed { i, _ -> i in chosen }.flatMap { it.songs }.distinct()

    fun answer(i: Int): Answer? = answers[i]

    fun made(list: Int): List<String> = made[list].orEmpty()

    fun added(list: Int): Int = added[list] ?: 0

    // The songs of the list at list that were found, in its order, each once.
    fun found(list: Int): List<Track> = lists[list].songs.mapNotNull { answers[it]?.track }.distinctBy { it.id }

    fun choose(chosen: Set<Int>, to: ImportTo, account: String?) = note(
        buildJsonObject {
            put("chosen", JsonArray(chosen.sorted().map { JsonPrimitive(it) }))
            put("to", to.name)
            if (account != null) put("account", account)
        },
    )

    fun enter(step: ImportStep) {
        if (step != this.step) note(buildJsonObject { put("step", step.name) })
    }

    fun hold(on: Boolean) {
        if (on != held) note(buildJsonObject { put("held", on) })
    }

    fun answered(i: Int, a: Answer) = note(buildJsonObject {
        put("i", i)
        a.match?.let {
            put("match", TrackJson.encode(it.track))
            put("sure", it.sure)
        }
        if (a.candidates.isNotEmpty()) {
            put("candidates", TrackJson.encodeList(a.candidates.map { it.track }))
            put("videos", JsonArray(a.candidates.map { JsonPrimitive(it.video) }))
        }
        if (a.checked) put("checked", true)
        when (a.decision) {
            is Decision.Use -> put("use", TrackJson.encode(a.decision.track))
            Decision.LeaveOut -> put("leave_out", true)
            null -> {}
        }
    })

    // The playlist id was made for the list at list, or has added of its songs now.
    fun saved(list: Int, id: String, added: Int) = note(buildJsonObject {
        put("list", list)
        put("id", id)
        put("added", added)
    })

    // Takes v in, and adds it to the file.
    private fun note(v: JsonObject) {
        take(v)
        try {
            FileOutputStream(file, true).use { it.write((TrackJson.write(v) + "\n").toByteArray()) }
        } catch (_: IOException) {
        }
    }

    private fun take(v: JsonElement?) {
        val i = v["i"].long?.toInt()
        val list = v["list"].long?.toInt()
        val step = v["step"].str
        when {
            i != null -> if (i in answers.indices) answers[i] = readAnswer(v)
            list != null -> if (list in lists.indices) {
                val id = v["id"].str ?: return
                if (id !in made(list)) made[list] = made(list) + id
                added[list] = v["added"].long?.toInt() ?: 0
            }
            v["held"].bool != null -> held = v["held"].bool == true
            step != null -> ImportStep.entries.firstOrNull { it.name == step }?.let { this.step = it }
            v["to"].str != null -> {
                chosen = v["chosen"].items.mapNotNull { it.long?.toInt() }.filter { it in lists.indices }.toSet()
                to = ImportTo.entries.firstOrNull { it.name == v["to"].str } ?: ImportTo.Phone
                account = v["account"].str
            }
        }
    }

    private fun readAnswer(v: JsonElement?): Answer {
        val videos = v["videos"].items
        return Answer(
            match = TrackJson.decode(v["match"])?.let { Match(it, v["sure"].bool == true) },
            candidates = v["candidates"].items.mapIndexedNotNull { n, t -> TrackJson.decode(t)?.let { Candidate(it, videos.getOrNull(n).bool == true) } },
            checked = v["checked"].bool == true,
            decision = TrackJson.decode(v["use"])?.let { Decision.Use(it) } ?: Decision.LeaveOut.takeIf { v["leave_out"].bool == true },
        )
    }

    companion object {
        private const val VERSION = 1L

        // A new import of what was read, in file; what that had is gone.
        fun begin(file: File, read: ReadLists): ImportRun {
            val places = LinkedHashMap<WantedSong, Int>()
            val lists = read.lists.map { l -> ImportList(l.name, l.songs.map { s -> places.getOrPut(s) { places.size } }.distinct(), l.whole) }
            val run = ImportRun(file, places.keys.toList(), lists, read.skipped, read.unread, read.others, read.missed)
            val head = buildJsonObject {
                put("version", VERSION)
                put("skipped", run.skipped)
                put("unread", run.unread)
                put("others", run.others)
                put("missed", run.missed)
                put("songs", JsonArray(run.songs.map(::encode)))
                put("lists", JsonArray(run.lists.map { l ->
                    buildJsonObject {
                        put("name", l.name)
                        put("whole", l.whole)
                        put("songs", JsonArray(l.songs.map { JsonPrimitive(it) }))
                    }
                }))
            }
            file.parentFile?.mkdirs()
            file.writeText(TrackJson.write(head) + "\n")
            return run
        }

        // The import kept in file; null when there is none, or none that can be gone on with.
        fun resume(file: File): ImportRun? {
            if (!file.isFile) return null
            val run = try {
                file.useLines { lines ->
                    val rest = lines.iterator()
                    val head = if (rest.hasNext()) TrackJson.read(rest.next()) else null
                    if (head["version"].long != VERSION) return null
                    val songs = head["songs"].items.map { decode(it) ?: return null }
                    val lists = head["lists"].items.map { l ->
                        ImportList(l["name"].str.orEmpty(), l["songs"].items.mapNotNull { it.long?.toInt() }.filter { it in songs.indices }, l["whole"].bool == true)
                    }
                    if (songs.isEmpty() || lists.isEmpty()) return null
                    fun count(name: String): Int = head[name].long?.toInt() ?: 0
                    val found = ImportRun(file, songs, lists, count("skipped"), count("unread"), count("others"), count("missed"))
                    while (rest.hasNext()) found.take(TrackJson.read(rest.next()))
                    found
                }
            } catch (_: IOException) {
                return null
            }
            run.mend()
            return run
        }

        private fun encode(s: WantedSong): JsonObject = buildJsonObject {
            put("title", s.title)
            if (s.artists.isNotEmpty()) put("artists", JsonArray(s.artists.map { JsonPrimitive(it) }))
            s.album?.let { put("album", it) }
            s.duration?.let { put("duration", it) }
            s.videoId?.let { put("id", it) }
        }

        private fun decode(v: JsonElement?): WantedSong? = WantedSong(
            title = v["title"].str ?: return null,
            artists = v["artists"].items.mapNotNull { it.str },
            album = v["album"].str,
            duration = v["duration"].long?.toInt(),
            videoId = v["id"].str,
        )
    }

    // After a line cut short the next one must not be added to it.
    private fun mend() {
        try {
            RandomAccessFile(file, "rw").use { f ->
                if (f.length() == 0L) return
                f.seek(f.length() - 1)
                if (f.read() != '\n'.code) f.write('\n'.code)
            }
        } catch (_: IOException) {
        }
    }
}
