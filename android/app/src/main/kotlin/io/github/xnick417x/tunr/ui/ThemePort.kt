package io.github.xnick417x.tunr.ui

import io.github.xnick417x.tunr.engine.json
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull

// Turns a theme made for Aeri into one of Tunr's. What a phone has no place for is left out.
object ThemePort {
    private val weights = mapOf("thin" to 300, "light" to 300, "regular" to 400, "medium" to 500, "semibold" to 600, "bold" to 700, "extra_bold" to 800, "black" to 800)
    private val fonts = listOf("google" to "google", "figtree" to "figtree", "spotify" to "figtree", "switzer" to "instrument", "dm sans" to "dm", "instrument" to "instrument")
    private val HEX = Regex("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?")

    // A theme's values by their path in its file. A value of another kind counts as missing.
    private class File(val top: JsonObject) {
        fun at(path: String) = path.split('.').fold(top as JsonElement?) { o, k -> (o as? JsonObject)?.get(k) }
        fun text(path: String) = (at(path) as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun num(path: String) = (at(path) as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
        fun num(path: String, or: Double) = num(path) ?: or
        fun yes(path: String, or: Boolean) = (at(path) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: or
        fun list(path: String) = at(path) as? JsonArray
        fun words(path: String) = list(path)?.map { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: return null }
        fun first(path: String) = num(path) ?: (list(path)?.getOrNull(0) as? JsonPrimitive)?.doubleOrNull
        fun has(path: String) = at(path) != null
    }

    private fun hex(c: String?): String? = when {
        c == "white" -> "#ffffff"
        c == "black" -> "#000000"
        c != null && HEX.matches(c) -> c.lowercase().take(7)
        else -> null
    }

    private fun font(name: String?, or: String = "inter") = name?.lowercase()?.let { n -> fonts.firstOrNull { it.first in n }?.second } ?: or

    private fun parts(c: String) = listOf(1, 3, 5).map { c.substring(it, it + 2).toInt(16) }

    private fun tinted(c: String) = parts(c).let { it.max() - it.min() >= 16 }

    private fun toward(c: String, end: Int, by: Double) = "#" + parts(c).joinToString("") { "%02x".format((it + (end - it) * by).roundToInt()) }

    private fun light(c: String): Double {
        val (r, g, b) = parts(c).map { it / 255.0 }.map { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrast(a: String, b: String): Double {
        val (x, y) = light(a) to light(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    // A color too close to this background moves away from it, and no more than it takes.
    private fun clear(c: String, bg: String, least: Double): String {
        val end = if (light(bg) > 0.4) 0 else 255
        for (n in 0..20) {
            val x = toward(c, end, n / 20.0)
            if (contrast(x, bg) >= least) return x
        }
        return if (end == 0) "#000000" else "#ffffff"
    }

    private fun Double.fit(from: Double, to: Double) = (coerceIn(from, to) * 1000).roundToInt() / 1000.0

    // One that can't be drawn is left out.
    fun icons(body: JsonObject): Map<String, Drawn> = (File(body).at("app.icons") as? JsonObject).orEmpty().entries.take(64)
        .mapNotNull { (name, v) -> runCatching { json.decodeFromJsonElement<Drawn>(v).takeIf { it.sound } }.getOrNull()?.let { name to it } }.toMap()

    fun port(body: JsonObject, id: String, name: String, by: String, about: String, link: String): Theme {
        val f = File(body)
        val r = mutableMapOf<String, Any>("id" to id, "name" to name, "by" to by, "about" to about, "link" to link)
        val accent = f.text("accent") ?: "cover"
        val bg = hex(f.text("background.solid")) ?: "#030303"
        val menu = hex(f.text("app.menu_color")) ?: if (tinted(bg)) toward(bg, 255, 0.06) else "#212121"
        val pale = light(bg) > 0.4
        if (pale) r["light"] = true
        // Text sits on the page and on menus, so it has to be readable on both.
        fun read(c: String, least: Double, also: Boolean = false): String {
            val on = listOf(bg) + if (also && (light(menu) > 0.4) == pale) listOf(menu) else emptyList()
            val all = on.map { clear(c, it, least) }
            return if (pale) all.minBy(::light) else all.maxBy(::light)
        }
        r["bg"] = bg
        r["text"] = read(hex(if (f.text("app.text_color") == "accent") accent else f.text("app.text_color")) ?: if (pale) "#101010" else "#ffffff", 7.0, true)
        r["dim"] = read(hex(f.text("app.text_dim")) ?: if (pale) "#505050" else "#aaaaaa", 4.5, true)
        r["accent"] = if (accent == "system") "system" else hex(accent)?.let { read(it, 3.5, true) } ?: "cover"
        r["menu"] = menu
        // White words can't sit on a pale bar.
        val bar = hex(f.text("chrome.bar_color")) ?: hex(f.text("app.menu_color")) ?: "#16131a"
        val glare = !pale && light(bar) > 0.4
        r["bar"] = if (glare) toward(bar, 0, 0.68) else bar
        r["barAlpha"] = f.num("app.bar_alpha", 0.6).fit(if (glare) 0.45 else 0.3, 0.8)
        (f.num("chrome.bar_border_alpha") ?: f.num("app.menu_border"))?.takeIf { it > 0 }?.let { r["edge"] = it.fit(0.05, 0.4) }
        val face = font(f.text("app.font"))
        r["font"] = face
        r["lyricFont"] = if (f.text("lyrics.font") == null) face else font(f.text("lyrics.font"))

        val back = when (f.text("background.mode") ?: "blur") {
            "kawarp" -> "moving"
            "accent_gradient" -> "accent"
            "cover_fullbleed" -> "cover"
            "solid" -> "solid"
            else -> "still"
        }
        // Dark words need a page that stays pale, whatever the cover is.
        r["back"] = if (pale) "solid" else back
        r["page"] = when (f.text("app.page_bg")) {
            "accent" -> "accent"
            "same" -> if (back == "cover") "solid" else back
            "static" -> "still"
            else -> "solid"
        }.let { if (pale && it != "accent") "solid" else it }
        r["backDim"] = (f.num("background.np_dim", 0.25) * 1.34).fit(0.2, 0.9)
        r["pageDim"] = (f.num("background.page_dim", 0.5) * 0.84).fit(0.2, 0.6)
        r["vivid"] = f.num("background.saturation", 1.5).fit(0.0, 2.5)
        r["speed"] = f.num("background.speed", 1.0).fit(0.2, 3.0)
        f.words("chrome.bar_tint")?.let { r["lights"] = colors(it.take(3)) }
        f.list("background.overlays")?.let { l -> r["floating"] = lights(l.mapNotNull { (it as? JsonObject)?.let(::File) }, pale) }
        if ((f.first("app.page_wash") ?: 0.0) > 0) hex(f.text("app.page_wash_color"))?.let { r["wash"] = it }

        val panel = f.num("app.panel_radius", 12.0).fit(0.0, 24.0)
        r["cardRadius"] = f.num("app.card_radius", 6.0).fit(0.0, 20.0)
        r["thumbRadius"] = f.num("app.thumb_radius", 4.0).fit(0.0, 14.0)
        r["panelRadius"] = panel
        r["barRadius"] = f.num("chrome.bar_radius", panel).fit(0.0, 28.0)
        r["sheetRadius"] = (f.num("app.menu_radius", 12.0) * 1.4).fit(4.0, 28.0)
        f.num("app.chip_radius")?.let { r["pillRadius"] = it.fit(0.0, 100.0) }
        r["coverRadius"] = f.num("cover.radius", f.num("cover.radius_pct", 0.04) * 300).fit(0.0, 24.0)
        (f.list("cover.outline")?.getOrNull(1) as? JsonPrimitive)?.doubleOrNull?.let { r["coverEdge"] = it.fit(0.0, 0.5) }
        if (f.text("cover.shape") == "record") r["cover"] = "record"
        else if (f.has("cover.fullscreen.layout") || (f.at("cover.fullscreen") as? JsonObject)?.isEmpty() == true || f.text("cover.layout") == "cover_hero") r["cover"] = "wide"
        (f.num("chrome.disc_secs") ?: f.num("chrome.thumb_disc_secs"))?.takeIf { it >= 1 }?.let { r["vinyl"] = it.fit(2.0, 120.0).toInt() }

        val bold = maxOf(500, weights[f.text("now_playing.title_weight")] ?: 700)
        r["title"] = if (f.text("now_playing.title_align") == "left") "left" else "center"
        r["titleWeight"] = bold
        r["headWeight"] = bold
        r["play"] = f.text("chrome.play_button")?.takeIf { it == "bare" || it == "ghost" } ?: "disc"
        val thick = f.num("chrome.progress_px", 4.0)
        r["seek"] = hex(f.text("chrome.progress_color"))?.let { read(it, 3.5) } ?: "accent"
        r["seekPx"] = thick.fit(3.0, 8.0)
        r["seekThumb"] = f.yes("chrome.progress_thumb", true) && thick < 8
        (f.words("chrome.progress_gradient") ?: f.words("chrome.progress_band"))?.takeIf { it.size in 2..12 }?.let { r["seekBand"] = colors(it) }

        lyrics(f, r, accent, pale) { read(it, 5.0) }
        return json.decodeFromJsonElement<Theme>(element(r)).copy(icons = icons(body))
    }

    private fun lyrics(f: File, r: MutableMap<String, Any>, accent: String, pale: Boolean, read: (String) -> String) {
        val rem = ((f.list("lyrics.font_rem")?.getOrNull(0) as? JsonArray)?.getOrNull(1) as? JsonPrimitive)?.doubleOrNull
        r["lyricSize"] = if (rem == null) 0.98 else (0.98 + 0.08 * (rem - 3)).fit(0.85, 1.2)
        r["lyricWeight"] = weights[f.text("lyrics.weight")] ?: 700
        r["lyricHeight"] = f.num("lyrics.line_height", 1.25).fit(1.1, 1.4)
        r["lyricGap"] = (f.num("lyrics.line_padding_rem", 1.8) * 6.5).fit(7.0, 15.0)
        f.num("lyrics.letter_spacing_em")?.let { r["lyricSpacing"] = it.fit(-0.08, 0.2) }
        // Where only its strength tells a sung word from the next, the next has to be weaker.
        val alike = listOf("sung_color", "sweep_band", "agent_colors").none { f.has("lyrics.$it") && f.text("lyrics.$it") != "accent" }
        r["unsung"] = f.num("lyrics.dim_alpha", 0.3).fit(0.28, 1.0).let { if (alike && it > 0.7 && (it < 1.0 || f.has("lyrics.sung_color"))) 0.45 else it }
        for (k in listOf("past", "upcoming")) f.list("lyrics.$k")?.let { l ->
            val steps = l.mapNotNull { s -> (s as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }?.takeIf { it.size == 2 } }
            if (steps.isNotEmpty()) r[k] = steps.take(8).map { (a, b) -> listOf(a.fit(0.0, 1.0), (b * 0.6).fit(0.0, 4.2)) }
        }
        f.num("lyrics.rest_scale")?.let { r["restScale"] = it.fit(0.7, 1.0) }
        if (f.text("lyrics.agent_align") == "same") r["oneSide"] = true
        val singers = f.words("lyrics.agent_colors")
        if (singers != null) r["singers"] = colors(singers.take(16).map { if (it == "accent") accent else it }).map(read)
        val sung = hex(f.text("lyrics.sung_color"))
        val band = f.words("lyrics.sweep_band")?.takeIf { it.size in 1..12 }
        r["sung"] = read(sung ?: if (pale) "#101010" else "#ffffff")
        if (band != null) r["band"] = colors(band)
        else if (!pale && (sung != null || singers != null || f.text("lyrics.sung_color") == "accent")) r["waiting"] = if (f.yes("lyrics.dim_from_agent", false)) "singer" else "white"
        if (f.num("lyrics.stroke_em", 0.0) > 0) hex(f.text("lyrics.stroke_color"))?.let { r["stroke"] = it }
        val (lift, grow) = f.num("lyrics.word_bounce.lift", 0.0) to f.num("lyrics.word_bounce.scale", 0.0)
        if (lift != 0.0 || grow != 0.0) r["bounce"] = listOf(lift.fit(0.0, 0.5), (if (grow == 0.0) 1.0 else grow).fit(0.8, 1.4))
        f.num("lyrics.word_rise_px")?.takeIf { it != 0.0 }?.let { r["rise"] = it.fit(0.0, 6.0) }
        (f.num("lyrics.glow_alpha") ?: 0.6.takeIf { f.has("lyrics.active_glow") })?.takeIf { it > 0.05 }?.let { r["glow"] = it.fit(0.0, 1.0) }
        f.text("lyrics.fill")?.takeIf { it == "line" || it == "word" }?.let { r["fill"] = it }
    }

    private class Dot(f: File) {
        val x = f.num("x", 0.5).coerceIn(-0.5, 1.5)
        val y = f.num("y", 0.5).coerceIn(-0.5, 1.5)
        val rx = f.num("rx", 0.5)
        val ry = f.num("ry", 0.5)
        val small = rx < 0.15 || ry < 0.15
        val reach = maxOf(rx, ry / DESK)
        fun touches(o: Dot) = hypot(x - o.x, (y - o.y) / DESK) <= (reach + o.reach) * 1.1
    }

    // Large lights fill the screen. Small ones were placed for a wide window: those that touch are one drawing, which keeps its shape in its own corner, and loose ones spread over the screen.
    private fun lights(all: List<File>, pale: Boolean): List<Map<String, Any>> {
        val (small, large) = all.map { it to Dot(it) }.filter { (_, d) -> d.rx > 0 && d.ry > 0 }.partition { it.second.small }
        val dots = small.take(96)
        val piece = IntArray(dots.size) { it }
        for (i in dots.indices) for (j in 0 until i) if (piece[i] != piece[j] && dots[i].second.touches(dots[j].second)) {
            val (from, to) = piece[i] to piece[j]
            for (k in piece.indices) if (piece[k] == from) piece[k] = to
        }
        val pieces = dots.indices.groupBy { piece[it] }
        val loose = pieces.values.filter { it.size < 3 }.flatten().map { dots[it].second.x }
        val (left, right) = (loose.minOrNull() ?: 0.0) to (loose.maxOrNull() ?: 0.0)
        val spread = loose.size >= 4 && right - left in 0.05..0.6
        return large.take(8).map { (f, d) -> light(f, if (pale) 0.25 else 0.5) + mapOf("x" to d.x, "y" to d.y, "rx" to d.rx.fit(0.0, 2.0), "ry" to d.ry.fit(0.0, 2.0)) } + dots.mapIndexed { i, (f, d) ->
            val whole = pieces.getValue(piece[i]).map { dots[it].second }
            val drawn = whole.size >= 3
            val x = when {
                drawn -> side(whole.minOf { it.x - it.rx }, whole.maxOf { it.x + it.rx })
                spread -> 0.06 + (d.x - left) / (right - left) * 0.88
                else -> d.x
            }
            val y = if (drawn) side(whole.minOf { it.y - it.ry }, whole.maxOf { it.y + it.ry }) else d.y
            light(f, if (pale) 0.25 else if (drawn) 0.7 else 0.5) + mapOf(
                "x" to x, "y" to y, "rx" to d.rx.coerceAtMost(2.0), "ry" to d.ry.coerceAtMost(2.0) / DESK, "small" to true,
                "dx" to if (drawn) d.x - x else 0.0, "dy" to if (drawn) (d.y - y) / DESK else 0.0,
            )
        }
    }

    // The edge a drawing sits at, or its middle.
    private fun side(from: Double, to: Double) = if (from <= 0.06 && to < 0.94) 0.0 else if (to >= 0.94 && from > 0.06) 1.0 else (from + to) / 2

    private fun light(f: File, most: Double): Map<String, Any> {
        fun drift(i: Int) = ((f.list("drift")?.getOrNull(i) as? JsonPrimitive)?.doubleOrNull ?: 0.0).fit(-0.3, 0.3)
        return mapOf(
            "color" to if (f.text("color") == "accent") "accent" else hex(f.text("color")) ?: "#ffffff",
            "alpha" to f.num("alpha", 0.1).fit(0.0, most),
            "driftX" to drift(0), "driftY" to drift(1), "secs" to f.num("drift_secs", 0.0).let { if (it > 0) it.fit(2.0, 600.0) else 0.0 },
        )
    }

    private fun colors(l: List<String>) = l.map { hex(it) ?: "#ffffff" }

    private fun element(v: Any): JsonElement = when (v) {
        is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k as String to element(x!!) })
        is List<*> -> JsonArray(v.map { element(it!!) })
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        else -> JsonPrimitive(v as String)
    }
}
