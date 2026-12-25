package io.github.xnick417x.tunr

import android.util.Log
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.play.Fetch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import okhttp3.Request
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

// The newest has the highest serial; versions from "below" on have it built in.
@Serializable
data class Fix(val serial: Int, val below: Int = 0, val clients: JsonArray = JsonArray(emptyList()))

// Small signed settings from Tunr's GitHub that keep songs playing when YouTube changes. Never code.
object Fixes {
    private const val URL = "https://raw.githubusercontent.com/Xnick417x/Tunr/settings/fixes.txt"
    private const val HOUR = 60 * 60_000L
    const val KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE1edE8ALx4QAoyNcwYJBqN/JM9P8Hu2UOqGSWKukMEHyq0qzNBuuNfsmZmWchVFwQGlAnP4q4qJG15nrIWxC7Qg=="
    private val one = Mutex()

    // The signature is the first line, and covers the rest.
    fun read(text: String, key: String = KEY): Fix? = runCatching {
        val (signature, said) = text.trim().split('\n', limit = 2)
        val public = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(key)))
        val check = Signature.getInstance("SHA256withECDSA").apply { initVerify(public); update(said.encodeToByteArray()) }
        if (check.verify(Base64.getDecoder().decode(signature.trim()))) json.decodeFromString(Fix.serializer(), said) else null
    }.getOrNull()

    suspend fun start() {
        read(Prefs.fixes)?.let { apply(it) }
    }

    private suspend fun apply(f: Fix) {
        Engine.call("settings", "clients" to if (BuildConfig.VERSION_CODE < f.below) f.clients else JsonArray(emptyList()))
    }

    // Once a day, or each hour while songs fail. True when something new came.
    suspend fun look(failing: Boolean = false): Boolean = one.withLock {
        if (!Prefs.checkUpdates) return false
        val now = System.currentTimeMillis()
        if (now - Prefs.fixesAt in 0..(if (failing) HOUR else 24 * HOUR)) return false
        val text = withContext(Dispatchers.IO) {
            runCatching {
                Fetch.http.newCall(Request.Builder().url(URL).header("User-Agent", "Tunr").build()).execute().use { r ->
                    if (r.isSuccessful) r.peekBody(64 * 1024).string() else null
                }
            }.getOrNull()
        } ?: return false
        Prefs.fixesAt = now
        val new = read(text) ?: return false.also { Log.w("Tunr", "the fixes aren't signed by Tunr") }
        if (new.serial <= (read(Prefs.fixes)?.serial ?: 0)) return false
        Prefs.fixes = text
        apply(new)
        Log.i("Tunr", "took in fixes ${new.serial}")
        true
    }
}
