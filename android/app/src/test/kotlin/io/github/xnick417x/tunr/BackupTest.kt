package io.github.xnick417x.tunr

import android.content.SharedPreferences
import io.github.xnick417x.tunr.data.BackupError
import io.github.xnick417x.tunr.data.Backups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private class Kept(val now: MutableMap<String, Any?>) : SharedPreferences {
    override fun getAll() = now
    override fun getString(k: String, d: String?) = now[k] as String? ?: d
    override fun getStringSet(k: String, d: MutableSet<String>?) = d
    override fun getInt(k: String, d: Int) = now[k] as Int? ?: d
    override fun getLong(k: String, d: Long) = now[k] as Long? ?: d
    override fun getFloat(k: String, d: Float) = now[k] as Float? ?: d
    override fun getBoolean(k: String, d: Boolean) = now[k] as Boolean? ?: d
    override fun contains(k: String) = k in now
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    override fun edit() = object : SharedPreferences.Editor {
        private val new = LinkedHashMap<String, Any?>()
        private var gone = false
        override fun putString(k: String, v: String?) = also { new[k] = v }
        override fun putStringSet(k: String, v: MutableSet<String>?) = also { new[k] = v }
        override fun putInt(k: String, v: Int) = also { new[k] = v }
        override fun putLong(k: String, v: Long) = also { new[k] = v }
        override fun putFloat(k: String, v: Float) = also { new[k] = v }
        override fun putBoolean(k: String, v: Boolean) = also { new[k] = v }
        override fun remove(k: String) = also { new[k] = null }
        override fun clear() = also { gone = true }
        override fun apply() {
            commit()
        }

        override fun commit(): Boolean {
            if (gone) now.clear()
            now.putAll(new)
            return true
        }
    }
}

class BackupTest {
    @get:Rule
    val folder = TemporaryFolder()

    private inner class Phone(name: String, settings: Map<String, Any?>) {
        val files: File = folder.newFolder("$name-files")
        val kept: File = folder.newFolder("$name-kept")
        val prefs = mapOf("settings" to Kept(settings.toMutableMap()), "lyrics" to Kept(mutableMapOf()))
        val backups = Backups(files, kept) { prefs.getValue(it) }

        fun put(name: String, text: String) = File(files, name).apply { parentFile!!.mkdirs() }.writeText(text)

        fun get(name: String) = File(files, name).takeIf { it.isFile }?.readText()
    }

    private fun zip(vararg files: Pair<String, String>) = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.encodeToByteArray()); z.closeEntry() } } }.toByteArray()

    @Test
    fun `a backup brings everything to another phone but who is signed in`() {
        val old = Phone("old", mapOf("theme" to "ruby", "speed" to 1.25f, "cacheMb" to 512, "autoplay" to false, "updatesAt" to 5L, "signedIn" to true, "accountName" to "Somebody"))
        old.prefs.getValue("lyrics").now["shift a"] = 300
        old.put("local/likes.json", """[{"id":"a","title":"A"}]""")
        old.put("themes/ruby.json", "{}")
        old.put("local/secret.json", "{}")
        val zip = ByteArrayOutputStream().also(old.backups::save).toByteArray()
        assertFalse(String(zip, Charsets.ISO_8859_1).contains("secret.json"))

        val new = Phone("new", mapOf("theme" to "tunr", "crossfade" to 6, "signedIn" to false))
        new.put("local/likes.json", "[]")
        new.put("local/history.json", """[{"id":"b","title":"B"}]""")
        assertEquals(1, new.backups.open(ByteArrayInputStream(zip)).likes)
        // Only looked at so far.
        assertFalse(new.backups.apply())
        assertEquals("[]", new.get("local/likes.json"))

        new.backups.open(ByteArrayInputStream(zip))
        new.backups.restore()
        assertTrue(new.backups.apply())
        assertEquals(mapOf("theme" to "ruby", "speed" to 1.25f, "cacheMb" to 512, "autoplay" to false, "signedIn" to false), new.prefs.getValue("settings").now)
        assertEquals(300, new.prefs.getValue("lyrics").now["shift a"])
        assertTrue(new.get("local/likes.json")!!.contains("\"a\""))
        assertEquals(null, new.get("local/history.json"))
        assertFalse(new.backups.apply())

        assertTrue(new.backups.undoable)
        new.backups.undo()
        assertTrue(new.backups.apply())
        assertEquals(mapOf("theme" to "tunr", "crossfade" to 6, "signedIn" to false), new.prefs.getValue("settings").now)
        assertEquals("[]", new.get("local/likes.json"))
        assertTrue(new.get("local/history.json")!!.contains("\"b\""))
        assertFalse(new.backups.undoable)
    }

    @Test
    fun `what isn't a backup changes nothing and leads nowhere else`() {
        val p = Phone("p", mapOf("theme" to "tunr"))
        val info = "backup.json" to """{"app":"Tunr","format":1,"version":"1","made":1}"""
        val bad = listOf(
            "text".encodeToByteArray(), zip("a.txt" to "a"), zip("backup.json" to """{"app":"Aeri"}"""),
            zip(info, "local/likes.json" to "[{"), zip("backup.json" to """{"app":"Tunr","format":2}"""),
        )
        bad.forEachIndexed { i, b -> assertEquals(i == 4, runCatching { p.backups.open(ByteArrayInputStream(b)) }.exceptionOrNull().let { (it as BackupError).newer }) }
        p.backups.open(ByteArrayInputStream(zip(info, "../out.json" to "{}", "local/../../out.json" to "{}", "engine/session.json" to "{}")))
        p.backups.restore()
        assertTrue(p.backups.apply())
        assertFalse(folder.root.walk().any { it.name == "out.json" || it.name == "session.json" })
    }
}
