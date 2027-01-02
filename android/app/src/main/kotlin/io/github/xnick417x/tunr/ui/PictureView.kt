package io.github.xnick417x.tunr.ui

import android.content.pm.ActivityInfo
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.clock
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.play.Entry
import io.github.xnick417x.tunr.play.Picture
import io.github.xnick417x.tunr.play.Now
import io.github.xnick417x.tunr.play.Playback
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

// A video, and how much later than its song the music starts in it.
@Serializable
data class Paired(val track: Track? = null, val offset: Long = 0)

// The song each video took the place of, to go back to it.
private val songs = HashMap<String, Pair<Track, Long>>()
private val videos = HashMap<String, Track>()

// Loads the picture only while it can be seen, so it costs no data otherwise.
@Composable
fun PictureKeeper() {
    val t = Now.track
    val context = LocalContext.current
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val here = Nav.player && state.isAtLeast(Lifecycle.State.STARTED)
    val on = t != null && Picture.wanted(t) && (Picture.shown || Picture.full) && here
    DisposableEffect(Unit) { onDispose { Picture.close() } }
    DisposableEffect(t?.id, on, here) {
        if (on) Picture.open(context, t) else {
            if (!Picture.wanted(t) || !Nav.player) Picture.full = false
            // While its song plays, it waits to be switched back to.
            if (!here || !Picture.rests { it == t?.id || songs[it]?.first?.id == t?.id }) Picture.close()
        }
        onDispose { Picture.rest() }
    }
}

@Composable
fun PictureFrame(modifier: Modifier = Modifier) = AndroidView(::TextureView, modifier, onRelease = Picture::detach, update = Picture::attach)

// Song or video: a song's own video is looked for once it's asked for.
@Composable
fun VersionSwitch(e: Entry) {
    val scope = rememberCoroutineScope()
    val none = stringResource(R.string.no_video)
    var looking by remember(e.key) { mutableStateOf(false) }
    val video = Picture.wanted(e.track)
    fun song() {
        val s = songs[e.track.id]
        if (s != null) Playback.swap(e.key, s.first, -s.second) else Picture.leave(e.track)
    }
    fun video() {
        // An episode's sound and picture are one upload, and so are a broadcast's.
        if (e.track.moves || e.track.episode || Now.live) return Picture.ask(e.track)
        songs.entries.find { it.value.first.id == e.track.id }?.let { (id, s) ->
            videos[id]?.let { v ->
                Picture.ask(v)
                return Playback.swap(e.key, v, s.second)
            }
        }
        looking = true
        scope.launch {
            try {
                val found = Engine.ask<Paired>("video_version", "track" to json.encodeToJsonElement(Track.serializer(), e.track))
                val v = found.track
                if (v == null) Toasts.show(none) else {
                    songs[v.id] = e.track to found.offset
                    videos[v.id] = v
                    Picture.ask(v)
                    Playback.swap(e.key, v, found.offset)
                }
            } catch (x: EngineError) {
                Toasts.show(x)
            } finally {
                looking = false
            }
        }
    }
    Row(Modifier.clip(CircleShape).background(Ink.bg.copy(alpha = 0.45f)).background(Ink.fill).padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Half("song", stringResource(R.string.ui_song), !video, false) { if (video) song() }
        Half("video", stringResource(R.string.ui_video), video, looking) { if (!video && !looking) video() }
    }
}

@Composable
private fun Half(icon: String, name: String, on: Boolean, busy: Boolean, onTap: () -> Unit) {
    val back by animateColorAsState(if (on) Ink.fillStrong else Ink.fillStrong.copy(alpha = 0f), label = "half")
    val ink by animateColorAsState(if (busy) Color.Transparent else if (on) Ink.text else Ink.dim, label = "name")
    val own = drawnNamed(icon)
    val touch = rememberTouch()
    Box(Modifier.squeeze(touch).clip(CircleShape).background(back).semantics { selected = on }.tap(role = Role.Tab, touch = touch, onTap = onTap).padding(horizontal = if (own == null) 16.dp else 7.dp, vertical = 5.dp), Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (own != null) DrawnIcon(own, Modifier.padding(end = 5.dp), 13.dp, ink)
            T(name, size = 12.5.sp, weight = FontWeight.SemiBold, color = ink)
        }
        if (busy) Spinner(Modifier.matchParentSize().aspectRatio(1f))
    }
}

// The video over the whole screen, turned sideways when it's a wide one.
@Composable
fun FullPicture() {
    val activity = LocalActivity.current ?: return
    val view = LocalView.current
    val wide = Picture.ratio > 1.1f
    var shown by remember { mutableStateOf(true) }
    BackHandler { Picture.full = false }
    DisposableEffect(wide) {
        val before = activity.requestedOrientation
        if (wide) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { activity.requestedOrientation = before }
    }
    DisposableEffect(Unit) {
        val bars = WindowCompat.getInsetsController(activity.window, view)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
    KeepOn(Now.playing)
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(shown, touched, Now.playing) {
        if (shown && !touched && Now.playing) {
            delay(3_500)
            shown = false
        }
    }
    val label = stringResource(R.string.ui_now_playing)
    val touches = Modifier.pointerInput(Unit) {
        awaitPointerEventScope { while (true) touched = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } }
    }
    val come = remember { Animatable(0f) }
    LaunchedEffect(Unit) { come.animateTo(1f, Motion.settle()) }
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha = (come.value * 1.6f).coerceIn(0f, 1f)
        scaleX = 0.86f + 0.14f * come.value
        scaleY = scaleX
    }.background(Color.Black).then(touches).clickable(null, null, onClickLabel = label) { shown = !shown }, Alignment.Center) {
        PictureFrame(Modifier.aspectRatio(Picture.ratio, matchHeightConstraintsFirst = wide))
        if (!Picture.ready) Spinner(color = Color.White)
        // These lie on the video, so they're white in every theme.
        AnimatedVisibility(shown, Modifier.fillMaxSize(), fadeIn(), fadeOut()) {
            val shade = Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.6f), 0.3f to Color.Transparent, 0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f))
            Box(Modifier.fillMaxSize().background(shade).padding(horizontal = 28.dp, vertical = 14.dp)) {
                Row(Modifier.fillMaxWidth().align(Alignment.TopCenter), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        T(Now.track?.title.orEmpty(), size = 17.sp, weight = FontWeight.Bold, color = Color.White)
                        T(Now.track?.artist.orEmpty(), Modifier.padding(top = 2.dp), size = 13.sp, color = Color.White.copy(alpha = 0.75f))
                    }
                    IconButton(Glyph.X, stringResource(R.string.player_exit_full_screen), color = Color.White) { Picture.full = false }
                }
                Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(36.dp), Alignment.CenterVertically) {
                    SkipButton(false, 56.dp, 30.dp, Color.White)
                    PlayButton(66.dp, white = true)
                    SkipButton(true, 56.dp, 30.dp, Color.White)
                }
                Row(Modifier.fillMaxWidth().align(Alignment.BottomCenter), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    val long = Now.duration.coerceAtLeast(1).toFloat()
                    var held by remember { mutableStateOf<Float?>(null) }
                    T(clock(Now.position / 1000), size = 12.sp, color = Color.White)
                    Slider(held ?: Now.position.toFloat().coerceIn(0f, long), 0f..long, stringResource(R.string.ui_seek), Modifier.weight(1f), color = Color.White, onEnd = {
                        Now.seek(it.toLong())
                        held = null
                    }) { held = it }
                    T(clock(Now.duration / 1000), size = 12.sp, color = Color.White)
                }
            }
        }
    }
}
