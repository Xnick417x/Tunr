package io.github.xnick417x.tunr.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.media3.common.Player
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.size.Scale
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
import io.github.xnick417x.tunr.play.Playback
import kotlin.math.abs
import kotlin.math.roundToInt

// Tapping the cover or swiping it up brings up the lyrics. Down is left to the player, which closes.
@Composable
private fun Modifier.opensLyrics(tap: Boolean, onOpen: () -> Unit): Modifier {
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
            }
            if (done && up > 48.dp.toPx()) open()
        }
    }
    return if (tap) swiped.clickable(null, null, onClickLabel = label) { open() } else swiped
}

// How far a cover is dragged sideways, also when the finger is on something above it.
private class Swipe {
    var x by mutableFloatStateOf(0f)
    var held by mutableStateOf(false)
}

// Swiping sideways changes the song, as on most players.
private fun Modifier.swipes(s: Swipe) = pointerInput(s) {
    detectHorizontalDragGestures({ s.held = true }, {
        s.held = false
        if (abs(s.x) > size.width * 0.22f) if (s.x < 0) Playback.next() else if (Playback.index > 0) Playback.previous()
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

@Composable
fun MiniPlayer(t: Track) {
    val part = if (Playback.duration > 0) Playback.position / Playback.duration.toFloat() else 0f
    val accent = LocalAccent.current
    val label = stringResource(R.string.ui_open_now_playing)
    Row(
        Modifier.fillMaxWidth().height(64.dp).tap(label) { Nav.player = true }.drawWithContent {
            drawContent()
            val h = 2.dp.toPx()
            drawRect(Ink.veil(0.10f), androidx.compose.ui.geometry.Offset(0f, size.height - h), Size(size.width, h))
            drawRect(accent, androidx.compose.ui.geometry.Offset(0f, size.height - h), Size(size.width * part.coerceIn(0f, 1f), h))
        }.padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).swipeSongs(), verticalAlignment = Alignment.CenterVertically) {
            val vinyl = Themes.now.vinyl
            val spot = Modifier.onGloballyPositioned { Mini.cover = it.boundsInRoot() }
            if (vinyl > 0) Cover(t.thumbs, 46.dp, spot.size(46.dp).turning(vinyl, Playback.playing), CircleShape, t.id)
            else Cover(t.thumbs, 46.dp, spot.size(46.dp), CardShape, t.id)
            Column(Modifier.weight(1f).padding(horizontal = 11.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(t.title, Modifier.weight(1f, fill = false), weight = FontWeight.SemiBold)
                    if (t.explicit) Explicit()
                }
                T(Playback.problem?.message ?: t.artist, Modifier.padding(top = 2.dp), size = 12.5.sp, color = Ink.dim)
            }
        }
        Heart(Likes.liked(t), size = 40.dp, icon = 20.dp) { Playback.like() }
        PlayButton(38.dp, Modifier.padding(horizontal = 4.dp))
        IconButton(Glyph.SkipForward, stringResource(R.string.ui_next), size = 40.dp, icon = 20.dp) { Playback.next() }
    }
}

private enum class Panel(val glyph: String, val label: Int) {
    Lyrics(Glyph.MicVocal, R.string.settings_lyrics),
    Queue(Glyph.ListMusic, R.string.ui_up_next),
    Related(Glyph.Sparkles, R.string.player_related),
}

@Composable
fun NowPlaying(open: Boolean, grown: () -> Float) {
    val t = Playback.track ?: return
    var panel by remember { mutableStateOf<Panel?>(null) }
    androidx.activity.compose.BackHandler(open && Sheets.now == null) { if (panel != null) panel = null else Nav.player = false }
    KeepOn(open && panel == Panel.Lyrics && Playback.playing && Prefs.keepScreenOn)
    Box(Modifier.fillMaxSize().background(Ink.bg)) {
        PlayerBackground(t, open && Playback.playing)
        val sideways = LocalWindowInfo.current.containerSize.let { it.width > it.height }
        // Every theme's cover fills the top, except the one that is a turning record.
        val fills = Themes.now.cover != "record" && !sideways
        val swipe = remember { Swipe() }
        AnimatedVisibility(fills && panel == null && !Picture.wanted(t), enter = fadeIn(tween(300)), exit = fadeOut(tween(220))) { FullCover(t, swipe, grown) }
        AnimatedVisibility(fills && panel == null && Picture.wanted(t), enter = fadeIn(tween(300)), exit = fadeOut(tween(220))) { FullVideo(t, swipe, grown) }
        BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = ((grown() - 0.3f) / 0.5f).coerceIn(0f, 1f) }.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
            val wide = maxWidth > maxHeight && maxWidth > 560.dp
            Column(Modifier.fillMaxSize()) {
                Head(t)
                if (wide) {
                    Row(Modifier.weight(1f).padding(horizontal = 20.dp)) {
                        Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Center, Alignment.CenterHorizontally) {
                            BigCover(t, Modifier.weight(1f, fill = false)) { panel = Panel.Lyrics }
                            Controls(t, compact = true, title = true)
                        }
                        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 20.dp)) {
                            Box(Modifier.weight(1f)) { Shown(panel ?: Panel.Lyrics, t) }
                            Tabs(panel ?: Panel.Lyrics) { panel = it }
                        }
                    }
                } else {
                    AnimatedContent(panel, Modifier.weight(1f), transitionSpec = {
                        // The lyrics and the queue come up from below and go back there.
                        val (comes, goes) = (targetState != null) to (initialState != null)
                        (fadeIn(tween(260)) + slideInVertically(Motion.settle()) { if (comes && !goes) it / 6 else 0 }) togetherWith (fadeOut(tween(180)) + slideOutVertically(tween(240)) { if (goes && !comes) it / 6 else 0 })
                    }, label = "panel") { p ->
                        if (p == null) Box(Modifier.fillMaxSize().padding(horizontal = if (fills || Picture.wanted(t)) 0.dp else 24.dp), Alignment.Center) { BigCover(t, swipe = swipe.takeIf { fills }) { panel = Panel.Lyrics } }
                        else Column {
                            SmallHead(t) { panel = null }
                            Box(Modifier.weight(1f)) { Shown(p, t) }
                        }
                    }
                    Controls(t, compact = panel != null, Modifier.padding(horizontal = 24.dp))
                    Tabs(panel) { panel = if (panel == it) null else it }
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

@Composable
private fun Shown(p: Panel, t: Track) = when (p) {
    Panel.Lyrics -> LyricsView()
    Panel.Queue -> QueueView()
    Panel.Related -> RelatedView(t)
}

@Composable
private fun Head(t: Track) = Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
    // Readable on any cover behind them.
    val back = Modifier.clip(CircleShape).background(Ink.bg.copy(alpha = 0.45f))
    Box(back) { IconButton(Glyph.ChevronDown, stringResource(R.string.ui_close_now_playing), size = 40.dp, icon = 24.dp) { Nav.player = false } }
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        val e = Playback.entry
        if (e != null && !t.episode && !Playback.live) VersionSwitch(e) else T(stringResource(R.string.ui_now_playing), size = 11.5.sp, color = Ink.dim)
        if (Playback.from.isNotEmpty()) T(Playback.from, Modifier.padding(top = 2.dp), size = 11.5.sp, color = Ink.dim)
    }
    Box(back) { IconButton(Glyph.EllipsisVertical, stringResource(R.string.ui_more_options), size = 40.dp) { Sheets.show { TrackMenu(t) } } }
}

@Composable
private fun BigCover(t: Track, modifier: Modifier = Modifier, swipe: Swipe? = null, onLyrics: () -> Unit) {
    // The cover is behind everything already; only the touches are left here.
    val full = stringResource(R.string.player_full_screen)
    if (swipe != null) return if (!Picture.wanted(t)) Box(modifier.fillMaxSize().swipes(swipe).opensLyrics(true, onLyrics))
    else Box(modifier.fillMaxSize().swipes(swipe).opensLyrics(false, onLyrics).clickable(null, null, onClickLabel = full) { Picture.full = true }.padding(horizontal = 18.dp, vertical = 10.dp), Alignment.BottomEnd) { FullButton(full) }
    if (Picture.wanted(t)) return BigPicture(t, modifier, onLyrics)
    val look = Themes.now
    val turn = if (look.cover == "record") Modifier.turning(60, true) else Modifier
    val size by animateFloatAsState(if (Playback.playing || Playback.loading) 1f else 0.88f, spring(0.7f, 320f), label = "size")
    Crossfade(t, modifier.swipeSongs().opensLyrics(true, onLyrics), tween(350), label = "cover") { shown ->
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
    Box(modifier.swipeSongs().opensLyrics(false, onLyrics).aspectRatio(Picture.ratio.coerceIn(0.56f, 2.4f)).background(Color.Black).clickable(null, null, onClickLabel = full) { Picture.full = true }, Alignment.Center) {
        if (!Picture.full) PictureFrame(Modifier.fillMaxSize())
        if (!Picture.ready) {
            Cover(t.thumbs, 400.dp, Modifier.fillMaxSize(), RectangleShape, t.id)
            Spinner(color = Color.White)
        }
        FullButton(full, Modifier.align(Alignment.BottomEnd).padding(6.dp))
    }
}

@Composable
private fun FullButton(label: String, modifier: Modifier = Modifier) = Box(modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.45f))) {
    IconButton(Glyph.Expand, label, size = 38.dp, icon = 17.dp, color = Color.White) { Picture.full = true }
}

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
private fun Grooves(modifier: Modifier) = Canvas(modifier) {
    val r = size.minDimension / 2
    drawCircle(Color.Black.copy(alpha = 0.32f), r)
    for (i in 4..9) drawCircle(Color.White.copy(alpha = 0.06f), r * i / 10, style = Stroke(1.dp.toPx()))
    drawCircle(Color.Black.copy(alpha = 0.75f), r * 0.17f)
    drawCircle(Color.White.copy(alpha = 0.8f), r * 0.025f)
}

// Fills the top of the player and fades out under the title. It grows out of the small player.
@Composable
private fun Modifier.onTop(grown: () -> Float): Modifier {
    val fly = Modifier.graphicsLayer {
        val open = grown()
        val from = Mini.cover
        if (open >= 1f || from.width <= 0f) return@graphicsLayer
        val part = lerp(from.width / size.width, 1f, open)
        transformOrigin = TransformOrigin(0f, 0f)
        scaleX = part
        scaleY = part
        translationX = lerp(from.left, 0f, open)
        translationY = lerp(from.top - Mini.bar.top, 0f, open)
    }
    val bg = Ink.bg
    val fade = Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        // Keeps the clock and the buttons on top readable, on a bright cover too.
        drawRect(Brush.verticalGradient(0f to bg.copy(alpha = 0.6f), 0.1f to bg.copy(alpha = 0.42f), 0.24f to Color.Transparent), alpha = grown())
        drawRect(Brush.verticalGradient(0.68f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
    }
    return then(fly).then(fade)
}

// Pictures of videos come with black bars above and below, which are left out here.
@Composable
private fun TopCover(t: Track) {
    val px = with(LocalDensity.current) { 460.dp.roundToPx() }
    val url = t.thumbs.at(px)
    val zoom = if (t.thumbs.any { it.url == url && it.width * 3 == it.height * 4 }) 1.39f else 1f
    Box(Modifier.fillMaxWidth().aspectRatio(COVER).clipToBounds()) {
        Cover(t.thumbs, 460.dp, Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom }, RectangleShape, t.id)
    }
}

// The video in the cover's place, its sides cut off. A tap shows all of it.
@Composable
private fun FullVideo(t: Track, swipe: Swipe, grown: () -> Float) = BoxWithConstraints(Modifier.onTop(grown).follows(swipe, 1f).fillMaxWidth().aspectRatio(COVER).clipToBounds().background(Color.Black), Alignment.Center) {
    val ratio = Picture.ratio
    if (!Picture.full) PictureFrame(if (ratio > COVER) Modifier.requiredSize(maxHeight * ratio, maxHeight) else Modifier.requiredSize(maxWidth, maxWidth / ratio))
    if (!Picture.ready) {
        TopCover(t)
        Spinner(color = Color.White)
    }
}

@Composable
private fun FullCover(t: Track, swipe: Swipe, grown: () -> Float) {
    var last by remember { mutableIntStateOf(Playback.index) }
    val way = if (Playback.index >= last) 1 else -1
    LaunchedEffect(Playback.index) { last = Playback.index }
    AnimatedContent(t, Modifier.onTop(grown).follows(swipe, 1f), transitionSpec = {
        (slideInHorizontally(Motion.page()) { it * way } + fadeIn(tween(200))) togetherWith (slideOutHorizontally(Motion.page()) { -it * way } + fadeOut(tween(380))) using null
    }, contentKey = { it.id }, label = "full") { TopCover(it) }
    // The covers on both sides are fetched ahead, so a swipe never shows an empty one.
    val context = LocalContext.current
    val px = with(LocalDensity.current) { 460.dp.roundToPx() }
    val wide = LocalWindowInfo.current.containerSize.width
    LaunchedEffect(Playback.index, Playback.queue, wide) {
        for (i in listOf(Playback.index + 1, Playback.index - 1)) {
            val url = Playback.queue.getOrNull(i)?.track?.thumbs?.at(px) ?: continue
            SingletonImageLoader.get(context).enqueue(ImageRequest.Builder(context).data(url).size(wide, (wide / COVER).toInt()).scale(Scale.FILL).build())
        }
    }
}

// As wide as the screen and reaching down to the title.
private const val COVER = 0.8f

@Composable
private fun SmallHead(t: Track, onCover: () -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Cover(t.thumbs, 52.dp, Modifier.size(52.dp).clickable(null, null, onClick = onCover), CardShape, t.id)
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
        T(t.title, size = 16.sp, weight = FontWeight.ExtraBold)
        T(t.artist, Modifier.padding(top = 2.dp), size = 13.5.sp, color = Ink.dim)
    }
    Heart(Likes.liked(t)) { Playback.like() }
}

@Composable
private fun Controls(t: Track, compact: Boolean, modifier: Modifier = Modifier, title: Boolean = !compact) = Column(modifier.widthIn(max = 560.dp).fillMaxWidth()) {
    if (title) {
        val down = Likes.of(t) == "dislike"
        val dislike = @Composable {
            if (Prefs.signedIn) IconButton(Glyph.ThumbsDown, stringResource(if (down) R.string.ui_remove_dislike else R.string.ui_dislike_song), color = if (down) LocalAccent.current else Ink.text) { Likes.rate(t, if (down) "none" else "dislike") }
        }
        val middle = Themes.now.title == "center"
        Row(Modifier.padding(top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (middle) Box(Modifier.size(44.dp)) { dislike() }
            Column(Modifier.weight(1f).padding(start = if (middle) 8.dp else 0.dp, end = 8.dp), horizontalAlignment = if (middle) Alignment.CenterHorizontally else Alignment.Start) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val album = t.album?.id
                    T(t.title, Modifier.weight(1f, fill = false).tap(enabled = album != null, role = null) { Nav.open(Page.Album(album!!)) }.basicMarquee(), size = if (compact) 18.sp else 22.sp, weight = FontWeight(Themes.now.titleWeight))
                    if (t.explicit) Explicit()
                }
                val artist = t.artists.firstOrNull { it.id != null }?.id
                T(t.artist, Modifier.padding(top = 3.dp).tap(enabled = artist != null, role = null) { Nav.open(Page.Artist(artist!!)) }, size = 16.sp, weight = FontWeight.SemiBold, color = Ink.text.copy(alpha = 0.7f))
            }
            if (!middle) dislike()
            Heart(Likes.liked(t), icon = 25.dp) { Playback.like() }
        }
    }
    Seek()
    Row(Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        val accent = LocalAccent.current
        val shuffle = Prefs.shuffle
        val repeat = Prefs.repeat
        if (t.episode) Hop("10", stringResource(R.string.back_10)) { Playback.skip(-10_000) }
        else IconButton(Glyph.Shuffle, stringResource(if (shuffle) R.string.player_shuffle_on else R.string.player_shuffle_off), color = if (shuffle) accent else Ink.text) { Playback.toggleShuffle() }
        IconButton(Glyph.SkipBack, stringResource(R.string.ui_previous), size = 56.dp, icon = 28.dp) { Playback.previous() }
        PlayButton(if (compact) 56.dp else 70.dp)
        IconButton(Glyph.SkipForward, stringResource(R.string.ui_next), size = 56.dp, icon = 28.dp) { Playback.next() }
        val name = when (repeat) {
            Player.REPEAT_MODE_ONE -> R.string.player_repeat_one
            Player.REPEAT_MODE_ALL -> R.string.player_repeat_all
            else -> R.string.player_repeat_off
        }
        if (t.episode) Hop("30", stringResource(R.string.ahead_30), ahead = true) { Playback.skip(30_000) }
        else IconButton(if (repeat == Player.REPEAT_MODE_ONE) Glyph.Repeat1 else Glyph.Repeat, stringResource(name), color = if (repeat != Player.REPEAT_MODE_OFF) accent else Ink.text) { Playback.cycleRepeat() }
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
    if (Playback.live) return Row(Modifier.fillMaxWidth().height(52.dp), Arrangement.Center, Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(LocalAccent.current))
        T(stringResource(R.string.live), Modifier.padding(start = 8.dp), size = 14.sp, weight = FontWeight.SemiBold)
    }
    var held by remember { mutableStateOf<Float?>(null) }
    val long = Playback.duration.coerceAtLeast(1).toFloat()
    val at = held ?: Playback.position.toFloat().coerceIn(0f, long)
    val look = Themes.now
    Slider(at, 0f..long, stringResource(R.string.ui_seek), color = look.seekColor ?: LocalAccent.current, thick = look.seekPx.dp, thumb = look.seekThumb, band = look.seekColors, onEnd = {
        Playback.seek(it.toLong())
        held = null
    }) { held = it }
    Row(Modifier.fillMaxWidth()) {
        T(clock((at / 1000).toLong()), Modifier.weight(1f), size = 12.sp, color = Ink.dim)
        T(clock(Playback.duration / 1000), size = 12.sp, color = Ink.dim)
    }
}

@Composable
private fun Tabs(now: Panel?, onPick: (Panel) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    val accent = LocalAccent.current
    Panel.entries.forEach { p -> IconButton(p.glyph, stringResource(p.label), size = 48.dp, color = if (now == p) accent else Ink.dim) { onPick(p) } }
    val changed = Prefs.speed != 1f || Prefs.pitch != 0f
    IconButton(Glyph.Gauge, stringResource(R.string.settings_speed), size = 48.dp, color = if (changed) accent else Ink.dim) { Sheets.show { SpeedSheet() } }
    val asleep = Playback.sleepAt > 0 || Playback.sleepAtEnd
    IconButton(Glyph.Timer, stringResource(R.string.player_sleep_timer), size = 48.dp, color = if (asleep) accent else Ink.dim) { Sheets.show { SleepSheet() } }
    if (now == Panel.Lyrics) IconButton(Glyph.EllipsisVertical, stringResource(R.string.player_lyrics_source), size = 48.dp, color = Ink.dim, enabled = Lyric.sources.isNotEmpty()) { Sheets.show { LyricsMenu() } }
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
    var rows by remember { mutableStateOf(Playback.queue) }
    var held by remember { mutableStateOf<Long?>(null) }
    var shift by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Playback.queue, held) { if (held == null) rows = Playback.queue }
    val state = rememberLazyListState((Playback.index - 1).coerceAtLeast(0))
    val haptic = LocalHapticFeedback.current
    val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 60.dp.toPx() }
    fun drag(d: Float) {
        shift += d
        val i = rows.indexOfFirst { it.key == held }
        val to = (i + (shift / rowPx).roundToInt()).coerceIn(rows.indices)
        if (i >= 0 && to != i) {
            rows = rows.toMutableList().apply { add(to, removeAt(i)) }
            shift -= (to - i) * rowPx
            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(stringResource(R.string.ui_up_next), size = 17.sp, weight = FontWeight.ExtraBold)
                val left = rows.drop(Playback.index).sumOf { (it.track.duration ?: 0).toLong() }
                T("${(rows.size - Playback.index).coerceAtLeast(0)} • ${clock(left)}", size = 12.sp, color = Ink.dim)
            }
            if (Prefs.signedIn) IconButton(Glyph.ListPlus, stringResource(R.string.ui_save_queue), icon = 19.dp, color = Ink.dim) { Sheets.show { NewPlaylist(rows.map { it.track }) } }
            IconButton(Glyph.Trash2, stringResource(R.string.ui_clear_queue), icon = 18.dp, color = Ink.dim) { Playback.clearUpcoming() }
        }
        val chips = Playback.chips
        if (chips.size > 1) Chips(chips.map { it.title to (Playback.choosing?.equals(it.mix) ?: it.selected) }, Modifier.padding(top = 4.dp, bottom = 8.dp)) { Playback.pick(chips[it]) }
        LazyColumn(Modifier.weight(1f), state, PaddingValues(horizontal = 10.dp)) {
            itemsIndexed(rows, key = { _, e -> e.key }) { i, e ->
                val mine = held == e.key
                QueueRow(
                    e,
                    if (mine) Modifier.zIndex(1f).graphicsLayer { translationY = shift }.background(Ink.menu.copy(alpha = 0.9f), CardShape) else Modifier.animateItem(),
                    current = i == Playback.index && held == null,
                    onHold = {
                        held = e.key
                        shift = 0f
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDrag = ::drag,
                    onDrop = {
                        held?.let { k -> Playback.move(k, rows.indexOfFirst { it.key == k }) }
                        held = null
                        shift = 0f
                    },
                ) { Playback.jump(Playback.queue.indexOfFirst { it.key == e.key }) }
            }
        }
    }
}

@Composable
private fun QueueRow(e: Entry, modifier: Modifier, current: Boolean, onHold: () -> Unit, onDrag: (Float) -> Unit, onDrop: () -> Unit, onTap: () -> Unit) {
    val drag by rememberUpdatedState(onDrag)
    val drop by rememberUpdatedState(onDrop)
    val hold by rememberUpdatedState(onHold)
    TrackRow(e.track, modifier, current = current, menu = { Sheets.show { TrackMenu(e.track, queueKey = e.key) } }, trailing = {
        IconButton(Glyph.X, stringResource(R.string.ui_remove_queue), size = 38.dp, icon = 15.dp, color = Ink.faint) { Playback.remove(e.key) }
        Box(
            Modifier.size(40.dp).pointerInput(e.key) {
                awaitEachGesture {
                    // Taken at once, so the row behind doesn't see a tap or a long press.
                    val down = awaitFirstDown().also { it.consume() }
                    hold()
                    verticalDrag(down.id) {
                        drag(it.positionChange().y)
                        it.consume()
                    }
                    drop()
                }
            },
            Alignment.Center,
        ) { Icon(Glyph.GripVertical, size = 18.dp, color = Ink.dim) }
    }, onTap = onTap)
}
