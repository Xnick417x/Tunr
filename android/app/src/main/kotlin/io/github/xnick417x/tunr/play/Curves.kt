package io.github.xnick417x.tunr.play

import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.engine.json
import java.io.File
import java.io.IOException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.Request

// An equalizer setting under a name of the listener's own.
@Serializable
data class Preset(val name: String, val gains: List<Float>)

data class Headphones(val name: String, val path: String, val by: String)

// AutoEq's curves for some 8,800 headphones, as Aeri has them. Nothing is loaded before their page is opened.
object Curves {
    private const val BASE = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/"
    private const val MONTH = 30L * 24 * 60 * 60 * 1000
    private const val RATE = 48_000.0
    private val LINE = Regex("""^- \[(.+)]\(\./(.+)\) by (.+)$""")
    private val FILTER = Regex("""^Filter\s*\d*:\s*ON\s+PK\s+Fc\s+([\d.]+)\s*Hz\s+Gain\s+(-?[\d.]+)\s*dB\s+Q\s+([\d.]+)""")

    val saved get() = runCatching { json.decodeFromString<List<Preset>>(Prefs.presets) }.getOrDefault(emptyList())

    fun keep(p: Preset) {
        Prefs.presets = json.encodeToString(listOf(p) + saved.filter { it.name != p.name })
    }

    fun drop(p: Preset) {
        Prefs.presets = json.encodeToString(saved - p)
    }

    fun list(index: String) = index.lineSequence().mapNotNull { l -> LINE.find(l.trim())?.destructured?.let { (name, path, by) -> Headphones(name, path, by) } }.toList()

    private fun plain(s: String) = s.lowercase().filter(Char::isLetterOrDigit)

    // Those with every word in their name, the ones that begin with it first.
    fun find(all: List<Headphones>, asked: String): List<Headphones> {
        val words = asked.split(' ', '-', '_').map(::plain).filter { it.isNotEmpty() }
        val start = words.joinToString("")
        return all.map { it to plain(it.name) }.filter { (_, n) -> words.all { it in n } }.sortedBy { (_, n) -> if (n == start) 0 else if (n.startsWith(start)) 1 else 2 }.take(80).map { it.first }
    }

    // Where the bands go for a curve's file. Its filters overlap, so what they make together is read off at each band.
    fun gains(file: String): List<Float>? {
        val filters = file.lineSequence().mapNotNull { l ->
            val (hz, db, q) = FILTER.find(l.trim())?.destructured ?: return@mapNotNull null
            val a = 10.0.pow(db.toDouble() / 40)
            val w = 2 * PI * hz.toDouble() / RATE
            val alpha = sin(w) / (2 * q.toDouble())
            val a0 = 1 + alpha / a
            EqMath.Coefs((1 + alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha / a) / a0)
        }.toList()
        if (filters.isEmpty()) return null
        return BANDS.map { f ->
            val p = sin(PI * f / RATE).let { 4 * it * it }
            ((filters.sumOf { 10 * log10(it.power(p)) } * 10).roundToInt() / 10f).coerceIn(-MAX_DB, MAX_DB)
        }
    }

    // Null when it can't be loaded.
    suspend fun all(): List<Headphones>? = withContext(Dispatchers.IO) { load("INDEX.md", "index")?.let(::list)?.takeIf { it.isNotEmpty() } }

    suspend fun of(h: Headphones): List<Float>? = withContext(Dispatchers.IO) {
        load("${h.path}/${h.path.substringAfterLast('/')}%20FixedBandEQ.txt", Integer.toHexString(h.path.hashCode()))?.let(::gains)
    }

    private fun load(path: String, name: String): String? {
        val file = File(App.folder("curves"), name)
        val old = runCatching { file.readText() }.getOrNull()?.takeIf { it.isNotEmpty() }
        if (old != null && System.currentTimeMillis() - file.lastModified() < MONTH) return old
        return try {
            Fetch.http.newCall(Request.Builder().url(BASE + path).build()).execute().use { r ->
                if (!r.isSuccessful) old else r.body.string().also {
                    file.parentFile?.mkdirs()
                    file.writeText(it)
                }
            }
        } catch (e: IOException) {
            old
        }
    }
}
