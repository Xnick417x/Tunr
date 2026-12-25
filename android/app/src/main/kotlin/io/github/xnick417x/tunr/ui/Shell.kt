package io.github.xnick417x.tunr.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.play.Picture
import io.github.xnick417x.tunr.play.Playback
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun Tunr() {
    val accent by animateColorAsState(Themes.accent(), tween(900), label = "accent")
    val behind = rememberBackdrop()
    val whole = rememberBackdrop()
    val track = Playback.track
    val scope = rememberCoroutineScope()
    val up = remember { Animatable(if (Nav.player) 0f else 1f) }
    LaunchedEffect(Nav.player, track == null) {
        if (track == null) Nav.player = false
        up.animateTo(if (Nav.player) 0f else 1f, spring(0.92f, 380f))
    }
    val activity = LocalContext.current as? Activity
    val light = Themes.now.light
    LaunchedEffect(light) {
        val window = activity?.window ?: return@LaunchedEffect
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = light
        bars.isAppearanceLightNavigationBars = light
    }
    CompositionLocalProvider(LocalAccent provides accent, LocalBackdrop provides whole) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Ink.bg)) {
            val height = constraints.maxHeight.toFloat()
            val pull = rememberDraggableState { d -> scope.launch { up.snapTo((up.value + d / height).coerceIn(0f, 1f)) } }
            val lift = Modifier.draggable(pull, Orientation.Vertical, enabled = track != null, onDragStopped = { v ->
                val open = if (v < -700) true else if (v > 700) false else up.value < 0.5f
                Nav.player = open
                up.animateTo(if (open) 0f else 1f, spring(0.92f, 380f), v / height)
            })
            Box(Modifier.fillMaxSize().behindGlass(whole).hidden(Sheets.now != null)) {
                Box(Modifier.fillMaxSize().behindGlass(behind).hidden(Nav.player)) {
                    PageBackground(accent)
                    Pages(track != null)
                }
                CompositionLocalProvider(LocalBackdrop provides behind) {
                    val top = WindowInsets.systemBars.asPaddingValues().calculateTopPadding()
                    Box(Modifier.fillMaxWidth().height(top + 10.dp).background(Brush.verticalGradient(0f to Ink.bg.copy(alpha = 0.85f), 0.6f to Ink.bg.copy(alpha = 0.6f), 1f to Color.Transparent)))
                    // Keeps the system's buttons readable over what scrolls under them.
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(110.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Ink.bg.copy(alpha = 0.75f)))))
                    if (up.value > 0f) Bars(track != null, lift, Modifier.align(Alignment.BottomCenter).hidden(Nav.player).graphicsLayer { alpha = ((up.value - 0.6f) / 0.4f).coerceIn(0f, 1f) })
                }
                if (track != null && up.value < 1f) Box(Modifier.fillMaxSize().graphicsLayer { translationY = up.value * size.height }.then(lift)) {
                    CompositionLocalProvider(LocalRoom provides PaddingValues()) { NowPlaying(Nav.player) }
                }
            }
            PictureKeeper()
            if (Picture.full && Picture.wanted(track)) FullPicture()
            SheetHost()
            ToastHost(Modifier.align(Alignment.BottomCenter))
        }
    }
}

// What is covered isn't read out by screen readers.
private fun Modifier.hidden(on: Boolean) = if (on) clearAndSetSemantics {} else this

@Composable
private fun Pages(mini: Boolean) {
    val holder = rememberSaveableStateHolder()
    BackHandler(Nav.canGoBack && !Nav.player) { Nav.back() }
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    val room = PaddingValues(top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding() + (if (mini) 64.dp else 0.dp) + 58.dp + 22.dp)
    CompositionLocalProvider(LocalRoom provides room) {
        AnimatedContent(Nav.tab to Nav.page, transitionSpec = { (fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 40 }) togetherWith fadeOut(tween(110)) }, label = "page") { (tab, page) ->
            holder.SaveableStateProvider("$tab/$page") {
                Box(Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).fillMaxSize()) { Show(page) }
            }
        }
    }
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
    is Page.Mood -> MoodScreen(p)
    is Page.ReleaseList -> ReleasesScreen(p)
    is Page.Cards -> CardGrid(p.title, p.cards)
    Page.NewReleases -> NewReleasesScreen()
    Page.ListenAgain -> ListenAgainScreen()
    Page.Liked -> LikedScreen()
    Page.History -> HistoryScreen()
    Page.Downloaded -> DownloadsScreen()
    Page.Settings -> SettingsScreen()
    Page.Equalizer -> EqualizerScreen()
    Page.Themes -> ThemesScreen()
    Page.Credits -> CreditsScreen()
    Page.SignIn -> SignInScreen()
}

// The floating glass: what's playing over the tabs.
@Composable
private fun Bars(mini: Boolean, lift: Modifier, modifier: Modifier) {
    val typing = WindowInsets.isImeVisible
    AnimatedVisibility(!typing, modifier, fadeIn(tween(150)), fadeOut(tween(80))) {
        Column(
            Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(horizontal = 10.dp).padding(bottom = 6.dp).widthIn(max = 620.dp).fillMaxWidth().glass(BarShape),
        ) {
            AnimatedVisibility(mini, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Box(lift) { Playback.track?.let { MiniPlayer(it) } }
            }
            Row(Modifier.fillMaxWidth().height(58.dp)) { Tab.entries.forEach { TabItem(it, Modifier.weight(1f)) } }
        }
    }
}

@Composable
private fun TabItem(t: Tab, modifier: Modifier) {
    val on = Nav.tab == t
    val color by animateColorAsState(if (on) Ink.text else Ink.dim.copy(alpha = 0.75f), label = "tab")
    val (glyph, name) = when (t) {
        Tab.Home -> Glyph.House to R.string.nav_home
        Tab.Explore -> Glyph.Compass to R.string.nav_explore
        Tab.Search -> Glyph.Search to R.string.search
        Tab.Library -> Glyph.Library to R.string.nav_library
    }
    Column(
        modifier.height(58.dp).semantics { selected = on }.tap(role = Role.Tab) { Nav.pick(t) },
        androidx.compose.foundation.layout.Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        Icon(glyph, size = 21.dp, color = color)
        T(stringResource(name), Modifier.padding(top = 4.dp), size = 11.sp, weight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = color)
    }
}

@Composable
private fun ToastHost(modifier: Modifier) {
    val now = Toasts.now
    LaunchedEffect(now) {
        if (now != null) {
            delay(if (now.action != null) 6000 else 3200)
            Toasts.now = null
        }
    }
    val lift = if (Nav.player) 90.dp else 146.dp
    AnimatedContent(now, modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = lift, start = 20.dp, end = 20.dp), transitionSpec = { (fadeIn() + slideInVertically { it / 2 }) togetherWith (fadeOut() + slideOutVertically { it / 2 }) }, label = "toast") { t ->
        if (t != null) Row(Modifier.glass(PanelShape, Themes.now.barColor.copy(alpha = 0.75f)).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            T(t.text, Modifier.weight(1f, fill = false), lines = 3, height = 18.sp, weight = FontWeight.Medium)
            t.action?.let { a ->
                Pill(a, Modifier.padding(start = 12.dp), small = true) {
                    Toasts.now = null
                    t.run()
                }
            }
        }
    }
}
