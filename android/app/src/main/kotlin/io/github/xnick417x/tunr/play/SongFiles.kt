package io.github.xnick417x.tunr.play

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Point
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.OsConstants
import android.webkit.MimeTypeMap
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.engine.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

// The downloaded songs in Android's Files app, to open, copy or delete. Nothing else is shown.
class SongFiles : DocumentsProvider() {
    private val root get() = context!!.filesDir.resolve("downloads")
    private val reader by lazy { Handler(HandlerThread("song files").apply { start() }.looper) }
    private val kinds = ConcurrentHashMap<String, Kind>()

    private class Kind(val end: String, val mime: String, val size: Long)

    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(projection ?: ROOT).apply {
        newRow().add(Root.COLUMN_ROOT_ID, TOP)
            .add(Root.COLUMN_DOCUMENT_ID, TOP)
            .add(Root.COLUMN_TITLE, context!!.getString(R.string.app_name))
            .add(Root.COLUMN_SUMMARY, context!!.getString(R.string.settings_downloads))
            .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
            .add(Root.COLUMN_MIME_TYPES, "audio/*")
            .add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY or Root.FLAG_SUPPORTS_IS_CHILD)
    }

    override fun queryDocument(id: String, projection: Array<out String>?): Cursor = MatrixCursor(projection ?: DOCUMENT).apply {
        if (id == TOP) {
            newRow().add(Document.COLUMN_DOCUMENT_ID, TOP)
                .add(Document.COLUMN_DISPLAY_NAME, context!!.getString(R.string.app_name))
                .add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
                .add(Document.COLUMN_FLAGS, 0)
        } else {
            add(find(id))
        }
    }

    override fun queryChildDocuments(parent: String, projection: Array<out String>?, order: String?): Cursor {
        if (parent != TOP) throw FileNotFoundException(parent)
        return MatrixCursor(projection ?: DOCUMENT).apply {
            // One that is removed meanwhile is just left out.
            root.list().orEmpty().forEach { runCatching { add(find(it)) } }
            setNotificationUri(context!!.contentResolver, listed(context!!))
        }
    }

    override fun isChildDocument(parent: String, id: String) = parent == TOP && id != TOP && ID.matches(id)

    override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("read only")
        val song = Joined(pieces(find(id)))
        val storage = context!!.getSystemService(StorageManager::class.java)
        return storage.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, object : ProxyFileDescriptorCallback() {
            override fun onGetSize() = song.size

            override fun onRead(offset: Long, size: Int, data: ByteArray) = try {
                song.read(offset, data, size)
            } catch (e: IOException) {
                throw ErrnoException("read", OsConstants.EIO, e)
            }

            override fun onRelease() = song.close()
        }, reader)
    }

    override fun openDocumentThumbnail(id: String, hint: Point?, signal: CancellationSignal?): AssetFileDescriptor {
        val cover = folder(id).resolve("cover.jpg")
        return AssetFileDescriptor(ParcelFileDescriptor.open(cover, ParcelFileDescriptor.MODE_READ_ONLY), 0, AssetFileDescriptor.UNKNOWN_LENGTH)
    }

    override fun deleteDocument(id: String) {
        find(id)
        // On the main thread, which gets to this only once the app has started.
        runBlocking(Dispatchers.Main) { Downloads.remove(listOf(id)) }
        revokeDocumentPermission(id)
    }

    // An id comes from outside, so it never gets to name another folder.
    private fun folder(id: String) = if (ID.matches(id)) root.resolve(id) else throw FileNotFoundException(id)

    private fun find(id: String): Saved = runCatching { json.decodeFromString(Saved.serializer(), folder(id).resolve("song.json").readText()) }
        .getOrNull()?.takeIf { it.stream != null && it.track.id == id } ?: throw FileNotFoundException(id)

    private fun files(s: Saved): List<File> {
        val dir = folder(s.track.id)
        return if (s.stream!!.segments.isEmpty()) listOf(dir.resolve("audio")) else s.stream.segments.indices.map { dir.resolve("$it.aac") }
    }

    // With its cover inside, wherever it's copied to. An .opus has it already, a .webm can't.
    private fun pieces(s: Saved): List<Piece> {
        val files = files(s)
        val cover = runCatching { CoverTag.picture(folder(s.track.id).resolve("cover.jpg")) }.getOrNull()
        if (s.stream!!.segments.isNotEmpty()) return listOfNotNull(cover?.let { Piece(CoverTag.id3(it)) }) + files.map { Piece(it, CoverTag.id3Length(it)) }
        val made = if (cover == null || webm(files[0]) || ogg(files[0])) null else runCatching { CoverTag.m4a(files[0], cover) }.getOrNull()
        return made ?: listOf(Piece(files[0]))
    }

    private fun MatrixCursor.add(s: Saved) {
        val kind = kinds.getOrPut("${s.track.id}/${s.at}") {
            val size = Joined(pieces(s)).size
            when {
                s.stream!!.segments.isNotEmpty() -> Kind("aac", "audio/aac", size)
                ogg(files(s)[0]) -> Kind("opus", MimeTypeMap.getSingleton().getMimeTypeFromExtension("opus") ?: "audio/ogg", size)
                webm(files(s)[0]) -> Kind("webm", "audio/webm", size)
                s.stream.codec == "FLAC" -> Kind("flac", "audio/flac", size)
                s.stream.codec == "MP3" -> Kind("mp3", "audio/mpeg", size)
                s.stream.codec == "WAV" -> Kind("wav", "audio/x-wav", size)
                else -> Kind("m4a", "audio/mp4", size)
            }
        }
        val cover = if (folder(s.track.id).resolve("cover.jpg").exists()) Document.FLAG_SUPPORTS_THUMBNAIL else 0
        newRow().add(Document.COLUMN_DOCUMENT_ID, s.track.id)
            .add(Document.COLUMN_DISPLAY_NAME, fileName(s.track, kind.end))
            .add(Document.COLUMN_MIME_TYPE, kind.mime)
            .add(Document.COLUMN_SIZE, kind.size)
            .add(Document.COLUMN_LAST_MODIFIED, s.at)
            .add(Document.COLUMN_FLAGS, Document.FLAG_SUPPORTS_DELETE or cover)
    }

    companion object {
        private const val TOP = "downloads"
        private val ID = Regex("[A-Za-z0-9_-]{6,20}")
        private val ROOT = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_ICON, Root.COLUMN_MIME_TYPES, Root.COLUMN_FLAGS)
        private val DOCUMENT = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)

        private fun listed(context: Context): Uri = DocumentsContract.buildChildDocumentsUri("${context.packageName}.files", TOP)

        // An open Files app shows a new or removed song at once.
        fun changed(context: Context) = context.contentResolver.notifyChange(listed(context), null)

        fun fileName(t: Track, end: String): String {
            val name = listOf(t.artist, t.title).filter { it.isNotBlank() }.joinToString(" - ")
            var short = name.replace(Regex("[/\\\\:*?\"<>|\\p{Cntrl}]"), "_").trim()
            // A name holds 255 bytes at most, and some letters take four.
            while (short.encodeToByteArray().size > 200) short = short.dropLast(if (short.last().isLowSurrogate()) 2 else 1)
            return short.ifEmpty { t.id } + ".$end"
        }
    }
}

private fun starts(file: File) = file.inputStream().use { f -> ByteArray(4).also { f.read(it) } }

fun webm(file: File) = starts(file).contentEquals(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()))

fun ogg(file: File) = starts(file).decodeToString() == "OggS"

// A song's saved pieces as one file, without the tag that YouTube puts before each.
class Joined(private val pieces: List<Piece>) {
    private val starts = pieces.runningFold(0L) { at, p -> at + p.size }
    private var open: RandomAccessFile? = null
    private var which = -1

    val size get() = starts.last()

    fun read(from: Long, into: ByteArray, count: Int): Int {
        var done = 0
        while (done < count && from + done < size) {
            val at = from + done
            val i = pieces.indices.last { starts[it] <= at }
            val p = pieces[i]
            val want = minOf((count - done).toLong(), starts[i + 1] - at).toInt()
            if (p.bytes != null) {
                p.bytes.copyInto(into, done, (at - starts[i]).toInt(), (at - starts[i]).toInt() + want)
                done += want
                continue
            }
            if (i != which) {
                close()
                open = RandomAccessFile(p.file!!, "r")
                which = i
            }
            open!!.seek(p.from + at - starts[i])
            val n = open!!.read(into, done, want)
            if (n <= 0) throw IOException("${p.file!!.name} got shorter")
            done += n
        }
        return done
    }

    fun close() {
        open?.close()
        open = null
        which = -1
    }
}

// Some bytes, or a stretch of a file.
class Piece private constructor(val bytes: ByteArray?, val file: File?, val from: Long, val size: Long) {
    constructor(bytes: ByteArray) : this(bytes, null, 0, bytes.size.toLong())
    constructor(file: File, from: Long = 0, to: Long = file.length()) : this(null, file, from, to - from)
}
