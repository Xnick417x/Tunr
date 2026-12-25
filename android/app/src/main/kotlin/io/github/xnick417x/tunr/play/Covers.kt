package io.github.xnick417x.tunr.play

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest

// Hands covers to a car's screen, which only takes pictures from an app and not from the web.
class Covers : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val name = uri.lastPathSegment.orEmpty()
        val url = known[name]
        if (mode != "r" || url == null) throw FileNotFoundException()
        val kept = context!!.cacheDir.resolve("car").apply { mkdirs() }.resolve(name)
        if (!kept.exists()) {
            val part = File.createTempFile("cover", null, kept.parentFile)
            try {
                Fetch.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) throw FileNotFoundException()
                    part.outputStream().use { r.body!!.byteStream().copyTo(it) }
                }
                part.renameTo(kept)
            } finally {
                part.delete()
            }
        }
        return ParcelFileDescriptor.open(kept, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        // Only covers the app itself gave out can be asked for.
        private val known = object : LinkedHashMap<String, String>() {
            override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>) = size > 2_000
        }.let { java.util.Collections.synchronizedMap(it) }

        fun of(context: Context, url: String?): Uri? {
            url ?: return null
            val name = MessageDigest.getInstance("SHA-256").digest(url.encodeToByteArray()).take(16).joinToString("") { "%02x".format(it) }
            known[name] = url
            return Uri.Builder().scheme("content").authority("${context.packageName}.covers").appendPath(name).build()
        }

        fun trim(context: Context) {
            val all = context.cacheDir.resolve("car").listFiles().orEmpty().sortedByDescending { it.lastModified() }
            all.drop(300).forEach { it.delete() }
        }
    }
}
