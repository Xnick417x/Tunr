package io.github.xnick417x.tunr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.play.Downloads
import kotlin.concurrent.thread

// Reads the downloads as the Files app would, for tests; only adb may call it, in a debug build.
class FilesCheck : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val hold = goAsync()
        thread {
            fun say(s: String) = Log.i("TunrFiles", s)
            fun tried(what: String, act: () -> Any?) = say("$what: " + runCatching { act() }.getOrElse { it.javaClass.simpleName })
            val of = "${app.packageName}.files"
            val get = app.contentResolver
            fun rows(uri: Uri) = get.query(uri, null, null, null, null)!!.use { c -> generateSequence { if (c.moveToNext()) (0 until c.columnCount).associate { c.getColumnName(it) to c.getString(it) } else null }.toList() }
            fun doc(id: String) = DocumentsContract.buildDocumentUri(of, id)
            intent.getStringExtra("get")?.let { id -> Downloads.add(listOf(Track(id, "Files check", listOf(Link("Tunr")), thumbs = listOf(Thumb("https://i.ytimg.com/vi/$id/hqdefault.jpg", 480, 360))))) }
            intent.getStringExtra("delete")?.let { id -> tried("delete $id") { DocumentsContract.deleteDocument(get, doc(id)) } }
            tried("root") { rows(DocumentsContract.buildRootsUri(of)) }
            val out = app.cacheDir.resolve("files-check").apply { deleteRecursively(); mkdirs() }
            rows(DocumentsContract.buildChildDocumentsUri(of, "downloads")).forEach { r ->
                val id = r["document_id"]!!
                say("song $id | ${r["_display_name"]} | ${r["mime_type"]} | ${r["_size"]} | ${r["flags"]}")
                tried("read $id") { get.openInputStream(doc(id))!!.use { from -> out.resolve(id).outputStream().use { from.copyTo(it) } } }
                tried("cover $id") { DocumentsContract.getDocumentThumbnail(get, doc(id), android.graphics.Point(200, 200), null)?.width }
            }
            for (id in listOf("../../shared_prefs", "..", "../downloads", "downloads/x", "nothere1234")) tried("outside $id") { rows(doc(id)) }
            tried("write") { get.openOutputStream(doc(rows(DocumentsContract.buildChildDocumentsUri(of, "downloads")).first()["document_id"]!!), "w") }
            say("done")
            hold.finish()
        }
    }
}
