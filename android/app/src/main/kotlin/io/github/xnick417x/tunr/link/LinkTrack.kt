package io.github.xnick417x.tunr.link

import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

// Of the right kind, or null.
internal val JsonElement?.str get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
internal val JsonElement?.long get() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
internal val JsonElement?.double get() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
internal val JsonElement?.bool get() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
internal val JsonElement?.items: List<JsonElement> get() = (this as? JsonArray).orEmpty()
internal val JsonElement?.isNull get() = this == null || this is JsonNull

// On one line, without what would turn the text around it.
internal fun shown(s: String, most: Int): String {
    val kept = s.filter { !it.isISOControl() && it !in '\u202A'..'\u202E' && it !in '\u2066'..'\u2069' && it != '\u200E' && it != '\u200F' && it != '\u061C' }.trim()
    return if (kept.codePointCount(0, kept.length) <= most) kept else kept.substring(0, kept.offsetByCodePoints(0, most))
}

// A song as Aeri writes it.
internal object LinkTrack {
    fun isVideo(id: String) = id.length == 11 && id.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }

    private fun picture(url: String): Boolean {
        val host = url.removePrefix("https://").takeIf { it != url }?.takeWhile { it != '/' && it != '?' && it != '#' } ?: return false
        return host.all { it.isLetterOrDigit() || it == '.' || it == '-' } && listOf("ytimg.com", "googleusercontent.com", "ggpht.com").any { host == it || host.endsWith(".$it") }
    }

    private fun link(l: Link) = buildJsonObject {
        put("name", l.name)
        put("id", l.id)
    }

    private fun link(e: JsonElement?): Link? = (e as? JsonObject)?.let { o -> o["name"].str?.let { Link(it, o["id"].str) } }

    fun write(t: Track): JsonObject = buildJsonObject {
        put("id", t.id)
        put("title", t.title)
        put("artists", JsonArray(t.artists.map(::link)))
        put("album", t.album?.let(::link) ?: JsonNull)
        put("duration", t.duration?.takeIf { it >= 0 })
        put("thumbs", JsonArray(t.thumbs.filter { picture(it.url) }.sortedBy { it.width.toLong() * it.height }.take(2).map {
            buildJsonObject {
                put("url", it.url)
                put("width", it.width.coerceAtLeast(0))
                put("height", it.height.coerceAtLeast(0))
            }
        }))
        put("track_nr", t.number?.takeIf { it in 0..65535 })
        put("plays", t.plays?.takeIf { it >= 0 })
        if (t.musicVideo) put("music_video", true)
        if (t.video) put("video", true)
        if (t.explicit) put("explicit", true)
    }

    fun read(e: JsonElement?): Track? {
        val o = e as? JsonObject ?: return null
        return Track(
            id = o["id"].str?.takeIf(::isVideo) ?: return null,
            title = o["title"].str ?: return null,
            artists = o["artists"].items.map { link(it) ?: return null },
            album = link(o["album"]),
            duration = o["duration"].long?.toInt(),
            thumbs = o["thumbs"].items.mapNotNull { t ->
                val p = t as? JsonObject
                p?.get("url").str?.takeIf(::picture)?.let { Thumb(it, p?.get("width").long?.toInt() ?: 0, p?.get("height").long?.toInt() ?: 0) }
            },
            number = o["track_nr"].long?.toInt(),
            plays = o["plays"].long,
            musicVideo = o["music_video"].bool ?: false,
            video = o["video"].bool ?: false,
            explicit = o["explicit"].bool ?: false,
        )
    }
}

// Without explicit songs when those are hidden. Null when it was playing one.
internal fun LinkQueue.allowed(hideExplicit: Boolean): LinkQueue? {
    if (!hideExplicit) return this
    if (items.getOrNull(index)?.explicit != false) return null
    return copy(items = items.filter { !it.explicit }, index = items.take(index).count { !it.explicit })
}

// For each song of a shuffled queue, where it was before that.
internal fun LinkQueue.places(): List<Int>? {
    val left = HashMap<String, ArrayDeque<Int>>()
    (order ?: return null).forEachIndexed { i, id -> left.getOrPut(id) { ArrayDeque() }.addLast(i) }
    return items.mapIndexed { i, t -> left[t.id]?.removeFirstOrNull() ?: (items.size + i) }
}

// Another one whenever the queue is. A long one is asked for in parts, so as the song comes along too.
internal fun queueNumber(ids: List<String>, index: Int): Long {
    var h = -3750763034362895579L
    for (id in ids) {
        for (c in id) h = (h xor c.code.toLong()) * 1099511628211L
        h = (h xor 0x100) * 1099511628211L
    }
    if (ids.size > LinkWire.BEFORE + LinkWire.AFTER) h = (h xor (index / 100).toLong()) * 1099511628211L
    // The computer's numbers are exact only so far, and never below 0.
    return h ushr 11
}
