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
                        if (r.code == 404) "" else if (r.isSuccessful) json.decodeFromString(Release.serializer(), r.body!!.string()).tag.substringAfterLast('v') else null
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
        // The letter of a small fix counts last: 0.2.0, 0.2.0a, 0.2.0b, 0.2.1.
        fun parts(v: String): List<Int> {
            val s = v.substringBefore('-')
            val n = s.trimEnd { it in 'a'..'z' }.split('.').map { it.toIntOrNull() ?: 0 }
            return List(3) { n.getOrElse(it) { 0 } } + (s.lastOrNull()?.takeIf { it in 'a'..'z' }?.let { it - 'a' + 1 } ?: 0)
        }
        val (x, y) = parts(a) to parts(b)
        return x.zip(y).firstOrNull { (m, n) -> m != n }?.let { (m, n) -> m > n } ?: false
    }
}
