package io.github.xnick417x.tunr.transfer

import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.engine.json
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// What the importer needs of the rest of the app, under the names Aeri's files use.

const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

class ApiError(val status: Int, msg: String) : IOException("HTTP $status $msg")

class NotSignedIn : IOException("not signed in")

val Track.artistLine get() = artist

object TrackJson {
    fun encode(t: Track): JsonElement = json.encodeToJsonElement(Track.serializer(), t)

    fun decode(v: JsonElement?): Track? = if (v == null) null else runCatching { json.decodeFromJsonElement(Track.serializer(), v) }.getOrNull()

    fun encodeList(tracks: List<Track>) = JsonArray(tracks.map(::encode))

    fun write(v: JsonElement): String = json.encodeToString(JsonElement.serializer(), v)

    fun read(text: String): JsonElement? = runCatching { json.parseToJsonElement(text) }.getOrNull()
}

internal val JsonElement?.long: Long? get() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

internal val JsonElement?.isNull: Boolean get() = this == null || this is JsonNull

fun between(s: String, start: String, end: String): String? {
    val i = s.indexOf(start).takeIf { it >= 0 }?.plus(start.length) ?: return null
    val j = s.indexOf(end, i).takeIf { it >= 0 } ?: return null
    return s.substring(i, j)
}

suspend fun Call.await(timeoutMs: Long): Response {
    timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
    return suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) = cont.resume(response) { _, _, _ -> response.close() }

            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCancelled) cont.resumeWithException(e)
            }
        })
    }
}

sealed interface Stored<out T> {
    data object None : Stored<Nothing>

    // Saved, but the keystore didn't answer: it's left alone.
    data object Unreadable : Stored<Nothing>
    class Found<T>(val value: T) : Stored<T>
}

interface Credentials {
    fun get(name: String): Stored<ByteArray>
    fun set(name: String, secret: ByteArray): Boolean
    fun delete(name: String)
}

internal val READ_AGAIN_MS = listOf(250L, 500L, 1000L)

internal suspend fun readUntilKnown(waits: List<Long> = READ_AGAIN_MS, read: () -> Boolean): Boolean {
    if (read()) return true
    for (ms in waits) {
        delay(ms)
        if (read()) return true
    }
    return false
}

private const val LARGEST_ANSWER = 32L * 1024 * 1024

fun okhttp3.ResponseBody.wholeText(): String {
    if (source().request(LARGEST_ANSWER + 1)) throw IOException("the answer is too large")
    return string()
}

// OkHttp throws on a line break and all else that isn't plain ASCII in a header.
fun String.fitsHeader(): Boolean = all { it == '\t' || it in ' '..'~' }

// What the build masked (masked xor pad), or null when it was given none.
fun unmaskText(masked: ByteArray, pad: ByteArray): String? {
    if (masked.isEmpty() || masked.size != pad.size) return null
    return String(ByteArray(masked.size) { (masked[it].toInt() xor pad[it].toInt()).toByte() })
}
