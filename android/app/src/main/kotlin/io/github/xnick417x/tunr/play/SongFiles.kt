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
        val files = files(find(id))
        if (files.size == 1) return ParcelFileDescriptor.open(files[0], ParcelFileDescriptor.MODE_READ_ONLY)
        val song = Joined(files)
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

    private fun MatrixCursor.add(s: Saved) {
        val kind = kinds.getOrPut("${s.track.id}/${s.at}") {
            val files = files(s)
            when {
                files.size > 1 -> Kind("aac", "audio/aac", Joined(files).size)
                webm(files[0]) -> Kind("webm", "audio/webm", files[0].length())
                else -> Kind("m4a", "audio/mp4", files[0].length())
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

    private fun webm(file: File) = file.inputStream().use { f -> ByteArray(4).also { f.read(it) } }.contentEquals(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()))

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

// A song's saved pieces as one file, without the tag that YouTube puts before each.
class Joined(private val files: List<File>) {
    private val skips = files.map(::tag)
    private val starts = files.indices.runningFold(0L) { at, i -> at + files[i].length() - skips[i] }
    private var open: RandomAccessFile? = null
    private var which = -1

    val size get() = starts.last()

    fun read(from: Long, into: ByteArray, count: Int): Int {
        var done = 0
        while (done < count && from + done < size) {
            val at = from + done
            val i = files.indices.last { starts[it] <= at }
            if (i != which) {
                close()
                open = RandomAccessFile(files[i], "r")
                which = i
            }
            open!!.seek(skips[i] + at - starts[i])
            val n = open!!.read(into, done, minOf((count - done).toLong(), starts[i + 1] - at).toInt())
            if (n <= 0) throw IOException("${files[i].name} got shorter")
            done += n
        }
        return done
    }

    fun close() {
        open?.close()
        open = null
        which = -1
    }

    // How long the ID3 tag in front of a piece is, 0 without one.
    private fun tag(file: File): Long {
        val b = ByteArray(10)
        if (file.inputStream().use { it.read(b) } < 10 || b.decodeToString(0, 3) != "ID3") return 0
        return (10L + (6..9).fold(0) { n, i -> (n shl 7) or (b[i].toInt() and 0x7F) }).coerceAtMost(file.length())
    }
}
