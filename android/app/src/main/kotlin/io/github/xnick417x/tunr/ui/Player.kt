package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.media3.common.Player
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Shelf
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.at
import io.github.xnick417x.tunr.data.clock
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.play.Entry
import io.github.xnick417x.tunr.play.Likes
import io.github.xnick417x.tunr.play.Lyric
import io.github.xnick417x.tunr.play.Picture
import io.github.xnick417x.tunr.link.Computers
import io.github.xnick417x.tunr.play.Cast
import io.github.xnick417x.tunr.play.Now
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.play.Streams
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// Tapping the cover or swiping it up brings up the lyrics. Down is left to the player, which closes.
@Composable
private fun Modifier.opensLyrics(tap: Boolean, small: Animatable<Float, AnimationVector1D>? = null, onOpen: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val open by rememberUpdatedState(onOpen)
    val label = stringResource(R.string.settings_lyrics)
    val swiped = pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var up = 0f
            awaitVerticalTouchSlopOrCancellation(down.id) { change, over ->
                if (over < 0) {
                    change.consume()
                    up = -over
                }
            } ?: return@awaitEachGesture
            val done = verticalDrag(down.id) {
                up -= it.positionChange().y
                it.consume()
                // The cover shrinks with the finger.
                val part = (up / (size.height * 0.8f)).coerceIn(0f, 0.95f)
                if (small != null) scope.launch { small.snapTo(part) }
            }
            if (done && up > 48.dp.toPx()) open() else if (small != null) scope.launch { small.animateTo(0f, Motion.settle()) }
        }
    }
    return if (tap) swiped.clickable(null, null, onClickLabel = label) { open() } else swiped
}

// The covers of the queue side by side, and which of them is in the middle.
private class Deck {
    var at by mutableFloatStateOf(Now.index.toFloat())
    private var index = Now.index
    private var entry = Now.entry

    // The cover of the queue before this one, on its way out.
    private var old by mutableStateOf<Pair<Int, Track>?>(null)

    fun track(i: Int) = old?.takeIf { it.first == i }?.second ?: Now.queue.getOrNull(i)?.track

    fun slots() = (listOfNotNull(old?.first) + (Now.index - 1..Now.index + 1)).distinct().filter { track(it) != null }

    // Called before anything is drawn, so a changed queue never shows for a moment what isn't meant.
    fun sync() {
        val (e, i) = (Now.entry ?: return) to Now.index
        val (was, from) = entry to index
        if (e.key == was?.key && i == from) return
        entry = e
        index = i
        old = null
        if (was == null || e.key == was.key || e.key == Playback.swapped) {
            at += i - from
            return
        }
        val step = if (i < from) -1 else 1
        if (i == from + step && Now.queue.getOrNull(from)?.key == was.key) return
        old = i - step to was.track
        at += i - step - from
    }

    suspend fun settle(v: Float = 0f) {
        animate(at, index.toFloat(), v, spring(0.88f, 110f, 0.001f)) { x, _ -> at = x }
        old = null
    }

    fun drag(by: Float) {
        // Heavy where there is no song to go to.
        val out = at - index
        val free = track(if (out - by > 0) index + 1 else index - 1) != null
        at = (at - by * if (free) 1f else 0.25f).coerceIn(index - 1f, index + 1f)
    }

    suspend fun drop(v: Float) {
        val out = at - index
        val to = if (out > 0 && (out > 0.25f || v > 1.6f)) index + 1 else if (out < 0 && (out < -0.25f || v < -1.6f)) index - 1 else index
        if (to != index && track(to) != null) {
            Now.jump(to)
            // The new song takes it from here; without one the cover comes back.
            delay(400)
            return settle()
        }
        settle(v)
    }
}

@Composable
private fun Modifier.moves(deck: Deck): Modifier {
    var wide by remember { mutableFloatStateOf(1f) }
    return onSizeChanged { wide = it.width.coerceAtLeast(1).toFloat() }
        .draggable(rememberDraggableState { deck.drag(it / wide) }, Orientation.Horizontal, onDragStopped = { deck.drop(-it / wide) })
}

// How far something is dragged sideways, also when the finger is on something above it.
private class Swipe {
    var x by mutableFloatStateOf(0f)
    var held by mutableStateOf(false)
}

// Swiping sideways changes the song, as on most players.
private fun Modifier.swipes(s: Swipe) = pointerInput(s) {
    detectHorizontalDragGestures({ s.held = true }, {
        s.held = false
        if (abs(s.x) > size.width * 0.22f) if (s.x < 0) Now.next() else if (Now.index > 0) Now.jump(Now.index - 1)
        s.x = 0f
    }, {
        s.held = false
        s.x = 0f
    }) { change, d ->
        change.consume()
        s.x += d
    }
}

@Composable
private fun Modifier.follows(s: Swipe, by: Float = 0.6f): Modifier {
    val shown by animateFloatAsState(s.x, if (s.held) tween(0) else spring(0.8f, 420f), label = "swipe")
    return graphicsLayer {
        translationX = shown * by
        alpha = 1f - (abs(shown) / size.width.coerceAtLeast(1f)).coerceIn(0f, 0.7f)
    }
}

@Composable
private fun Modifier.swipeSongs(): Modifier {
    val s = remember { Swipe() }
    return swipes(s).follows(s)
}

// Which way the songs just went, for what is new to come in from there.
@Composable
private fun songWay(): Int {
    var last by remember { mutableIntStateOf(Now.index) }
    val way = if (Now.index >= last) 1 else -1
    LaunchedEffect(Now.index) { last = Now.index }
    return way
}

// The words of a song, pushed out by the next one's.
@Composable
private fun Turning(t: Track, modifier: Modifier = Modifier, content: @Composable (Track) -> Unit) {
    val way = songWay()
    AnimatedContent(t, modifier, transitionSpec = {
        (slideInHorizontally(spring(0.84f, 150f)) { it * way * 2 / 3 } + fadeIn(tween(340, 80))) togetherWith (slideOutHorizontally(tween(320)) { -it * way / 2 } + fadeOut(tween(220))) using null
    }, contentKey = { it.id }, label = "words") { content(it) }
}

// Takes up less and less room the further the small player is tucked in.
private fun Modifier.leaves(tuck: () -> Float) = layout { it, room ->
    val all = it.measure(room)
    layout((all.width * (1f - tuck())).roundToInt(), all.height) { all.placeWithLayer(0, 0) { alpha = (1f - tuck() * 1.6f).coerceIn(0f, 1f) } }
}

@Composable
fun MiniPlayer(t: Track, tuck: () -> Float) {
    val accent = LocalAccent.current
    val label = stringResource(R.string.ui_open_now_playing)
    val touch = rememberTouch()
    Row(
        Modifier.fillMaxSize().tap(label, touch = touch) { Nav.player = true }.squeeze(touch, 0.94f).drawWithContent {
            drawContent()
            val part = if (Now.duration > 0) Now.position / Now.duration.toFloat() else 0f
            val h = 2.dp.toPx()
            drawRect(Ink.veil(0.10f), androidx.compose.ui.geometry.Offset(0f, size.height - h), Size(size.width, h))
            drawRect(accent, androidx.compose.ui.geometry.Offset(0f, size.height - h), Size(size.width * part.coerceIn(0f, 1f), h))
        }.padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).swipeSongs(), verticalAlignment = Alignment.CenterVertically) {
            val vinyl = Themes.now.vinyl
            Box(Modifier.size(46.dp).onGloballyPositioned { Mini.cover = it.boundsInRoot() }) {
                // Gone while another cover flies here, then it takes that one over with a bump.
                val away by remember { derivedStateOf { Mini.up() < 1f } }
                AnimatedContent(t.takeIf { away.not() && (Fly.now == null || Fly.landed) }, transitionSpec = {
                    (scaleIn(spring(0.42f, 380f), if (initialState == null) 1.3f else 0.4f) + fadeIn(tween(if (initialState == null) 1 else 160))) togetherWith (scaleOut(tween(200), 0.4f) + fadeOut(tween(180))) using null
                }, contentKey = { it?.id }, label = "mini") { c ->
                    if (c == null) Box(Modifier.size(46.dp))
                    else if (vinyl > 0) Cover(c.thumbs, 46.dp, Modifier.size(46.dp).turning(vinyl, Now.playing), CircleShape, c.id)
                    else Cover(c.thumbs, 46.dp, Modifier.size(46.dp), CardShape, c.id)
                }
            }
            Turning(t, Modifier.weight(1f).padding(horizontal = 11.dp)) { s ->
                Column(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T(s.title, Modifier.weight(1f, fill = false), weight = FontWeight.SemiBold)
                        if (s.explicit) Explicit()
                    }
                    T(Now.problem?.message ?: s.artist, Modifier.padding(top = 2.dp), size = 12.5.sp, color = Ink.dim)
                }
            }
        }
        Box(Modifier.leaves(tuck)) { Heart(Now.liked(t), size = 40.dp, icon = 20.dp) { Now.like() } }
        Computers.up.firstOrNull()?.let { c -> Box(Modifier.leaves(tuck)) { IconButton(Glyph.Computer, c.name, size = 40.dp, icon = 20.dp, color = if (Computers.picked == c.id) accent else Ink.dim) { Sheets.show { if (Computers.picked == c.id) PlayOnSheet() else ComputerSheet(c) } } } }
        PlayButton(38.dp, Modifier.padding(horizontal = 4.dp))
        SkipButton(true, 40.dp, 20.dp)
    }
}

private enum class Panel(val glyph: String, val label: Int) {
    Lyrics(Glyph.MicVocal, R.string.settings_lyrics),
    Queue(Glyph.ListMusic, R.string.ui_up_next),
    Related(Glyph.Sparkles, R.string.player_related),
}

// The tools under the buttons, out of sight until their small bar is pulled up or tapped.
private class Drawer {
    val at = Animatable(0f)
    var open by mutableStateOf(false)

    // Goes up with every touch, so the tools don't leave while they're used.
    var touched by mutableIntStateOf(0)

    // The controls go right after them, so both leave at one speed.
    var hurried = false

    // They were just closed.
    var left = false

    suspend fun go(to: Boolean) {
        left = !to && (open || left)
        open = to
        at.animateTo(if (to) 1f else 0f, if (!to && hurried) sinks(TOOLS.value * at.value) else Motion.settle())
    }
}

private val TOOLS = 52.dp

// The tools and the far taller controls go down at the same speed, whatever their height (dp).
private fun sinks(height: Float) = tween<Float>((height / 0.35f).roundToInt().coerceAtLeast(1), easing = LinearEasing)

// How long the tools stay without a touch, and beside the lyrics the controls (ms).
private const val IDLE = 6_000L

// Up opens it and down closes it. Down while it's closed is left to the player, which closes.
@Composable
private fun Modifier.pulls(d: Drawer, a: Alone): Modifier {
    val scope = rememberCoroutineScope()
    return pointerInput(d) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            d.touched++
            d.left = false
            // The touch that brings the controls back does nothing else.
            if (a.gone.value > 0.5f) {
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    e.changes.forEach { it.consume() }
                } while (e.changes.any { it.pressed })
                return@awaitEachGesture
            }
            val first = awaitVerticalTouchSlopOrCancellation(down.id) { change, over -> if (over < 0 != d.open) change.consume() } ?: return@awaitEachGesture
            val speed = VelocityTracker()
            var gone = 0f
            var at = d.at.value
            speed.addPosition(first.uptimeMillis, Offset.Zero)
            verticalDrag(first.id) {
                val y = it.positionChange().y
                it.consume()
                gone += y
                speed.addPosition(it.uptimeMillis, Offset(0f, gone))
                at = (at - y / TOOLS.toPx()).coerceIn(0f, 1f)
                val now = at
                scope.launch { d.at.snapTo(now) }
            }
            val v = speed.calculateVelocity().y
            scope.launch { d.go(if (abs(v) > 500.dp.toPx()) v < 0 else at > 0.5f) }
        }
    }
}

@Composable
private fun Tools(d: Drawer, a: Alone, now: Panel?, modifier: Modifier, onPick: (Panel) -> Unit) = Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    val scope = rememberCoroutineScope()
    val label = stringResource(R.string.player_tools)
    // Colored while one of the tools it hides is on.
    val on = soundChanged() || !Now.away && (Prefs.eqOn || Playback.sleepAt > 0 || Playback.sleepAtEnd)
    val accent = LocalAccent.current
    // Nor do they leave while lines are picked, as that would move the lines under the finger.
    LaunchedEffect(d.open, d.touched, Sheets.now == null, Picking.on) {
        if (!d.open || Sheets.now != null || Picking.on) return@LaunchedEffect
        delay(IDLE)
        scope.launch { d.go(false) }
    }
    Box(Modifier.size(220.dp, 28.dp).semantics { contentDescription = label }.clickable(null, null, role = Role.Button) { scope.launch { d.go(!d.open) } }, Alignment.BottomCenter) {
        Box(Modifier.padding(bottom = 2.dp).size(120.dp, 5.dp).clip(CircleShape).background(accent.copy(alpha = if (on && !d.open) 0.9f else 0.35f)))
    }
    val shown by remember(d) { derivedStateOf { d.at.value > 0f } }
    if (shown) Tabs(now, Modifier.clipToBounds().layout { it, room ->
        val all = it.measure(room)
        val part = d.at.value.coerceIn(0f, 1f)
        a.tools = (all.height * part).roundToInt()
        layout(all.width, a.tools) { all.placeWithLayer(0, 0) { alpha = part } }
    }.height(TOOLS), onPick) else a.tools = 0
}

@Composable
fun NowPlaying(open: Boolean, grown: () -> Float) = CompositionLocalProvider(LocalStage provides rememberBackdrop()) { Player(open, grown) }

@Composable
private fun Player(open: Boolean, grown: () -> Float) {
    val t = Now.track ?: return
    var panel by remember { mutableStateOf<Panel?>(null) }
    androidx.activity.compose.BackHandler(open && Sheets.now == null) { if (panel != null) panel = null else Nav.player = false }
    KeepOn(open && panel == Panel.Lyrics && Now.playing && Prefs.keepScreenOn)
    val room = LocalWindowInfo.current.containerSize
    val sideways = room.width > room.height
    // Sideways the cover has one side for itself, and the words have the other.
    val wide = sideways && with(LocalDensity.current) { room.width.toDp() } > 520.dp
    val side = with(LocalDensity.current) { (room.width * 0.48f).toDp() }
    val half = wide && Themes.now.cover != "record"
    // Every theme's cover fills the top, except the one that is a turning record.
    val fills = Themes.now.cover != "record" && !sideways
    val stage = LocalStage.current
    // Everything else fades where it is, and only the cover goes down.
    Box(Modifier.fillMaxSize().then(if (fills) Modifier else Modifier.graphicsLayer { grow(grown()) })) {
        Box(Modifier.fillMaxSize().then(if (fills) Modifier.graphicsLayer { alpha = ((grown() - 0.6f) / 0.4f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) } } else Modifier).then(if (panel == Panel.Queue && stage != null) Modifier.behindGlass(stage) else Modifier).background(Ink.bg)) { PlayerBackground(t, open && Now.playing) }
        val deck = remember { Deck() }
        deck.sync()
        LaunchedEffect(Now.entry?.key) { deck.settle() }
        val small = remember { Animatable(0f) }
        LaunchedEffect(panel != null) { small.animateTo(if (panel != null) 1f else 0f, if (panel != null) Motion.page() else Motion.back()) }
        if (fills) Covers(deck, panel == null, grown) { small.value }
        if (half) Box(Modifier.width(side).fillMaxHeight().meltsAcross(0.6f)) {
            Covers(deck, true, { 1f }, room.width * 0.48f / (room.height * 0.88f)) { 0f }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 0.75f to Ink.bg.copy(alpha = 0.6f))))
        }
        Box(Modifier.fillMaxSize().graphicsLayer { if (grown() < 1f) alpha = 0f }.grain())
        val flies = fills && !Picture.wanted(t)
        val drawer = remember { Drawer() }
        val alone = remember { Alone() }
        alone.Leaves(open && !wide && panel == Panel.Lyrics && Lyric.now != null && Sheets.now == null && !Picking.on, drawer)
        val tall = LocalWindowInfo.current.containerSize.let { remember(it) { IntArray(1) } }
        // Where SmallHead has its cover at rest. Asking it would follow the lyrics as they slide away.
        val density = LocalDensity.current
        val top = WindowInsets.systemBars.union(WindowInsets.displayCutout).getTop(density)
        LaunchedEffect(top, density) { Mini.head = with(density) { Rect(Offset(24.dp.toPx(), top + 58.dp.toPx()), Size(52.dp.toPx(), 52.dp.toPx())) } }
        Box(Modifier.fillMaxSize().graphicsLayer {
            alpha = ((grown() - 0.75f) / 0.25f).coerceIn(0f, 1f)
        }.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
            Column(Modifier.fillMaxSize()) {
                if (!wide) Head(t)
                if (wide) {
                    val edge = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues().calculateStartPadding(LocalLayoutDirection.current)
                    Row(Modifier.weight(1f)) {
                        Column(Modifier.width(side - edge).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Head(t)
                            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { BigCover(t, deck = deck.takeIf { half }) { panel = Panel.Lyrics } }
                            Controls(t, compact = true, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 6.dp), title = true)
                        }
                        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp)) {
                            Box(Modifier.weight(1f)) { Shown(panel ?: Panel.Lyrics, t) }
                            Tabs(panel ?: Panel.Lyrics, Modifier.padding(vertical = 8.dp)) { panel = it }
                        }
                    }
                } else {
                    AnimatedContent(panel, Modifier.weight(1f).then(if (fills) Modifier.clipToBounds() else Modifier), transitionSpec = {
                        // The lyrics and the queue come up from below and go back there.
                        val (comes, goes) = (targetState != null) to (initialState != null)
                        (fadeIn(tween(260)) + slideInVertically(Motion.settle()) { if (comes && !goes) it / 3 else 0 }) togetherWith (fadeOut(tween(if (goes && !comes) 260 else 180)) + slideOutVertically(if (goes && !comes) Motion.back() else tween(240)) { if (goes && !comes) it / 3 else 0 })
                    }, label = "panel") { p ->
                        if (p == null) Box(Modifier.fillMaxSize().padding(horizontal = if (fills || Picture.wanted(t)) 0.dp else 24.dp), Alignment.Center) { BigCover(t, deck = deck.takeIf { fills }, small = small) { panel = Panel.Lyrics } }
                        else Column(Modifier.keepsHeight(tall, { drawer.at.value }, alone, Prefs.lyricsAlone && p == Panel.Lyrics) { Hidden.below = it }.pullsAway(small, panel == p, rows = p != Panel.Lyrics) { panel = null }) {
                            // The title is gone before the cover gets to it.
                            Box(Modifier.graphicsLayer { if (flies) alpha = ((small.value - 0.8f) / 0.2f).coerceIn(0f, 1f) }) {
                                SmallHead(t, { if (flies && (small.value < 1f || grown() < 1f)) 0f else 1f }) { panel = null }
                            }
                            Box(Modifier.weight(1f)) { CompositionLocalProvider(LocalArrivals provides remember { Arrivals() }) { if (p == Panel.Queue) Shown(p, t) else Enters(t.id) { Shown(p, t) } } }
                        }
                    }
                    // The lower ones have further to come up.
                    fun Modifier.rises(by: Int) = graphicsLayer { translationY = (1f - grown()).coerceAtLeast(0f) * by.dp.toPx() }
                    Column(Modifier.pulls(drawer, alone)) {
                        Box(Modifier.leaves(alone)) { Controls(t, compact = panel != null, Modifier.rises(110).padding(horizontal = 24.dp)) }
                        Tools(drawer, alone, panel, Modifier.rises(230)) { panel = if (panel == it) null else it }
                    }
                }
            }
        }
    }
}

@Composable
fun KeepOn(on: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

// The controls leave the lyrics the whole screen after a while, if the listener wants that. A touch at the bottom brings them back.
private class Alone {
    val gone = Animatable(0f)

    // How tall the controls are, and how much of that is seen.
    var full = 0
    var seen = 0

    // How much of the tools is seen, to the pixel.
    var tools = 0

    @Composable
    fun Leaves(may: Boolean, d: Drawer) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val on = may && Prefs.lyricsAlone
        d.hurried = on
        LaunchedEffect(on, d.touched, d.open) {
            if (on) android.util.Log.i("Tunr", "controls: touch ${d.touched}, tools ${if (d.open) "open" else if (d.left) "closing" else "closed"}")
            // Someone who has the screen read out couldn't find them again.
            if (!on || d.open || context.getSystemService(android.view.accessibility.AccessibilityManager::class.java).isTouchExplorationEnabled) {
                gone.animateTo(0f, Motion.settle())
                return@LaunchedEffect
            }
            // The moment the tools are all the way down, by themselves or by hand, the controls follow.
            if (d.left) snapshotFlow { d.at.value }.first { it <= 0f }
            else {
                gone.animateTo(0f, Motion.settle())
                delay(IDLE)
            }
            d.left = false
            android.util.Log.i("Tunr", "controls: they go, tools at ${d.at.value}")
            gone.animateTo(1f, sinks(full / context.resources.displayMetrics.density * (1f - gone.value)))
        }
    }
}

private fun Modifier.leaves(a: Alone) = layout { inner, room ->
    val it = inner.measure(room)
    val gone = a.gone.value.coerceIn(0f, 1f)
    a.full = it.height
    a.seen = (it.height * (1f - gone)).roundToInt()
    layout(it.width, a.seen) { if (gone < 1f) it.placeWithLayer(0, 0) { alpha = 1f - gone } }
}

// How much of the lyrics' lower end is under the player.
object Hidden {
    var below by mutableIntStateOf(0)
}

// The lyrics keep the most room they had. Laying them out again for every step of the title would stutter.
private fun Modifier.keepsHeight(most: IntArray, tools: () -> Float, bar: Alone, whole: Boolean, onCut: (Int) -> Unit) = layout { inner, room ->
    if (!room.hasBoundedHeight) return@layout inner.measure(room).run { layout(width, height) { place(0, 0) } }
    val part = tools().coerceIn(0f, 1f)
    most[0] = maxOf(most[0], room.maxHeight + (TOOLS.toPx() * part).roundToInt() - (bar.full - bar.seen))
    // Only once the tools are all the way up does it make room for them.
    val up = if (part >= 1f) TOOLS.roundToPx() else 0
    // Lyrics that get the controls' room have it from the start, so they don't move when those go.
    val high = maxOf(room.maxHeight, if (whole) room.maxHeight + bar.tools + bar.seen else most[0] - up)
    val it = inner.measure(room.copy(minHeight = high, maxHeight = high))
    onCut(high - room.maxHeight)
    layout(it.width, room.maxHeight) { it.place(0, 0) }
}

// Looks at a finger before the lyrics do. They move by themselves, and a list that moves takes every touch.
// Rows that scroll sideways keep theirs, unless the finger comes in from the left edge.
fun Modifier.dragsRight(rows: Boolean, onDrag: (Float) -> Unit, edge: () -> Int = { 32 }, able: () -> Boolean = { true }, onEnd: (Float) -> Unit) = pointerInput(rows) {
    awaitEachGesture {
        val down = awaitFirstDown(false, PointerEventPass.Initial)
        if (!able()) return@awaitEachGesture
        val pass = if (rows && down.position.x > edge().dp.toPx()) PointerEventPass.Main else PointerEventPass.Initial
        val speed = VelocityTracker()
        var gone = Offset.Zero
        var on = false
        while (true) {
            val c = awaitPointerEvent(pass).changes.find { it.id == down.id } ?: break
            val d = c.positionChangeIgnoreConsumed()
            if (!on && pass == PointerEventPass.Main && d != Offset.Zero && c.isConsumed) return@awaitEachGesture
            gone += d
            speed.addPosition(c.uptimeMillis, gone)
            if (!on) {
                if (!c.pressed || abs(gone.y) > viewConfiguration.touchSlop && abs(gone.y) >= abs(gone.x)) return@awaitEachGesture
                on = gone.x > viewConfiguration.touchSlop && gone.x > abs(gone.y)
            }
            if (on) {
                c.consume()
                onDrag(d.x)
            }
            if (!c.pressed) break
        }
        if (on) onEnd(speed.calculateVelocity().x)
    }
}

// Dragged to the right, or down from its top, it goes, and the cover comes back with it.
@Composable
private fun Modifier.pullsAway(small: Animatable<Float, AnimationVector1D>, open: Boolean, rows: Boolean, onGone: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    var wide by remember { mutableFloatStateOf(1f) }
    var out by remember { mutableFloatStateOf(0f) }
    var tall by remember { mutableFloatStateOf(1f) }
    var down by remember { mutableFloatStateOf(0f) }
    val gone by rememberUpdatedState(onGone)
    val density = LocalDensity.current
    val here by rememberUpdatedState(open)
    fun aside(by: Float) {
        if (!here) return
        out = (out + by).coerceIn(0f, wide)
        scope.launch { if (here) small.snapTo(1f - out / wide) }
    }
    fun letGo(v: Float) {
        if (!here) return
        if (out > wide * 0.25f || (v > 1_000 && out > 0f)) gone() else scope.launch {
            launch { small.animateTo(1f, Motion.settle()) }
            animate(out, 0f, v, Motion.settle<Float>()) { x, _ -> out = x.coerceAtLeast(0f) }
        }
    }
    // Only what the list has no use for gets here, so it has to be at its top.
    val pull = remember(density) {
        object : NestedScrollConnection {
            private var back: Job? = null

            // How far this finger has scrolled. A long scroll that gets to the top ends there.
            private var moved = 0f
            private var held = false

            // The same for a row that scrolls sideways: only from its start does it let go.
            private var across = 0f
            private var pushed = false

            private fun to(y: Float) {
                back?.cancel()
                held = true
                down = y.coerceIn(0f, tall)
                scope.launch { if (here) small.snapTo((1f - down / (tall * 0.7f)).coerceIn(0f, 1f)) }
            }

            fun end(speed: Float, sideways: Float = 0f) {
                moved = 0f
                across = 0f
                if (pushed) {
                    pushed = false
                    letGo(sideways)
                }
                if (!held) return
                held = false
                if (!here) return
                val far = with(density) { down > 90.dp.toPx() || (down > 24.dp.toPx() && speed > 1_000f) }
                if (far && speed > -500f) gone() else back = scope.launch {
                    launch { small.animateTo(1f, Motion.settle()) }
                    animate(down, 0f, 0f, Motion.settle<Float>()) { y, _ -> down = y.coerceAtLeast(0f) }
                }
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!here || source != NestedScrollSource.UserInput) return Offset.Zero
                if (pushed) {
                    val from = out
                    aside(available.x)
                    return Offset(out - from, 0f)
                }
                if (down <= 0f || available.y >= 0f) return Offset.Zero
                val was = down
                to(down + available.y)
                return Offset(0f, down - was)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!here || source != NestedScrollSource.UserInput) return Offset.Zero
                across += abs(consumed.x)
                if (rows && available.x > 0f && across < 1f) {
                    pushed = true
                    aside(available.x)
                    return Offset(available.x, 0f)
                }
                moved += abs(consumed.y)
                if (available.y <= 0f || (down <= 0f && moved > with(density) { 120.dp.toPx() })) return Offset.Zero
                to(down + available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val pulled = held || pushed
                end(available.y, available.x)
                return if (pulled) available else Velocity.Zero
            }
        }
    }
    // However a touch ends, also when the system takes it away, nothing stays halfway.
    val lifted = Modifier.pointerInput(pull) {
        awaitEachGesture {
            awaitFirstDown(false, PointerEventPass.Initial)
            while (awaitPointerEvent(PointerEventPass.Final).changes.any { it.pressed }) Unit
            scope.launch {
                repeat(3) { withFrameNanos { } }
                pull.end(0f)
            }
        }
    }
    // Opened again while still leaving: back to its place.
    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        if (out > 0f) launch { animate(out, 0f, 0f, Motion.settle<Float>()) { x, _ -> out = x.coerceAtLeast(0f) } }
        if (down > 0f) animate(down, 0f, 0f, Motion.settle<Float>()) { y, _ -> down = y.coerceAtLeast(0f) }
    }
    return onSizeChanged {
        wide = it.width.coerceAtLeast(1).toFloat()
        tall = it.height.coerceAtLeast(1).toFloat()
    // The title, and a song without lyrics, can be pulled down as well.
    }.then(lifted).nestedScroll(pull).scrollable(rememberScrollableState { 0f }, Orientation.Vertical).dragsRight(rows, ::aside, onEnd = ::letGo).graphicsLayer {
        translationX = out
        translationY = down * 0.6f
        alpha = (1f - out / wide * 1.3f - down / tall * 1.6f).coerceIn(0f, 1f)
    }
}

// The next song's lyrics come in from the side the song came from.
@Composable
private fun Enters(id: String, content: @Composable () -> Unit) {
    val way = songWay()
    val come = remember(id) { Animatable(0f) }
    LaunchedEffect(id) { come.animateTo(1f, spring(0.86f, 150f)) }
    Box(Modifier.graphicsLayer {
        alpha = come.value.coerceIn(0f, 1f)
        translationX = (1f - come.value) * way * size.width * 0.5f
    }) { content() }
}

@Composable
private fun Shown(p: Panel, t: Track) = when (p) {
    Panel.Lyrics -> LyricsView()
    Panel.Queue -> QueueView()
    Panel.Related -> RelatedView(t)
}

@Composable
private fun Head(t: Track) = Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
    IconButton(Glyph.ChevronDown, stringResource(R.string.ui_close_now_playing), icon = 24.dp) { Nav.player = false }
    // As wide as the button on the other side, so that the middle stays there.
    Box(Modifier.size(44.dp))
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        val e = Now.entry
        val pc = Now.computer
        if (pc != null) T(stringResource(R.string.pc_playing_on, pc.name), Modifier.clip(CircleShape).tap { Sheets.show { PlayOnSheet() } }.padding(horizontal = 10.dp, vertical = 6.dp), size = 13.sp, weight = FontWeight.SemiBold, color = LocalAccent.current)
        else if (e != null) VersionSwitch(e) else T(stringResource(R.string.ui_now_playing), size = 11.5.sp, color = Ink.dim)
        if (e?.queued == true) T(stringResource(R.string.added_by_you), Modifier.padding(top = 4.dp, bottom = 2.dp).offset(y = 2.dp), size = 11.5.sp, color = Ink.dim)
        else if (e?.mixed == true) T(stringResource(R.string.settings_smart_shuffle), Modifier.padding(top = 4.dp, bottom = 2.dp).offset(y = 2.dp), size = 11.5.sp, color = Ink.dim)
        else if (Now.from.isNotEmpty()) T(Now.from, Modifier.padding(top = 2.dp).offset(y = 2.dp).clip(CircleShape).then(if (Now.origin.isNotEmpty()) Modifier.tap { Nav.source(Now.origin, t.id) } else Modifier).padding(horizontal = 8.dp, vertical = 2.dp), size = 11.5.sp, color = Ink.dim)
    }
    IconButton(Glyph.Cast, stringResource(R.string.play_on), color = if (Cast.to != null || Computers.picked != null) LocalAccent.current else Ink.text) { Sheets.show { PlayOnSheet() } }
    IconButton(Glyph.EllipsisVertical, stringResource(R.string.ui_more_options)) { Sheets.show { TrackMenu(t, playing = true) } }
}

@Composable
private fun BigCover(t: Track, modifier: Modifier = Modifier, deck: Deck? = null, small: Animatable<Float, AnimationVector1D>? = null, onLyrics: () -> Unit) {
    // The cover is behind everything already; only the touches are left here.
    val full = stringResource(R.string.player_full_screen)
    if (deck != null) return Box(modifier.fillMaxSize().moves(deck).opensLyrics(!Picture.wanted(t), small, onLyrics).then(if (Picture.wanted(t)) Modifier.semantics { contentDescription = full }.clickable(null, null, role = Role.Button) { Picture.full = true } else Modifier))
    if (Picture.wanted(t)) return BigPicture(t, modifier, onLyrics)
    val look = Themes.now
    val turn = if (look.cover == "record") Modifier.turning(60, true) else Modifier
    val size by animateFloatAsState(if (Now.playing || Now.loading) 1f else 0.88f, spring(0.7f, 320f), label = "size")
    val way = songWay()
    AnimatedContent(t, modifier.swipeSongs().opensLyrics(true, onOpen = onLyrics), transitionSpec = {
        (slideInHorizontally(spring(0.86f, 130f)) { it * way } + scaleIn(spring(0.86f, 130f), 0.7f) + fadeIn(tween(300))) togetherWith (slideOutHorizontally(spring(0.86f, 130f)) { -it * way } + scaleOut(spring(0.86f, 130f), 0.7f) + fadeOut(tween(400))) using null
    }, contentAlignment = Alignment.Center, contentKey = { it.id }, label = "cover") { shown ->
        BoxWithConstraints(Modifier.graphicsLayer {
            scaleX = size
            scaleY = size
        }) {
            val side = minOf(maxWidth, maxHeight, if (look.cover == "plain") 460.dp else 620.dp)
            val edge = if (look.coverEdge > 0) Modifier.border(1.dp, Color.White.copy(alpha = look.coverEdge), look.big) else Modifier
            Cover(shown.thumbs, side, Modifier.size(side).shadow(30.dp, look.big).then(turn).then(edge), look.big, shown.id)
            if (look.cover == "record") Grooves(Modifier.size(side))
        }
    }
}

// The video from edge to edge. The cover stays until its first picture is there.
@Composable
private fun BigPicture(t: Track, modifier: Modifier, onLyrics: () -> Unit) {
    val full = stringResource(R.string.player_full_screen)
    Box(modifier.swipeSongs().opensLyrics(false, onOpen = onLyrics).aspectRatio(Picture.ratio.coerceIn(0.56f, 2.4f)).background(Color.Black).clickable(null, null, onClickLabel = full) { Picture.full = true }, Alignment.Center) {
        if (!Picture.full) PictureFrame(Modifier.fillMaxSize())
        if (!Picture.ready) {
            Cover(t.thumbs, 400.dp, Modifier.fillMaxSize(), RectangleShape, t.id)
            Spinner(color = Color.White)
        }
        FullButton(full, Modifier.align(Alignment.BottomEnd).padding(6.dp))
    }
}

@Composable
private fun FullButton(label: String, modifier: Modifier = Modifier) = IconButton(Glyph.Expand, label, modifier, icon = 19.dp, color = Color.White, shadow = OnPicture) { Picture.full = true }

// One turn every so many seconds, on from where it stopped.
@Composable
private fun Modifier.turning(secs: Int, on: Boolean): Modifier {
    var at by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(secs, on) {
        var last = 0L
        while (on) withFrameNanos { now ->
            if (last > 0) at = (at + (now - last) / 1e9f * 360 / secs) % 360
            last = now
        }
    }
    return graphicsLayer { rotationZ = at }
}

@Composable
fun Grooves(modifier: Modifier) = Canvas(modifier) {
    val r = size.minDimension / 2
    drawCircle(Color.Black.copy(alpha = 0.32f), r)
    for (i in 4..9) drawCircle(Color.White.copy(alpha = 0.06f), r * i / 10, style = Stroke(1.dp.toPx()))
    drawCircle(Color.Black.copy(alpha = 0.75f), r * 0.17f)
    drawCircle(Color.White.copy(alpha = 0.8f), r * 0.025f)
}

// How square the cover is by how far the player is open: all of it soon after it leaves the top.
private fun square(open: Float) = ((1f - open) / 0.16f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

private fun soft(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

// Shrinks to a square that goes to the small player, or to the place beside the title when there's a panel.
@Composable
private fun Modifier.onTop(grown: () -> Float, small: () -> Float): Modifier {
    val fly = Modifier.graphicsLayer {
        val open = grown()
        val panel = small().coerceIn(0f, 1f)
        val down = (1f - open).coerceIn(0f, 1f)
        if (down <= 0f && panel <= 0f) return@graphicsLayer
        // For the lyrics it changes its shape all along the way, so it's one movement.
        val part = maxOf(panel, square(open))
        // The middle of the cover is what stays of it.
        val top = (size.width / COVER - size.width) / 2 * part
        val head = Mini.head.takeIf { it.width > 0f } ?: Rect(0f, 0f, size.width, size.width)
        var wide = lerp(size.width, head.width, panel)
        var x = lerp(0f, head.left, panel) + wide / 2
        var y = lerp(0f, head.top, panel) + wide / 2
        val to = Mini.cover
        if (down > 0f && to.width > 0f) {
            // Gets small first, then drops in along a curve.
            wide = lerp(wide, to.width, 1f - (1f - down) * (1f - down))
            x = lerp(x, to.center.x, down * down)
            y = lerp(y, to.center.y, down)
            shadowElevation = 20.dp.toPx() * sin(down * PI.toFloat())
        }
        clip = true
        shape = Cut(0f, size.width, lerp(size.height, size.width, part), lerp(0f, 10.dp.toPx(), part) * size.width / wide, top)
        transformOrigin = TransformOrigin(0f, 0f)
        scaleX = wide / size.width
        scaleY = scaleX
        translationX = x - wide / 2
        translationY = y - wide / 2 - top * scaleX
        if (panel >= 1f && down <= 0f) alpha = 0f
    }
    val bg = Ink.bg
    // Keeps the clock and the buttons on top readable, on a bright cover too.
    val shade = Modifier.drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(*Array(9) { val x = it / 8f; x * 0.24f to bg.copy(alpha = 0.55f * (1f - x * x * (3f - 2f * x))) }), alpha = grown().coerceIn(0f, 1f) * (1f - small().coerceIn(0f, 1f)))
    }
    return then(fly).then(shade)
}

// The playing song's cover or video between those next to it, which come in with a finger or a button.
@Composable
private fun Covers(deck: Deck, open: Boolean, grown: () -> Float, ratio: Float = COVER, small: () -> Float) {
    val now = Now.index
    val video = Picture.wanted(Now.track)
    // Comes a little closer while it plays.
    val near = animateFloatAsState(if (Now.playing || Now.loading) 1.05f else 1f, spring(0.62f, 130f), label = "near")
    fun Modifier.slot(i: Int) = graphicsLayer {
        val d = i - deck.at
        val far = abs(d).coerceAtMost(1f)
        alpha = if (far >= 1f) 0f else 1f - 0.3f * far
        translationX = d * size.width
        scaleX = 1f - 0.14f * far
        scaleY = scaleX
        clip = far > 0.001f
        shape = Cut(0f, size.width, size.height, 34.dp.toPx() * (far * 6f).coerceAtMost(1f))
    }
    // The glow never travels: it fades where it is, so the cover has no box around it on its way.
    Box(Modifier.graphicsLayer { alpha = (1f - soft(small() / 0.8f)) * (1f - square(grown())) }) {
        deck.slots().forEach { i ->
            val t = deck.track(i) ?: return@forEach
            key(t.id) { if (!Picture.wanted(t)) Box(Modifier.slot(i)) { CoverGlow(t.thumbs, t.id, ratio, 0.6f) } }
        }
    }
    Box(Modifier.onTop(grown) { if (video) 0f else small() }.graphicsLayer { if (video) alpha = 1f - small().coerceIn(0f, 1f) }) {
        deck.slots().forEach { i ->
            val t = deck.track(i) ?: return@forEach
            key(t.id) {
                Box(Modifier.slot(i)) {
                    Crossfade(Picture.wanted(t), animationSpec = tween(360), label = "kind") { moves ->
                        if (moves) WideVideo(t, i == now && open, ratio)
                        else WideCover(
                            t.thumbs, t.id, ratio, 0.66f,
                            solid = { maxOf(small().coerceIn(0f, 1f), square(grown())) },
                            scale = { if (i == Now.index) near.value else 1f },
                            firm = { maxOf(soft(small() / 0.3f), square(grown())) },
                            glow = false,
                        )
                    }
                }
            }
        }
    }
}

// The video as large as a cover, its sides cut off. A tap shows all of it on the whole screen.
@Composable
private fun WideVideo(t: Track, live: Boolean, shape: Float) = Box {
    CoverGlow(t.thumbs, t.id, shape, 0.6f)
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(shape).melts(0.66f, null) { 0f }.clipToBounds(), Alignment.Center) {
        val ratio = Picture.ratio
        if (live && !Picture.full) PictureFrame(if (ratio > shape) Modifier.requiredSize(maxHeight * ratio, maxHeight) else Modifier.requiredSize(maxWidth, maxWidth / ratio))
    }
    // The cover stays until the first picture is there.
    AnimatedVisibility(!live || !Picture.ready, enter = EnterTransition.None, exit = fadeOut(tween(360))) {
        Box(contentAlignment = Alignment.Center) {
            WideCover(t.thumbs, t.id, shape, 0.66f, glow = false)
            if (live) Spinner(color = Color.White)
        }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(shape).padding(12.dp), if (shape > 1f) BiasAlignment(0.6f, -0.1f) else BiasAlignment(1f, 0.7f)) { FullButton(stringResource(R.string.player_full_screen)) }
}

// As wide as the screen and reaching down to the title.
private const val COVER = 0.72f

@Composable
private fun SmallHead(t: Track, shown: () -> Float, onCover: () -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(52.dp).graphicsLayer { alpha = shown() }.clip(CardShape).clickable(null, null, onClick = onCover)) {
        Turning(t) { Cover(it.thumbs, 52.dp, Modifier.size(52.dp), CardShape, it.id) }
    }
    Turning(t, Modifier.weight(1f).padding(start = 12.dp)) { s ->
        Column(Modifier.fillMaxWidth()) {
            T(s.title, size = 16.sp, weight = FontWeight.ExtraBold)
            T(s.artist, Modifier.padding(top = 2.dp), size = 13.5.sp, color = Ink.dim)
        }
    }
    Heart(Now.liked(t)) { Now.like() }
}

@Composable
private fun Controls(t: Track, compact: Boolean, modifier: Modifier = Modifier, title: Boolean = !compact) = Column(modifier.widthIn(max = 560.dp).fillMaxWidth()) {
    // Comes and goes with the cover, so nothing under it jumps.
    AnimatedVisibility(title, enter = expandVertically(Motion.back()) + fadeIn(tween(340, 180)), exit = shrinkVertically(Motion.settle()) + fadeOut(tween(140))) {
        val down = Now.disliked(t)
        val dislike = @Composable {
            if (Prefs.signedIn) IconButton(Glyph.ThumbsDown, stringResource(if (down) R.string.ui_remove_dislike else R.string.ui_dislike_song), color = if (down) LocalAccent.current else Ink.text) { Now.dislike(t) }
        }
        val middle = Themes.now.title == "center"
        Row(Modifier.padding(top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (middle) Box(Modifier.size(44.dp)) { dislike() }
            Turning(t, Modifier.weight(1f).padding(start = if (middle) 8.dp else 0.dp, end = 8.dp)) { s -> Column(Modifier.fillMaxWidth(), horizontalAlignment = if (middle) Alignment.CenterHorizontally else Alignment.Start) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val album = s.album?.id
                    T(s.title, Modifier.weight(1f, fill = false).tap(enabled = album != null, role = null) { Nav.open(Page.Album(album!!)) }.basicMarquee(), size = if (compact && title) 18.sp else 22.sp, weight = FontWeight(Themes.now.titleWeight))
                    if (s.explicit) Explicit()
                }
                val artist = s.artists.firstOrNull { it.id != null }?.id
                T(listOfNotNull(s.artist, rememberYear(s)).joinToString(" • "), Modifier.padding(top = 3.dp).tap(enabled = artist != null, role = null) { Nav.open(Page.Artist(artist!!)) }, size = 16.sp, weight = FontWeight.SemiBold, color = Ink.text.copy(alpha = 0.7f))
            } }
            if (!middle) dislike()
            Box(contentAlignment = Alignment.BottomCenter) {
                Heart(Now.liked(t), icon = 25.dp) { Now.like() }
                // Drawn below the heart without taking room, so nothing moves when it comes.
                rememberLikes(t)?.let { n ->
                    val told = stringResource(R.string.player_likes, count(n))
                    T(count(n), Modifier.wrapContentWidth(unbounded = true).offset(y = 6.dp).semantics { contentDescription = told }, size = 11.sp, color = Ink.dim)
                }
            }
        }
    }
    Seek()
    val play by animateDpAsState(if (compact) 56.dp else 70.dp, if (compact) Motion.settle() else Motion.back(), label = "play")
    val gap by animateDpAsState(if (compact) 0.dp else 6.dp, if (compact) Motion.settle() else Motion.back(), label = "gap")
    Row(Modifier.fillMaxWidth().padding(top = gap.coerceAtLeast(0.dp)), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        val accent = LocalAccent.current
        val shuffle = Now.shuffle
        val repeat = Now.repeat
        if (t.episode) Hop("10", stringResource(R.string.back_10)) { Now.skip(-10_000) }
        else Box {
            LaunchedEffect(t.id, Nav.player, Prefs.smart) {
                if (!Nav.player || Now.away || Prefs.smart || Prefs.dataSaver) return@LaunchedEffect
                delay(700)
                Playback.warmMix()
            }
            IconButton(Glyph.Shuffle, stringResource(if (Now.smart) R.string.settings_smart_shuffle else if (shuffle) R.string.player_shuffle_on else R.string.player_shuffle_off), color = if (shuffle) accent else Ink.text) { Now.cycleShuffle() }
            if (Now.smart) Icon(Glyph.Sparkles, Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 3.dp), 12.dp, accent)
        }
        SkipButton(false, 56.dp, 28.dp)
        PlayButton(play)
        SkipButton(true, 56.dp, 28.dp)
        val name = when (repeat) {
            Player.REPEAT_MODE_ONE -> R.string.player_repeat_one
            Player.REPEAT_MODE_ALL -> R.string.player_repeat_all
            else -> R.string.player_repeat_off
        }
        if (t.episode) Hop("30", stringResource(R.string.ahead_30), ahead = true) { Now.skip(30_000) }
        else IconButton(if (repeat == Player.REPEAT_MODE_ONE) Glyph.Repeat1 else Glyph.Repeat, stringResource(name), color = if (repeat != Player.REPEAT_MODE_OFF || !Now.away && Playback.part != null) accent else Ink.text, hold = if (Now.away) null else ({ Sheets.show { PartSheet() } })) { Now.cycleRepeat() }
    }
}

// The icon font only has the arrow that turns back, so the other one is its mirror image.
@Composable
private fun Hop(secs: String, label: String, ahead: Boolean = false, onTap: () -> Unit) = Box(contentAlignment = Alignment.Center) {
    IconButton(Glyph.RotateCcw, label, Modifier.graphicsLayer { scaleX = if (ahead) -1f else 1f }, icon = 28.dp, onTap = onTap)
    T(secs, Modifier.clearAndSetSemantics {}, size = 8.5.sp, weight = FontWeight.Bold)
}

@Composable
private fun Seek() {
    if (Now.live) return Row(Modifier.fillMaxWidth().height(52.dp), Arrangement.Center, Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(LocalAccent.current))
        T(stringResource(if (Now.track?.live == "station") R.string.station else R.string.live), Modifier.padding(start = 8.dp), size = 14.sp, weight = FontWeight.SemiBold)
    }
    var held by remember { mutableStateOf<Float?>(null) }
    val long = Now.duration.coerceAtLeast(1).toFloat()
    val at = held ?: Now.position.toFloat().coerceIn(0f, long)
    val look = Themes.now
    Box {
        PartMarks(Modifier.matchParentSize())
        Slider(at, 0f..long, stringResource(R.string.ui_seek), color = look.seekColor ?: LocalAccent.current, thick = look.seekPx.dp, thumb = look.seekThumb, band = look.seekColors, onEnd = {
            Now.seek(it.toLong())
            held = null
        }) { held = it }
    }
    // Up into the bar's own space, away from the large button below.
    Row(Modifier.fillMaxWidth().offset(y = (-6).dp)) {
        T(clock((at / 1000).toLong()), Modifier.weight(1f), size = 12.sp, color = Ink.dim)
        Now.track?.takeIf { !Now.away }?.let { Streams.known[it.id] }?.let { T(soundOf(it), size = 11.5.sp, color = Ink.faint) }
        T(clock(Now.duration / 1000), Modifier.weight(1f), size = 12.sp, color = Ink.dim, align = TextAlign.End)
    }
}

// Whether the speed or an effect is set, here or on the computer that's picked.
private fun soundChanged() = if (Now.away) Now.there?.effects?.let { it.speed != 1f || it.transpose != 0 || it.bass > 0 || it.reverb > 0 } == true else Prefs.speed != 1f || Prefs.pitch != 0f || Prefs.reverb > 0

@Composable
private fun Tabs(now: Panel?, modifier: Modifier = Modifier, onPick: (Panel) -> Unit) = Row(modifier.fillMaxWidth().padding(horizontal = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    val accent = LocalAccent.current
    val wide = 48.dp
    // Tapped again or held, the lyrics' button brings up everything there is to set about them.
    Panel.entries.forEach { p -> IconButton(p.glyph, stringResource(p.label), size = wide, color = if (now == p) accent else Ink.dim, hold = if (p == Panel.Lyrics) ::openLyricsTools else null) { if (p == Panel.Lyrics && now == p) openLyricsTools() else onPick(p) } }
    IconButton(Glyph.Gauge, stringResource(R.string.settings_speed), size = wide, color = if (soundChanged()) accent else Ink.dim) { Sheets.show { if (Now.away) ComputerSpeedSheet() else SpeedSheet() } }
    if (Now.away) return@Row
    IconButton(Glyph.SlidersVertical, stringResource(R.string.settings_equalizer), size = wide, color = if (Prefs.eqOn) accent else Ink.dim) { Sheets.show { EqualizerSheet() } }
    val asleep = Playback.sleepAt > 0 || Playback.sleepAtEnd
    IconButton(Glyph.Timer, stringResource(R.string.player_sleep_timer), size = wide, color = if (asleep) accent else Ink.dim) { Sheets.show { SleepSheet() } }
}

@Composable
private fun RelatedView(t: Track) {
    val load = rememberLoad("related/${t.id}") { Engine.ask<List<Shelf>>("related", "id" to t.id) }
    Loaded(load) { shelves ->
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(shelves) { _, s -> ShelfView(s) }
            if (shelves.isEmpty()) item { Note(stringResource(R.string.player_no_related)) }
        }
    }
}

@Composable
private fun QueueView() {
    // Shown from here while a row is dragged, and handed to the player when it's dropped.
    var rows by remember { mutableStateOf(Now.queue) }
    var held by remember { mutableStateOf<Long?>(null) }
    var down by remember { mutableStateOf(false) }
    // Where the finger has the row's top, in the list.
    var top by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Now.queue, held) { if (held == null) rows = Now.queue }
    val state = rememberLazyListState((Now.index - 1).coerceAtLeast(0))
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var landing by remember { mutableStateOf<Job?>(null) }
    fun slot() = state.layoutInfo.visibleItemsInfo.find { it.key == held }
    // It can stick out of the list a little, but never leaves it.
    fun shown(size: Int) = top.coerceIn(-size / 4f, (state.layoutInfo.viewportEndOffset - size * 0.75f).coerceAtLeast(0f))
    fun swap() {
        val me = slot() ?: return
        val from = rows.indexOfFirst { it.key == held }
        // The list hasn't been laid out since the last swap.
        if (me.index != from) return
        val mid = shown(me.size) + me.size / 2
        val to = state.layoutInfo.visibleItemsInfo.find { it.key != held && mid >= it.offset && mid < it.offset + it.size }?.index ?: return
        if (to !in rows.indices) return
        // Otherwise the list goes along with its first row.
        if (minOf(from, to) <= state.firstVisibleItemIndex) state.requestScrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        rows = rows.toMutableList().apply { add(to, removeAt(from)) }
        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
    // At the top or bottom edge the list scrolls, faster the further out the finger is.
    LaunchedEffect(down) {
        var last = withFrameNanos { it }
        while (down) {
            val now = withFrameNanos { it }
            val size = slot()?.size ?: 0
            val out = if (top < 0f) top else (top + size - state.layoutInfo.viewportEndOffset).coerceAtLeast(0f)
            if (size > 0 && out != 0f) {
                state.scrollBy((out / size).coerceIn(-1.5f, 1.5f) * size * 11f * (now - last) / 1e9f)
                swap()
            }
            last = now
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(stringResource(R.string.ui_up_next), size = 17.sp, weight = FontWeight.ExtraBold)
                val left = rows.drop(Now.index).sumOf { (it.track.duration ?: 0).toLong() }
                T("${(rows.size - Now.index).coerceAtLeast(0)} • ${clock(left)}", size = 12.sp, color = Ink.dim)
            }
            if (!Now.away && Prefs.shuffle && rows.size - Now.index > 2) IconButton(Glyph.Shuffle, stringResource(R.string.reshuffle), icon = 18.dp, color = Ink.dim) { Playback.mixUp() }
            if (Prefs.signedIn) IconButton(Glyph.ListPlus, stringResource(R.string.ui_save_queue), icon = 19.dp, color = Ink.dim) { Sheets.show { NewPlaylist(rows.map { it.track }) } }
            if (!Now.away) IconButton(Glyph.Trash2, stringResource(R.string.ui_clear_queue), icon = 18.dp, color = Ink.dim) { Playback.clearUpcoming() }
        }
        val chips = Now.chips
        if (chips.size > 1) Chips(chips.map { it.title to (Playback.choosing?.equals(it.mix) ?: it.selected) }, Modifier.padding(top = 4.dp, bottom = 8.dp)) { Playback.pick(chips[it]) }
        CompositionLocalProvider(LocalBackdrop provides LocalStage.current) { LazyColumn(Modifier.weight(1f), state, PaddingValues(horizontal = 10.dp)) {
            items(rows, key = { it.key }) { e ->
                val mine = held == e.key
                QueueRow(
                    e,
                    if (mine) Modifier.zIndex(1f).graphicsLayer { slot()?.let { translationY = shown(it.size) - it.offset } }.veiled(CardShape) else Modifier.animateItem(),
                    current = e.key == Now.entry?.key,
                    onHold = {
                        landing?.cancel()
                        held = e.key
                        top = slot()?.offset?.toFloat() ?: 0f
                        down = true
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDrag = {
                        top += it
                        swap()
                    },
                    onDrop = {
                        down = false
                        held?.let { k -> Now.move(k, rows.indexOfFirst { it.key == k }) }
                        // It glides into its place, and only then the player's own list is shown again.
                        landing = scope.launch {
                            withFrameNanos {}
                            slot()?.let { to -> animate(shown(to.size), to.offset.toFloat(), animationSpec = tween(180)) { at, _ -> top = at } }
                            held = null
                        }
                    },
                ) { Now.jump(Now.queue.indexOfFirst { it.key == e.key }) }
            }
        } }
    }
}

@Composable
private fun QueueRow(e: Entry, modifier: Modifier, current: Boolean, onHold: () -> Unit, onDrag: (Float) -> Unit, onDrop: () -> Unit, onTap: () -> Unit) {
    val drag by rememberUpdatedState(onDrag)
    val drop by rememberUpdatedState(onDrop)
    val hold by rememberUpdatedState(onHold)
    TrackRow(e.track, modifier, current = current, menu = { Sheets.show { TrackMenu(e.track, queueKey = e.key) } }, trailing = {
        if (e.mixed) Icon(Glyph.Sparkles, Modifier.padding(start = 8.dp), 13.dp, LocalAccent.current)
        IconButton(Glyph.X, stringResource(R.string.ui_remove_queue), size = 38.dp, icon = 15.dp, color = Ink.faint) { Now.remove(e.key) }
        Box(
            Modifier.size(40.dp).pointerInput(e.key) {
                awaitEachGesture {
                    // Taken at once, so the row behind doesn't see a tap or a long press.
                    val down = awaitFirstDown().also { it.consume() }
                    hold()
                    try {
                        verticalDrag(down.id) {
                            drag(it.positionChange().y)
                            it.consume()
                        }
                    } finally {
                        drop()
                    }
                }
            },
            Alignment.Center,
        ) { Icon(Glyph.GripVertical, size = 18.dp, color = Ink.dim) }
    }, onTap = onTap)
}
