// From Aeri (GPL-3.0), made to fit Tunr.
package io.github.xnick417x.tunr.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawTransform
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// A theme's own icon: an SVG path in a box of its own size, filled, or drawn as a line this wide.
@Serializable
data class Drawn(
    val view: List<Float>,
    val origin: List<Float> = listOf(0f, 0f),
    val d: String,
    val flip: Boolean = false,
    val stroke: Float = 0f,
    val moves: List<Gesture> = emptyList(),
    // Pieces fly off it when a song is rated with it.
    val burst: Boolean = false,
) {
    private val scale get() = 24 / maxOf(view[0], view[1], 1f)
    val line get() = stroke * scale

    // Its shapes, in a box of 24.
    val shapes: List<List<Offset>> by lazy {
        val (dx, dy) = (24 - view[0] * scale) / 2 - origin[0] * scale to (24 - view[1] * scale) / 2 - origin[1] * scale
        flatten(d, stroke > 0).map { s -> s.map { Offset((it.x * scale + dx).let { x -> if (flip) 24 - x else x }, it.y * scale + dy) } }
    }
    val whole by lazy { shapes.path() }

    // Each with the number its movements know it by. A hole stays with the shape it's in.
    val pieces: List<Pair<Int, Path>> by lazy {
        if (shapes.size > PIECES || moves.all { it.pieces.isEmpty() }) return@lazy listOf(0 to whole)
        shapes.indices.filter { holes[it] == null }.map { i -> i to withHoles(i).path() }
    }

    // What fills up once a song is rated.
    val inside by lazy { if (shapes.isEmpty() || shapes.size > PIECES) whole else withHoles(0).path() }

    // A line has no inside to be a hole, unless it ends where it starts.
    private val holes by lazy { shapes.indices.map { i -> if (stroke > 0 && shapes[i].let { (it.first() - it.last()).getDistance() > 0.01f }) null else holeIn(shapes, i) } }

    private fun withHoles(i: Int) = listOf(shapes[i]) + shapes.indices.filter { holes[it] == i }.map { shapes[it] }

    val lasts get() = moves.maxOfOrNull { it.secs + it.delay }?.coerceIn(0f, LONGEST) ?: 0f

    // Whether it can be drawn at all.
    val sound get() = view.size == 2 && origin.size == 2 && (view + origin + stroke).all { it.isFinite() } && view.all { it > 0 } && d.length <= 20_000 &&
        moves.size <= PIECES && moves.all { it.sound } && shapes.isNotEmpty() && shapes.all { s -> s.all { it.x.isFinite() && it.y.isFinite() } }
}

// One movement of an icon's gesture, once through its values.
@Serializable
data class Gesture(
    // None: all of them.
    val pieces: List<Int> = emptyList(),
    val around: List<Float> = listOf(12f, 12f),
    val how: String,
    val keys: List<Float>,
    val secs: Float,
    val delay: Float = 0f,
) {
    val sound get() = around.size == 2 && keys.size <= 16 && pieces.size <= 16 && (around + keys + secs + delay).all { it.isFinite() }

    fun at(t: Float): Float {
        val last = keys.size - 1
        if (last < 0) return if (how in listOf("tall", "grow", "show")) 1f else 0f
        val x = ((t - delay) / secs.coerceAtLeast(0.01f)).coerceIn(0f, 1f) * last
        val i = x.toInt().coerceAtMost((last - 1).coerceAtLeast(0))
        val part = x - i
        return keys[i] + (keys[minOf(i + 1, last)] - keys[i]) * (part * part * (3 - 2 * part))
    }
}

private fun List<List<Offset>>.path() = Path().also { p ->
    for (s in this) s.forEachIndexed { i, o -> if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y) }
}

private fun area(s: List<Offset>) = s.indices.sumOf { i -> s[(i + 1) % s.size].let { b -> (s[i].x * b.y - b.x * s[i].y).toDouble() } } / 2

// How many times a shape goes round a point.
private fun winding(s: List<Offset>, p: Offset) = s.indices.sumOf { i ->
    val (a, b) = s[i] to s[(i + 1) % s.size]
    val side = (b.x - a.x) * (p.y - a.y) - (p.x - a.x) * (b.y - a.y)
    if (a.y <= p.y && b.y > p.y && side > 0) 1 else if (a.y > p.y && b.y <= p.y && side < 0) -1 else 0
}

// The smallest shape round this one that goes the other way, where the two cancel out.
internal fun holeIn(shapes: List<List<Offset>>, i: Int): Int? {
    val own = area(shapes[i])
    val turn = if (own > 0) 1 else -1
    val around = shapes.indices.filter { it != i && abs(area(shapes[it])) > abs(own) }.map { it to winding(shapes[it], shapes[i].first()) }
    if (own == 0.0 || turn + around.sumOf { it.second } != 0) return null
    return around.filter { it.second * turn < 0 }.minByOrNull { abs(area(shapes[it.first])) }?.first
}

// An SVG path as points. With "close", a path that closes ends where it began.
internal fun flatten(d: String, close: Boolean = false): List<List<Offset>> {
    val all = ArrayList<List<Offset>>()
    var cur = ArrayList<Offset>()
    var i = 0
    fun skip() {
        while (i < d.length && (d[i].isWhitespace() || d[i] == ',')) i++
    }
    // Numbers may follow each other without anything between them.
    fun number(): Float? {
        skip()
        val begin = i
        var dot = false
        var digits = false
        while (i < d.length) {
            val c = d[i]
            val fits = when {
                c == '+' || c == '-' -> i == begin || d[i - 1] in "eE"
                c in '0'..'9' -> true.also { digits = true }
                c == '.' -> !dot.also { dot = true }
                c == 'e' || c == 'E' -> digits
                else -> false
            }
            if (!fits) break
            i++
        }
        return d.substring(begin, i).toFloatOrNull()
    }
    fun numbers(n: Int): FloatArray? = FloatArray(n).also { a -> for (k in 0 until n) a[k] = number() ?: return null }
    fun flag(): Boolean? {
        skip()
        return d.getOrNull(i++)?.let { it == '1' }
    }
    fun end() {
        if (cur.isNotEmpty()) all += cur
        cur = ArrayList()
    }

    var at = Offset.Zero
    var start = Offset.Zero
    var bend = Offset.Zero
    var cmd = 'M'
    var last = ' '
    loop@ while (true) {
        skip()
        val c = d.getOrNull(i) ?: break
        val given = c.isLetter()
        if (given) {
            cmd = c
            i++
        }
        val rel = if (cmd.isLowerCase()) at else Offset.Zero
        when (cmd.uppercaseChar()) {
            'Z' -> {
                if (!given) break@loop
                if (close && cur.isNotEmpty()) cur += start
                end()
                at = start
            }
            'M' -> {
                val n = numbers(2) ?: break@loop
                end()
                at = Offset(n[0], n[1]) + rel
                start = at
                cur += at
                // More pairs after a move are lines.
                cmd = if (cmd == 'm') 'l' else 'L'
            }
            'L' -> {
                val n = numbers(2) ?: break@loop
                at = Offset(n[0], n[1]) + rel
                cur += at
            }
            'H' -> {
                at = Offset((number() ?: break@loop) + rel.x, at.y)
                cur += at
            }
            'V' -> {
                at = Offset(at.x, (number() ?: break@loop) + rel.y)
                cur += at
            }
            'C', 'S' -> {
                val a = if (cmd.uppercaseChar() == 'S') (if (last.uppercaseChar() in "CS") at * 2f - bend else at) else numbers(2)?.let { Offset(it[0], it[1]) + rel } ?: break@loop
                val n = numbers(4) ?: break@loop
                val (b, e) = Offset(n[0], n[1]) + rel to Offset(n[2], n[3]) + rel
                for (k in 1..12) {
                    val t = k / 12f
                    val u = 1 - t
                    cur += at * (u * u * u) + a * (3 * u * u * t) + b * (3 * u * t * t) + e * (t * t * t)
                }
                bend = b
                at = e
            }
            'Q', 'T' -> {
                val a = if (cmd.uppercaseChar() == 'T') (if (last.uppercaseChar() in "QT") at * 2f - bend else at) else numbers(2)?.let { Offset(it[0], it[1]) + rel } ?: break@loop
                val n = numbers(2) ?: break@loop
                val e = Offset(n[0], n[1]) + rel
                for (k in 1..10) {
                    val t = k / 10f
                    val u = 1 - t
                    cur += at * (u * u) + a * (2 * u * t) + e * (t * t)
                }
                bend = a
                at = e
            }
            'A' -> {
                val n = numbers(3) ?: break@loop
                val large = flag() ?: break@loop
                val sweep = flag() ?: break@loop
                val e = (numbers(2) ?: break@loop).let { Offset(it[0], it[1]) + rel }
                arc(cur, at, e, n[0], n[1], n[2], large, sweep)
                at = e
            }
            else -> break@loop
        }
        last = cmd
    }
    end()
    return all
}

private fun arc(out: MutableList<Offset>, from: Offset, to: Offset, wide: Float, tall: Float, tilt: Float, large: Boolean, sweep: Boolean) {
    var (rx, ry) = abs(wide) to abs(tall)
    if (rx == 0f || ry == 0f || from == to) {
        out += to
        return
    }
    val turn = tilt * PI.toFloat() / 180
    val (sin, cos) = sin(turn) to cos(turn)
    val half = (from - to) / 2f
    val (x1, y1) = cos * half.x + sin * half.y to -sin * half.x + cos * half.y
    val k = x1 * x1 / (rx * rx) + y1 * y1 / (ry * ry)
    if (k > 1) {
        rx *= sqrt(k)
        ry *= sqrt(k)
    }
    val den = rx * rx * y1 * y1 + ry * ry * x1 * x1
    val co = sqrt((rx * rx * ry * ry - den).coerceAtLeast(0f) / den) * if (large == sweep) -1 else 1
    val (cxp, cyp) = co * rx * y1 / ry to -co * ry * x1 / rx
    val mid = Offset(cos * cxp - sin * cyp, sin * cxp + cos * cyp) + (from + to) / 2f
    val a0 = atan2((y1 - cyp) / ry, (x1 - cxp) / rx)
    var by = atan2((-y1 - cyp) / ry, (-x1 - cxp) / rx) - a0
    val round = 2 * PI.toFloat()
    if (sweep && by < 0) by += round else if (!sweep && by > 0) by -= round
    val steps = ceil(abs(by) / 0.2f).toInt().coerceIn(2, 40)
    for (i in 1..steps) {
        val a = a0 + by * i / steps
        out += Offset(cos * rx * cos(a) - sin * ry * sin(a), sin * rx * cos(a) + cos * ry * sin(a)) + mid
    }
}

// The names Aeri's themes know these icons by.
private val names = mapOf(
    Glyph.House to "home", Glyph.Compass to "explore", Glyph.Library to "library", Glyph.Users to "listen_together", Glyph.Search to "search", Glyph.Settings to "settings",
    Glyph.Play to "play", Glyph.Pause to "pause", Glyph.Shuffle to "shuffle", Glyph.Repeat to "repeat", Glyph.Repeat1 to "repeat_one", Glyph.Volume2 to "volume",
    Glyph.Heart to "like", Glyph.ThumbsDown to "dislike", Glyph.Music to "song", Glyph.User to "artist", Glyph.Disc3 to "album", Glyph.Radio to "mix", Glyph.Download to "download",
    Glyph.ListPlus to "add", Glyph.SkipBack to "previous", Glyph.SkipForward to "next", Glyph.ListMusic to "up_next", Glyph.MicVocal to "lyrics", Glyph.Timer to "timer", Glyph.TrendingUp to "recap",
)

// The icons of a theme that is only looked at. Otherwise it's the theme that's on.
val LocalIcons = compositionLocalOf<Map<String, Drawn>?> { null }

// How often the button around an icon was tapped. Each time its gesture plays.
val LocalTaps = compositionLocalOf { 0 }

@Composable
fun drawnNamed(name: String): Drawn? = (LocalIcons.current ?: Themes.now.icons)[name]

@Composable
fun drawnFor(glyph: String): Drawn? = names[glyph]?.let { drawnNamed(it) }

@Composable
fun DrawnIcon(icon: Drawn, modifier: Modifier, size: Dp, color: Color, shadow: Shadow? = null, fill: Color? = null) {
    val taps = LocalTaps.current
    val time = remember(icon) { Animatable(-1f) }
    if (icon.moves.isNotEmpty()) LaunchedEffect(icon, taps) {
        if (taps == 0) return@LaunchedEffect
        time.snapTo(0f)
        time.animateTo(icon.lasts, tween((icon.lasts * 1000).toInt(), easing = LinearEasing))
        time.snapTo(-1f)
    }
    Canvas(modifier.size(size)) {
        val t = time.value
        withTransform({ scale(this@Canvas.size.width / 24, this@Canvas.size.height / 24, Offset.Zero) }) {
            if (shadow != null) glow(icon, shadow)
            // Under the lines of an icon that is drawn in lines.
            if (fill != null) drawPath(icon.inside, fill)
            for ((i, p) in if (t < 0) listOf(0 to icon.whole) else icon.pieces) {
                val moves = if (t < 0) emptyList() else icon.moves.filter { it.pieces.isEmpty() || i in it.pieces }
                val alpha = moves.filter { it.how == "show" }.fold(1f) { a, m -> a * m.at(t) }.coerceIn(0f, 1f)
                withTransform({ moves.forEach { move(it, t) } }) { drawPath(p, color, alpha, if (icon.stroke > 0) Stroke(icon.line, cap = StrokeCap.Round, join = StrokeJoin.Round) else Fill) }
            }
        }
    }
}

private fun DrawTransform.move(m: Gesture, t: Float) {
    val v = m.at(t)
    val around = Offset(m.around[0], m.around[1])
    when (m.how) {
        "turn" -> rotate(v, around)
        "wave" -> {
            translate(around.x, around.y)
            transform(Matrix().apply { values[Matrix.SkewY] = tan(v * PI.toFloat() / 180) })
            translate(-around.x, -around.y)
        }
        "slide" -> translate(v, 0f)
        "lift" -> translate(0f, v)
        "tall" -> scale(1f, v, around)
        "grow" -> scale(v, v, around)
    }
}

// Keeps it readable on any picture.
private fun DrawScope.glow(icon: Drawn, shadow: Shadow) {
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = shadow.color.toArgb()
        setShadowLayer(shadow.blurRadius * 24 / size.width, 0f, 0f, shadow.color.toArgb())
        if (icon.stroke > 0) {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = icon.line
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
    }
    drawContext.canvas.nativeCanvas.drawPath(icon.whole.asAndroidPath(), paint)
}

// Flies off an icon each time "go" counts up: confetti for a like, shards for a dislike.
fun Modifier.bursts(go: Int, like: Boolean, accent: Color, icon: Dp) = composed {
    val time = remember { Animatable(1f) }
    LaunchedEffect(go) {
        if (go == 0) return@LaunchedEffect
        time.snapTo(0f)
        time.animateTo(1f, tween(BURST, easing = LinearEasing))
    }
    drawWithContent {
        drawContent()
        if (time.value < 1f) burst(time.value, like, accent, icon.toPx())
    }
}

private fun DrawScope.burst(t: Float, like: Boolean, accent: Color, size: Float) {
    val gray = Color(0xFF969696)
    val colors = if (like) listOf(accent, Color(0xFFFFC56B), Color(0xFF5FEAD9), Color.White) else listOf(gray, accent, gray, Color(0xFFD2D2D2))
    val fade = ((1 - t) * 1.6f).coerceAtMost(0.85f)
    fun out(x: Float) = 1 - (1 - x) * (1 - x) * (1 - x)
    if (like && t < 0.5f) drawCircle(accent, size * (0.5f + 0.7f * out(t * 2)), style = Stroke(size / 14 * (1 - t * 2)))
    val n = if (like) 12 else 6
    for (i in 0 until n) {
        // The same scatter every time, uneven enough to look thrown.
        val odd = (i * 7 % 5) / 4f
        val turn = i / n.toFloat()
        val a = turn * 2 * PI.toFloat() + odd * 0.3f
        val at = center + if (like) Offset(cos(a), sin(a)) * (size * (1 + 0.9f * odd) * out(t)) + Offset(0f, size * t * t)
        else Offset((turn - 0.45f) * 2.4f, -0.5f * odd * (1 - t)) * (size * out(t)) + Offset(0f, size * (1.4f + odd) * t * t)
        val (w, h) = size * 0.09f to size * if (i % 3 == 0) 0.09f else 0.17f
        val spin = turn * 9 + t * (5 + 4 * odd)
        val corners = listOf(Offset(-w, -h), Offset(w, -h), Offset(w, h), Offset(-w, h)).take(if (like) 4 else 3)
        drawPath(Path().apply {
            corners.forEachIndexed { k, c ->
                val p = at + Offset(c.x * cos(spin) - c.y * sin(spin), c.x * sin(spin) + c.y * cos(spin))
                if (k == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
            }
            close()
        }, colors[i % 4], fade)
    }
}

private const val PIECES = 16
private const val LONGEST = 3f
private const val BURST = 1100
