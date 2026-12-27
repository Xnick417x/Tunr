package io.github.xnick417x.tunr.ui

import io.github.xnick417x.tunr.data.Clock
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.LyricLine
import io.github.xnick417x.tunr.data.LyricPart
import io.github.xnick417x.tunr.data.Lyrics
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.romanized
import io.github.xnick417x.tunr.play.Lyric
import io.github.xnick417x.tunr.play.Playback
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ensureActive
import androidx.compose.foundation.gestures.scrollBy

@Composable
fun LyricsView(modifier: Modifier = Modifier) {
    val now = Lyric.now
    val problem = Lyric.problem
    when {
        now != null -> androidx.compose.runtime.key(Playback.track?.id, now.provider) { Lines(now, modifier) }
        Lyric.loading -> Box(modifier.fillMaxSize(), Alignment.Center) { Spinner() }
        problem != null -> Box(modifier.fillMaxSize(), Alignment.Center) { Problem(problem) { Lyric.load(Playback.track, again = true) } }
        else -> Box(modifier.fillMaxSize(), Alignment.Center) { Note(stringResource(R.string.player_no_lyrics), glyph = Glyph.MicVocal, action = Playback.track?.takeIf { !it.episode }?.let { stringResource(R.string.player_search_lyrics) }) { Sheets.show { FindLyrics() } } }
    }
}

private val GLIDE = CubicBezierEasing(0.86f, 0f, 0.2f, 1f)

// Which way lines go: the other singer's stand across, unless the listener wants them all alike.
class Side(val column: Alignment.Horizontal, val text: TextAlign, val origin: Float)

fun side(across: Boolean) = when (Prefs.lyricAlign.ifEmpty { if (across) "right" else "left" }) {
    "right" -> Side(Alignment.End, TextAlign.End, 1f)
    "center" -> Side(Alignment.CenterHorizontally, TextAlign.Center, 0.5f)
    else -> Side(Alignment.Start, TextAlign.Start, 0f)
}

fun lyricRoom() = listOf(0.5f, 1f, 1.7f)[Prefs.lyricRoom.coerceIn(0, 2)]

fun lyricStyle(look: Theme, side: Side): TextStyle {
    val size = (28 * Prefs.lyricSize * look.lyricSize).sp
    return TextStyle(fontFamily = Fonts.of(look.lyricFont), fontSize = size, lineHeight = size * look.lyricHeight, letterSpacing = look.lyricSpacing.em, fontWeight = FontWeight(Prefs.lyricWeight.takeIf { it > 0 } ?: look.lyricWeight), textAlign = side.text)
}

// Lines picked to be copied or shared.
object Picking {
    const val MOST = 10
    var on by mutableStateOf(false)
        private set
    val lines = mutableStateListOf<Int>()

    fun start(first: Int? = null) {
        lines.clear()
        if (first != null) lines += first
        on = true
    }

    fun tap(i: Int) {
        if (!lines.remove(i) && lines.size < MOST) lines += i
    }

    fun stop() {
        on = false
        lines.clear()
    }
}

// The spring movement: the list is already where it goes, and each line follows by itself, a little after the one above it.
private class Springs {
    private class Move(val by: Float, val to: Int, val pace: Int) {
        var start = 0L
    }

    private val moves = mutableStateListOf<Move>()
    private var now by mutableLongStateOf(0L)

    fun add(by: Float, to: Int, pace: Int) {
        moves += Move(by, to, pace)
    }

    suspend fun run() {
        while (true) {
            snapshotFlow { moves.isNotEmpty() }.first { it }
            while (moves.isNotEmpty()) withFrameNanos { t ->
                now = t
                moves.forEach { if (it.start == 0L) it.start = t }
                moves.removeAll { t - it.start > 2_500_000_000L }
            }
        }
    }

    // How far a line still is from its place.
    fun of(i: Int): Float {
        if (moves.isEmpty()) return 0f
        // Read before anything else: a line that never asks for the time is never drawn again.
        val now = now
        var sum = 0f
        for (m in moves) {
            val late = (i - m.to).coerceIn(0, 7) * STAGGER[m.pace]
            val t = if (m.start == 0L) 0f else ((now - m.start) / 1e9f - late).coerceAtLeast(0f)
            sum += m.by * sprung(t, SPEED[m.pace])
        }
        return sum
    }

    private companion object {
        val STAGGER = floatArrayOf(0.06f, 0.04f, 0.025f)
        val SPEED = floatArrayOf(7.5f, 11f, 16f)
    }
}

// From 1 to 0, a little past it, and back.
internal fun sprung(t: Float, speed: Float, damping: Float = 0.55f): Float {
    val turn = speed * sqrt(1 - damping * damping)
    return exp(-damping * speed * t) * (cos(turn * t) + damping * speed / turn * sin(turn * t))
}

// When the list goes on to a line. Gliding starts slowly, so it may leave early; the others wait until the line before is over.
internal fun leaves(lines: List<LyricLine>, i: Int, move: String): Int {
    val before = lines.getOrNull(i - 1)
    val start = lines[i].start
    if (move == "glide") return maxOf(start - 400, before?.start ?: 0)
    return maxOf(start - if (move == "fade") 200 else 150, before?.let { minOf(it.start + it.dur, start) } ?: 0)
}

private fun Modifier.aboveThePlayer() = graphicsLayer { translationY = -Hidden.below.toFloat() }

@Composable
private fun Lines(l: Lyrics, modifier: Modifier) = BoxWithConstraints(modifier.fillMaxSize()) {
    val state = rememberLazyListState()
    var time by remember { mutableLongStateOf(Playback.exo.currentPosition) }
    // Words light up as they're sung: measured, they're a touch late without this. A line alone comes a bit earlier.
    val lead = if (l.lines.any { it.parts.isNotEmpty() }) 120 else 115
    LaunchedEffect(l) {
        if (!l.synced) return@LaunchedEffect
        val clock = Clock()
        try {
            while (true) withFrameNanos { time = clock.at(it, Playback.exo.currentPosition, Playback.exo.isPlaying, Playback.exo.playbackParameters.speed) + lead - Lyric.late(l) }
        } finally {
            if (clock.frames > 300) Log.i("Tunr", "lyrics moved for ${clock.frames} frames; the player's clock went back ${clock.backward} times and was off by up to ${clock.worst.toInt()} ms")
        }
    }
    val active by remember(l) { derivedStateOf { if (l.synced) l.lines.indexOfLast { it.start <= time } else -1 } }
    // The list moves a little before a line is sung, but never past one that hasn't started.
    val move = Prefs.lyricMove
    val target by remember(l, move) { derivedStateOf { if (l.synced) l.lines.indices.indexOfLast { leaves(l.lines, it, move) <= time } else -1 } }
    val springs = remember(l) { Springs() }
    LaunchedEffect(springs) { springs.run() }
    var reading by remember { mutableStateOf(false) }
    LaunchedEffect(l, Prefs.translate, Prefs.translateAll, Lyric.into(l)) { Lyric.translate(l) }
    val extra = Lyric.translated?.takeIf { it.first == Lyric.words(l) }?.second
    DisposableEffect(Unit) { onDispose { Picking.stop() } }
    BackHandler(Picking.on) { Picking.stop() }
    LaunchedEffect(Picking.on) { reading = Picking.on }
    LaunchedEffect(state) {
        state.interactionSource.interactions.collect { if (it is DragInteraction.Start) reading = true }
    }
    // Goes back to following the song a while after the last scroll.
    LaunchedEffect(reading, state.isScrollInProgress, Picking.on) {
        if (reading && !Picking.on && !state.isScrollInProgress) {
            delay(4000)
            reading = false
        }
    }
    val height = with(LocalDensity.current) { maxHeight.roundToPx() }
    val anchor = (height * 0.30f).toInt()
    var placed by remember { mutableStateOf(false) }
    val veil = remember { Animatable(1f) }
    // Fading: a picture of the lines as they were goes first, then they come up at their new place.
    val page = rememberGraphicsLayer()
    var before by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(target, reading, height) {
        if (reading || !l.synced) {
            before = null
            veil.animateTo(1f, tween(120))
            return@LaunchedEffect
        }
        val i = target.coerceAtLeast(0)
        while (true) {
            val seen = state.layoutInfo.visibleItemsInfo.find { it.index == i }
            if (seen == null || !placed) {
                state.scrollToItem(i)
                placed = true
                veil.animateTo(1f, tween(120))
                return@LaunchedEffect
            }
            // A finger resting on the list stops the glide, so it's finished afterwards.
            try {
                val pace = Prefs.lyricPace.coerceIn(0, 2)
                when (move) {
                    "spring" -> state.scrollBy(seen.offset.toFloat()).let { if (abs(it) > 1f) springs.add(it, i, pace) }
                    "fade" -> {
                        if (seen.offset != 0) {
                            before = page.toImageBitmap()
                            veil.snapTo(0f)
                            state.scrollToItem(i)
                        }
                        veil.animateTo(1f, tween(listOf(1_500, 1_000, 650)[pace], easing = LinearEasing))
                        before = null
                    }
                    else -> state.animateScrollBy(seen.offset.toFloat(), tween(listOf(1100, 750, 420)[pace], easing = GLIDE))
                }
                return@LaunchedEffect
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                delay(400)
            }
        }
    }
    // Lyrics without times roll at the song's own pace, from wherever they were left by hand.
    LaunchedEffect(l, reading, height) {
        if (reading || l.synced) return@LaunchedEffect
        fun at(): Float = state.layoutInfo.visibleItemsInfo.lastOrNull { it.offset <= anchor }?.let { it.index + (anchor - it.offset) / it.size.coerceAtLeast(1).toFloat() } ?: 0f
        fun due() = ((Playback.exo.currentPosition / Playback.duration.coerceAtLeast(1).toFloat() - 0.05f) / 0.9f).coerceIn(0f, 1f) * l.lines.size
        var moved = 0f
        if (placed) moved = at() - due() else state.scrollToItem(due().toInt(), -anchor)
        placed = true
        var last = due()
        while (true) {
            withFrameNanos { }
            // Started over, or moved back: from the top again, or from there.
            if (due() < last - 1) {
                moved = 0f
                state.scrollToItem(due().toInt(), -anchor)
            }
            last = due()
            if (!Playback.playing) continue
            val line = state.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: continue
            val step = (due() + moved - at()) * line * 0.03f
            if (step > 0.05f) state.scrollBy(step.coerceAtMost(line * 0.2f))
        }
    }
    val fade = Modifier.graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        alpha = if (move == "fade") 1f else veil.value
    }.drawWithContent {
        if (move == "fade") {
            val part = veil.value
            page.record { this@drawWithContent.drawContent() }
            before?.let { drawImage(it, alpha = 1f - EaseInOut.transform((part / 0.5f).coerceAtMost(1f))) }
            page.alpha = if (before == null) 1f else EaseInOut.transform(((part - 0.35f) / 0.65f).coerceAtLeast(0f))
            drawLayer(page)
        } else drawContent()
        drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.08f to Color.Black, 0.86f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
    }
    // The list's top edge is where the sung line rests; earlier lines stay in the padding.
    val rest = with(LocalDensity.current) { anchor.toDp() }
    LazyColumn(Modifier.fillMaxSize().then(fade), state, PaddingValues(top = if (l.synced) rest else 28.dp, bottom = if (l.synced) maxHeight - rest else 80.dp)) {
        itemsIndexed(l.lines) { i, line ->
            Line(line, l, if (move == "spring") Modifier.graphicsLayer { translationY = springs.of(i) } else Modifier, active == i, if (l.synced && !reading) i - active.coerceAtLeast(0) else 0, { time }, extra?.getOrNull(i), i in Picking.lines, hold = { if (line.text.isNotBlank() && !Picking.on) Picking.start(i) }) {
                if (Picking.on) {
                    if (line.text.isNotBlank()) Picking.tap(i)
                } else if (l.synced) {
                    Playback.seek((line.start + Lyric.late(l)).toLong())
                    reading = false
                    if (!Playback.playing) Playback.toggle()
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
                if (l.songwriters.isNotEmpty()) T(stringResource(R.string.player_lyrics_written_by, l.songwriters.joinToString(", ")), size = 13.sp, color = Ink.dim, lines = 3, height = 18.sp)
                T(stringResource(R.string.player_lyrics_source_name, l.provider), Modifier.padding(top = 4.dp), size = 13.sp, color = Ink.dim, lines = 2)
            }
        }
    }
    if (Picking.on) PickBar(Modifier.align(Alignment.BottomCenter).aboveThePlayer(), Picking.lines.sorted().mapNotNull { l.lines.getOrNull(it)?.text?.trim() })
    else if (reading && l.synced) Pill(stringResource(R.string.player_resume_autoscroll), Modifier.align(Alignment.BottomCenter).aboveThePlayer().padding(bottom = 14.dp), bright = true, small = true) { reading = false }
}

@Composable
private fun Line(line: LyricLine, l: Lyrics, modifier: Modifier, active: Boolean, away: Int, time: () -> Long, translated: String?, picked: Boolean, hold: () -> Unit, onTap: () -> Unit) {
    val look = Themes.now
    val steps = if (away < 0) look.past else look.upcoming
    // What the theme gives a line this far from the sung one.
    val step = if (active || !l.synced || away == 0 || steps.isEmpty()) null else steps[(abs(away) - 1).coerceAtMost(steps.lastIndex)]
    val scale by animateFloatAsState(if (active || !l.synced) 1f else look.restScale, tween(if (look.restScale < 0.9f) 320 else 166), label = "scale")
    val light by animateFloatAsState(if (active || !l.synced) 1f else step?.get(0) ?: if (away == 0) 0.75f else 0.55f, tween(330), label = "light")
    val soft by animateDpAsState(step?.get(1)?.dp ?: if (abs(away) < 2) 0.dp else (abs(away) - 1).coerceAtMost(4).times(0.9f).dp, tween(330), label = "soft")
    val side = side((line.agent == "v2" || line.agent == "v3") && !look.oneSide)
    val inks = Inks(look, line.agent, away < 0)
    Column(
        modifier.fillMaxWidth().clip(CardShape).then(if (picked) Modifier.background(Ink.fillStrong) else Modifier).tap(role = null, hold = hold, onTap = onTap).padding(horizontal = 24.dp, vertical = (look.lyricGap * lyricRoom()).dp)
            .then(if (soft > 0.dp) Modifier.blur(soft, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded) else Modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = light
                transformOrigin = TransformOrigin(side.origin, 0.5f)
            },
        horizontalAlignment = side.column,
    ) {
        if (line.instrumental || line.text.isBlank()) {
            Break(line, active, time)
            return@Column
        }
        val style = lyricStyle(look, side)
        val size = style.fontSize
        val roman = line.romanization?.takeIf { Prefs.romanize && it.isNotBlank() && it != line.text && l.language?.takeWhile(Char::isLetter)?.lowercase() !in Prefs.scripts }
        val alone = roman != null && Prefs.romanOnly
        val shown = remember(line, alone) { if (alone) line.romanized(roman) else line }
        val main = remember(shown) { shown.parts.filterNot { it.bg } }
        val behind = remember(shown) { shown.parts.filter { it.bg } }
        if (main.isEmpty()) Sung(shown.text, emptyList(), line, active || !l.synced, style, inks, time)
        else Sung(main.joinToString("") { it.text }.trimEnd(), main, line, active, style, inks, time)
        if (behind.isNotEmpty()) {
            val small = style.copy(fontSize = size * 0.7f, lineHeight = size * 0.9f, fontWeight = FontWeight.SemiBold)
            Box(Modifier.padding(top = 4.dp)) { Sung(behind.joinToString("") { it.text }, behind, line, active, small, inks, time) }
        }
        val extra = style.copy(fontSize = size * 0.55f, lineHeight = size * 0.72f, fontWeight = FontWeight.Medium, color = Ink.text.copy(alpha = 0.65f))
        if (roman != null && !alone) androidx.compose.foundation.text.BasicText(roman, Modifier.padding(top = 4.dp), extra)
        val into = Lyric.into(l)?.substringBefore('-')
        if (into != null && Prefs.translate) (line.translations.find { it.size == 2 && it[0].startsWith(into) }?.get(1) ?: translated)?.let {
            androidx.compose.foundation.text.BasicText(it, Modifier.padding(top = 4.dp), extra)
        }
    }
}

// The colors of a line's words, sung and unsung.
private class Inks(val look: Theme, agent: String?, past: Boolean) {
    val sung = look.sung(agent)
    val unsung = look.unsung(agent)
    // Burnt words stay burnt.
    val stays = past && look.bandColors.isNotEmpty()
    val glow = if (look.glow > 0) sung.copy(alpha = look.glow) else null
    val lift = look.bounce.getOrElse(0) { 0f }
    val grow = look.bounce.getOrElse(1) { 1f } - 1
    val moves = lift > 0 || look.rise > 0
}

// Sources also send parts without any letters.
internal fun spans(parts: List<LyricPart>): List<Pair<Int, Int>> {
    val starts = parts.indices.filter { i -> i == 0 || parts[i - 1].text.lastOrNull()?.isWhitespace() != false || parts[i].text.firstOrNull()?.isWhitespace() == true }
    return parts.indices.map { i ->
        val last = (starts.find { it > i } ?: parts.size) - 1
        parts[starts.last { it <= i }].start to parts[last].let { it.start + it.dur }
    }
}

// Dim words with a bright copy swept in over each as it's sung.
@Composable
private fun Sung(text: String, parts: List<LyricPart>, line: LyricLine, active: Boolean, style: TextStyle, inks: Inks, time: () -> Long) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val ranges = remember(parts) {
        var at = 0
        parts.map { p -> (at until at + p.text.length).also { at += p.text.length } }
    }
    // A word sung in several parts moves as one: when it starts and ends, for each part.
    val spans = remember(parts) { spans(parts) }
    val on = active || inks.stays
    val lit by animateFloatAsState(if (on) 1f else 0f, tween(if (on) 120 else 500), label = "lit")
    val whole = parts.isEmpty() || inks.look.fill == "line"
    androidx.compose.foundation.text.BasicText(
        text,
        Modifier.drawWithContent {
            val l = layout ?: return@drawWithContent
            val em = l.layoutInput.style.fontSize.toPx()
                        val stroke = inks.look.strokeColor
            // Compose keeps the last shadow and style it drew with, so each draw names its own.
            fun plain(color: Color) = drawText(l, color, shadow = Shadow.None, drawStyle = Fill)
            fun sung(alpha: Float) {
                plain(inks.sung.copy(alpha = alpha))
                if (stroke != null) drawText(l, stroke.copy(alpha = alpha), drawStyle = Stroke(em * 0.03f))
            }
            if (lit <= 0f || whole || !inks.moves) plain(inks.unsung)
            if (lit <= 0f) return@drawWithContent
            val now = time()
            // The glow alone, shrinking from when its word starts: its text is all but clear.
            fun glow(start: Int, dur: Int) {
                val left = 1 - (now - start) / (dur * 1.2f).coerceAtLeast(1200f)
                if (inks.glow == null || inks.stays || left <= 0f || left > 1f) return
                drawText(l, inks.sung.copy(alpha = 0.02f), shadow = Shadow(inks.glow.copy(alpha = inks.glow.alpha * lit), Offset.Zero, em * 0.28f * left), drawStyle = Fill)
            }
            if (whole) {
                glow(line.start, line.dur)
                return@drawWithContent sung(lit)
            }
            for ((i, p) in parts.withIndex()) {
                if (p.text.isBlank()) continue
                val dur = p.dur.coerceAtLeast(60)
                // It starts while the word before still fills, so quick words flow into each other.
                val early = (dur * 0.1f).coerceAtLeast(70f)
                val done = ((now - p.start + early) / (dur + early)).coerceIn(0f, 1f)
                if (done <= 0f && !inks.moves) continue
                val r = ranges[i]
                val back = l.getBidiRunDirection(r.first) == ResolvedTextDirection.Rtl
                val (from, to) = spans[i]
                val moved = ((now - from) / (to - from).coerceAtLeast(60).toFloat()).coerceIn(0f, 1f)
                val hop = sin(moved * PI.toFloat())
                val up = (inks.lift * em * hop + inks.look.rise.dp.toPx() * moved) * lit
                val places = boxes(l, r.first, r.last)
                // It reaches as far as the word is sung, and melts away at its edges.
                if (inks.glow != null && done > 0f && now - p.start < maxOf(p.dur * 1.2f, 1200f)) for (box in places) {
                    val far = em * 0.35f
                    val area = if (back) Rect(box.right - box.width * done - far, box.top - far * 0.6f, box.right + far, box.bottom + far * 0.6f)
                    else Rect(box.left - far, box.top - far * 0.6f, box.left + box.width * done + far, box.bottom + far * 0.6f)
                    fun soft(size: Float) = (far / size).coerceAtMost(0.5f).let { arrayOf(0f to Color.Transparent, it to Color.Black, 1 - it to Color.Black, 1f to Color.Transparent) }
                    drawContext.canvas.saveLayer(area, Paint())
                    clipRect(area.left, area.top, area.right, area.bottom) {
                        glow(p.start, p.dur)
                        drawRect(Brush.horizontalGradient(*soft(area.width), startX = area.left, endX = area.right), blendMode = BlendMode.DstIn)
                        drawRect(Brush.verticalGradient(*soft(area.height), startY = area.top, endY = area.bottom), blendMode = BlendMode.DstIn)
                    }
                    drawContext.canvas.restore()
                }
                for (box in places) withTransform({
                    translate(0f, -up)
                    scale(1 + inks.grow * hop * lit, 1 + inks.grow * hop * lit, box.center)
                    clipRect(box.left - 1, box.top, box.right + 1, box.bottom)
                }) {
                    if (inks.moves) plain(inks.unsung)
                    when {
                        done <= 0f -> {}
                        done >= 1f -> sung(lit)
                        inks.look.fill == "word" -> sung(lit * (done * 3).coerceAtMost(1f))
                        else -> {
                            val band = inks.look.bandColors
                            val soft = (box.width * if (band.isEmpty()) 0.35f else 0.9f).coerceAtLeast(12f)
                            val edge = (box.width + soft) * done
                            val (dim, lead) = if (back) box.right - edge + soft to box.right - edge else box.left + edge - soft to box.left + edge
                            val colors = if (band.isEmpty()) listOf(inks.sung, inks.sung.copy(alpha = 0f)) else listOf(inks.sung) + band.asReversed() + band.first().copy(alpha = 0f)
                            drawText(l, Brush.horizontalGradient(colors, dim, lead), alpha = lit, shadow = Shadow.None, drawStyle = Fill)
                        }
                    }
                }
            }
        },
        style = style.copy(color = Color.White),
        onTextLayout = { layout = it },
    )
}

// Where a word is drawn: one box, or more when it wraps.
private fun boxes(l: TextLayoutResult, first: Int, last: Int): List<Rect> {
    val end = minOf(last, l.layoutInput.text.length - 1)
    if (first > end) return emptyList()
    return (l.getLineForOffset(first)..l.getLineForOffset(end)).mapNotNull { n ->
        val a = maxOf(first, l.getLineStart(n))
        val b = minOf(end, l.getLineEnd(n) - 1)
        if (a > b) return@mapNotNull null
        val (x, y) = l.getBoundingBox(a) to l.getBoundingBox(b)
        Rect(minOf(x.left, y.left), l.getLineTop(n), maxOf(x.right, y.right), l.getLineBottom(n))
    }
}

// Three dots filling up through a stretch nobody sings over.
@Composable
private fun Break(line: LyricLine, active: Boolean, time: () -> Long) = androidx.compose.foundation.Canvas(Modifier.padding(vertical = 8.dp).then(Modifier.fillMaxWidth(0.2f)).padding(vertical = 6.dp)) {
    val done = if (active) ((time() - line.start) / line.dur.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f) else 0f
    repeat(3) { i ->
        val on = (done * 3 - i).coerceIn(0f, 1f)
        drawCircle(Ink.bright.copy(alpha = 0.3f + 0.7f * on), 5.dp.toPx() * (0.85f + 0.25f * on), androidx.compose.ui.geometry.Offset(8.dp.toPx() + i * 20.dp.toPx(), 0f))
    }
}
