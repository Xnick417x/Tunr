// Copyright (C) 2026 InterTune (github.com/ItzSkyeYT/InterTune), GPL-3.0. Changed for Aeri, then for Tunr.

package io.github.xnick417x.tunr.recognize

import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.str
import io.github.xnick417x.tunr.transfer.await
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.UUID

// What Shazam named: the song's title, and its artists in one line.
data class Heard(val title: String, val artist: String)

// Why listening came to nothing.
enum class Trouble {
    // The microphone could not be opened, or went away.
    Microphone,

    // The microphone gives no sound at all: it is switched off for every app.
    Silent,

    // What it heard is too quiet to tell a song by.
    TooQuiet,
    Offline,

    // Shazam did not answer, or not with anything that could be read.
    NoAnswer,

    // Shazam is to be left alone for a while.
    Resting,
}

// Shazam could not be asked.
class ShazamFailed(val trouble: Trouble, cause: Throwable? = null) : IOException(trouble.name, cause)

// Asks Shazam what a fingerprint is of, the way its Android app does: there is no public way.
class Shazam(private val http: OkHttpClient) {
    private val rest = ShazamRest()

    // How long until it may be asked again, in ms; 0 when it may be now.
    fun restMs(): Long = rest.left(now())

    // The song print is of; null when Shazam knows none like it.
    suspend fun identify(print: Fingerprint): Heard? {
        if (restMs() > 0) throw ShazamFailed(Trouble.Resting)
        val url = "$ENDPOINT${UUID.randomUUID().toString().uppercase()}/${UUID.randomUUID()}" +
            "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&video=v3"
        val request = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Content-Language", "en_US")
            .post(body(print, System.currentTimeMillis()).toString().toRequestBody("application/json".toMediaType()))
            .build()
        val text = try {
            http.newCall(request).await(TIMEOUT_MS).use { r ->
                if (r.isSuccessful) return@use r.peekBody(MOST_BYTES).string()
                rest.refused(now(), tooMany = r.code == 429, asked = ShazamRest.asked(r.header("Retry-After"), System.currentTimeMillis()))
                throw ShazamFailed(if (r.code == 429) Trouble.Resting else Trouble.NoAnswer)
            }
        } catch (e: ShazamFailed) {
            throw e
        } catch (e: IOException) {
            // It never got there: no rest for Shazam in that.
            val offline = e is UnknownHostException || e is ConnectException || e is NoRouteToHostException
            throw ShazamFailed(if (offline) Trouble.Offline else Trouble.NoAnswer, e)
        }
        val answer = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
        // A page of somebody else's (a network that wants a sign-in first).
        if (answer == null) {
            rest.refused(now(), tooMany = false, asked = null)
            throw ShazamFailed(Trouble.NoAnswer)
        }
        rest.answered()
        return heard(answer)
    }

    companion object {
        private const val ENDPOINT = "https://amp.shazam.com/discovery/v5/en/US/android/-/tag/"
        private const val USER_AGENT = "Dalvik/2.1.0 (Linux; U; Android 6.0.1; SM-G920F Build/MMB29K)"
        private const val TIMEOUT_MS = 8_000L
        private const val MOST_BYTES = 1L shl 20

        // Milliseconds of a clock that only goes forward.
        private fun now(): Long = System.nanoTime() / 1_000_000

        internal fun body(print: Fingerprint, atMs: Long): JsonObject = buildJsonObject {
            putJsonObject("geolocation") {
                put("altitude", 300)
                put("latitude", 45)
                put("longitude", 2)
            }
            putJsonObject("signature") {
                put("samplems", print.durationMs)
                put("timestamp", atMs)
                put("uri", print.toUri())
            }
            put("timestamp", atMs)
            put("timezone", "Europe/Paris")
        }

        internal fun heard(v: JsonElement): Heard? {
            val track = v["track"]
            val title = track["title"].str?.trim()?.ifEmpty { null } ?: return null
            return Heard(title, track["subtitle"].str?.trim().orEmpty())
        }
    }
}
