package io.github.xnick417x.tunr.ui

import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.Job
import androidx.compose.runtime.MutableFloatState
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import coil3.compose.AsyncImage
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Card
import io.github.xnick417x.tunr.data.Hidden
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Shelf
import io.github.xnick417x.tunr.data.Target
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.at
import io.github.xnick417x.tunr.data.clock
import io.github.xnick417x.tunr.data.places
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.play.Downloads
import io.github.xnick417x.tunr.play.Now
import io.github.xnick417x.tunr.play.Streams
import io.github.xnick417x.tunr.play.Unwanted
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// Room a page leaves at its top and bottom for the bars floating over it.
val LocalRoom = compositionLocalOf { PaddingValues() }

@Composable
fun Cover(thumbs: List<Thumb>, size: Dp, modifier: Modifier = Modifier, shape: Shape = CardShape, id: String? = null, align: Alignment = Alignment.Center) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val px = with(density) { size.roundToPx() }
    val done = id != null && Downloads.has(id)
    val kept = remember(id, done) { id?.let(Downloads::cover) }
    // A large one asks for the sharpest picture, over the one the phone has already.
    val large = size > 300.dp
    var missing by remember(thumbs, px, kept) { mutableIntStateOf(0) }
    // Lists are made of many of these, so the other addresses are only worked out when the first one fails.
    val from = remember(thumbs, px, kept, missing) {
        if (missing == 0 && !large) kept ?: thumbs.at(px)
        else (if (large) thumbs.places(px) + listOfNotNull(kept) else listOfNotNull(kept) + thumbs.places(px)).getOrNull(missing)
    }
    Box(modifier.clip(shape).background(Ink.fill), Alignment.Center) {
        if (large && from != null) Picture(kept ?: thumbs.at(with(density) { 46.dp.roundToPx() }) ?: from, align) {}
        if (from == null) Icon(Glyph.Music, size = size.coerceAtMost(60.dp) / 2, color = Ink.faint)
        else Picture(from, align) { missing++ }
    }
}

@Composable
private fun Picture(from: Any, align: Alignment, onMissing: () -> Unit) {
    // Only pictures of videos may have black bars above and below, which are left out this way.
    if (from !is String || "ytimg.com" !in from) return AsyncImage(from, null, Modifier.fillMaxSize(), onError = { onMissing() }, alignment = align, contentScale = ContentScale.Crop)
    var zoom by remember(from) { mutableFloatStateOf(1f) }
    AsyncImage(from, null, Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom }, onSuccess = {
        val (w, h) = it.result.image.width to it.result.image.height
        if (abs(w * 3 - h * 4) < h / 20) zoom = 1.37f
    }, onError = { onMissing() }, alignment = align, contentScale = ContentScale.Crop)
}

// How far a cover's colors reach on below it, as a part of its height.
const val REACH = 1.4f

// The blurred colors of a cover, mirrored at its lower edge, going over into the page.
@Composable
fun CoverGlow(thumbs: List<Thumb>, id: String?, ratio: Float, from: Float = 0.42f, solid: () -> Float = { 0f }) {
    val bg = Ink.bg
    val part = BiasAlignment(Focus.of(thumbs, ratio), 0f)
    val one = Modifier.fillMaxWidth().aspectRatio(ratio)
    // Deeper toward the bottom, where the title is, so it's readable on a bright cover too.
    Box(Modifier.fillMaxWidth().aspectRatio(ratio / REACH).melts(from, bg, solid).clipToBounds()) {
        Column(Modifier.fillMaxSize().graphicsLayer { renderEffect = BlurEffect(52.dp.toPx(), 52.dp.toPx(), TileMode.Clamp) }) {
            Cover(thumbs, 120.dp, one, RectangleShape, id, part)
            Box(Modifier.weight(1f).fillMaxWidth().wrapContentHeight(Alignment.Top, true)) {
                Cover(thumbs, 120.dp, one.graphicsLayer { scaleY = -1f }, RectangleShape, id, part)
            }
        }
    }
}

// A cover from edge to edge that melts into its own colors, and those into the page.
@Composable
fun WideCover(thumbs: List<Thumb>, id: String?, ratio: Float, from: Float = 0.46f, first: List<Thumb>? = null, solid: () -> Float = { 0f }, scale: () -> Float = { 1f }, firm: () -> Float = solid, glow: Boolean = true) = Box {
    if (glow) CoverGlow(thumbs, id, ratio, from * 0.9f)
    Box(Modifier.fillMaxWidth().aspectRatio(ratio).melts(from, null, firm).clipToBounds()) {
        // Taller than wide it shows a part of the cover: laid out whole, so it can shrink to all of it.
        val part = Focus.of(thumbs, ratio)
        val whole = (if (ratio >= 1f) Modifier.fillMaxSize() else Modifier.wrapContentWidth(BiasAlignment.Horizontal(part), true).fillMaxHeight().aspectRatio(1f, true)).graphicsLayer {
            val s = if (ratio >= 1f) 0f else solid()
            scaleX = lerp(scale(), minOf(ratio, 1f), s)
            scaleY = scaleX
            translationX = size.width * (1f - ratio) / 2 * part * s
        }
        // The one already there stays below until this one has loaded.
        if (first != null) Cover(first, 120.dp, whole, RectangleShape)
        Cover(thumbs, 620.dp, whole, RectangleShape, id)
    }
}

// Three bars moving on the row that plays.
@Composable
fun Playing(modifier: Modifier = Modifier, color: Color = Color.White) {
    val on = Now.playing
    val move = rememberInfiniteTransition(label = "bars")
    val a by move.animateFloat(0.3f, 1f, infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    val b by move.animateFloat(1f, 0.25f, infiniteRepeatable(tween(560, easing = LinearEasing), RepeatMode.Reverse), label = "b")
    Canvas(modifier.size(16.dp)) {
        val w = size.width / 5
        listOf(a, b, (a + b) / 2).forEachIndexed { i, v ->
            val h = size.height * if (on) v else 0.3f
            drawRoundRect(color, Offset(w * 2 * i, size.height - h), Size(w, h), CornerRadius(w / 2))
        }
    }
}

@Composable
fun Explicit(modifier: Modifier = Modifier.padding(start = 5.dp)) = Box(modifier.size(13.dp).clip(RoundedCornerShape(3.dp)).background(Ink.dim), Alignment.Center) {
    T("E", size = 9.sp, weight = FontWeight.ExtraBold, color = Ink.bg, height = 11.sp)
}

// A broadcast, until playing it shows that it's over.
@Composable
fun OnAir(t: Track, modifier: Modifier = Modifier.padding(start = 6.dp)) {
    if (t.live == null || t.duration != null || Streams.known[t.id]?.live == false) return
    Box(modifier.clip(RoundedCornerShape(4.dp)).background(Ink.red).padding(horizontal = 5.dp, vertical = 1.dp), Alignment.Center) {
        T(stringResource(if (t.live == "station") R.string.station else R.string.live), size = 9.5.sp, weight = FontWeight.ExtraBold, color = Color.White, height = 12.sp)
    }
}

// What is said of an album, with its E in front.
@Composable
fun About(explicit: Boolean, modifier: Modifier = Modifier, text: @Composable () -> Unit) = Row(modifier) {
    if (explicit) Explicit(Modifier.padding(top = 1.dp, end = 5.dp))
    text()
}

fun count(n: Long): String = android.icu.text.CompactDecimalFormat.getInstance(java.util.Locale.getDefault(), android.icu.text.CompactDecimalFormat.CompactStyle.SHORT).format(n)

@Composable
fun Track.line(): String = listOfNotNull(
    artist.ifEmpty { null },
    album?.name?.ifEmpty { null } ?: plays?.let { stringResource(R.string.plays, count(it)) },
).joinToString(" • ")

@Composable
fun TrackRow(
    t: Track,
    modifier: Modifier = Modifier,
    number: Int? = null,
    place: Pair<Int, Int>? = null,
    current: Boolean = Now.track?.id == t.id,
    time: Boolean = false,
    menu: () -> Unit = { Sheets.show { TrackMenu(t) } },
    trailing: (@Composable () -> Unit)? = null,
    dim: Boolean = Hidden.hides(t),
    picked: Boolean? = null,
    swipe: Boolean = false,
    onTap: () -> Unit,
) = Box(modifier) {
    val touch = rememberTouch()
    val spot = remember { Place() }
    val pull = if (swipe && picked == null) remember { mutableFloatStateOf(0f) } else null
    if (pull != null) NextMark(pull)
    Row(
        (if (pull != null) Modifier.pullsNext(t, pull) else Modifier).arrive().alpha(if (dim) 0.4f else 1f).squeeze(touch, 0.95f).fillMaxWidth().height(60.dp).clip(CardShape).background(if (current || picked == true) Ink.fill else Color.Transparent).tap(hold = if (picked == null) menu else onTap, touch = touch) {
            // In the queue the song itself can be there twice.
            if (picked == null) {
                if (trailing == null && Now.reopen(t)) return@tap
                Fly.ready(t, spot.rect)
            }
            onTap()
        }.padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Which song of how many it is, beside its cover.
        place?.let { (n, all) -> T("$n", Modifier.padding(end = 10.dp).width((all.toString().length * 9 + 3).coerceAtLeast(21).dp), color = if (current) LocalAccent.current else Ink.dim, size = 13.sp, align = TextAlign.End) }
        if (number != null) {
            Box(Modifier.width(30.dp).at(spot), Alignment.Center) { if (current) Playing(color = LocalAccent.current) else T("$number", color = Ink.dim, size = 14.sp) }
        } else {
            Box(contentAlignment = Alignment.Center) {
                Cover(t.thumbs, 44.dp, Modifier.size(44.dp).at(spot), ThumbShape, t.id)
                Shows(current) { Box(Modifier.size(44.dp).clip(ThumbShape).background(Color.Black.copy(alpha = 0.55f)), Alignment.Center) { Playing() } }
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(t.title, Modifier.weight(1f, fill = false), size = 14.5.sp, weight = FontWeight.SemiBold, color = if (current) LocalAccent.current else Ink.text)
                if (t.explicit) Explicit()
                OnAir(t)
            }
            Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Downloads.all[t.id]?.let { d ->
                    if (d.done) Icon(Glyph.CircleCheck, Modifier.padding(end = 5.dp), 12.dp, LocalAccent.current)
                    else if (d.failed == null) Ring(d.part, Modifier.padding(end = 5.dp).size(12.dp))
                }
                T(t.line(), size = 12.5.sp, color = Ink.dim)
            }
        }
        if (time) t.duration?.let { T(clock(it.toLong()), Modifier.padding(start = 8.dp), size = 12.5.sp, color = Ink.dim) }
        if (picked != null) Tick(picked) else if (trailing != null) trailing() else IconButton(Glyph.EllipsisVertical, stringResource(R.string.ui_song_options), icon = 18.dp, color = Ink.dim, onTap = menu)
    }
}

private val PULL = 84.dp

// Pulled to the right, a song plays next.
@Composable
private fun Modifier.pullsNext(t: Track, pull: MutableFloatState): Modifier {
    val haptic = LocalHapticFeedback.current
    val far = with(LocalDensity.current) { PULL.toPx() }
    val told = stringResource(R.string.plays_next)
    var back by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    // Set at once: a movement that came in late would stop the way back and leave the row aside.
    val drag = rememberDraggableState { d ->
        val was = pull.floatValue
        pull.floatValue = (was + d * if (was > far) 0.25f else 0.8f).coerceIn(0f, far * 1.4f)
        if (was < far && pull.floatValue >= far) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
    }
    return draggable(drag, Orientation.Horizontal, onDragStarted = { back?.cancel() }, onDragStopped = {
        if (pull.floatValue >= far) {
            Now.playNext(listOf(t))
            Toasts.show(told)
        }
        back = scope.launch { animate(pull.floatValue, 0f, animationSpec = Motion.settle()) { v, _ -> pull.floatValue = v } }
    }).graphicsLayer { translationX = pull.floatValue }
}

@Composable
private fun BoxScope.NextMark(pull: MutableFloatState) {
    val far = with(LocalDensity.current) { PULL.toPx() }
    val shown by remember { derivedStateOf { pull.floatValue > 0f } }
    if (shown) Box(Modifier.align(Alignment.CenterStart).padding(start = 22.dp).graphicsLayer {
        val part = (pull.floatValue / far).coerceIn(0f, 1f)
        alpha = part
        scaleX = 0.6f + 0.4f * part
        scaleY = scaleX
    }) { Icon(Glyph.ListStart, size = 24.dp, color = LocalAccent.current) }
}

@Composable
private fun Shows(on: Boolean, content: @Composable () -> Unit) {
    if (!on) return
    val grow = remember { Animatable(0.4f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, Motion.bounce()) }
    Box(Modifier.graphicsLayer {
        scaleX = grow.value
        scaleY = grow.value
        alpha = grow.value.coerceAtMost(1f)
    }) { content() }
}

@Composable
fun Ring(part: Float, modifier: Modifier = Modifier, color: Color = LocalAccent.current) = Canvas(modifier) {
    val w = size.minDimension / 7
    val stroke = androidx.compose.ui.graphics.drawscope.Stroke(w)
    drawCircle(Ink.veil(0.25f), size.minDimension / 2 - w / 2, style = stroke)
    if (part > 0) drawArc(color, -90f, 360 * part, false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = stroke)
}

fun openCard(c: Card) = Nav.open(c.target)

@Composable
fun CardItem(c: Card, width: Dp, modifier: Modifier = Modifier) {
    val song = (c.target as? Target.Song)?.track
    val menu = { Sheets.show { if (song != null) TrackMenu(song) else CardMenu(c) } }
    val touch = rememberTouch()
    val place = remember { Place() }
    val open = {
        if (song != null) {
            Fly.ready(song, place.rect)
            openCard(c)
        } else Nav.from(place.rect?.let { Nav.Origin(it, c.thumbs, c.round) }) { openCard(c) }
    }
    Column(modifier.arrive().squeeze(touch).width(width).clip(CardShape).tap(hold = menu, touch = touch, onTap = open), horizontalAlignment = if (c.round) Alignment.CenterHorizontally else Alignment.Start) {
        Box(contentAlignment = Alignment.Center) {
            Cover(c.thumbs, width, Modifier.fillMaxWidth().aspectRatio(1f).at(place), if (c.round) CircleShape else CardShape, song?.id)
            Shows(song != null && Now.track?.id == song.id) { Box(Modifier.size(width).clip(CardShape).background(Color.Black.copy(alpha = 0.5f)), Alignment.Center) { Playing(Modifier.size(26.dp)) } }
        }
        T(c.title, Modifier.padding(top = 8.dp), size = 13.5.sp, weight = FontWeight.SemiBold, lines = if (c.round) 1 else 2, align = if (c.round) TextAlign.Center else TextAlign.Start, height = 17.sp)
        if (c.subtitle.isNotEmpty()) About(c.explicit, Modifier.padding(top = 2.dp, bottom = 4.dp)) { T(c.subtitle, size = 12.sp, color = Ink.dim, lines = if (c.round) 1 else 2, align = if (c.round) TextAlign.Center else TextAlign.Start, height = 15.sp) }
    }
}

@Composable
fun Heading(title: String, modifier: Modifier = Modifier, over: String? = null, action: String? = null, onShuffle: (() -> Unit)? = null, onAction: () -> Unit = {}) = Row(
    modifier.arrive().fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 26.dp, bottom = 10.dp),
    verticalAlignment = Alignment.Bottom,
) {
    Column(Modifier.weight(1f)) {
        if (!over.isNullOrEmpty()) T(over.uppercase(), Modifier.padding(bottom = 3.dp), size = 10.5.sp, weight = FontWeight.SemiBold, color = Ink.dim)
        T(title, size = 20.sp, weight = FontWeight(Themes.now.headWeight))
    }
    if (onShuffle != null) IconButton(Glyph.Shuffle, stringResource(R.string.ui_shuffle), Modifier.offset(y = 3.dp), size = 30.dp, icon = 16.dp, color = Ink.soft, onTap = onShuffle)
    if (action != null) Box(Modifier.offset(y = 3.dp)) { Plain(action, 13.sp, onTap = onAction) }
}

// A button without a background: words, with an icon before them on the big ones of a page.
@Composable
fun Plain(label: String, size: TextUnit = 15.sp, glyph: String? = null, tall: Boolean = false, color: Color = Ink.soft, onTap: () -> Unit) {
    val touch = rememberTouch()
    Row(
        Modifier.squeeze(touch).height(if (tall) 42.dp else 30.dp).clip(RoundedCornerShape(10.dp)).tap(touch = touch, onTap = onTap).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph == Glyph.Play) PlayShape(false, Modifier.padding(end = 8.dp).size(13.dp), color) else if (glyph != null) Icon(glyph, Modifier.padding(end = 8.dp), 18.dp, color)
        T(label, size = size, weight = if (tall) FontWeight.SemiBold else FontWeight.Medium, color = color)
    }
}

@Composable
fun Pill(label: String, modifier: Modifier = Modifier, glyph: String? = null, bright: Boolean = false, small: Boolean = false, on: Boolean = false, onTap: () -> Unit) {
    val ink by animateColorAsState(if (bright || on) Ink.bg else Ink.text, label = "ink")
    val back by animateColorAsState(if (bright || on) Ink.bright else Ink.fillStrong, label = "pill")
    val touch = rememberTouch()
    Row(
        modifier.squeeze(touch).height(if (small) 32.dp else 42.dp).clip(Themes.now.pill).background(back).tap(touch = touch, onTap = onTap).padding(horizontal = if (small) 13.dp else 18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph == Glyph.Play) PlayShape(false, Modifier.padding(end = 8.dp).size(13.dp), ink) else if (glyph != null) Icon(glyph, Modifier.padding(end = 8.dp), 17.dp, ink)
        T(label, size = if (small) 12.5.sp else 14.sp, weight = FontWeight.SemiBold, color = ink)
    }
}

// Solid play and pause, as on the parent's white button.
@Composable
fun PlayShape(pause: Boolean, modifier: Modifier, color: Color) = Canvas(modifier) {
    val (w, h) = size.width to size.height
    if (pause) {
        val bar = Size(w * 0.30f, h)
        drawRoundRect(color, Offset(w * 0.08f, 0f), bar, CornerRadius(w * 0.09f))
        drawRoundRect(color, Offset(w * 0.62f, 0f), bar, CornerRadius(w * 0.09f))
    } else {
        val r = w * 0.10f
        val p = Path().apply {
            moveTo(w * 0.14f + r, r * 0.6f)
            lineTo(w - r, h / 2 - r * 0.7f)
            quadraticTo(w + r * 0.2f, h / 2, w - r, h / 2 + r * 0.7f)
            lineTo(w * 0.14f + r, h - r * 0.6f)
            quadraticTo(w * 0.14f, h, w * 0.14f, h - r * 1.6f)
            lineTo(w * 0.14f, r * 1.6f)
            quadraticTo(w * 0.14f, 0f, w * 0.14f + r, r * 0.6f)
            close()
        }
        drawPath(p, color)
    }
}

@Composable
fun PlayButton(size: Dp, modifier: Modifier = Modifier, white: Boolean = false, onTap: () -> Unit = Now::toggle) {
    val on = Now.playing || Now.loading
    val label = stringResource(if (on) R.string.ui_pause else R.string.ui_play)
    val look = Themes.now.play
    val back = if (white) Color.White else if (look == "disc") Ink.bright else if (look == "ghost") Ink.fillStrong else Color.Transparent
    val ink = if (white) Color.Black else if (look == "disc") Ink.bg else Ink.text
    val touch = rememberTouch()
    Box(modifier.squeeze(touch, 0.88f).size(size).clip(CircleShape).background(back).semantics { contentDescription = label }.tap(touch = touch, onTap = onTap), Alignment.Center) {
        // One shape shrinks away while the next one grows in.
        AnimatedContent(if (Now.loading) null else on, transitionSpec = { (fadeIn(tween(160)) + scaleIn(Motion.bounce(), 0.4f)) togetherWith (fadeOut(tween(110)) + scaleOut(tween(140), 0.4f)) using null }, contentAlignment = Alignment.Center, label = "play") { shown ->
            val own = shown?.let { drawnFor(if (it) Glyph.Pause else Glyph.Play) }
            if (shown == null) Spinner(Modifier.size(size * 0.5f), ink) else if (own != null) DrawnIcon(own, Modifier, size * if (look == "bare") 0.7f else 0.5f, ink) else PlayShape(shown, Modifier.size(size * if (look == "bare") 0.52f else 0.36f), ink)
        }
    }
}

// Counts the ratings given here, once each shows. A song that comes up rated already isn't one.
@Composable
private fun rated(on: Boolean, taps: Int): Int {
    var seen by remember { mutableIntStateOf(taps) }
    var times by remember { mutableIntStateOf(0) }
    LaunchedEffect(on) {
        if (on && taps != seen) times++
        seen = taps
    }
    return times
}

@Composable
fun Dislike(on: Boolean, onTap: () -> Unit) {
    val color = LocalAccent.current
    var taps by remember { mutableIntStateOf(0) }
    val times = rated(on, taps)
    val own = drawnFor(Glyph.ThumbsDown)
    IconButton(Glyph.ThumbsDown, stringResource(if (on) R.string.ui_remove_dislike else R.string.ui_dislike_song), if (own?.burst == true) Modifier.bursts(times, false, color, 21.dp) else Modifier, color = if (on) color else Ink.text, fill = color.copy(alpha = 0.45f).takeIf { on }) {
        taps++
        onTap()
    }
}

@Composable
fun Heart(on: Boolean, modifier: Modifier = Modifier, size: Dp = 44.dp, icon: Dp = 22.dp, onTap: () -> Unit) {
    val label = stringResource(if (on) R.string.ui_unlike else R.string.ui_like_song)
    val color = LocalAccent.current
    val touch = rememberTouch()
    val pop = remember { Animatable(1f) }
    var was by remember { mutableStateOf(on) }
    LaunchedEffect(on) {
        if (on && !was) {
            pop.snapTo(0.5f)
            pop.animateTo(1f, spring(0.36f, 520f))
        }
        was = on
    }
    var taps by remember { mutableIntStateOf(0) }
    val times = rated(on, taps)
    val own = drawnFor(Glyph.Heart)
    Box(modifier.squeeze(touch, 0.84f).then(if (own?.burst == true) Modifier.bursts(times, true, color, icon) else Modifier).size(size).clip(CircleShape).semantics { contentDescription = label }.tap(touch = touch) {
        taps++
        onTap()
    }, Alignment.Center) {
        if (own != null) CompositionLocalProvider(LocalTaps provides taps) { DrawnIcon(own, Modifier, icon, if (on) color else Ink.text, fill = color.copy(alpha = 0.45f).takeIf { on }) }
        else if (!on) Icon(Glyph.Heart, size = icon) else Canvas(Modifier.size(icon * 0.88f).graphicsLayer { scaleX = pop.value; scaleY = pop.value }) {
            val (w, h) = this.size.width to this.size.height
            drawPath(Path().apply {
                moveTo(w / 2, h * 0.94f)
                cubicTo(w * 0.1f, h * 0.66f, 0f, h * 0.48f, 0f, h * 0.32f)
                cubicTo(0f, h * 0.14f, w * 0.13f, h * 0.06f, w * 0.27f, h * 0.06f)
                cubicTo(w * 0.38f, h * 0.06f, w * 0.46f, h * 0.12f, w / 2, h * 0.21f)
                cubicTo(w * 0.54f, h * 0.12f, w * 0.62f, h * 0.06f, w * 0.73f, h * 0.06f)
                cubicTo(w * 0.87f, h * 0.06f, w, h * 0.14f, w, h * 0.32f)
                cubicTo(w, h * 0.48f, w * 0.9f, h * 0.66f, w / 2, h * 0.94f)
                close()
            }, color)
        }
    }
}

@Composable
fun Spinner(modifier: Modifier = Modifier.size(26.dp), color: Color = Ink.text) {
    val turn by rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(850, easing = LinearEasing)), label = "turn")
    Canvas(modifier.graphicsLayer { rotationZ = turn }) {
        val w = size.minDimension / 9
        drawArc(color, 0f, 270f, false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier, glyph: String? = null, action: String? = null, onAction: () -> Unit = {}) = Column(
    modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    if (glyph != null) Icon(glyph, Modifier.padding(bottom = 14.dp), 34.dp, Ink.faint)
    T(text, color = Ink.dim, lines = 5, align = TextAlign.Center, height = 20.sp)
    if (action != null) Pill(action, Modifier.padding(top = 18.dp), onTap = onAction)
}

@Composable
fun Problem(e: EngineError, modifier: Modifier = Modifier, again: () -> Unit) = when {
    e.signIn -> Note(stringResource(R.string.nav_library_sign_in), modifier, Glyph.CircleUser, stringResource(R.string.nav_sign_in)) { Nav.open(Page.SignIn) }
    else -> Note(e.message.orEmpty().ifEmpty { stringResource(R.string.nav_load_failed) }, modifier, if (e.offline) Glyph.WifiOff else Glyph.CircleAlert, stringResource(R.string.ui_try_again), again)
}

@Composable
fun Waiting(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().padding(vertical = 80.dp), Alignment.Center) { Spinner() }

@Composable
fun <T : Any> Loaded(load: Load<T>, content: @Composable (T) -> Unit) {
    val value = load.value
    val problem = load.problem
    when {
        value != null -> load.Appear { content(value) }
        problem != null -> Box(Modifier.fillMaxSize().padding(LocalRoom.current), Alignment.Center) { Problem(problem) { load.refresh() } }
        else -> Box(Modifier.fillMaxSize(), Alignment.Center) { Spinner() }
    }
}

// What was waited for rises into place; what was there already just stays.
@Composable
private fun <T : Any> Load<T>.Appear(content: @Composable () -> Unit) {
    val come = remember(this) { Animatable(if (seen) 1f else 0f) }
    LaunchedEffect(this) {
        seen = true
        come.animateTo(1f, tween(360, easing = LinearOutSlowInEasing))
    }
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha = come.value
        translationY = (1 - come.value) * 8.dp.toPx()
    }) { content() }
}

// "own" is a page of a hidden artist, which still has their songs.
fun List<Track>.shown(own: Boolean = false) = filter { (!Prefs.hideExplicit || !it.explicit) && (own || !Hidden.hides(it)) }

@Composable
fun ShelfView(s: Shelf) = Column {
    val songs = s.kind.songs
    val tracks = songs?.tracks?.shown().orEmpty().plus(Further.songs(s)).filterNot { Unwanted.hides(Unwanted.key(it)) }
    val cards = (s.kind.cards.orEmpty() + Further.cards(s)).filterNot { Unwanted.hides(Unwanted.key(it)) || Hidden.hides(it) }
    val more: (() -> Unit)? = when {
        s.again || s.more?.id == "FEmusic_listen_again" -> ({ Nav.open(Page.ListenAgain) })
        s.more?.id == "FEmusic_new_releases_albums" -> ({ Nav.open(Page.NewReleases) })
        cards.size > 4 -> ({ Nav.open(Page.Cards(s.title, cards)) })
        else -> null
    }
    if (tracks.isNotEmpty()) {
        Heading(s.title, over = s.strapline, action = stringResource(R.string.ui_play_all)) { Now.play(tracks, from = s.title) }
        SongColumns(tracks, songs?.rows ?: 4, s.title, more = { Further.addSongs(s, tracks) })
    } else if (cards.isNotEmpty()) {
        val again = if (s.again) cards.mapNotNull { (it.target as? Target.Song)?.track }.shown() else emptyList()
        val shuffle = { Now.play(again, from = s.title, shuffle = true) }
        Heading(s.title, over = s.strapline, action = more?.let { stringResource(R.string.player_more) }, onShuffle = shuffle.takeIf { again.isNotEmpty() }) { more?.invoke() }
        // Rows with a longer list of their own open it. The others get related ones.
        val whole = more?.takeIf { s.more?.id == "FEmusic_new_releases_albums" || s.again || s.more?.id == "FEmusic_listen_again" }
        CardRow(cards, if (whole != null) ({ whole(); true }) else if (cards.any(Further::can)) ({ Further.addCards(s, cards) }) else null)
    }
}

// The phone's own scale, which the small player and the tabs keep.
val LocalPlain = staticCompositionLocalOf<Density> { error("no scale") }

// Every phone shows about as much as a narrow one, only larger. Tablets stay as they are.
@Composable
fun roomy(): Density {
    val d = LocalDensity.current
    val side = LocalWindowInfo.current.containerSize.let { minOf(it.width, it.height) } / d.density
    // Sideways there is width to spare, so it's a little larger still.
    val more = if (sideways()) 1.1f else 1f
    return if (side in 344f..599f) Density(d.density * (side / 344f).coerceAtMost(1.25f) * more, d.fontScale) else d
}

// A phone on its side, or any window much wider than it's high.
@Composable
fun sideways() = LocalWindowInfo.current.containerSize.let { it.width > it.height * 1.4f }

// A phone held upright, whose width is filled exactly, so nothing beside it is cut off.
@Composable
private fun narrow(): Dp? {
    val room = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) { room.width.toDp() }.takeIf { room.height > room.width && it < 460.dp }
}

// An arrow cut from clear glass: only its thin edge catches the light.
@Composable
private fun GlassArrow(modifier: Modifier) {
    val edge = Brush.verticalGradient(listOf(Ink.text.copy(alpha = 0.78f), Ink.text.copy(alpha = 0.34f)))
    val back = LocalLayoutDirection.current == LayoutDirection.Rtl
    Spacer(modifier.graphicsLayer { if (back) scaleX = -1f }.drawWithCache {
        val thick = 2.5.dp.toPx()
        val (x, y, mid) = Triple(size.width - thick / 2, size.height - thick / 2, size.height / 2)
        val pen = android.graphics.Paint().apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = thick
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        fun cut(at: List<Offset>) = android.graphics.Path().also { out ->
            pen.getFillPath(android.graphics.Path().apply { at.forEachIndexed { n, o -> if (n == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }, out)
        }.asComposePath()
        val reach = x - (mid - thick / 2)
        val whole = Path.combine(PathOperation.Union, cut(listOf(Offset(thick / 2, mid), Offset(x, mid))), cut(listOf(Offset(reach, thick / 2), Offset(x, mid), Offset(reach, y))))
        val rim = Stroke(0.5.dp.toPx())
        onDrawBehind { drawPath(whole, edge, style = rim) }
    })
}

private enum class End { Arrow, More, Busy, None }

// Under a row: an arrow while it goes on past the edge, and at its end a button that brings more.
@Composable
private fun Onward(row: ScrollableState, more: (suspend () -> Boolean)?, step: () -> Float) {
    val scope = rememberCoroutineScope()
    val touch = rememberTouch()
    val label = stringResource(R.string.ui_next)
    var busy by remember { mutableStateOf(false) }
    var dry by remember(more == null) { mutableStateOf(more == null) }
    val any by remember(row) { derivedStateOf { row.canScrollForward || row.canScrollBackward } }
    if (!any && dry) return
    val now = if (busy) End.Busy else if (row.canScrollForward) End.Arrow else if (!dry) End.More else End.None
    suspend fun on() = row.animateScrollBy(step(), tween(420, easing = FastOutSlowInEasing))
    // It reaches into the room above the next title, so the page grows by only a part of it.
    Box(Modifier.fillMaxWidth().height(18.dp).padding(end = 8.dp).wrapContentHeight(Alignment.Top, unbounded = true), Alignment.TopEnd) {
        AnimatedContent(now, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, contentAlignment = Alignment.TopEnd, label = "onward") { end ->
            when (end) {
                End.Arrow -> Box(
                    Modifier.squeeze(touch).size(48.dp, 30.dp).clip(RoundedCornerShape(10.dp)).semantics { contentDescription = "$label ›" }.tap(touch = touch) { scope.launch { on() } }.padding(end = 8.dp),
                    Alignment.CenterEnd,
                ) { GlassArrow(Modifier.size(19.dp, 8.5.dp)) }
                End.More -> Plain(stringResource(R.string.show_more), 11.5.sp) {
                    if (more != null && !busy) act {
                        busy = true
                        val found = try {
                            more()
                        } finally {
                            busy = false
                        }
                        // The new ones are laid out first, then the row moves on to them.
                        if (found) scope.launch { if (withTimeoutOrNull(1500) { snapshotFlow { row.canScrollForward }.first { it } } != null) on() }
                        else if (row.canScrollBackward) dry = true
                    }
                }
                End.Busy -> Box(Modifier.size(48.dp, 30.dp), Alignment.Center) { Spinner(Modifier.size(18.dp), Ink.dim) }
                End.None -> Spacer(Modifier.size(48.dp, 30.dp))
            }
        }
    }
}

// As many whole steps as fit, from where the row rests, so it stops on an edge again.
private fun ahead(wide: Int, step: Int, off: Int) = if (step <= 0) wide.toFloat() else ((wide + step / 8) / step).coerceAtLeast(1) * step.toFloat() - off

@Composable
fun CardRow(cards: List<Card>, more: (suspend () -> Boolean)? = null) {
    val two = narrow()?.let { (it - 40.dp) / 2 }
    val state = rememberLazyListState()
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start)) {
        itemsIndexed(cards) { _, c -> CardItem(c, two ?: if (c.round) 120.dp else 144.dp) }
    }
    val gap = with(LocalDensity.current) { 12.dp.roundToPx() }
    Onward(state, more) { state.layoutInfo.let { l -> ahead(l.viewportSize.width, (l.visibleItemsInfo.firstOrNull()?.size ?: 0) + gap, state.firstVisibleItemScrollOffset) } }
}

// Songs four to a column, a column at a time.
@Composable
fun SongColumns(tracks: List<Track>, rows: Int = 4, from: String = "", radio: Boolean = true, more: (suspend () -> Boolean)? = null) {
    val n = minOf(rows.coerceIn(1, 4), tracks.size)
    val state = rememberLazyGridState()
    val wide = narrow()?.let { it - 16.dp } ?: 332.dp
    LazyHorizontalGrid(
        GridCells.Fixed(n),
        Modifier.fillMaxWidth().height(62.dp * n),
        state,
        contentPadding = PaddingValues(horizontal = 8.dp),
        flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start),
    ) {
        itemsIndexed(tracks) { i, t -> TrackRow(t, Modifier.width(wide)) { if (radio) Now.playSong(t) else Now.play(tracks, i, from) } }
    }
    Onward(state, more) { state.layoutInfo.let { l -> ahead(l.viewportSize.width, l.visibleItemsInfo.firstOrNull()?.size?.width ?: 0, state.firstVisibleItemScrollOffset) } }
}

// The title and back button at the top of an inner page.
@Composable
fun TopLine(title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) = Row(
    modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp).heightIn(min = 52.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    IconButton(Glyph.ArrowLeft, stringResource(R.string.nav_back)) { Nav.back() }
    T(title, Modifier.weight(1f).padding(start = 4.dp), size = 19.sp, weight = FontWeight.ExtraBold)
    trailing()
    Spacer(Modifier.width(2.dp))
}
