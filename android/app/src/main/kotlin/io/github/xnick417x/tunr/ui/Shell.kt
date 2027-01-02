package io.github.xnick417x.tunr.ui

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.platform.LocalDensity
import android.content.res.Resources
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.view.WindowCompat
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.play.Picture
import io.github.xnick417x.tunr.play.Now
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun Tunr() {
    val accent by animateColorAsState(Themes.accent(), tween(900), label = "accent")
    val behind = rememberBackdrop()
    val whole = rememberBackdrop()
    val track = Now.track
    val scope = rememberCoroutineScope()
    // Stops at 1, where the small player takes over.
    val up = remember { Animatable(if (Nav.player) 0f else 1f).also { a -> a.updateBounds(upperBound = 1f); Mini.up = { a.value } } }
    LaunchedEffect(Nav.player, track == null) {
        if (track == null) Nav.player = false
        if (Nav.player && up.value == 1f) {
            // Built before it moves, so none of the way up is lost to that.
            up.snapTo(0.999f)
            repeat(3) { withFrameNanos {} }
        }
        // Slower on the way down, to see the cover drop into its place.
        up.animateTo(if (Nav.player) 0f else 1f, if (Nav.player) spring(0.84f, 180f) else spring(0.92f, 85f))
    }
    LaunchedEffect(Now.entry?.key) { Fly.started(track) }
    val activity = LocalActivity.current
    val light = Themes.now.light
    LaunchedEffect(light) {
        val window = activity?.window ?: return@LaunchedEffect
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = light
        bars.isAppearanceLightNavigationBars = light
    }
    CompositionLocalProvider(LocalAccent provides accent, LocalBackdrop provides whole, LocalOverscrollFactory provides Rubber) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Ink.bg)) {
            val height = constraints.maxHeight.toFloat()
            val pull = rememberDraggableState { d -> scope.launch { up.snapTo((up.value + d / height).coerceIn(0f, 0.999f)) } }
            val lift = Modifier.draggable(pull, Orientation.Vertical, enabled = track != null, onDragStopped = { v ->
                val open = if (v < -700) true else if (v > 700) false else up.value < 0.5f
                Nav.player = open
                up.animateTo(if (open) 0f else 1f, Motion.settle(), v / height)
            })
            Box(Modifier.fillMaxSize().behindGlass(whole).hidden(Sheets.now != null)) {
                Box(Modifier.fillMaxSize().behindGlass(behind).hidden(Nav.player)) {
                    Pages(track != null)
                }
                CompositionLocalProvider(LocalBackdrop provides behind) {
                    val top = WindowInsets.systemBars.asPaddingValues().calculateTopPadding()
                    Box(Modifier.fillMaxWidth().height(top + 10.dp).background(Brush.verticalGradient(0f to Ink.bg.copy(alpha = 0.85f), 0.6f to Ink.bg.copy(alpha = 0.6f), 1f to Color.Transparent)))
                    // Keeps the system's buttons readable over what scrolls under them.
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(110.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Ink.bg.copy(alpha = 0.75f)))))
                    if (up.value > 0f) CompositionLocalProvider(LocalDensity provides LocalPlain.current) { Bars(track != null, lift, Modifier.align(Alignment.BottomCenter).hidden(Nav.player).graphicsLayer { alpha = ((up.value - 0.6f) / 0.4f).coerceIn(0f, 1f) }) }
                }
                if (!Nav.player) FlyHost()
                if (track != null && up.value < 1f) Box(Modifier.fillMaxSize().then(if (Nav.player) lift else Modifier)) {
                    CompositionLocalProvider(LocalRoom provides PaddingValues()) { NowPlaying(Nav.player) { 1f - up.value } }
                }
                if (Nav.player) FlyHost()
            }
            PictureKeeper()
            ScrobbleTold()
            if (Picture.full && Nav.player && Picture.wanted(track)) FullPicture()
            SheetHost()
            ToastHost(Modifier.align(Alignment.BottomCenter))
        }
    }
}

// Where the small player and its cover are, for the big one to grow out of.
object Mini {
    // How far down the big one is, from 0 to 1.
    var up: () -> Float = { 1f }

    var bar by mutableStateOf(Rect.Zero)
    var cover by mutableStateOf(Rect.Zero)

    // The one beside the title while the player shows the lyrics or the queue.
    var head by mutableStateOf(Rect.Zero)
}

// Scrolling down tucks the small player in between the tabs. Up takes it out, and dragging on up in again.
object Dock : NestedScrollConnection {
    var tucked by mutableStateOf(false)
    private var way = 0f
    private var moved = 0L

    // How far a finger has dragged up since it came out.
    private var pulled = 0f

    // Whether it was tucked in on the way up.
    private var back = false
    private val far = Resources.getSystem().displayMetrics.heightPixels / 4f

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed != Offset.Zero) moved = SystemClock.uptimeMillis()
        val y = consumed.y
        if (available.y > 0f) {
            show()
            way = 0f
        } else if (y != 0f) {
            way = if (way.sign == y.sign) way + y else y
            if (y < 0f) pulled = 0f else if (!tucked && source == NestedScrollSource.UserInput) pulled += y
            if (way < -70f) {
                tucked = true
                back = false
            } else if (way > 70f && tucked && !back) {
                show()
            } else if (pulled > far) {
                tucked = true
                back = true
            }
        }
        return Offset.Zero
    }

    private fun show() {
        tucked = false
        pulled = 0f
    }

    // Ends once nothing has moved for three seconds.
    suspend fun rest() {
        while (true) delay((moved + 3000 - SystemClock.uptimeMillis()).takeIf { it > 0 } ?: break)
        show()
    }
}

// The player as a card that grows from the small one, from 0 to 1.
fun GraphicsLayerScope.grow(open: Float) {
    val from = Mini.bar.takeIf { it.width > 0 } ?: Rect(0f, size.height, size.width, size.height * 2)
    val at = lerp(from, Rect(Offset.Zero, size), open)
    translationY = at.top
    alpha = (open / 0.1f).coerceIn(0f, 1f)
    val round = lerp(18.dp.toPx(), 34.dp.toPx(), open) * ((1f - open) / 0.06f).coerceIn(0f, 1f)
    clip = open < 1f
    shape = Cut(at.left, at.right, at.height, round)
}

// What is covered isn't read out by screen readers.
private fun Modifier.hidden(on: Boolean) = if (on) clearAndSetSemantics {} else this

@Composable
private fun Pages(mini: Boolean) {
    val holder = rememberSaveableStateHolder()
    val spot = Nav.spot
    val state = remember { SeekableTransitionState(spot) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(spot) {
        Dock.tucked = false
        if (state.targetState != spot) {
            // The new page is built first, then it moves.
            state.seekTo(0f, spot)
            repeat(2) { withFrameNanos {} }
        }
        // The settings come and go quickly, and any page goes back quickly.
        val was = state.currentState
        state.animateTo(spot, if (spot.page.ofSettings || was.page.ofSettings || (was.tab == spot.tab && was.depth > spot.depth)) tween(220, easing = LinearEasing) else null)
    }
    // The page follows a finger swiping back, and returns when it is let go early.
    PredictiveBackHandler(Nav.canGoBack && !Nav.player) { moves ->
        val before = Nav.before
        try {
            moves.collect { state.seekTo(Motion.timeAt(it.progress * if (Nav.origin(Nav.spot) != null) 0.5f else 0.85f), before) }
            Nav.back()
        } catch (e: CancellationException) {
            scope.launch {
                animate(state.fraction, 0f, animationSpec = tween(220)) { part, _ -> launch { if (part > 0f) state.seekTo(part, before) else state.snapTo(Nav.spot) } }
            }
            throw e
        }
    }
    // The same for a finger dragging a page to the right, or down from its top.
    var out by remember { mutableFloatStateOf(0f) }
    fun drag(by: Float, wide: Int) {
        out = (out + by / wide).coerceIn(0f, 1f)
        val before = Nav.before
        // Most of it happens early, so the page is small before the finger lets go.
        val at = Motion.timeAt(0.85f * (1f - (1f - out).pow(2.5f)))
        scope.launch { state.seekTo(at, before) }
    }
    fun letGo(speed: Float, far: Float = 0.25f) {
        val before = Nav.before
        if (out > far || (speed > 1_000 && out > 0f)) Nav.back() else scope.launch {
            animate(state.fraction, 0f, animationSpec = tween(220)) { part, _ -> launch { if (part > 0f) state.seekTo(part, before) else state.snapTo(Nav.spot) } }
        }
        out = 0f
    }
    val toLeft = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val accent = LocalAccent.current
    val window = LocalWindowInfo.current
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    val room = PaddingValues(top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding() + (if (mini && !sideways()) 64.dp else 0.dp) + 58.dp + 22.dp)
    CompositionLocalProvider(LocalRoom provides room) {
        // At the left edge it goes before what a row does when it is dragged. The settings have sliders there.
        // Watched from outside the pages, as a page that moves would throw off where the finger is.
        val drags = Modifier.dragsRight(true, { drag(it, window.containerSize.width.coerceAtLeast(1)) }, { if (Nav.page.ofSettings) 0 else 48 }, { Nav.leaves }) { letGo(it) }.pullsDown({ Nav.leaves }, { drag(it, (window.containerSize.height * 0.7f).roundToInt().coerceAtLeast(1)) }) { letGo(it, 0.15f) }
        rememberTransition(state, "page").AnimatedContent(drags, transitionSpec = {
            val (from, to) = initialState to targetState
            val deeper = if (to.depth > from.depth) to else from
            val move = when {
                // Out of its card and back into it, see below.
                from.tab == to.tab && from.depth != to.depth && Nav.origin(deeper) != null -> EnterTransition.None togetherWith ExitTransition.KeepUntilTransitionsFinished
                from.tab != to.tab || from.depth == to.depth -> (fadeIn(tween(240)) + scaleIn(Motion.settle(), 0.92f)) togetherWith (fadeOut(tween(160)) + scaleOut(tween(240), 1.05f))
                to.depth > from.depth -> slideInHorizontally(Motion.page()) { it * toLeft } togetherWith slideOutHorizontally(Motion.page()) { -it * toLeft * 3 / 10 }
                else -> slideInHorizontally(Motion.page()) { -it * toLeft * 3 / 10 } togetherWith slideOutHorizontally(Motion.page()) { it * toLeft }
            }
            ContentTransform(move.targetContentEnter, move.initialContentExit, to.depth.toFloat(), null)
        }) { here ->
            // The page underneath is darker while another one is on its way over it or off it.
            val other = if (transition.targetState == EnterExitState.Visible) state.currentState else state.targetState
            val shade by transition.animateFloat({ Motion.page() }, "shade") { if (it != EnterExitState.Visible && other.tab == here.tab && other.depth > here.depth) 0.4f else 0f }
            val moving = other.tab == here.tab && other.depth != here.depth
            val origin = Nav.origin(here).takeIf { moving && other.depth < here.depth }
            val under = moving && other.depth > here.depth && Nav.origin(other) != null
            val part by transition.animateFloat({ Motion.page() }, "part") { if (it == EnterExitState.Visible) 1f else 0f }
            holder.SaveableStateProvider("${here.tab}/${here.depth}/${here.page}") {
                Box(Modifier.fillMaxSize().graphicsLayer { if (origin != null) growFrom(origin, part) else if (under) scaleX = 0.93f + 0.07f * part; if (under) scaleY = scaleX }.background(Ink.bg).drawWithContent {
                    drawContent()
                    if (shade > 0f) drawRect(Color.Black, alpha = shade)
                }) {
                    PageBackground(accent)
                    // Sideways, the system's buttons are beside the page.
                    // A page that folds into its row is empty by then, so its text never lies over the row's.
                    Box(Modifier.graphicsLayer { if (origin?.row == true) alpha = ((part - 0.35f) / 0.3f).coerceIn(0f, 1f) }.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)).fillMaxSize().nestedScroll(Dock)) {
                        CompositionLocalProvider(LocalArrivals provides rememberSaveable(saver = Arrivals.Kept) { Arrivals() }) { Show(here.page) }
                    }
                }
            }
        }
    }
}

// Pulled down from the top of its list. Only what the list has no use for gets here, and a long scroll that gets to the top ends there.
@Composable
private fun Modifier.pullsDown(able: () -> Boolean, onDrag: (Float) -> Unit, onEnd: (Float) -> Unit): Modifier {
    val long = with(LocalDensity.current) { 120.dp.toPx() }
    val scope = rememberCoroutineScope()
    val pull = remember(long) {
        object : NestedScrollConnection {
            private var moved = 0f
            private var held = 0f

            fun end(speed: Float) {
                moved = 0f
                if (held > 0f) onEnd(speed)
                held = 0f
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (held <= 0f || available.y >= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
                val by = available.y.coerceAtLeast(-held)
                held += by
                onDrag(by)
                return Offset(0f, by)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || !able()) return Offset.Zero
                moved += abs(consumed.y)
                if (available.y <= 0f || (held <= 0f && moved > long)) return Offset.Zero
                held += available.y
                onDrag(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val pulled = held > 0f
                end(available.y)
                return if (pulled) available else Velocity.Zero
            }
        }
    }
    // However a touch ends, nothing stays halfway.
    return pointerInput(pull) {
        awaitEachGesture {
            awaitFirstDown(false, PointerEventPass.Initial)
            while (awaitPointerEvent(PointerEventPass.Final).changes.any { it.pressed }) Unit
            scope.launch {
                repeat(3) { withFrameNanos { } }
                pull.end(0f)
            }
        }
    }.nestedScroll(pull)
}

// A page as large as the card it came from, then as large as the screen. Its cover is on top, as on the card.
private fun GraphicsLayerScope.growFrom(o: Nav.Origin, part: Float) {
    val from = if (o.at.isEmpty) Rect(Offset(size.width * 0.35f, size.height * 0.35f), size * 0.3f) else o.at
    val scale = lerp(from.width / size.width, 1f, part)
    transformOrigin = TransformOrigin(0f, 0f)
    scaleX = scale
    scaleY = scale
    translationX = lerp(from.left, 0f, part)
    translationY = lerp(from.top, 0f, part)
    alpha = (part / if (o.row) 0.2f else 0.08f).coerceIn(0f, 1f)
    val round = if (o.round) size.width / 2 else 10.dp.toPx() * size.width / from.width
    clip = part < 1f
    shape = Cut(0f, size.width, lerp(from.height * size.width / from.width, size.height, part), lerp(round, 30.dp.toPx(), part) * ((1f - part) / 0.05f).coerceIn(0f, 1f))
}

@Composable
private fun Show(p: Page) = when (p) {
    Page.Home -> HomeScreen()
    Page.Explore -> ExploreScreen()
    Page.Search -> SearchScreen()
    Page.Library -> LibraryScreen()
    is Page.Album -> CollectionScreen(p.id, true)
    is Page.Playlist -> CollectionScreen(p.id, false)
    is Page.Artist -> ArtistScreen(p.id)
    is Page.Moods -> MoodsScreen(p)
    is Page.Mood -> MoodScreen(p)
    is Page.ReleaseList -> ReleasesScreen(p)
    is Page.Cards -> CardGrid(p.title, p.cards)
    Page.NewReleases -> NewReleasesScreen()
    Page.ListenAgain -> ListenAgainScreen()
    Page.Liked -> LikedScreen()
    Page.History -> HistoryScreen()
    Page.Downloaded -> DownloadsScreen()
    Page.Cached -> CachedScreen()
    Page.Settings -> SettingsScreen()
    Page.Equalizer -> EqualizerScreen()
    Page.Lyrics -> LyricsScreen()
    Page.Themes -> ThemesScreen()
    Page.Credits -> CreditsScreen()
    Page.Hidden -> HiddenScreen()
    Page.SignIn -> SignInScreen()
    Page.Import -> ImportScreen()
    Page.HomeSections -> HomeSectionsScreen()
    Page.Stats -> StatsScreen()
    is Page.Recap -> RecapScreen(p.year)
    Page.SpotifySignIn -> SpotifySignInScreen()
}

// The floating glass: what's playing over the tabs.
@Composable
private fun Bars(mini: Boolean, lift: Modifier, modifier: Modifier) {
    val typing = WindowInsets.isImeVisible
    AnimatedVisibility(!typing, modifier, fadeIn(tween(150)), fadeOut(tween(80))) {
        val track = Now.track
        val there by animateFloatAsState(if (mini) 1f else 0f, spring(0.78f, 300f), label = "there")
        LaunchedEffect(Dock.tucked) { if (Dock.tucked) Dock.rest() }
        val tuck by animateFloatAsState(if (mini && Dock.tucked) 1f else 0f, spring(0.8f, 280f), label = "tuck")
        // Tucked in, only Home and the search stay, without the marker.
        // One side of the marker hurries ahead and the other one follows.
        val fast by animateFloatAsState(Nav.tab.ordinal.toFloat(), spring(0.75f, 620f), label = "fast")
        val slow by animateFloatAsState(Nav.tab.ordinal.toFloat(), spring(0.8f, 230f), label = "slow")
        // Sideways the song is beside the tabs, not over them, so the page keeps its height.
        val flat = sideways()
        Layout({
            Box(Modifier.padding(5.dp).clip(CircleShape).background(Ink.fill))
            Tab.entries.forEach { TabItem(it) { tuck } }
            if (track != null) Box(lift.onGloballyPositioned { if (it.size.height > 0) Mini.bar = it.boundsInRoot() }) { MiniPlayer(track) { tuck.coerceIn(0f, 1f) } }
        }, Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 10.dp).padding(bottom = 6.dp).widthIn(max = if (flat) 800.dp else 620.dp).fillMaxWidth().glass(BarShape)) { all, room ->
            val wide = room.maxWidth
            val row = 58.dp.roundToPx()
            val above = if (flat) 0f else 64.dp.toPx() * there
            fun px(from: Float, to: Float, by: Float = tuck) = lerp(from, to, by).roundToInt().coerceAtLeast(0)
            val each = wide / 4f * (if (flat) 1f - 0.54f * there else 1f)
            val from = if (flat) each * 4 else 0f
            val markWide = px((abs(fast - slow) + 1) * each, row.toFloat())
            val mark = all[0].measure(Constraints.fixed(markWide, row))
            val tabs = all.subList(1, 5).map { it.measure(Constraints.fixed(px(each, row.toFloat()), row)) }
            val small = all.getOrNull(5)?.measure(Constraints.fixed(px(if (flat) wide * 0.54f else wide.toFloat(), wide - 2f * row), px(if (flat) row.toFloat() else 64.dp.toPx(), row.toFloat())))
            layout(wide, px(row + above, row.toFloat())) {
                val y = px(above, 0f)
                val end = (wide - row).toFloat()
                val markTo = if (Nav.tab == Tab.Search) end else if (Nav.tab == Tab.Home) 0f else minOf(fast, slow) * each
                mark.placeWithLayer(px(minOf(fast, slow) * each, markTo), y) { alpha = (1f - tuck * 2).coerceIn(0f, 1f) }
                tabs.forEachIndexed { i, tab ->
                    val stays = Tab.entries[i] == Tab.Home || Tab.entries[i] == Tab.Search
                    val to = if (Tab.entries[i] == Tab.Search) end else i * each
                    if (stays || tuck < 0.5f) tab.placeWithLayer(px(i * each, to), y) { alpha = if (stays) 1f else (1f - tuck * 2).coerceIn(0f, 1f) }
                }
                small?.placeWithLayer(px(from, row.toFloat()), 0) { alpha = there.coerceIn(0f, 1f) }
            }
        }
    }
}

@Composable
private fun TabItem(t: Tab, tuck: () -> Float) {
    val on = Nav.tab == t
    val color by animateColorAsState(if (on) Ink.text else Ink.dim.copy(alpha = 0.75f), label = "tab")
    val (glyph, name) = when (t) {
        Tab.Home -> Glyph.House to R.string.nav_home
        Tab.Explore -> Glyph.Compass to R.string.nav_explore
        Tab.Search -> Glyph.Search to R.string.search
        Tab.Library -> Glyph.Library to R.string.nav_library
    }
    val touch = rememberTouch()
    val hop = remember { Animatable(0f) }
    var taps by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    Column(
        Modifier.semantics { selected = on }.clickable(touch, null, role = Role.Tab) {
            taps++
            // Every tap hops, also on the tab that is open.
            scope.launch {
                hop.animateTo(1f, tween(110))
                hop.animateTo(0f, spring(0.34f, 420f))
            }
            Nav.pick(t)
        }.squeeze(touch, 0.8f),
        androidx.compose.foundation.layout.Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        CompositionLocalProvider(LocalTaps provides taps) {
            Icon(glyph, Modifier.graphicsLayer {
                translationY = 9.dp.toPx() * tuck() - 5.dp.toPx() * hop.value
                scaleX = 1f + 0.16f * hop.value
                scaleY = scaleX
            }, size = 21.dp, color = color)
        }
        T(stringResource(name), Modifier.padding(top = 4.dp).graphicsLayer { alpha = (1f - tuck() * 2).coerceIn(0f, 1f) }, size = 11.sp, weight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = color)
    }
}

@Composable
private fun ToastHost(modifier: Modifier) {
    val now = Toasts.now
    LaunchedEffect(now) {
        if (now != null) {
            delay(if (now.action != null) 10_000 else 3200)
            Toasts.now = null
        }
    }
    val lift = if (Nav.player || sideways()) 90.dp else 146.dp
    AnimatedContent(now, modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = lift, start = 20.dp, end = 20.dp), transitionSpec = { (fadeIn() + slideInVertically(Motion.bounce()) { it / 2 } + scaleIn(Motion.bounce(), 0.9f)) togetherWith (fadeOut() + slideOutVertically { it / 2 } + scaleOut(targetScale = 0.94f)) }, label = "toast") { t ->
        if (t != null) Row(Modifier.veiled(PanelShape).heightIn(min = 50.dp).padding(horizontal = 16.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            T(t.text, Modifier.weight(1f, fill = false), lines = 5, height = 18.sp, weight = FontWeight.Medium)
            t.action?.let { a ->
                T(a, Modifier.padding(start = 8.dp).clip(PanelShape).tap {
                    Toasts.now = null
                    t.run()
                }.padding(horizontal = 10.dp, vertical = 11.dp), weight = FontWeight.SemiBold, color = LocalAccent.current)
            }
        }
    }
}
