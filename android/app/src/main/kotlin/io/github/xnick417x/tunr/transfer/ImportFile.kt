// Copyright (C) 2026 InterTune (github.com/ItzSkyeYT/InterTune), GPL-3.0. Changed for Aeri, then for Tunr.

package io.github.xnick417x.tunr.transfer

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt

// A list of songs as a file or a page has it, in its order. whole is a music library, not a playlist somebody made.
data class WantedList(val name: String, val songs: List<WantedSong>, val whole: Boolean = false)

// What was read. skipped rows had no title; unread songs are in the list, but could not be had. others are podcasts and somebody's own files; missed playlists could not be read at all.
data class ReadLists(val lists: List<WantedList>, val skipped: Int = 0, val unread: Int = 0, val others: Int = 0, val missed: Int = 0)

// Why an import stopped; the app has the words.
enum class ImportProblem {
    // Nothing in the file.
    Empty,

    // Not a text file: a picture, a spreadsheet.
    NotText,

    // Text, but no column of titles.
    NoTitles,

    // A list of albums or artists.
    NotSongs,

    // A list with no songs in it.
    NoSongs,

    // A backup of this app's: it is restored, not imported.
    Backup,
    TooBig,

    // The file could not be opened.
    Unreadable,

    // Not a link to a playlist this app can read.
    NotALink,

    // The page has no playlist: a private one, or gone.
    NotPublic,

    // No connection, or no answer.
    Offline,

    // YouTube Music turned too many searches down.
    Refused,

    // Signed out, or in to another account, since the import began.
    Account,

    // YouTube Music would not make the playlist.
    NotSaved,

    // Nobody is signed in to Spotify, or not any more.
    SpotifySignedOut,

    // Spotify turned the app down, though not because of the sign-in: too many requests, or it asks for something new.
    SpotifyRefused,
}

// code says which step was refused and how, for whoever is asked about it: only this app's own words, and numbers.
class ImportError(val problem: ImportProblem, cause: Throwable? = null, val code: String? = null) : IOException(listOfNotNull(problem.name, code).joinToString(" "), cause)

// Reads the files people have when they leave a service.
object ImportFile {
    // One version of Exportify translates its header into the browser's language.
    private val EXPORTIFY_TITLE = listOf(
        "track name", "track-name", "nom du titre", "nombre de la canción", "nome della traccia", "nome da faixa",
        "nummernaam", "låtens namn", "parça adı", "όνομα κομματιού", "トラック名", "اسم الأغنية",
    )
    private val EXPORTIFY_ARTIST = listOf(
        "artist name(s)", "künstlername(n)", "nom(s) de l'artiste", "nombre(s) del artista", "nome dell'artista",
        "nome(s) do artista", "naam van artiest", "artistens namn", "sanatçı adı", "όνομα/τα καλλιτέχνη",
        "アーティスト名", "أسماء الفنانين",
    )
    private val EXPORTIFY_ALBUM = listOf(
        "album name", "album-name", "nom de l'album", "nombre del álbum", "nome dell'album", "nome do álbum",
        "naam van album", "albumets namn", "albüm adı", "όνομα άλμπουμ", "アルバム名", "اسم الألبوم",
    )
    private val EXPORTIFY_LENGTH = listOf(
        "track duration (ms)", "track-dauer (ms)", "durée du titre (ms)", "duración de la canción (ms)",
        "durata della traccia (ms)", "duração da faixa (ms)", "nummerduur (ms)", "låtlängd (ms)",
        "parça süresi (ms)", "διάρκεια κομματιού (ms)", "トラックの長さ（ミリ秒）", "مدة الأغنية (بالمللي ثانية)",
    )
    private val TITLE = EXPORTIFY_TITLE + listOf("title", "track title", "song title", "song name", "song", "track", "name")
    private val ARTIST = EXPORTIFY_ARTIST + listOf("artist name", "artist names", "artist(s)", "artists", "artist", "album artist")
    private val ALBUM = EXPORTIFY_ALBUM + listOf("album", "album title")
    private val LENGTH_MS = EXPORTIFY_LENGTH + listOf("duration (ms)", "duration_ms", "duration ms")
    private val LENGTH = listOf("duration", "length", "time", "track duration")
    private val PLAYLIST = listOf("playlist name", "playlist", "playlist title")
    private val VIDEO = listOf("video id", "videoid", "video_id", "youtube id", "mediaid", "url", "youtube url", "link")

    // Columns only a list of albums or artists has.
    private val NOT_SONGS = listOf("upc", "nbtracks", "nbfans", "artistid", "albumid")

    // What only a backup's zip has in it, this app's or another player's.
    private val BACKUPS = setOf("backup.json", "song.db", "settings.preferences_pb")

    private const val MAX_TEXT = 20 * 1024 * 1024
    private const val MAX_ZIP = 50 * 1024 * 1024

    // Reads input, a file called fileName.
    fun read(input: InputStream, fileName: String): ReadLists {
        val from = BufferedInputStream(input)
        from.mark(HEAD)
        val head = ByteArray(HEAD)
        var n = 0
        while (n < HEAD) {
            val r = from.read(head, n, HEAD - n)
            if (r < 0) break
            n += r
        }
        from.reset()
        val name = nameOf(fileName)
        return when {
            n == 0 -> throw ImportError(ImportProblem.Empty)
            n >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2] == 3.toByte() && head[3] == 4.toByte() -> readZip(from)
            AppleLibrary.looksLike(String(head, 0, n, Charsets.UTF_8)) -> AppleLibrary.read(from, name)
            else -> {
                val bytes = readUpTo(from, MAX_TEXT)
                if (from.read() >= 0) throw ImportError(ImportProblem.TooBig)
                readText(decode(bytes), name)
            }
        }
    }

    // Several lists in one zip, each named after its file.
    private fun readZip(input: InputStream): ReadLists {
        val lists = ArrayList<WantedList>()
        var skipped = 0
        var backup = false
        var texts = 0
        var songs = 0
        var left = MAX_ZIP
        try {
            ZipInputStream(input).use { zip ->
                while (left > 0) {
                    val entry = zip.nextEntry ?: break
                    val file = entry.name.substringAfterLast('/')
                    if (file in BACKUPS) backup = true
                    if (backup) break
                    if (entry.isDirectory || file.startsWith(".") || "__MACOSX" in entry.name || ENDINGS.none { file.endsWith(it, ignoreCase = true) }) continue
                    texts++
                    val bytes = readUpTo(zip, left)
                    left -= bytes.size
                    try {
                        val read = readText(decode(bytes), nameOf(file))
                        lists += read.lists
                        skipped += read.skipped
                        songs += read.lists.sumOf { it.songs.size }
                    } catch (_: ImportError) {
                    }
                    if (songs > MOST_SONGS) break
                }
            }
        } catch (e: IOException) {
            if (lists.isEmpty()) throw ImportError(ImportProblem.NotText, e)
        } catch (e: IllegalArgumentException) {
            // A name in it that is not text.
            if (lists.isEmpty()) throw ImportError(ImportProblem.NotText, e)
        }
        if (backup) throw ImportError(ImportProblem.Backup)
        if (songs > MOST_SONGS) throw ImportError(ImportProblem.TooBig)
        if (lists.isEmpty()) throw ImportError(if (texts == 0) ImportProblem.NotText else ImportProblem.NoSongs)
        return ReadLists(lists, skipped)
    }

    // UTF-8 unless its first bytes say otherwise, as iTunes' playlists do, or it can't be: then it is from an old player on Windows.
    fun decode(bytes: ByteArray): String = when {
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        else -> try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charset.forName("windows-1252"))
        }
    }

    // A playlist's name from its file's: "road_trip.csv" is "Road trip".
    fun nameOf(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringBeforeLast('.').replace('_', ' ').trim()
        return base.replaceFirstChar { it.uppercase() }.ifEmpty { fileName }
    }

    // Reads the text of a CSV or M3U file named name.
    fun readText(text: String, name: String): ReadLists {
        val body = text.removePrefix("\uFEFF")
        if (body.isBlank()) throw ImportError(ImportProblem.Empty)
        // Never in a text file, always in a picture.
        if (body.take(4096).any { it == '\u0000' }) throw ImportError(ImportProblem.NotText)
        return if (M3u.looksLike(body)) M3u.read(body, name) else readTable(body, name)
    }

    private fun readTable(body: String, name: String): ReadLists {
        val delimiter = delimiterOf(body)
        val rows = rows(body, delimiter).filter { row -> row.any { it.isNotBlank() } }
        if (rows.isEmpty()) throw ImportError(ImportProblem.Empty)
        val header = rows.first().map { it.trim().lowercase() }
        fun column(names: List<String>): Int? = names.firstNotNullOfOrNull { n -> header.indexOf(n).takeIf { it >= 0 } }

        if (NOT_SONGS.any { it in header } && header.none { it in LENGTH_MS || it in LENGTH }) throw ImportError(ImportProblem.NotSongs)
        val artist = column(ARTIST)
        // "name" alone is too common a column to trust without an artist beside it.
        val title = column(TITLE)?.takeIf { header[it] != "name" || artist != null }
        val video = column(VIDEO)
        if (title == null && video == null) throw ImportError(ImportProblem.NoTitles)
        val album = column(ALBUM)
        val lengthMs = column(LENGTH_MS)
        val length = if (lengthMs == null) column(LENGTH) else null
        val playlist = column(PLAYLIST)
        val joined = when {
            header.any { it in EXPORTIFY_LENGTH } || "artist uri(s)" in header -> Joined.Escaped
            "artist name(s)" in header -> Joined.Semicolon
            else -> Joined.Guess
        }

        val lists = LinkedHashMap<String, MutableList<WantedSong>>()
        var skipped = 0
        for (row in rows.drop(1)) {
            fun cell(i: Int?): String? = i?.let { row.getOrNull(it) }?.trim()?.take(LONGEST)?.ifEmpty { null }
            val id = cell(video)?.let(::videoId)
            val song = cell(title)
            if (song == null && id == null) {
                skipped++
                continue
            }
            lists.getOrPut(cell(playlist) ?: name) { ArrayList() } += WantedSong(
                title = song.orEmpty(),
                artists = splitArtists(cell(artist), joined),
                album = cell(album),
                duration = cell(lengthMs)?.toDoubleOrNull()?.takeIf { it > 0 }?.let { (it / 1000).roundToInt() } ?: cell(length)?.let(::seconds),
                videoId = id,
            )
        }
        if (lists.isEmpty()) throw ImportError(if (title == null) ImportProblem.NoTitles else ImportProblem.NoSongs)
        return ReadLists(lists.map { (n, songs) -> WantedList(n, songs) }, skipped)
    }

    // How a file puts several artists in one cell.
    enum class Joined { Escaped, Semicolon, Guess }

    // Several artists in one cell.
    fun splitArtists(cell: String?, joined: Joined): List<String> {
        if (cell.isNullOrBlank()) return emptyList()
        val parts = when (joined) {
            Joined.Escaped -> cell.split(Regex("""(?<!\\),""")).map { it.replace("\\,", ",") }
            Joined.Semicolon -> cell.split(';')
            Joined.Guess -> cell.split(',', ';').map { it.trim() }.fold(ArrayList<String>()) { all, piece ->
                // "Tyler, The Creator": a piece that starts so is the end of the name before it.
                if (all.isNotEmpty() && piece.startsWith("The ", ignoreCase = true)) all[all.lastIndex] = all.last() + ", " + piece else all += piece
                all
            }
        }
        return parts.map { it.trim() }.filter { it.isNotEmpty() }
    }

    // "3:25", "1:02:03", "157s", or a number: seconds when it is small, milliseconds when it is not.
    fun seconds(text: String): Int? {
        val t = text.trim().removeSuffix("s").trim()
        if (':' in t) return t.split(':').map { it.trim().toIntOrNull() ?: return null }.fold(0) { sum, part -> sum * 60 + part }.takeIf { it > 0 }
        val n = t.toDoubleOrNull()?.takeIf { it > 0 } ?: return null
        return (if (n >= 10_000) n / 1000 else n).roundToInt()
    }

    private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
    private val VIDEO_LINK = Regex("""(?:youtube\.com/watch\?(?:[^\s#]*&)?v=|youtu\.be/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""")

    // The id in a link to a song on YouTube or YouTube Music, or the id itself.
    fun videoId(text: String): String? = VIDEO_LINK.find(text)?.let { it.groupValues[1] } ?: text.trim().takeIf { VIDEO_ID.matches(it) }

    // A comma, unless the header clearly has something else, as a spreadsheet's CSV may.
    private fun delimiterOf(body: String): Char {
        val line = StringBuilder()
        var quoted = false
        for (c in body) {
            if (c == '"') quoted = !quoted
            if (!quoted && (c == '\n' || c == '\r')) break
            if (!quoted) line.append(c)
        }
        return listOf(',', ';', '\t').maxBy { d -> line.count { it == d } }
    }

    // Rows of cells: one in quotes may have the delimiter, a doubled quote or a line break in it.
    fun rows(text: String, delimiter: Char = ','): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var size = 0
        fun endCell() {
            // More than any list has: a file of nothing but commas or empty lines would fill the memory.
            if (++size > MOST_CELLS) throw ImportError(ImportProblem.TooBig)
            row.add(if (cell.isEmpty()) "" else cell.toString())
            cell.clear()
        }
        fun endRow() {
            endCell()
            rows.add(row)
            row = ArrayList()
            size += ROW
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> {
                    cell.append('"')
                    i++
                }
                c == '"' -> quoted = !quoted
                quoted -> cell.append(c)
                c == delimiter -> endCell()
                c == '\r' && text.getOrNull(i + 1) == '\n' -> Unit
                c == '\r' || c == '\n' -> endRow()
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }

    private fun readUpTo(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1 shl 16)
        while (out.size() < limit) {
            val n = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    // Songs in one file at most, more than anyone's library has.
    const val MOST_SONGS = 200_000

    // A table's cells at most; a row counts for a few more.
    private const val MOST_CELLS = 2_000_000
    private const val ROW = 3

    // Of a cell, a title or a link, no more than this is read.
    const val LONGEST = 2_000
    private const val HEAD = 1024
    private val ENDINGS = listOf(".csv", ".txt", ".tsv", ".m3u", ".m3u8")
}
