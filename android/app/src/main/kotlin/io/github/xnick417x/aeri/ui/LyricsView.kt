package io.github.xnick417x.aeri.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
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
import androidx.compose.ui.unit.sp
import io.github.xnick417x.aeri.R
import io.github.xnick417x.aeri.data.LyricLine
import io.github.xnick417x.aeri.data.LyricPart
import io.github.xnick417x.aeri.data.Lyrics
import io.github.xnick417x.aeri.data.Prefs
import io.github.xnick417x.aeri.play.Lyric
import io.github.xnick417x.aeri.play.Playback
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

@Composable
fun LyricsView(modifier: Modifier = Modifier) {
    val now = Lyric.now
    val problem = Lyric.problem
    when {
        now != null -> androidx.compose.runtime.key(Playback.track?.id, now.provider) { Lines(now, modifier) }
        Lyric.loading -> Box(modifier.fillMaxSize(), Alignment.Center) { Spinner() }
        problem != null -> Box(modifier.fillMaxSize(), Alignment.Center) { Problem(problem) { Lyric.load(Playback.track, again = true) } }
        else -> Box(modifier.fillMaxSize(), Alignment.Center) { Note(stringResource(R.string.player_no_lyrics), glyph = Glyph.MicVocal) }
    }
}

private val GLIDE = CubicBezierEasing(0.86f, 0f, 0.2f, 1f)

@Composable
private fun Lines(l: Lyrics, modifier: Modifier) = BoxWithConstraints(modifier.fillMaxSize()) {
    val state = rememberLazyListState()
    var time by remember { mutableLongStateOf(Playback.exo.currentPosition) }
    // Word timing is shown a touch early, as on the desktop, so it feels on the beat.
    val lead = if (l.sync == "Word") 150 else 115
    LaunchedEffect(l) {
        if (l.synced) while (true) withFrameNanos { time = Playback.exo.currentPosition + lead - Lyric.shift }
    }
    val active by remember(l) { derivedStateOf { if (l.synced) l.lines.indexOfLast { it.start <= time } else -1 } }
    val target by remember(l) { derivedStateOf { if (l.synced) l.lines.indexOfLast { it.start <= time + 400 } else -1 } }
    var reading by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        state.interactionSource.interactions.collect { if (it is DragInteraction.Start) reading = true }
    }
    // Goes back to following the song a while after the last scroll.
    LaunchedEffect(reading, state.isScrollInProgress) {
        if (reading && !state.isScrollInProgress) {
            delay(6000)
            reading = false
        }
    }
    val height = with(LocalDensity.current) { maxHeight.roundToPx() }
    val anchor = (height * 0.30f).toInt()
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(target, reading, height) {
        if (reading || !l.synced) return@LaunchedEffect
        val i = target.coerceAtLeast(0)
        val seen = state.layoutInfo.visibleItemsInfo.find { it.index == i }
        if (seen == null || !placed) {
            state.scrollToItem(i)
            placed = true
        } else {
            state.animateScrollBy(seen.offset.toFloat(), tween(750, easing = GLIDE))
        }
    }
    val fade = Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.08f to Color.Black, 0.86f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
    }
    // The list's top edge is where the sung line rests; earlier lines stay in the padding.
    val rest = with(LocalDensity.current) { anchor.toDp() }
    LazyColumn(Modifier.fillMaxSize().then(fade), state, PaddingValues(top = if (l.synced) rest else 28.dp, bottom = if (l.synced) maxHeight - rest else 80.dp)) {
        itemsIndexed(l.lines) { i, line ->
            Line(line, l, active == i, if (l.synced && !reading) abs(i - active.coerceAtLeast(0)) else 0, { time }) {
                if (l.synced) {
                    Playback.seek((line.start + Lyric.shift).toLong())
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
    if (reading && l.synced) Pill(stringResource(R.string.player_resume_autoscroll), Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp), bright = true, small = true) { reading = false }
}

@Composable
private fun Line(line: LyricLine, l: Lyrics, active: Boolean, away: Int, time: () -> Long, onTap: () -> Unit) {
    val scale by animateFloatAsState(if (active || !l.synced) 1f else 0.95f, tween(166), label = "scale")
    val light by animateFloatAsState(if (active || !l.synced) 1f else if (away == 0) 0.75f else 0.55f, tween(330), label = "light")
    val soft by animateDpAsState(if (away < 2) 0.dp else (away - 1).coerceAtMost(4).times(0.9f).dp, tween(330), label = "soft")
    val right = line.agent == "v2"
    val size = (28 * Prefs.lyricSize).sp
    Column(
        Modifier.fillMaxWidth().clip(CardShape).tap(enabled = l.synced, role = null, onTap = onTap).padding(horizontal = 24.dp, vertical = 11.dp)
            .then(if (soft > 0.dp) Modifier.blur(soft, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded) else Modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = light
                transformOrigin = TransformOrigin(if (right) 1f else 0f, 0.5f)
            },
        horizontalAlignment = if (right) Alignment.End else Alignment.Start,
    ) {
        if (line.instrumental || line.text.isBlank()) {
            Break(line, active, time)
            return@Column
        }
        val style = TextStyle(fontFamily = Fonts.inter, fontSize = size, lineHeight = size * 1.25f, fontWeight = FontWeight.ExtraBold, textAlign = if (right) TextAlign.End else TextAlign.Start)
        val main = remember(line) { line.parts.filterNot { it.bg } }
        val behind = remember(line) { line.parts.filter { it.bg } }
        if (main.isEmpty()) Sung(line.text, emptyList(), line, active || !l.synced, style, time)
        else Sung(main.joinToString("") { it.text }, main, line, active, style, time)
        if (behind.isNotEmpty()) {
            val small = style.copy(fontSize = size * 0.7f, lineHeight = size * 0.9f, fontWeight = FontWeight.SemiBold)
            Box(Modifier.padding(top = 4.dp)) { Sung(behind.joinToString("") { it.text }, behind, line, active, small, time) }
        }
        val extra = style.copy(fontSize = size * 0.55f, lineHeight = size * 0.72f, fontWeight = FontWeight.Medium, color = Ink.text.copy(alpha = 0.65f))
        line.romanization?.takeIf { Prefs.romanize && it.isNotBlank() && it != line.text }?.let { androidx.compose.foundation.text.BasicText(it, Modifier.padding(top = 4.dp), extra) }
        val mine = Locale.getDefault().language
        line.translations.find { it.size == 2 && it[0].startsWith(mine) && l.language?.startsWith(mine) != true }?.takeIf { Prefs.translate }?.let {
            androidx.compose.foundation.text.BasicText(it[1], Modifier.padding(top = 4.dp), extra)
        }
    }
}

// Dim words with a bright copy swept in over each as it's sung.
@Composable
private fun Sung(text: String, parts: List<LyricPart>, line: LyricLine, active: Boolean, style: TextStyle, time: () -> Long) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val ranges = remember(parts) {
        var at = 0
        parts.map { p -> (at until at + p.text.length).also { at += p.text.length } }
    }
    val lit by animateFloatAsState(if (active) 1f else 0f, tween(if (active) 120 else 500), label = "lit")
    androidx.compose.foundation.text.BasicText(
        text,
        Modifier.drawWithContent {
            val l = layout ?: return@drawWithContent
            drawText(l, Color.White.copy(alpha = 0.36f))
            if (lit <= 0f) return@drawWithContent
            if (parts.isEmpty()) {
                drawText(l, Color.White.copy(alpha = lit))
                return@drawWithContent
            }
            val now = time()
            for ((i, p) in parts.withIndex()) {
                if (p.text.isBlank()) continue
                val dur = p.dur.coerceAtLeast(60)
                val done = ((now - p.start + dur * 0.1f) / (dur * 1.1f)).coerceIn(0f, 1f)
                if (done <= 0f) continue
                val r = ranges[i]
                for (box in boxes(l, r.first, r.last)) {
                    val back = l.getBidiRunDirection(r.first) == ResolvedTextDirection.Rtl
                    clipRect(box.left - 1, box.top, box.right + 1, box.bottom) {
                        if (done >= 1f) {
                            drawText(l, Color.White.copy(alpha = lit))
                        } else {
                            val soft = (box.width * 0.35f).coerceAtLeast(12f)
                            val edge = (box.width + soft) * done
                            val (from, to) = if (back) box.right - edge + soft to box.right - edge else box.left + edge - soft to box.left + edge
                            drawText(l, Brush.horizontalGradient(listOf(Color.White, Color.Transparent), from, to), alpha = lit)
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
        drawCircle(Color.White.copy(alpha = 0.3f + 0.7f * on), 5.dp.toPx() * (0.85f + 0.25f * on), androidx.compose.ui.geometry.Offset(8.dp.toPx() + i * 20.dp.toPx(), 0f))
    }
}

@Composable
fun LyricsMenu() = Sheet(stringResource(R.string.settings_lyrics)) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val copied = stringResource(R.string.player_lyrics_copied)
    val sync = mapOf("Word" to R.string.player_sync_word, "Line" to R.string.player_sync_line, "None" to R.string.player_sync_none)
    Lyric.sources.forEachIndexed { i, l ->
        MenuRow(if (i == Lyric.picked) Glyph.Check else null, l.provider, detail = stringResource(sync[l.sync] ?: R.string.player_sync_none)) { Lyric.picked = i }
    }
    Lyric.now?.takeIf { it.synced }?.let {
        androidx.compose.foundation.layout.Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            T(stringResource(R.string.player_timing), Modifier.weight(1f), size = 15.sp, weight = FontWeight.Medium)
            Pill("−", small = true) { Lyric.shift -= 100 }
            T("%+.1f s".format(Lyric.shift / 1000f), Modifier.padding(horizontal = 10.dp), size = 13.sp, color = Ink.dim)
            Pill("+", small = true) { Lyric.shift += 100 }
        }
    }
    Lyric.now?.let { l ->
        MenuRow(Glyph.Copy, stringResource(R.string.player_copy_lyrics)) {
            Sheets.close()
            val clip = context.getSystemService(android.content.ClipboardManager::class.java)
            clip.setPrimaryClip(android.content.ClipData.newPlainText(null, l.lines.joinToString("\n") { it.text }))
            Toasts.show(copied)
        }
        l.credit?.let { url -> MenuRow(Glyph.Globe, stringResource(R.string.player_lyrics_from_unison)) { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) } }
    }
}
