package io.github.xnick417x.tunr.sources

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

// From Aeri's app, like all of this folder (github.com/grapedjuice/aeri-mobile, GPL-3.0). A step that's missing gives null.
internal operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
internal val JsonElement?.items: List<JsonElement> get() = (this as? JsonArray) ?: emptyList()
internal val JsonElement?.str: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal val JsonElement?.bool: Boolean? get() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

private val Char.turnsText get() = this == '\u061c' || this == '\u200e' || this == '\u200f' || this in '\u202a'..'\u202e' || this in '\u2066'..'\u2069'

// A source's name, without what would upset the text around it.
internal fun shown(s: String, most: Int): String {
    val kept = s.filter { !it.isISOControl() && !it.turnsText }.trim()
    return if (kept.codePointCount(0, kept.length) <= most) kept else kept.substring(0, kept.offsetByCodePoints(0, most))
}
