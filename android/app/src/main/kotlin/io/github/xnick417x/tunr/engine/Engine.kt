package io.github.xnick417x.tunr.engine

import android.content.Context
import android.util.Log
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.Executors

// "raw" is what the engine itself said, for the code that has to tell answers apart.
class EngineError(val kind: String, message: String, val raw: String = message) : Exception(message) {
    val offline get() = kind == "offline"
    val signIn get() = kind == "sign_in"
}

val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}

object Engine {
    // Each call holds its thread while it waits for the network.
    private val io: CoroutineDispatcher = Executors.newFixedThreadPool(12).asCoroutineDispatcher()
    private val ready = CompletableDeferred<Unit>()

    suspend fun start(context: Context, host: Host, vararg args: Pair<String, Any?>): Boolean = withContext(io) {
        val dir = context.filesDir.resolve("engine").path
        val ok = read(Native.start(host, obj("dir" to dir, *args).toString()))
        ready.complete(Unit)
        ok.jsonObject["signed_in"]?.jsonPrimitive?.contentOrNull == "true"
    }

    suspend fun call(method: String, vararg args: Pair<String, Any?>): JsonElement {
        ready.await()
        return withContext(io) { read(Native.call(method, obj(*args).toString())) }
    }

    suspend inline fun <reified T> ask(method: String, vararg args: Pair<String, Any?>): T =
        json.decodeFromJsonElement(kotlinx.serialization.serializer<T>(), call(method, *args))

    private fun read(answer: String?): JsonElement {
        val o = json.parseToJsonElement(answer ?: throw told(EngineError("other", "No answer"))).jsonObject
        o["error"]?.let { throw EngineError(o["kind"]?.jsonPrimitive?.contentOrNull ?: "other", it.jsonPrimitive.content).let(::told) }
        return o["ok"] ?: JsonNull
    }

    // The engine's own words are English. Only a reason YouTube gives is shown as it came.
    private fun told(e: EngineError): EngineError {
        val said = e.message.orEmpty()
        if (e.kind == "said" && said.isNotEmpty()) return e
        Log.w("Tunr", "the engine said ${e.kind}: $said")
        return EngineError(e.kind, App.text(when (e.kind) {
            "offline" -> R.string.nav_offline
            "sign_in" -> if ("to play" in said) R.string.sign_in_to_play else R.string.login_youtube
            "live" -> R.string.live_no_download
            "checking" -> R.string.connection_checked
            "refused" -> R.string.song_refused
            "unchanged" -> R.string.not_changed
            else -> R.string.went_wrong
        }), said)
    }

    private fun obj(vararg args: Pair<String, Any?>) = JsonObject(args.filter { it.second != null }.associate { (k, v) -> k to element(v) })

    private fun element(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Iterable<*> -> JsonArray(v.map(::element))
        else -> JsonPrimitive(v.toString())
    }
}
