package io.github.xnick417x.tunr.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Card
import io.github.xnick417x.tunr.data.Collection
import io.github.xnick417x.tunr.data.Credit
import io.github.xnick417x.tunr.data.ArtistPage
import io.github.xnick417x.tunr.data.Hidden
import io.github.xnick417x.tunr.data.HiddenArtist
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Stream
import io.github.xnick417x.tunr.data.Target
import io.github.xnick417x.tunr.data.Sort
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.clock
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.play.CROSSFEEDS
import io.github.xnick417x.tunr.play.Downloads
import io.github.xnick417x.tunr.play.Likes
import io.github.xnick417x.tunr.play.Cast
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.play.ROOMS
import io.github.xnick417x.tunr.play.Sources
import io.github.xnick417x.tunr.play.Streams
import io.github.xnick417x.tunr.play.Unwanted
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val LocalSheetMotion = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

// Holds the open sheet, sliding it in and out over a dimmed page.
@Composable
fun SheetHost() {
    val content = Sheets.now
    BackHandler(content != null) { Sheets.close() }
    AnimatedContent(content, transitionSpec = { EnterTransition.None togetherWith ExitTransition.None using null }, label = "sheet") { sheet ->
        if (sheet != null) {
            val label = stringResource(R.string.ui_close)
            Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
                Box(Modifier.fillMaxSize().animateEnterExit(fadeIn(tween(240)), fadeOut(tween(240))).background(Color.Black.copy(alpha = if (Nav.player) 0.18f else 0.34f)).semantics { contentDescription = label }.pointerInput(Unit) { detectTapGestures { Sheets.close() } })
                CompositionLocalProvider(LocalSheetMotion provides this@AnimatedContent, LocalArrivals provides remember { Arrivals() }) { sheet() }
            }
        }
    }
}

@Composable
fun Sheet(title: String? = null, scroll: Boolean = true, part: Float = 0.68f, content: @Composable ColumnScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    val slide = remember { Animatable(0f) }
    var height by remember { mutableFloatStateOf(1f) }
    val drag = rememberDraggableState { d -> scope.launch { slide.snapTo((slide.value + d / height).coerceAtLeast(0f)) } }
    val motion = LocalSheetMotion.current
    val come = if (motion == null) Modifier else with(motion) { Modifier.animateEnterExit(slideInVertically(Motion.settle()) { it }, slideOutVertically(tween(260, easing = FastOutLinearInEasing)) { it }) }
    Column(
        Modifier.then(come).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)).widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 8.dp)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime).union(WindowInsets.statusBars)).padding(bottom = 8.dp)
            .onSizeChanged { height = it.height.coerceAtLeast(1).toFloat() }
            .graphicsLayer { translationY = slide.value * size.height }
            .glass(Themes.now.sheet, if (Nav.player) Themes.now.sheetOnPlayer else Themes.now.sheetColor, 36.dp)
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Column(
            Modifier.fillMaxWidth().draggable(drag, Orientation.Vertical, onDragStopped = { v ->
                if (slide.value > 0.25f || v > 1600) Sheets.close() else slide.animateTo(0f)
            }),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.padding(top = 9.dp, bottom = 7.dp).size(36.dp, 4.dp).clip(CircleShape).background(Ink.veil(0.25f)))
            if (title != null) T(title, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), size = 18.sp, weight = FontWeight.ExtraBold, lines = 2, height = 22.sp)
        }
        if (scroll) Column(Modifier.heightIn(max = sheetRoom(part)).verticalScroll(rememberScrollState()).padding(bottom = 10.dp), content = content)
        else Column(Modifier.padding(bottom = 10.dp), content = content)
    }
}

// How tall a sheet's list may be, also on a phone held sideways.
@Composable
fun sheetRoom(part: Float = 0.68f) = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * part).toDp() }

// A song's menu has the most rows.
private const val MENU = 0.78f

private val LocalFitted = staticCompositionLocalOf { false }

// A menu whose rows move closer together, as far as it takes to show them all at once.
@Composable
private fun Menu(title: String? = null, content: @Composable () -> Unit) = Sheet(title, part = MENU) {
    val room = sheetRoom(MENU) - 10.dp
    CompositionLocalProvider(LocalFitted provides true) {
        Layout(content, Modifier.fillMaxWidth()) { all, within ->
            val free = within.copy(minHeight = 0)
            val (rows, others) = all.partition { it.layoutId == "row" }
            val fixed = others.associateWith { it.measure(free) }
            val left = room.roundToPx() - fixed.values.sumOf { it.height }
            val high = (left / rows.size.coerceAtLeast(1)).coerceIn(36.dp.roundToPx(), 48.dp.roundToPx())
            val placed = all.map { fixed[it] ?: it.measure(free.copy(minHeight = high)) }
            layout(within.maxWidth, placed.sumOf { it.height }) {
                var y = 0
                placed.forEach {
                    it.placeRelative(0, y)
                    y += it.height
                }
            }
        }
    }
}

@Composable
fun MenuRow(glyph: String?, label: String, color: Color = Ink.text, detail: String? = null, touch: MutableInteractionSource = rememberTouch(), onTap: () -> Unit) = Row(
    Modifier.layoutId("row").arrive().squeeze(touch, 0.95f).fillMaxWidth().heightIn(min = if (LocalFitted.current) 0.dp else 48.dp).tap(touch = touch, onTap = onTap).padding(horizontal = 20.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (glyph != null) Icon(glyph, size = 19.dp, color = if (color == Ink.text) Ink.dim else color) else Box(Modifier.width(19.dp))
    T(label, Modifier.weight(1f).padding(start = 18.dp), size = 15.sp, weight = FontWeight.Medium, color = color, lines = 2, height = 19.sp)
    if (detail != null) T(detail, size = 13.sp, color = Ink.dim)
}

@Composable
private fun SongHead(t: Track) = Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Cover(t.thumbs, 48.dp, Modifier.size(48.dp), ThumbShape, t.id)
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
        T(t.title, size = 15.sp, weight = FontWeight.SemiBold)
        T(t.line(), Modifier.padding(top = 3.dp), size = 12.5.sp, color = Ink.dim)
    }
    val rating = Likes.of(t)
    if (Prefs.signedIn) IconButton(Glyph.ThumbsDown, stringResource(if (rating == "dislike") R.string.ui_remove_dislike else R.string.ui_dislike_song), color = if (rating == "dislike") LocalAccent.current else Ink.text) {
        Likes.rate(t, if (rating == "dislike") "none" else "dislike")
    }
    Heart(rating == "like") { Likes.rate(t, if (rating == "like") "none" else "like") }
}

fun share(context: android.content.Context, url: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
    context.startActivity(Intent.createChooser(send, null))
}

@Composable
fun TrackMenu(t: Track, playlist: Collection? = null, setId: String? = null, load: Load<Collection>? = null, queueKey: Long? = null, playing: Boolean = false, forget: (() -> Unit)? = null, select: (() -> Unit)? = null) = Menu {
    val context = LocalContext.current
    LaunchedEffect(t.id) { Likes.look(t) }
    fun pick(run: () -> Unit) {
        Sheets.close()
        run()
    }
    val queued = stringResource(R.string.added_to_queue)
    val next = stringResource(R.string.plays_next)
    SongHead(t)
    MenuRow(Glyph.Radio, stringResource(R.string.player_start_radio)) { pick { Playback.startRadio(t) } }
    MenuRow(Glyph.ListStart, stringResource(R.string.player_play_next)) { pick { Playback.playNext(listOf(t)).also { Toasts.show(next) } } }
    MenuRow(Glyph.ListEnd, stringResource(R.string.ui_add_queue)) { pick { Playback.enqueue(listOf(t)).also { Toasts.show(queued) } } }
    if (playing && !t.episode && !Playback.live) MenuRow(Glyph.Repeat, stringResource(R.string.repeat_part)) { Sheets.show { PartSheet() } }
    if (queueKey != null) MenuRow(Glyph.ListMinus, stringResource(R.string.ui_remove_queue)) { pick { Playback.remove(queueKey) } }
    if (Prefs.signedIn) MenuRow(Glyph.ListPlus, stringResource(R.string.ui_add_playlist)) { Sheets.show { AddToPlaylist(listOf(t)) } }
    if (playlist != null && setId != null) MenuRow(Glyph.Trash2, stringResource(R.string.ui_remove_playlist)) {
        pick {
            act { playlist.dropAt(listOf(playlist.setIds.indexOf(setId)), load) }
        }
    }
    val kept = Downloads.all[t.id]
    when {
        kept == null || kept.failed != null -> MenuRow(Glyph.Download, stringResource(R.string.settings_download)) { pick { Downloads.add(listOf(t)) } }
        kept.done -> MenuRow(Glyph.Trash2, stringResource(R.string.remove_download)) { pick { Downloads.remove(listOf(t.id)) } }
        else -> MenuRow(Glyph.X, stringResource(R.string.ui_cancel_download)) { pick { Downloads.remove(listOf(t.id)) } }
    }
    t.album?.id?.let { id -> MenuRow(Glyph.Disc3, stringResource(R.string.player_go_to_album)) { Nav.open(Page.Album(id)) } }
    t.artists.filter { it.id != null }.let { all ->
        all.forEach { a -> MenuRow(Glyph.User, if (all.size == 1 && !t.episode) stringResource(R.string.player_go_to_artist) else a.name) { Nav.open(Page.Artist(a.id!!)) } }
    }
    val inQueue = queueKey ?: if (playing) Playback.entry?.key else null
    MenuRow(Glyph.Users, stringResource(R.string.player_comments)) { Sheets.show { CommentsSheet(t) } }
    if (Unwanted.can(Unwanted.key(t)) || (Prefs.signedIn && inQueue != null && !t.episode)) MenuRow(Glyph.Ban, stringResource(R.string.not_interested)) { pick { Unwanted.song(t, inQueue) } }
    if (!t.episode) MenuRow(Glyph.X, stringResource(R.string.hide_what)) { Sheets.show { HideSheet(t) } }
    if (select != null) MenuRow(Glyph.ListChecks, stringResource(R.string.ui_select_songs)) { pick(select) }
    MenuRow(Glyph.Share2, stringResource(R.string.ui_share)) { pick { share(context, t.url) } }
    MenuRow(Glyph.Info, stringResource(R.string.ui_song_info)) { Sheets.show { SongInfo(t) } }
    if (forget != null) MenuRow(Glyph.Trash2, stringResource(R.string.remove_from_history)) { pick(forget) }
}

// How many people like a song on YouTube. Nothing when that's hidden or not known yet.
@Composable
fun rememberLikes(t: Track): Long? = rememberLoad("likes/${t.id}") { Engine.ask<Long?>("likes", "id" to t.id) }.value

@Composable
private fun SongInfo(t: Track) = Sheet(stringResource(R.string.ui_song_info)) {
    val credits = rememberLoad("credits/${t.id}") { Engine.ask<List<Credit>>("credits", "id" to t.id) }
    val likes = rememberLikes(t)
    val day = rememberLoad("uploaded/${t.id}") { Engine.ask<Long?>("upload_date", "id" to t.id) }
    val plays = rememberLoad("plays/${t.id}") { t.plays ?: Engine.ask<Long?>("plays", "track" to io.github.xnick417x.tunr.engine.json.encodeToJsonElement(Track.serializer(), t)) }
    Fact(stringResource(R.string.ui_title), t.title)
    Fact(stringResource(R.string.ui_artist), t.artist)
    t.album?.let { Fact(stringResource(R.string.ui_album), it.name) }
    t.duration?.let { Fact(stringResource(R.string.ui_duration), clock(it.toLong())) }
    day.value?.let { Fact(stringResource(R.string.upload_date), LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))) }
    plays.value?.takeIf { it > 0 }?.let { Fact(stringResource(R.string.stats_plays), count(it)) }
    likes?.let { n -> stringResource(R.string.player_likes, count(n)).split(" · ").let { Fact(it.first(), it.last()) } }
    Streams.known[t.id]?.let { s ->
        val from = if (s.source == "saved") stringResource(R.string.ui_downloaded) else Sources.name(s)?.let { stringResource(R.string.ui_audio_origin_source, it) }
        Fact(stringResource(R.string.ui_audio_quality), listOfNotNull(soundOf(s), from).joinToString(" • "))
    }
    credits.value?.forEach { c -> Fact(c.role, c.names.joinToString(", ")) }
    if (credits.loading) Waiting(Modifier.height(60.dp))
}

@Composable
private fun Fact(name: String, value: String) {
    if (value.isEmpty()) return
    Column(Modifier.padding(horizontal = 20.dp, vertical = 7.dp)) {
        T(name, size = 12.sp, color = Ink.dim)
        T(value, Modifier.padding(top = 2.dp), size = 15.sp, lines = 6, height = 20.sp)
    }
}

// Plays an album, playlist or artist without opening it.
fun playCard(c: Card, shuffle: Boolean = false) {
    act {
        when (val t = c.target) {
            is Target.Song -> Playback.playSong(t.track)
            is Target.Album -> Playback.playAll(Engine.ask("album", "id" to t.id), shuffle = shuffle)
            is Target.Playlist -> Playback.playAll(Engine.ask("playlist", "id" to t.id), shuffle = shuffle)
            is Target.Artist -> {
                val a = Engine.ask<io.github.xnick417x.tunr.data.ArtistPage>("artist", "id" to t.id)
                if (a.mix != null && !shuffle) Playback.playMix(a.mix, a.name, "artist/${a.id}") else Playback.play(a.top.shown(Hidden.list.artist(a.id)), from = a.name, shuffle = shuffle, origin = "artist/${a.id}")
            }
        }
    }
}

private suspend fun songsOf(c: Card): List<Track> = when (val t = c.target) {
    is Target.Song -> listOf(t.track)
    is Target.Album -> Engine.ask<Collection>("album", "id" to t.id).tracks
    is Target.Playlist -> allOf(Engine.ask("playlist", "id" to t.id))
    is Target.Artist -> Engine.ask<io.github.xnick417x.tunr.data.ArtistPage>("artist", "id" to t.id).top
}

fun linkOf(t: Target) = "https://music.youtube.com/" + when (t) {
    is Target.Song -> "watch?v=${t.track.id}"
    is Target.Album -> "browse/${t.id}"
    is Target.Playlist -> "playlist?list=${t.id.removePrefix("VL")}"
    is Target.Artist -> "channel/${t.id}"
}

@Composable
fun CardMenu(c: Card) = Menu {
    val context = LocalContext.current
    fun pick(run: () -> Unit) {
        Sheets.close()
        run()
    }
    val queued = stringResource(R.string.added_to_queue)
    val next = stringResource(R.string.plays_next)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(c.thumbs, 48.dp, Modifier.size(48.dp), if (c.round) CircleShape else ThumbShape)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            T(c.title, size = 15.sp, weight = FontWeight.SemiBold)
            if (c.subtitle.isNotEmpty()) T(c.subtitle, Modifier.padding(top = 3.dp), size = 12.5.sp, color = Ink.dim)
        }
    }
    MenuRow(Glyph.Play, stringResource(R.string.ui_play)) { pick { playCard(c) } }
    MenuRow(Glyph.Shuffle, stringResource(R.string.ui_shuffle_play)) { pick { playCard(c, shuffle = true) } }
    if (c.target !is Target.Artist) {
        MenuRow(Glyph.ListStart, stringResource(R.string.player_play_next)) { pick { act { Playback.playNext(songsOf(c)).also { Toasts.show(next) } } } }
        MenuRow(Glyph.ListEnd, stringResource(R.string.ui_add_queue)) { pick { act { Playback.enqueue(songsOf(c)).also { Toasts.show(queued) } } } }
        if (Prefs.signedIn) MenuRow(Glyph.ListPlus, stringResource(R.string.ui_add_playlist)) { act { songsOf(c).let { s -> Sheets.show { AddToPlaylist(s) } } } }
        MenuRow(Glyph.Download, stringResource(R.string.settings_download)) { pick { act { Downloads.add(songsOf(c)) } } }
    }
    if (Unwanted.can(Unwanted.key(c))) MenuRow(Glyph.Ban, stringResource(R.string.not_interested)) { pick { Unwanted.card(c) } }
    (c.target as? Target.Artist)?.let { a -> HideArtistRow(HiddenArtist(c.title, setOf(a.id))) }
    MenuRow(Glyph.Share2, stringResource(R.string.ui_share)) { pick { share(context, linkOf(c.target)) } }
}

@Composable
private fun HideArtistRow(a: HiddenArtist) {
    val gone = a.ids.any(Hidden.list::artist)
    MenuRow(Glyph.X, stringResource(if (gone) R.string.ui_unhide_artist else R.string.ui_hide_artist)) {
        Sheets.close()
        if (gone) Hidden.set(Hidden.list.without(a)) else hideArtist(a)
    }
}

@Composable
fun ArtistMenu(a: ArtistPage) = Menu(a.name) {
    val context = LocalContext.current
    HideArtistRow(HiddenArtist(a.name, setOfNotNull(a.id, a.channelId)))
    MenuRow(Glyph.Share2, stringResource(R.string.ui_share)) {
        Sheets.close()
        share(context, linkOf(Target.Artist(a.id)))
    }
}

// "sorts" are YouTube Music's own. Most played is only on this phone, and goes again with a second tap.
@Composable
fun SortSheet(list: String, sorts: List<Sort> = emptyList(), onPick: (Sort) -> Unit = {}) = Sheet(stringResource(R.string.ui_sort)) {
    val played = list in Prefs.byPlays
    fun flip() {
        Prefs.playedFirst = Prefs.byPlays.flip(list)
    }
    sorts.forEach { s ->
        MenuRow(if (s.on && !played) Glyph.Check else null, s.name) {
            Sheets.close()
            if (played) flip()
            if (!s.on) onPick(s)
        }
    }
    MenuRow(if (played) Glyph.Check else null, stringResource(R.string.ui_most_played)) {
        Sheets.close()
        flip()
    }
    T(stringResource(R.string.most_played_hint), Modifier.padding(start = 57.dp, end = 20.dp, bottom = 12.dp), size = 12.5.sp, color = Ink.dim, lines = 3, height = 16.5.sp)
}

@Composable
fun CollectionMenu(c: Collection, load: Load<Collection>) = Menu(c.title) {
    val context = LocalContext.current
    fun pick(run: () -> Unit) {
        Sheets.close()
        run()
    }
    val queued = stringResource(R.string.added_to_queue)
    val next = stringResource(R.string.plays_next)
    MenuRow(Glyph.ListStart, stringResource(R.string.player_play_next)) { pick { act { Playback.playNext(allOf(c)).also { Toasts.show(next) } } } }
    MenuRow(Glyph.ListEnd, stringResource(R.string.ui_add_queue)) { pick { act { Playback.enqueue(allOf(c)).also { Toasts.show(queued) } } } }
    c.mix?.let { mix -> MenuRow(Glyph.Radio, stringResource(R.string.player_start_radio)) { pick { Playback.playMix(mix, c.title) } } }
    if (Prefs.signedIn) MenuRow(Glyph.ListPlus, stringResource(R.string.ui_add_playlist)) { act { allOf(c).let { s -> Sheets.show { AddToPlaylist(s) } } } }
    val list = "playlist/${c.id}"
    if (!c.album && !c.id.startsWith("MPSP")) MenuRow(Glyph.ArrowUpDown, stringResource(R.string.ui_sort), detail = if (list in Prefs.byPlays) stringResource(R.string.ui_most_played) else c.sorts.find { it.on }?.name) {
        Sheets.show {
            SortSheet(list, c.sorts.filter { it.actions != null }) { s ->
                act {
                    tell("sort_playlist", "id" to c.id, "actions" to s.actions)
                    load.refresh()
                }
            }
        }
    }
    if (c.owned) {
        MenuRow(Glyph.Pencil, stringResource(R.string.ui_edit)) { Sheets.show { EditPlaylist(c, load) } }
        MenuRow(Glyph.Trash2, stringResource(R.string.ui_delete), Ink.red) {
            Sheets.show {
                Confirm(stringResource(R.string.delete_playlist, c.title), stringResource(R.string.ui_delete)) {
                    act {
                        tell("delete_playlist", "id" to c.id)
                        Loads.drop("library/")
                        Loads.drop("list/${c.id}")
                        Nav.back()
                    }
                }
            }
        }
    }
    val target = if (c.album) Target.Album(c.id) else Target.Playlist(c.id)
    MenuRow(Glyph.Share2, stringResource(R.string.ui_share)) { pick { share(context, linkOf(target)) } }
}

@Composable
fun Confirm(ask: String, yes: String, run: () -> Unit) = Sheet {
    T(ask, Modifier.padding(horizontal = 20.dp, vertical = 10.dp), size = 16.sp, weight = FontWeight.SemiBold, lines = 5, height = 22.sp)
    Buttons(yes) {
        Sheets.close()
        run()
    }
}

@Composable
private fun Buttons(yes: String, onYes: () -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
    Pill(stringResource(R.string.ui_cancel), Modifier.weight(1f)) { Sheets.close() }
    Pill(yes, Modifier.weight(1f), bright = true, onTap = onYes)
}

@Composable
fun Field(text: String, hint: String, glyph: String? = null, focus: Boolean = false, onDone: () -> Unit = {}, onChange: (String) -> Unit) {
    val here = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { here.requestFocus() }
    Row(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).background(Ink.fill).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (glyph != null) Icon(glyph, Modifier.padding(end = 10.dp), 16.dp, Ink.dim)
        Box(Modifier.weight(1f), Alignment.CenterStart) {
            if (text.isEmpty()) T(hint, color = Ink.dim, size = 14.5.sp)
            BasicTextField(
                text,
                onChange,
                Modifier.fillMaxWidth().focusRequester(here).semantics { contentDescription = hint },
                textStyle = TextStyle(color = Ink.text, fontSize = 14.5.sp, fontFamily = Fonts.text),
                cursorBrush = SolidColor(LocalAccent.current),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    defaultKeyboardAction(ImeAction.Done)
                    onDone()
                }),
            )
        }
    }
}

@Composable
fun NewPlaylist(tracks: List<Track>) = Sheet(stringResource(R.string.ui_new_playlist)) {
    var name by remember { mutableStateOf("") }
    Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { Field(name, stringResource(R.string.ui_title), focus = true) { name = it } }
    Buttons(stringResource(R.string.ui_create)) {
        if (name.isBlank()) return@Buttons
        Sheets.close()
        act {
            tell("create_playlist", "title" to name.trim(), "ids" to tracks.map { it.id })
            Loads.drop("library/saved_playlists")
        }
    }
}

@Composable
private fun EditPlaylist(c: Collection, load: Load<Collection>) = Sheet(stringResource(R.string.ui_edit)) {
    var name by remember { mutableStateOf(c.title) }
    var about by remember { mutableStateOf(c.description.orEmpty()) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
        Field(name, stringResource(R.string.ui_title)) { name = it }
        Field(about, stringResource(R.string.description)) { about = it }
    }
    Buttons(stringResource(R.string.ui_done)) {
        if (name.isBlank()) return@Buttons
        Sheets.close()
        act {
            tell("edit_playlist", "id" to c.id, "title" to name.trim(), "description" to about)
            load.refresh()
            Loads.drop("library/saved_playlists")
        }
    }
}

@Composable
fun AddToPlaylist(tracks: List<Track>) = Sheet(stringResource(R.string.ui_add_playlist), scroll = false) {
    val lists = rememberLoad("library/saved_playlists") { Engine.ask<List<Card>>("saved_playlists") }
    val with = rememberLoad("with/${tracks.singleOrNull()?.id}") { tracks.singleOrNull()?.let { Engine.ask<Set<String>>("playlists_with", "id" to it.id) } ?: emptySet() }
    val added = stringResource(R.string.added_to_playlist)
    val already = stringResource(R.string.already_in_playlist)
    val anyway = stringResource(R.string.add_anyway)
    MenuRow(Glyph.Plus, stringResource(R.string.ui_new_playlist)) { Sheets.show { NewPlaylist(tracks) } }
    val cards = lists.value?.filter { it.target is Target.Playlist && it.target.id.removePrefix("VL").startsWith("PL") }
    val problem = lists.problem
    if (cards == null) return@Sheet if (problem != null) Problem(problem) { lists.refresh() } else Waiting()
    LazyColumn(Modifier.heightIn(max = sheetRoom() - 60.dp)) {
        items(cards) { c ->
            val id = (c.target as Target.Playlist).id.removePrefix("VL")
            Row(
                Modifier.fillMaxWidth().height(62.dp).tap {
                    Sheets.close()
                    act {
                        val ids = tracks.map { it.id }
                        // False when it's there already, so adding it twice is a choice.
                        val done = Engine.ask<Boolean>("add_to_playlist", "playlist" to id, "ids" to ids)
                        if (done) Toasts.show(added.format(c.title)) else Toasts.show(already.format(c.title), anyway) { act { tell("add_to_playlist", "playlist" to id, "ids" to ids, "duplicates" to "add") } }
                        Loads.drop("list/")
                        Loads.drop("with/")
                    }
                }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(c.thumbs, 44.dp, Modifier.size(44.dp), ThumbShape)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    T(c.title, weight = FontWeight.SemiBold, size = 14.5.sp)
                    if (c.subtitle.isNotEmpty()) T(c.subtitle, Modifier.padding(top = 2.dp), size = 12.5.sp, color = Ink.dim)
                }
                if (with.value?.contains(id) == true) Icon(Glyph.Check, size = 18.dp, color = LocalAccent.current)
            }
        }
    }
}

@Composable
fun SleepSheet() = Sheet(stringResource(R.string.player_sleep_timer)) {
    fun pick(minutes: Int) {
        Playback.sleep(minutes)
        Sheets.close()
    }
    if (Playback.sleepAt > 0 || Playback.sleepAtEnd) MenuRow(Glyph.X, stringResource(R.string.player_sleep_off)) { pick(0) }
    listOf(5, 10, 15, 30, 45, 60, 90).forEach { m -> MenuRow(Glyph.Timer, stringResource(R.string.player_sleep_minutes, "$m")) { pick(m) } }
    MenuRow(Glyph.Music, stringResource(R.string.player_sleep_song_end)) { pick(-1) }
}

// The phone, and the TVs and speakers on the Wi-Fi.
@Composable
fun PlayOnSheet() = Sheet(stringResource(R.string.play_on)) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { Cast.look(context) }
    val now = Cast.joining ?: Cast.to
    val accent = LocalAccent.current
    MenuRow(if (now == null) Glyph.Check else Glyph.Headphones, stringResource(R.string.this_phone), if (now == null) accent else Ink.text) {
        Playback.playOn(null)
        Sheets.close()
    }
    val all = (Cast.found + listOfNotNull(now)).distinctBy { it.id }.sortedBy { it.name.lowercase() }
    all.forEach { s ->
        val here = s.id == now?.id
        MenuRow(if (here && Cast.joining == null) Glyph.Check else Glyph.Cast, s.name, if (here) accent else Ink.text, if (here && Cast.joining != null) stringResource(R.string.tv_connecting) else null) { Playback.playOn(s) }
    }
    if (Cast.to != null) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Icon(Glyph.Volume2, size = 19.dp, color = Ink.dim)
        Slider(Cast.volume, 0f..1f, stringResource(R.string.tv_volume), Modifier.weight(1f)) { Playback.tvVolume(it) }
    }
    if (all.isEmpty()) Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Spinner(Modifier.size(19.dp), Ink.dim)
        T(stringResource(R.string.tv_looking), size = 13.sp, color = Ink.dim, lines = 3)
    }
}

private data class Way(val speed: Float, val pitch: Float, val bass: Int, val reverb: Int, val room: String)

// Such as "Opus 139 kbps".
@Composable
fun soundOf(s: Stream): String {
    val rate = s.bitrate?.let { it / 1000 } ?: if (s.itag == 234) 128 else null
    // "FLAC 24/96" says more than how many bits a second it takes.
    if (s.depth != null) return "${s.codec} ${s.depth}/${((s.rate ?: 44_100) / 1000f).toString().removeSuffix(".0")}"
    return listOfNotNull(s.codec ?: if (s.opus) "Opus" else "AAC", rate?.let { stringResource(R.string.ui_audio_kbps, "$it") }).joinToString(" ")
}

// A slider with its name and value beside it, so that all of them fit on one page.
@Composable
private fun Knob(name: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, step: Float, onChange: (Float) -> Unit) = Row(Modifier.height(34.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    T(name, Modifier.width(88.dp), size = 13.sp, color = Ink.dim)
    Slider(value, range, name, Modifier.weight(1f), step = step, onChange = onChange)
    T(shown, Modifier.width(46.dp), size = 13.sp, weight = FontWeight.SemiBold, align = TextAlign.End)
}

@Composable
private fun Pick(name: String, names: List<String>, now: Int, onPick: (Int) -> Unit) {
    T(name, Modifier.padding(top = 10.dp, bottom = 5.dp), size = 13.sp, color = Ink.dim)
    Segments(names, now, onPick = onPick)
}

val CROSSFADES = listOf(0, 3, 6, 9, 12)

@Composable
fun SpeedSheet() = Sheet(stringResource(R.string.settings_playback_speed)) {
    Column(Modifier.padding(horizontal = 20.dp)) {
        // Slowed takes the pitch down with it, and sped up leaves it, as on Aeri.
        val ways = listOf(Way(0.85f, -2.8f, 30, 55, "hall"), Way(1.15f, 0f, 15, 10, "room"))
        val now = Way(Prefs.speed, Prefs.pitch, Prefs.bass, Prefs.reverb, Prefs.room)
        Segments(listOf(R.string.slowed, R.string.sped_up).map { stringResource(it) }, ways.indexOf(now), Modifier.padding(bottom = 6.dp)) {
            val way = if (ways[it] == now) Way(1f, 0f, 0, 0, "room") else ways[it]
            Prefs.bass = way.bass
            Prefs.reverb = way.reverb
            Prefs.room = way.room
            Playback.setSpeed(way.speed, way.pitch)
        }
        fun bass(percent: Int) {
            Prefs.bass = percent
            Playback.applySound()
        }
        fun reverb(percent: Int, room: String = Prefs.room) {
            Prefs.reverb = percent
            Prefs.room = room
            Playback.applySound()
        }
        fun balance(percent: Int) {
            Prefs.balance = percent
            Playback.applySound()
        }
        Knob(stringResource(R.string.settings_speed), Prefs.speed, 0.5f..2f, "%.2f×".format(Prefs.speed), 0.05f) { Playback.setSpeed(it, Prefs.pitch) }
        Knob(stringResource(R.string.pitch), Prefs.pitch, -12f..12f, "%+.0f".format(Prefs.pitch), 1f) { Playback.setSpeed(Prefs.speed, it) }
        Knob(stringResource(R.string.settings_eq_bass_boost), Prefs.bass.toFloat(), 0f..100f, "+${Prefs.bass}%", 5f) { bass(it.roundToInt()) }
        Knob(stringResource(R.string.settings_balance), Prefs.balance.toFloat(), -100f..100f, if (Prefs.balance == 0) "0%" else "%+d%%".format(Prefs.balance), 5f) { balance(it.roundToInt()) }
        Knob(stringResource(R.string.settings_reverb), Prefs.reverb.toFloat(), 0f..100f, "${Prefs.reverb}%", 5f) { reverb(it.roundToInt()) }
        Segments(listOf(R.string.settings_reverb_room, R.string.settings_reverb_hall, R.string.settings_reverb_big_hall).map { stringResource(it) }, if (Prefs.reverb == 0) -1 else ROOMS.indexOf(Prefs.room), Modifier.padding(top = 2.dp)) {
            // Tapped again, the room is off.
            if (Prefs.reverb > 0 && ROOMS[it] == Prefs.room) reverb(0, "room") else reverb(if (Prefs.reverb == 0) 30 else Prefs.reverb, ROOMS[it])
        }
        Pick(stringResource(R.string.settings_crossfade_songs), CROSSFADES.map { if (it == 0) stringResource(R.string.ui_off) else stringResource(R.string.ui_duration_seconds, "$it") }, CROSSFADES.indexOf(Prefs.crossfade)) { Playback.setCrossfade(CROSSFADES[it]) }
        Pick(stringResource(R.string.settings_headphone_crossfeed), listOf(R.string.ui_off, R.string.ui_crossfeed_light, R.string.ui_crossfeed_medium, R.string.ui_crossfeed_strong).map { stringResource(it) }, CROSSFEEDS.indexOf(Prefs.crossfeed)) {
            Prefs.crossfeed = CROSSFEEDS[it]
            Playback.applySound()
        }
        Flip(stringResource(R.string.settings_mono_audio), Prefs.mono, Modifier.padding(top = 6.dp)) {
            Prefs.mono = it
            Playback.applySound()
        }
        Playback.track?.let { t -> Flip(stringResource(R.string.player_remember_song), Playback.sounds.song(t.id) != null) { Playback.remember(it) } }
        // The sliders go back. What is switched on stays on.
        Pill(stringResource(R.string.ui_back_normal), Modifier.padding(top = 6.dp).align(Alignment.CenterHorizontally), small = true) {
            bass(0)
            reverb(0, "room")
            balance(0)
            Playback.setSpeed(1f, 0f)
            Playback.settle()
        }
    }
}
