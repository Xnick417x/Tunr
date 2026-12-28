package io.github.xnick417x.tunr.listens

import io.github.xnick417x.tunr.transfer.long

import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.items
import io.github.xnick417x.tunr.sources.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

// What went wrong connecting a scrobbling service; the app has the words.
sealed class ScrobbleError(message: String) : Exception(message) {
    // This build has no API key for the service.
    class Unavailable : ScrobbleError("no API key in this build")

    // Access was not allowed in the browser in time.
    class NotAllowed : ScrobbleError("not allowed in time")
    class TokenMissing : ScrobbleError("no user token")
    class TokenRefused : ScrobbleError("the token was not accepted")

    // The server field is not a web address.
    class ServerInvalid : ScrobbleError("not a web address")

    // The address answers, but not as the API.
    class NotAServer : ScrobbleError("not the API")

    // The sign-in could not be kept on the phone.
    class NotSaved : ScrobbleError("the sign-in could not be saved")
}

// The service turned a request down: code is its own error number (Last.fm's, or an HTTP status).
class ScrobbleApiError(val service: String, val code: Int, val detail: String) : IOException("$service error $code: $detail")

// Plays waiting to be sent, kept in a file that names the account they belong to, so they never go to another one: `{"version":1,"owner":...,"items":...}`.
class QueueFile<T>(private val file: () -> File, private val encode: (T) -> JsonElement, private val decode: (JsonElement) -> T?) {
    private class Saved<T>(val version: Long, val owner: String, val items: List<T>)

    private fun read(): Saved<T>? {
        val v = Json.parseToJsonElement(file().readText())
        if (v !is JsonObject) return null
        val raw = v["items"].items
        val items = raw.mapNotNull(decode)
        if (items.size != raw.size) throw IOException("a queued play could not be read")
        return Saved(v["version"].long ?: 0, v["owner"].str ?: return null, items)
    }

    // The plays saved for owner, the account recovered at startup (none signed out, or for another account).
    fun restore(owner: String?): List<T> {
        if (owner == null || !file().isFile) return emptyList()
        val q = try {
            read()
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        return if (q.version == VERSION && q.owner == owner) q.items else emptyList()
    }

    // The plays saved for owner as it signs in; a queue that cannot be attributed to it is discarded.
    fun prepare(owner: String): List<T> {
        if (!file().isFile) return emptyList()
        val q = try {
            read()
        } catch (_: Exception) {
            null
        }
        if (q != null && q.version == VERSION && q.owner == owner) return q.items
        file().delete()
        return emptyList()
    }

    // Saves items as owner's; an empty queue removes the file.
    fun save(owner: String, items: List<T>): Boolean {
        val f = file()
        if (items.isEmpty()) {
            f.delete()
            return true
        }
        val text = buildJsonObject {
            put("version", VERSION)
            put("owner", owner)
            put("items", JsonArray(items.map(encode)))
        }.toString()
        val tmp = File(f.parentFile, "${f.name}.tmp-${System.nanoTime()}-${NEXT.incrementAndGet()}")
        return try {
            f.parentFile?.mkdirs()
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.delete()
                if (!tmp.renameTo(f)) throw IOException("rename")
            }
            true
        } catch (_: IOException) {
            tmp.delete()
            false
        }
    }

    private companion object {
        const val VERSION = 1L
        val NEXT = AtomicLong()
    }
}

// When a play counts, as on the desktop app: once the song has played half its length or 4 minutes, whichever comes first; songs under 30 seconds never do.
object ScrobbleRule {
    const val MIN_LENGTH_MS = 30_000L
    const val MOST_MS = 240_000L

    fun due(durationMs: Long, positionMs: Long): Boolean = durationMs >= MIN_LENGTH_MS && positionMs >= minOf(durationMs / 2, MOST_MS)

    // When the song started, in real time (unix seconds): positionMs into it at speed, now.
    fun startedAt(nowSec: Long, positionMs: Long, speed: Float): Long = nowSec - (positionMs / 1000.0 / speed.coerceAtLeast(0.01f)).toLong()
}

// What to send for a song as it plays: "now playing" once when it starts, the play once it is ScrobbleRule.due.
class ScrobbleTracker {
    enum class Step { None, NowPlaying, Scrobble }

    private var generation: Long? = null
    private var done = false

    // Called while a song plays: generation counts the plays (a new one for every song that starts), due is the rule's word now.
    fun tick(generation: Long, due: Boolean): Step {
        if (this.generation != generation) {
            this.generation = generation
            done = due
            return Step.NowPlaying
        }
        if (due && !done) {
            done = true
            return Step.Scrobble
        }
        return Step.None
    }

    // Forget the play under way: the next tick announces it again (a service was just connected).
    fun reset() {
        generation = null
        done = false
    }
}
