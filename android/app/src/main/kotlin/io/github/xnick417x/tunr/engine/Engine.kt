package io.github.xnick417x.tunr.engine

import android.content.Context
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

class EngineError(val kind: String, message: String) : Exception(message) {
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
        val o = json.parseToJsonElement(answer ?: throw EngineError("other", "No answer")).jsonObject
        o["error"]?.let { throw EngineError(o["kind"]?.jsonPrimitive?.contentOrNull ?: "other", it.jsonPrimitive.content) }
        return o["ok"] ?: JsonNull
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
