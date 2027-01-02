package io.github.xnick417x.tunr.ui

import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.BuildConfig
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.play.Fetch
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Request

@Serializable
private class Maker(val login: String = "", val name: String = "")

@Serializable
private class Offer(
    val slug: String = "",
    val name: String = "",
    val blurb: String = "",
    val version: Int = 1,
    val official: Boolean = false,
    val downloads: Long = 0,
    val publishedAt: JsonPrimitive? = null,
    val owner: Maker = Maker(),
    val body: JsonObject? = null,
)

@Serializable
private class Offers(val items: List<Offer> = emptyList(), val more: Boolean = false)

// A theme on this phone. Without a body it was in use before themes were downloaded.
@Serializable
private class Kept(val id: String, val name: String, val by: String, val about: String, val version: Int, val body: JsonObject? = null)

// The newest first, only those with a date.
internal fun <T> newestFirst(all: List<T>, out: (T) -> Long?) = all.filter { (out(it) ?: 0) > 0 }.sortedByDescending { out(it) }

// How many came out since they were looked at last. Nothing counts as new before the first look.
internal fun unseen(out: Collection<Long>, seen: Long) = if (seen == 0L) 0 else out.count { it > seen }

// Aeri's theme site. It's asked on the Themes page only, and for a download only when someone taps for one.
object ThemeSite {
    private const val SITE = "https://themes.aerimusic.app"
    private const val OWNER = "Xnick417x"
    private const val MOST = 8L * 1024 * 1024
    private const val FRESH = 10 * 60_000L
    private val ID = Regex("[a-z0-9][a-z0-9-]{0,79}")
    private val VERSION = Regex(" v([1-9][0-9]{0,6})$")
    private val http by lazy { Fetch.http.newBuilder().followRedirects(false).build() }

    private val testing = BuildConfig.APPLICATION_ID.endsWith(".debug")

    private lateinit var dir: File

    // Those kept without their file, so without their own icons. The page's answer has both.
    private val bare = HashSet<String>()
    private var askedAt = 0L
    var offered by mutableStateOf<List<Theme>>(emptyList())
        private set
    val here = mutableStateListOf<Theme>()
    private var counts by mutableStateOf<Map<String, Long>>(emptyMap())
    private var out by mutableStateOf<Map<String, Long>>(emptyMap())
    val busy = mutableStateListOf<String>()

    // Whether the site didn't answer the last time.
    var silent by mutableStateOf(false)
        private set

    // The site's themes, the newest first.
    val newest by derivedStateOf { newestFirst(offered) { out[it.id] }.map { t -> here.find { it.id == t.id } ?: t } }

    // When a theme came out, in milliseconds since 1970.
    fun published(t: Theme) = out[t.id]

    fun fresh() = unseen(newest.mapNotNull(::published), Prefs.themesSeen)

    fun has(t: Theme) = here.any { it.id == t.id }

    // How often a theme was downloaded from the site, once it has answered.
    fun downloads(t: Theme) = counts[t.id]

    // For the tests: a look that comes with Tunr can be put on without a download.
    fun lend(id: String) {
        Themes.made.find { it.id == id && it.version > 0 && !has(it) }?.let {
            bare += id
            here += it
        }
    }

    fun page(id: String) = "$SITE/theme/$id"

    fun newer(t: Theme) = t.version > 0 && (offered.find { it.id == t.id }?.version ?: 0) > t.version

    fun init(files: File) {
        dir = File(files, "themes").apply { mkdirs() }
        // A theme already in use stays, though it was never downloaded.
        val used = Themes.made.find { it.id == Prefs.theme && it.version > 0 }
        if (used != null && !file(used.id).exists()) runCatching { keep(Kept(used.id, used.name, used.by, used.about, used.version)) }.onFailure { Log.w("Tunr", "theme ${used.id} wasn't kept", it) }
        val kept = dir.listFiles().orEmpty().filter { it.extension == "json" }.sortedBy { it.lastModified() }
        here.addAll(kept.mapNotNull { f -> runCatching { json.decodeFromString<Kept>(f.readText()).also { if (it.body == null) bare += it.id }.let(::look) }.onFailure { Log.w("Tunr", "theme ${f.name} can't be read", it) }.getOrNull() })
        if (used != null && !has(used)) here += used
    }

    private fun file(id: String) = File(dir, "$id.json")

    private fun keep(k: Kept) {
        val part = File(dir, "${k.id}.part")
        part.writeText(json.encodeToString(Kept.serializer(), k))
        if (!part.renameTo(file(k.id))) throw IOException("the theme wasn't saved")
    }

    // Tunr's own version of a theme is finer than a converted one, so it goes first.
    private fun look(k: Kept): Theme {
        val made = Themes.made.find { it.id == k.id && it.version > 0 }
        if (made != null && (k.body == null || made.version == k.version)) return if (k.body == null) made else made.copy(icons = ThemePort.icons(k.body))
        return ThemePort.port(k.body ?: throw IOException("no theme inside"), k.id, k.name, k.by, k.about, page(k.id)).copy(version = k.version)
    }

    private fun ask(path: String): String = http.newCall(Request.Builder().url(SITE + path).header("User-Agent", "Tunr").build()).execute().use { r ->
        if (!r.isSuccessful) throw IOException("the theme site answered ${r.code}")
        val s = r.body.source()
        if (s.request(MOST + 1)) throw IOException("too large")
        s.buffer.readUtf8()
    }

    private fun line(s: String, most: Int) = s.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().replace(Regex(" +"), " ").let { if (it.length > most) it.take(most - 1) + "…" else it }

    private fun kept(o: Offer): Kept {
        val creators = (o.body?.get("__creators") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.joinToString(", ")
        val by = creators?.takeIf { o.official && it.isNotEmpty() } ?: o.owner.name.ifBlank { o.owner.login }
        return Kept(o.slug, line(o.name, 60).ifEmpty { o.slug }, line(by, 40), line(o.blurb, 200), o.version, o.body)
    }

    suspend fun look() {
        val now = System.currentTimeMillis()
        if (offered.isNotEmpty() && now - askedAt in 0..FRESH) return
        silent = false
        val found = withContext(Dispatchers.IO) {
            runCatching {
                val all = mutableListOf<Offer>()
                for (n in 0 until 20) {
                    val page = json.decodeFromString<Offers>(ask("/api/themes?sort=popular&page=$n&limit=50"))
                    all += page.items
                    if (!page.more || page.items.isEmpty()) break
                }
                val own = Themes.made.filter { it.version == 0 }.mapTo(HashSet()) { it.id }
                // Someone else's theme can have the name of one that comes with Tunr.
                val many = all.filter { it.downloads >= 0 && (it.slug !in own || it.owner.login == OWNER) }.associate { it.slug to it.downloads }
                all.filter { ID.matches(it.slug) && it.slug !in own && it.body != null }.distinctBy { it.slug }.mapNotNull { o -> runCatching { kept(o).let { k -> look(k).also { t -> if (here.any { it.id == t.id && it.version == t.version && it.id in bare }) keep(k) } } }.getOrNull() }.let { Triple(it, many, all.mapNotNull { o -> o.publishedAt?.longOrNull?.let { at -> o.slug to at } }.toMap()) }
            }.onFailure { Log.w("Tunr", "no answer from the theme site: ${it.javaClass.simpleName}") }.getOrNull()
        }
        found?.first?.filter { it.id in bare }?.forEach { t ->
            val at = here.indexOfFirst { it.id == t.id && it.version == t.version }
            if (at < 0) return@forEach
            here[at] = t
            bare -= t.id
        }
        silent = found == null || found.first.isEmpty()
        if (found == null || found.first.isEmpty()) return
        askedAt = now
        offered = found.first
        counts = found.second
        out = found.third
        if (Prefs.themesSeen == 0L) Prefs.themesSeen = now
    }

    // The one tapped last, which goes on when it's here.
    private var wanted: String? = null

    fun pick(t: Theme) {
        val had = t.version == 0 || has(t)
        wanted = t.id
        if (had) Prefs.theme = t.id
        if (!had || newer(t)) get(t, had)
    }

    // Asking for the file counts for its maker there, unless it's here already. Test builds never count.
    private fun get(t: Theme, again: Boolean) {
        if (t.id in busy || !ID.matches(t.id)) return
        busy += t.id
        act {
            val got = withContext(Dispatchers.IO) {
                runCatching {
                    val body = json.parseToJsonElement(ask("/api/themes/${t.id}/download" + if (again || testing) "?update=1" else "")) as JsonObject
                    val version = (body["source"] as? JsonPrimitive)?.content?.let { VERSION.find(it) }?.groupValues?.get(1)?.toInt() ?: t.version
                    val k = Kept(t.id, t.name, t.by, t.about, version, body)
                    look(k).also { keep(k) }
                }.onFailure { Log.w("Tunr", "theme ${t.id} wasn't downloaded: ${it.message}") }.getOrNull()
            }
            busy -= t.id
            if (got == null) return@act if (again) Unit else Toasts.show(App.text(R.string.themes_failed))
            val at = here.indexOfFirst { it.id == t.id }
            if (at >= 0) here[at] = got else here += got
            if (wanted == t.id) Prefs.theme = t.id
        }
    }

    fun remove(t: Theme) {
        file(t.id).delete()
        if (Prefs.theme == t.id) Prefs.theme = Themes.own.id
        here.removeAll { it.id == t.id }
    }
}
