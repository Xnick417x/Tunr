package io.github.xnick417x.tunr.listens

import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.transfer.TrackJson
import io.github.xnick417x.tunr.transfer.long

import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.sources.get
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

// Every play on this phone, one line of JSON each (PlayJson), in `plays.jsonl`: lines are only ever added at the end.
class ListenLog(private val dir: () -> File, private val maxBytes: Long = MAX_BYTES, private val now: () -> Long = System::currentTimeMillis) {
    // The log as read: its plays by when they started, and what was taken out of it.
    class Contents(val plays: List<Play>, val removed: Set<PlayKey>, val clearedMs: Long?)

    private val file by lazy { File(dir(), FILE) }
    private val openFile by lazy { File(dir(), OPEN) }
    private val open = JsonFile { openFile }
    private var recovered = false

    // Keeps p, the play going on, as it is now.
    @Synchronized
    fun saveOpen(p: Play) {
        recover()
        open.write(PlayJson.encode(p))
    }

    // p is over: it goes in the log.
    @Synchronized
    fun finish(p: Play): Boolean {
        recover()
        val ok = append(PlayJson.encode(p))
        openFile.delete()
        return ok
    }

    // The play going on is not kept.
    @Synchronized
    fun dropOpen() {
        recover()
        openFile.delete()
    }

    @Synchronized
    fun read(): Contents {
        recover()
        return try {
            if (file.exists()) file.bufferedReader().useLines(::parse) else parse(emptySequence())
        } catch (_: IOException) {
            parse(emptySequence())
        }
    }

    // Adds plays from elsewhere (a backup, another device), but those here already and those taken out here.
    @Synchronized
    fun merge(plays: List<Play>): Int = add(fresh(plays).map(PlayJson::encode)) ?: 0

    // As merge, for plays from a computer over Aeri Link.
    @Synchronized
    fun mergeWithin(plays: List<Play>): Int? {
        val lines = fresh(plays).map { it to PlayJson.encode(it) }
        // One more byte, for the end of a line cut short.
        var room = keptBytes() - file.length() - 1
        val recent = now() - RECENT_MS
        val fit = HashSet<PlayKey>()
        // The recent ones come first here, so they are counted before any older one.
        for ((p, v) in lines.sortedByDescending { it.first.startedMs }) {
            val size = size(TrackJson.write(v))
            if (p.startedMs < recent && size > room) break
            room -= size
            fit += p.key
        }
        return add(lines.filter { it.first.key in fit }.map { it.second })
    }

    // Those of plays that are not here yet and were not taken out here.
    private fun fresh(plays: List<Play>): List<Play> {
        val here = read()
        val known = here.plays.mapTo(HashSet()) { it.key }
        return plays.filter { it.key !in here.removed && it.startedMs > (here.clearedMs ?: Long.MIN_VALUE) && known.add(it.key) }
    }

    // Adds the lines of plays: how many went in, or null when they could not be written.
    private fun add(lines: List<JsonElement>): Int? = when {
        lines.isEmpty() -> 0
        append(lines) -> lines.size
        else -> null
    }

    // Takes the plays keys out.
    @Synchronized
    fun remove(keys: Set<PlayKey>) {
        recover()
        if (keys.isEmpty() || !file.exists()) return
        rewrite { out ->
            file.bufferedReader().useLines { lines ->
                for (l in lines) {
                    val v = TrackJson.read(l) ?: continue
                    if (PlayJson.decode(v)?.key !in keys) out(l)
                }
            }
            for (k in keys) {
                out(TrackJson.write(buildJsonObject {
                    put(REMOVED, k.startedMs)
                    put("video_id", k.songId)
                }))
            }
        }
    }

    // Puts back a play taken out (Undo).
    @Synchronized
    fun restore(p: Play) {
        recover()
        rewrite { out ->
            if (file.exists()) {
                file.bufferedReader().useLines { lines ->
                    for (l in lines) if (removedKey(TrackJson.read(l) ?: continue) != p.key) out(l)
                }
            }
            out(TrackJson.write(PlayJson.encode(p)))
        }
    }

    // Forgets every play, the one going on too.
    @Synchronized
    fun clear() {
        recovered = true
        openFile.delete()
        val any = file.exists()
        file.delete()
        temp().delete()
        if (any) append(buildJsonObject { put(CLEARED, now()) })
    }

    fun bytes(): Long = file.length()

    private fun parse(lines: Sequence<String>): Contents {
        val plays = ArrayList<Play>()
        val removed = HashSet<PlayKey>()
        var cleared: Long? = null
        // A song's plays share one copy of its name, artists and cover.
        val songs = HashMap<String, Track>()
        for (l in lines) {
            val v = TrackJson.read(l) ?: continue
            val p = PlayJson.decode(v)
            if (p != null) {
                val same = songs[p.song.id]
                if (same == p.song) plays += p.copy(song = same) else {
                    songs[p.song.id] = p.song
                    plays += p
                }
                continue
            }
            removedKey(v)?.let { removed += it }
            v[CLEARED].long?.let { cleared = maxOf(cleared ?: it, it) }
        }
        // In order as a rule: a play goes in as it ends. Those merged in later are not.
        val sorted = if (plays.zipWithNext().all { (a, b) -> a.startedMs <= b.startedMs }) plays else plays.sortedBy { it.startedMs }
        return Contents(sorted.distinctBy { it.key }.filter { it.key !in removed }, removed, cleared)
    }

    private fun removedKey(v: JsonElement): PlayKey? {
        val at = v[REMOVED].long ?: return null
        return (v["video_id"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.let { PlayKey(at, it.content) }
    }

    // The play the app died in, once per process: it ends there, unless its line was written already.
    private fun recover() {
        if (recovered) return
        recovered = true
        val p = PlayJson.decode(open.read())
        if (p != null && lastKey() != p.key) append(PlayJson.encode(p.copy(ended = PlayEnd.Crash)))
        openFile.delete()
        temp().delete()
    }

    // The key of the last play in the file, from its last few lines.
    private fun lastKey(): PlayKey? {
        val text = try {
            RandomAccessFile(file, "r").use { r ->
                r.seek((r.length() - TAIL).coerceAtLeast(0))
                ByteArray((r.length() - r.filePointer).toInt()).also(r::readFully).decodeToString()
            }
        } catch (_: IOException) {
            return null
        }
        return text.split('\n').asReversed().firstNotNullOfOrNull { l -> TrackJson.read(l)?.let(PlayJson::decode)?.key }
    }

    private fun append(v: JsonElement): Boolean = append(listOf(v))

    // Adds the lines in one write, on the disk before it returns: true once they are in.
    private fun append(lines: List<JsonElement>): Boolean {
        try {
            file.parentFile?.mkdirs()
            RandomAccessFile(file, "rw").use { f ->
                val end = f.length()
                var cut = false
                if (end > 0) {
                    f.seek(end - 1)
                    cut = f.read() != '\n'.code
                }
                f.seek(end)
                val text = lines.joinToString("", prefix = if (cut) "\n" else "") { TrackJson.write(it) + "\n" }
                f.write(text.encodeToByteArray())
                f.fd.sync()
            }
        } catch (_: IOException) {
            // A full disk only costs what was not saved.
            return false
        }
        try {
            trim()
        } catch (_: IOException) {
            // The lines are in all the same: it is trimmed the next time.
            temp().delete()
        }
        return true
    }

    // Past maxBytes, writes the file anew, three quarters of that at most: the plays that started last, wherever their lines are, and the lines of those taken out, as they were and in the order they were in.
    private fun trim() {
        if (file.length() <= maxBytes) return
        class Line(val number: Int, val at: Long, val size: Long)
        val plays = ArrayList<Line>()
        val removed = ArrayList<Line>()
        var cleared: String? = null
        var clearedMs = Long.MIN_VALUE
        file.bufferedReader().useLines { lines ->
            lines.forEachIndexed { number, l ->
                val v = TrackJson.read(l) ?: return@forEachIndexed
                val play = PlayJson.decode(v)
                if (play != null) {
                    plays += Line(number, play.startedMs, size(l))
                    return@forEachIndexed
                }
                removedKey(v)?.let { removed += Line(number, it.startedMs, size(l)) }
                v[CLEARED].long?.let {
                    if (it >= clearedMs) {
                        clearedMs = it
                        cleared = l
                    }
                }
            }
        }
        var room = keptBytes() - (cleared?.let(::size) ?: 0)
        val kept = HashSet<Int>()
        fun keep(lines: List<Line>, most: Long) {
            var left = most
            // Of two that started together, the one written later is the newer.
            for (l in lines.asReversed().sortedByDescending { it.at }) {
                if (l.size > left) break
                left -= l.size
                room -= l.size
                kept += l.number
            }
        }
        keep(removed, room / 4)
        keep(plays, room)
        val tmp = temp()
        java.io.FileOutputStream(tmp).use { s ->
            val out = s.bufferedWriter()
            fun line(l: String) {
                out.write(l)
                out.write("\n")
            }
            cleared?.let(::line)
            file.bufferedReader().useLines { lines ->
                lines.forEachIndexed { number, l -> if (number in kept) line(l) }
            }
            out.flush()
            s.fd.sync()
        }
        replace(tmp)
    }

    // What a trim leaves at most.
    private fun keptBytes(): Long = maxBytes * 3 / 4

    // The room line takes in the file, with its end.
    private fun size(line: String): Long = line.encodeToByteArray().size + 1L

    private fun rewrite(body: ((String) -> Unit) -> Unit) {
        val tmp = temp()
        try {
            java.io.FileOutputStream(tmp).use { s ->
                val w = s.bufferedWriter()
                body { w.write(it); w.write("\n") }
                w.flush()
                s.fd.sync()
            }
            replace(tmp)
        } catch (_: IOException) {
            tmp.delete()
        }
    }

    private fun replace(tmp: File) {
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private fun temp() = File(dir(), "$FILE.tmp")

    companion object {
        const val FILE = "plays.jsonl"
        const val OPEN = "play_open.json"

        // Room for about 29,000 plays of the usual length: more than a year and a half at fifty a day.
        const val MAX_BYTES = 16L * 1024 * 1024

        // A computer's play that started within this long goes in whatever the log's size: 30 days.
        private const val RECENT_MS = 30L * 24 * 60 * 60 * 1000

        private const val TAIL = 16 * 1024L
        private const val REMOVED = "removed_ms"
        private const val CLEARED = "cleared_ms"
    }
}
