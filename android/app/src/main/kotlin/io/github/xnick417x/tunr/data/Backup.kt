package io.github.xnick417x.tunr.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import io.github.xnick417x.tunr.BuildConfig
import io.github.xnick417x.tunr.engine.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class BackupInfo(val app: String = "", val format: Int = 0, val version: String = "", val made: Long = 0)

// What a picked backup holds, to look at before it replaces anything.
class FoundBackup(val info: BackupInfo, val likes: Int, val played: Int)

class BackupError(val newer: Boolean = false) : IOException("not a backup")

// One zip with everything Tunr keeps by itself, but no sign-in: those can only be read on the phone they were made on.
class Backups(private val files: File, private val kept: File, private val prefs: (String) -> SharedPreferences) {
    constructor(c: Context) : this(c.filesDir, c.noBackupFilesDir, { c.getSharedPreferences(it, Context.MODE_PRIVATE) })

    private val asked get() = File(kept, "restore")
    private val before get() = File(kept, "before-restore.zip")

    val undoable get() = before.isFile

    private fun place(name: String): File? = when {
        LOCAL.matches(name) || THEME.matches(name) -> File(files, name)
        LYRIC.matches(name) || name == "sounds.json" -> File(kept, name)
        else -> null
    }

    private fun mine(): List<Pair<String, File>> = listOf("local" to files, "themes" to files, "own-lyrics" to kept, "held-lyrics" to kept).flatMap { (dir, root) -> File(root, dir).listFiles().orEmpty().map { "$dir/${it.name}" to it } }
        .plus("sounds.json" to File(kept, "sounds.json")).filter { (name, f) -> f.isFile && place(name) != null }

    fun save(to: OutputStream) = ZipOutputStream(to).use { zip ->
        fun put(name: String, bytes: ByteArray) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
        put(INFO, json.encodeToString(BackupInfo.serializer(), BackupInfo("Tunr", FORMAT, BuildConfig.VERSION_NAME, System.currentTimeMillis())).encodeToByteArray())
        for (p in PREFS) put("prefs/$p.json", written(prefs(p).all.filterKeys { it !in PRIVATE }).toString().encodeToByteArray())
        for ((name, f) in mine()) put(name, f.readBytes())
    }

    // Unpacks a backup beside the app's own files and reads all of it, so nothing broken is ever put in place.
    fun open(from: InputStream): FoundBackup {
        drop()
        val dir = asked.apply { mkdirs() }
        try {
            var left = MOST
            ZipInputStream(from).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.name != INFO && e.name !in PREFS.map { "prefs/$it.json" } && place(e.name) == null) continue
                    val f = File(dir, e.name).apply { parentFile?.mkdirs() }
                    f.outputStream().use { out ->
                        val part = ByteArray(1 shl 16)
                        while (true) {
                            val n = zip.read(part)
                            if (n < 0) break
                            left -= n
                            if (left < 0) throw BackupError()
                            out.write(part, 0, n)
                        }
                    }
                }
            }
            val info = File(dir, INFO).takeIf { it.isFile }?.let { json.decodeFromString(BackupInfo.serializer(), it.readText()) }
            if (info?.app != "Tunr") throw BackupError()
            if (info.format > FORMAT) throw BackupError(newer = true)
            dir.walk().filter { it.isFile && it.extension == "json" }.forEach { json.parseToJsonElement(it.readText()) }
            fun count(name: String) = File(dir, "local/$name.json").takeIf { it.isFile }?.let { json.parseToJsonElement(it.readText()).jsonArray.size } ?: 0
            return FoundBackup(info, count("likes"), count("history"))
        } catch (e: Exception) {
            drop()
            throw e as? BackupError ?: BackupError()
        }
    }

    fun drop() {
        asked.deleteRecursively()
    }

    // The app has to start again after this: "apply" does the rest before anything is read.
    fun restore() {
        val part = File(kept, "before-restore.part")
        part.outputStream().use(::save)
        if (!part.renameTo(before)) throw IOException("the copy to go back to wasn't kept")
        File(asked, READY).writeText("1")
    }

    fun undo() {
        before.inputStream().use(::open)
        File(asked, READY).writeText("0")
    }

    // Cut off halfway, it's done again at the next start.
    fun apply(): Boolean {
        val ready = File(asked, READY)
        if (!ready.isFile) return false
        try {
            for (p in PREFS) {
                val f = File(asked, "prefs/$p.json")
                if (!f.isFile) continue
                val store = prefs(p)
                val own = store.all.filterKeys { it in PRIVATE }
                store.edit().clear().also { e -> put(e, own + read(json.parseToJsonElement(f.readText()) as JsonObject)) }.commit()
            }
            mine().forEach { (_, f) -> f.delete() }
            asked.walk().filter { it.isFile }.forEach { f -> place(f.relativeTo(asked).path)?.let { to -> f.copyTo(to.apply { parentFile?.mkdirs() }, overwrite = true) } }
            if (ready.readText() == "0") before.delete()
        } catch (e: Exception) {
            Log.w("Tunr", "the backup wasn't put in place", e)
            return false
        }
        drop()
        return true
    }

    companion object {
        const val FORMAT = 1
        private const val INFO = "backup.json"
        private const val READY = "ready"
        private const val MOST = 64L shl 20
        private val PREFS = listOf("settings", "lyrics")
        private val LOCAL = Regex("local/(history|searches|likes|places|queue|hidden|recognized)\\.json|local/plays\\.jsonl")
        private val THEME = Regex("themes/[a-z0-9][a-z0-9-]{0,79}\\.json")
        private val LYRIC = Regex("(own|held)-lyrics/[A-Za-z0-9_-]{1,64}\\.json")

        // About this phone and who is signed in on it, which a backup neither takes along nor changes.
        val PRIVATE = setOf("signedIn", "accountName", "accountPhoto", "premium", "fixes", "fixesAt", "updatesAt", "newest", "toldUpdate", "lastFmTrouble", "listenBrainzTrouble", "toldTrouble", "themesSeen")

        // Each value with its kind, as a setting of another kind closes the app when it's read.
        fun written(all: Map<String, *>) = JsonObject(all.mapNotNull { (k, v) ->
            when (v) {
                is Boolean -> k to pair("b", JsonPrimitive(v))
                is Int -> k to pair("i", JsonPrimitive(v))
                is Long -> k to pair("l", JsonPrimitive(v))
                is Float -> k to pair("f", JsonPrimitive(v))
                is String -> k to pair("s", JsonPrimitive(v))
                else -> null
            }
        }.toMap())

        private fun pair(kind: String, v: JsonElement) = JsonObject(mapOf(kind to v))

        fun read(o: JsonObject): Map<String, Any> = o.mapNotNull { (k, v) ->
            val (kind, x) = (v as? JsonObject)?.entries?.firstOrNull() ?: return@mapNotNull null
            val p = x as? JsonPrimitive ?: return@mapNotNull null
            val value: Any? = when (kind) {
                "b" -> p.booleanOrNull
                "i" -> p.intOrNull
                "l" -> p.longOrNull
                "f" -> p.floatOrNull
                "s" -> p.contentOrNull
                else -> null
            }
            if (value == null || k in PRIVATE) null else k to value
        }.toMap()

        private fun put(e: SharedPreferences.Editor, all: Map<String, *>) = all.forEach { (k, v) ->
            when (v) {
                is Boolean -> e.putBoolean(k, v)
                is Int -> e.putInt(k, v)
                is Long -> e.putLong(k, v)
                is Float -> e.putFloat(k, v)
                is String -> e.putString(k, v)
            }
        }
    }
}
