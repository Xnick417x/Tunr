package io.github.xnick417x.tunr

import android.util.Log
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.play.Fetch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.Request

@Serializable
private data class Release(@SerialName("tag_name") val tag: String)

// Asks GitHub once a day for the newest release, and only tells about it.
object Updates {
    const val PAGE = "https://github.com/Xnick417x/Tunr/releases/latest"
    private const val ASK = "https://api.github.com/repos/Xnick417x/Tunr/releases/latest"
    private const val DAY = 24 * 60 * 60_000L

    val ready get() = Prefs.newest.takeIf { newer(it, BuildConfig.VERSION_NAME) }

    // The version to tell about now, once for each.
    suspend fun look(): String? {
        if (!Prefs.checkUpdates) return null
        val now = System.currentTimeMillis()
        if (now - Prefs.updatesAt !in 0..DAY) {
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    Fetch.http.newCall(Request.Builder().url(ASK).header("User-Agent", "Tunr").build()).execute().use { r ->
                        // Nothing is released yet when there's no such page.
                        if (r.code == 404) "" else if (r.isSuccessful) json.decodeFromString(Release.serializer(), r.body!!.string()).tag.removePrefix("v") else null
                    }
                }.onFailure { Log.w("Tunr", "no answer about updates: ${it.javaClass.simpleName}") }.getOrNull()
            }
            if (found != null) {
                Prefs.updatesAt = now
                Prefs.newest = found
            }
        }
        val v = ready?.takeIf { it != Prefs.toldUpdate } ?: return null
        Prefs.toldUpdate = v
        return v
    }

    fun newer(a: String, b: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val (x, y) = parts(a) to parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }
}
