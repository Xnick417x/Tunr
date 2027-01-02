package io.github.xnick417x.tunr.ui

import io.github.xnick417x.tunr.play.Streams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.ArtistPage
import io.github.xnick417x.tunr.data.CardPage
import io.github.xnick417x.tunr.data.Collection
import io.github.xnick417x.tunr.data.Local
import io.github.xnick417x.tunr.data.Hidden
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.TrackPage
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.play.Downloads
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.play.Plays
import io.github.xnick417x.tunr.play.mostPlayed
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonNull

@Composable
fun CollectionScreen(id: String, album: Boolean) {
    val load = rememberLoad("list/$id") { Engine.ask<Collection>(if (album) "album" else "playlist", "id" to id) }
    val state = rememberPageList()
    var busy by remember(load) { mutableStateOf(false) }
    var find by rememberSaveable { mutableStateOf("") }
    val origin = (if (album) "album/" else "playlist/") + id
    val counts = playCounts(origin)
    fun more() {
        val c = load.value ?: return
        val next = c.continuation ?: return
        if (busy) return
        busy = true
        act {
            try {
                val p = Engine.ask<TrackPage>("playlist_more", "continuation" to next)
                // The set ids are per place in the list, so songs stay where they were.
                load.value = c.copy(tracks = c.tracks + p.tracks, setIds = c.setIds + p.setIds, continuation = p.continuation)
            } finally {
                busy = false
            }
        }
    }
    NearEnd(state, load.value to find) { more() }
    // The most played song can be at the very end.
    LaunchedEffect(load.value, counts) { if (counts != null) more() }
    val order = remember(load.value?.tracks, counts) { load.value?.tracks.orEmpty().let { l -> if (counts == null) l.indices.toList() else mostPlayed(l.indices.toList(), counts, l::get) } }
    // The cover that was tapped is there at once, until the page has its own.
    val card = remember { Nav.origin(Nav.spot) }
    var waits by remember { mutableStateOf(load.value == null) }
    LaunchedEffect(load.value != null) {
        if (load.value != null) {
            delay(600)
            waits = false
        }
    }
    Seeks(origin, state, load.value, load.value?.continuation != null) { id ->
        val c = load.value ?: return@Seeks null
        val shows = Hidden.list.shows(c.tracks)
        order.mapNotNull(c.tracks::getOrNull).filter { shows(it) && (!Prefs.hideExplicit || !it.explicit) && it.found(find) }.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { it + if (c.tracks.size > 15) 2 else 1 }
    }
    if (waits && card != null && wideCovers()) WideCover(card.thumbs, null, TALL, 0.62f)
    val picks = remember { Selection() }
    Loaded(load) { c -> Box(Modifier.fillMaxSize()) {
        val shows = Hidden.list.shows(c.tracks)
        val sorted = if (counts == null) c else c.copy(tracks = order.map(c.tracks::get))
        LazyColumn(Modifier.fillMaxSize(), state, LocalRoom.current.below()) {
            item(key = "head") {
                Box {
                    CollectionHead(sorted, state, card?.thumbs)
                    Row(Modifier.fillMaxWidth().padding(top = LocalRoom.current.calculateTopPadding() + 4.dp, start = 6.dp, end = 6.dp)) {
                        OnCover(Glyph.ArrowLeft, stringResource(R.string.nav_back)) { Nav.back() }
                        Spacer(Modifier.weight(1f))
                        if (!album) OnCover(Glyph.RefreshCw, stringResource(R.string.nav_refresh)) { load.refresh() }
                        Spacer(Modifier.width(8.dp))
                        OnCover(Glyph.EllipsisVertical, stringResource(R.string.ui_more_options)) { Sheets.show { CollectionMenu(c, load) } }
                    }
                }
            }
            if (c.tracks.size > 15) item(key = "find") { FindRow(find, picks) { find = it } }
            val rows = sorted.tracks.withIndex().filter { (_, t) -> shows(t) && (!Prefs.hideExplicit || !t.explicit) && t.found(find) }
            itemsIndexed(rows) { _, (at, t) ->
                // Its place in the playlist, which the picks and removing go by.
                val i = order[at]
                TrackRow(t, Modifier.padding(horizontal = 8.dp), number = if (album) t.number ?: (i + 1) else null, place = if (Prefs.playlistNumbers && !album && !id.startsWith("MPSP")) at + 1 to c.tracks.size else null, time = true, picked = if (picks.on) i in picks.keys else null, swipe = true, menu = {
                    Sheets.show { TrackMenu(t, playlist = c.takeIf { it.owned }, setId = c.setIds.getOrNull(i), load = load, select = { picks.start(i) }) }
                }) { if (picks.on) picks.tap(i) else Playback.playAll(sorted, at) }
            }
            if (c.continuation != null) item(key = "more") { Waiting(Modifier.height(80.dp)) }
            if (c.tracks.isEmpty()) item(key = "none") { Note(stringResource(R.string.nav_empty)) }
            if (c.versions.isNotEmpty() && find.isBlank()) item(key = "versions") {
                Column {
                    Heading(stringResource(R.string.other_versions))
                    CardRow(c.versions)
                }
            }
            c.description?.takeIf { album && it.isNotBlank() }?.let { d -> item(key = "about") { Fold(d) } }
            if (picks.on) item(key = "bar") { Spacer(Modifier.height(116.dp)) }
        }
        val at = picks.keys.filterIsInstance<Int>().sorted()
        val seen = order.filter { i -> c.tracks[i].let { shows(it) && (!Prefs.hideExplicit || !it.explicit) && it.found(find) } }
        SelectBar(picks, seen, at.mapNotNull(c.tracks::getOrNull), Modifier.align(Alignment.BottomCenter).padding(bottom = LocalRoom.current.calculateBottomPadding()), if (c.owned) R.string.ui_remove_playlist to {
            act { c.dropAt(at, load) }
        } else null)
    } }
}

// Goes to the song that plays, when the list was opened from the player. A long list loads a few more pages for it.
@Composable
private fun Seeks(origin: String, state: LazyListState, list: Any?, more: Boolean, place: (String) -> Int?) {
    var tries by remember(Nav.seek) { mutableStateOf(0) }
    LaunchedEffect(list, Nav.seek) {
        val id = Nav.seek?.takeIf { it.first == origin }?.second ?: return@LaunchedEffect
        if (list == null) return@LaunchedEffect
        // The list has its rows a moment after its songs.
        delay(350)
        val at = place(id)
        if (at != null) state.animateScrollToItem(at, -state.layoutInfo.viewportSize.height / 3)
        if (at == null && more && tries++ < 8) state.scrollToItem((state.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)) else Nav.seek = null
    }
}

// How often each song was played, where the list is sorted by it. It stays as it was when the page opened.
@Composable
private fun playCounts(list: String): Map<String, Int>? {
    val on = list in Prefs.byPlays
    var counts by remember(list) { mutableStateOf<Map<String, Int>?>(null) }
    LaunchedEffect(list, on) { counts = if (on) Plays.counts() else null }
    return counts.takeIf { on }
}

private fun Track.found(text: String) = text.isBlank() || title.contains(text, true) || artist.contains(text, true)

// Songs taken out of the user's own playlist, there and on the page.
suspend fun Collection.dropAt(at: List<Int>, load: Load<Collection>?) {
    val gone = at.mapNotNull { i -> setIds.getOrNull(i)?.let { tracks[i].id to it } }
    if (gone.isEmpty()) return
    tell("remove_from_playlist", "playlist" to id, "items" to gone.map { (id, set) -> listOf(id, set) })
    val sets = gone.mapTo(HashSet()) { it.second }
    val now = load?.value ?: return
    val left = now.tracks.indices.filter { now.setIds.getOrNull(it) !in sets }
    load.value = now.copy(tracks = left.map(now.tracks::get), setIds = left.map { now.setIds.getOrNull(it) })
}

// A button that lies on a wide cover is white in every theme.
@Composable
private fun OnCover(glyph: String, label: String, onTap: () -> Unit) = wideCovers().let { wide -> IconButton(glyph, label, color = if (wide) Color.White else Ink.text, shadow = OnPicture.takeIf { wide }, onTap = onTap) }

// How wide a cover on a page is for its height.
private const val TALL = 0.86f

// A picture across the top of a page scrolls away slower than the rest.
@Composable
private fun Modifier.topPicture(state: LazyListState) = graphicsLayer {
    if (state.firstVisibleItemIndex == 0) {
        translationY = state.firstVisibleItemScrollOffset * 0.4f
        alpha = (1f - state.firstVisibleItemScrollOffset / size.height * 1.3f).coerceIn(0f, 1f)
    }
}

@Composable
private fun wideCovers() = LocalWindowInfo.current.containerSize.let { it.height > it.width } && Themes.now.cover != "record"

@Composable
private fun CollectionHead(c: Collection, state: LazyListState, first: List<Thumb>?) = if (wideCovers()) Box(Modifier.fillMaxWidth()) {
    Box(Modifier.topPicture(state).grain()) { WideCover(c.thumbs, null, TALL, 0.62f, first) }
    Column {
        Spacer(Modifier.fillMaxWidth().aspectRatio(TALL))
        CollectionAbout(c)
    }
} else if (sideways()) Row(Modifier.fillMaxWidth().padding(top = LocalRoom.current.calculateTopPadding() + 56.dp, start = 24.dp), verticalAlignment = Alignment.CenterVertically) {
    Cover(c.thumbs, 176.dp, Modifier.size(176.dp).shadow(24.dp, Themes.now.big), Themes.now.big)
    Box(Modifier.weight(1f)) { CollectionAbout(c) }
} else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Cover(c.thumbs, 232.dp, Modifier.padding(top = LocalRoom.current.calculateTopPadding() + 56.dp).size(232.dp).shadow(24.dp, Themes.now.big), Themes.now.big)
    CollectionAbout(c)
}

@Composable
private fun CollectionAbout(c: Collection) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    T(c.title, Modifier.padding(top = 8.dp), size = 24.sp, weight = FontWeight.ExtraBold, lines = 3, align = TextAlign.Center, height = 29.sp)
    if (c.artists.isNotEmpty()) {
        val artist = c.artists.first()
        T(c.artists.joinToString(", ") { it.name }, Modifier.padding(top = 6.dp).clip(CardShape).tap(enabled = artist.id != null) { Nav.open(Page.Artist(artist.id!!)) }.padding(horizontal = 6.dp, vertical = 3.dp), size = 15.sp, weight = FontWeight.SemiBold, color = LocalAccent.current)
    }
    if (c.subtitle.isNotEmpty()) About(c.explicit, Modifier.padding(top = 4.dp)) { T(c.subtitle, size = 13.sp, color = Ink.dim, lines = 2, align = TextAlign.Center, height = 17.sp) }
    if (c.tracks.isNotEmpty()) Row(Modifier.padding(top = 18.dp, bottom = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        SaveButton(c)
        Plain(stringResource(R.string.ui_play), glyph = Glyph.Play, tall = true, color = Ink.text) { Playback.playAll(c) }
        Plain(stringResource(R.string.ui_shuffle), glyph = Glyph.Shuffle, tall = true) { Playback.playAll(c, shuffle = true) }
        DownloadButton(c)
    }
}

@Composable
private fun SaveButton(c: Collection) {
    val id = c.saveId ?: return
    if (c.owned || !Prefs.signedIn) return
    var saved by rememberSaveable(id) { mutableStateOf(false) }
    val lists = rememberLoad("library/${if (c.album) "saved_albums" else "saved_playlists"}") { Engine.ask<List<io.github.xnick417x.tunr.data.Card>>(if (c.album) "saved_albums" else "saved_playlists") }
    LaunchedEffect(lists.value) {
        saved = lists.value.orEmpty().any { k -> k.target.let { (it as? io.github.xnick417x.tunr.data.Target.Album)?.id ?: (it as? io.github.xnick417x.tunr.data.Target.Playlist)?.id }?.removePrefix("VL") == c.id.removePrefix("VL") }
    }
    IconButton(if (saved) Glyph.BookmarkCheck else Glyph.Bookmark, stringResource(if (saved) R.string.ui_remove_library else R.string.ui_save_library), color = if (saved) LocalAccent.current else Ink.text) {
        saved = !saved
        act {
            try {
                tell("save_collection", "id" to id, "on" to saved)
                Loads.drop("library/")
            } catch (e: io.github.xnick417x.tunr.engine.EngineError) {
                saved = !saved
                throw e
            }
        }
    }
}

@Composable
private fun DownloadButton(c: Collection) {
    val kept = c.tracks.count { Downloads.has(it.id) }
    val busy = c.tracks.any { t -> Downloads.all[t.id].let { it != null && !it.done && it.failed == null } }
    when {
        busy -> Box(Modifier.size(44.dp), Alignment.Center) { Ring(kept.toFloat() / c.tracks.size, Modifier.size(22.dp)) }
        kept == c.tracks.size -> IconButton(Glyph.CircleCheck, stringResource(R.string.ui_downloaded), color = LocalAccent.current) {
            Sheets.show { Confirm(stringResource(R.string.remove_downloads, c.title), stringResource(R.string.ui_remove)) { Downloads.remove(c.tracks.map { it.id }) } }
        }
        else -> IconButton(Glyph.Download, stringResource(R.string.settings_download)) { act { Downloads.add(allOf(c)) } }
    }
}

// Every song of a list, also those not scrolled to yet.
suspend fun allOf(c: Collection): List<Track> {
    val all = c.tracks.toMutableList()
    var next = c.continuation
    while (next != null) {
        val p = Engine.ask<TrackPage>("playlist_more", "continuation" to next)
        all += p.tracks
        next = p.continuation
    }
    return all.distinctBy { it.id }
}

@Composable
fun Find(text: String, onChange: (String) -> Unit) = Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
    Field(text, stringResource(R.string.ui_find_list), Glyph.Search, onChange = onChange)
}

@Composable
private fun Fold(text: String) {
    var open by rememberSaveable { mutableStateOf(false) }
    T(text, Modifier.padding(16.dp).clip(CardShape).tap { open = !open }, size = 13.5.sp, color = Ink.dim, lines = if (open) 200 else 4, height = 20.sp)
}

@Composable
fun ArtistScreen(id: String) {
    val load = rememberLoad("artist/$id") { Engine.ask<ArtistPage>("artist", "id" to id) }
    Loaded(load) { a ->
        val state = rememberPageList()
        val top = a.top.shown(Hidden.list.artist(a.id) || Hidden.list.artist(a.channelId))
        LazyColumn(Modifier.fillMaxSize(), state, LocalRoom.current.below()) {
            item { ArtistHead(a, top, load, state) }
            if (a.top.isNotEmpty()) {
                item { Heading(stringResource(R.string.nav_top_songs), action = a.topPlaylist?.let { stringResource(R.string.player_more) }) { a.topPlaylist?.let { Nav.open(Page.Playlist(it)) } } }
                itemsIndexed(top.take(5)) { i, t -> TrackRow(t, Modifier.padding(horizontal = 8.dp), swipe = true) { Playback.play(top, i, a.name) } }
            }
            items(a.releases.filter { it.cards.isNotEmpty() }) { r ->
                val more = r.more?.takeIf { it !is JsonNull }
                Heading(r.title, action = stringResource(R.string.player_more).takeIf { more != null || r.cards.size > 4 }) { Nav.open(if (more != null) Page.ReleaseList("${a.name} • ${r.title}", more, r.cards) else Page.Cards(r.title, r.cards)) }
                CardRow(r.cards)
            }
            val rows = listOf(R.string.nav_videos to a.videos, R.string.nav_featured_on to a.playlists, R.string.nav_similar_artists to a.similar)
            items(rows.filter { it.second.isNotEmpty() && !(Prefs.hideVideos && it.first == R.string.nav_videos) }) { (title, cards) ->
                Heading(stringResource(title))
                CardRow(cards)
            }
            a.description?.takeIf { it.isNotBlank() }?.let { d ->
                item {
                    Heading(stringResource(R.string.settings_about))
                    Fold(d)
                }
            }
        }
    }
}

@Composable
private fun ArtistHead(a: ArtistPage, top: List<Track>, load: Load<ArtistPage>, state: LazyListState) = Box {
    Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
        if (a.banner.isNotEmpty()) Box(Modifier.wrapContentHeight(Alignment.Top, true).topPicture(state).grain()) { WideCover(a.banner, null, 1f, 0.45f) }
    }
    Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 16.dp)) {
        T(a.name, size = 34.sp, weight = FontWeight.ExtraBold, lines = 2, height = 38.sp)
        val about = listOfNotNull(a.monthly?.let { stringResource(R.string.monthly_audience, count(it)) }, a.subscribers?.let { stringResource(R.string.subscribers, count(it)) })
        if (about.isNotEmpty()) T(about.joinToString(" • "), Modifier.padding(top = 4.dp), size = 13.sp, color = Ink.dim)
        Row(Modifier.padding(top = 14.dp).offset(x = (-8).dp), Arrangement.spacedBy(8.dp)) {
            if (a.top.isNotEmpty()) Plain(stringResource(R.string.ui_shuffle), glyph = Glyph.Shuffle, tall = true, color = Ink.text) {
                val list = a.topPlaylist
                if (list == null) Playback.play(top, from = a.name, shuffle = true, origin = "artist/${a.id}")
                else act { Playback.playAll(Engine.ask<Collection>("playlist", "id" to list).copy(title = a.name), shuffle = true) }
            }
            val first = top.firstOrNull()
            if (a.mix != null || first != null) Plain(stringResource(R.string.ui_radio), glyph = Glyph.Radio, tall = true) { if (a.mix != null) Playback.playMix(a.mix, a.name) else Playback.startRadio(first!!) }
            val channel = a.channelId
            if (channel != null && Prefs.signedIn) Plain(stringResource(if (a.subscribed) R.string.ui_subscribed else R.string.ui_subscribe), tall = true) {
                act {
                    tell("subscribe", "id" to channel, "on" to !a.subscribed)
                    load.value = a.copy(subscribed = !a.subscribed)
                    Loads.drop("library/saved_artists")
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = LocalRoom.current.calculateTopPadding() + 4.dp, start = 6.dp, end = 6.dp), Arrangement.SpaceBetween) {
        OnCover(Glyph.ArrowLeft, stringResource(R.string.nav_back)) { Nav.back() }
        OnCover(Glyph.EllipsisVertical, stringResource(R.string.ui_more_options)) { Sheets.show { ArtistMenu(a) } }
    }
}

@Composable
fun ReleasesScreen(p: Page.ReleaseList) = PagedCards(p.title, "releases/${p.source}", {
    Engine.ask<CardPage>("artist_releases", "source" to p.source)
}) { token ->
    Engine.ask<CardPage>("artist_releases", "source" to kotlinx.serialization.json.JsonObject((p.source as kotlinx.serialization.json.JsonObject) + ("continuation" to kotlinx.serialization.json.JsonPrimitive(token))))
}

@Composable
fun ListenAgainScreen() = PagedCards(stringResource(R.string.nav_listen_again), "again", { Engine.ask("listen_again") }) { Engine.ask("listen_again", "continuation" to it) }

@Composable
private fun SongList(title: String, origin: String, given: List<Track>, empty: String, trailing: @Composable () -> Unit = {}, head: (@Composable () -> Unit)? = null, next: String? = null, more: () -> Unit = {}, forget: ((Track) -> Unit)? = null, drop: Pair<Int, (List<Track>) -> Unit>? = null) = Box(Modifier.fillMaxSize()) {
    val picks = remember { Selection() }
    val counts = playCounts(origin)
    val tracks = remember(given, counts) { if (counts == null) given else mostPlayed(given, counts) { it } }
    val shows = Hidden.list.shows(tracks)
    var find by rememberSaveable { mutableStateOf("") }
    val state = rememberPageList()
    Seeks(origin, state, tracks, false) { id -> tracks.filter { shows(it) && it.found(find) }.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { it + 2 + (if (head != null) 1 else 0) + if (tracks.size > 15) 1 else 0 } }
    // Looking for a song would load years of them.
    NearEnd(state, Triple(tracks.size, next, find)) { if (next != null && find.isBlank()) more() }
    LazyColumn(Modifier.fillMaxSize(), state, LocalRoom.current) {
        item(key = "top") {
            TopLine(title, trailing = {
                trailing()
                if (origin != "history" && given.size > 1) IconButton(Glyph.ArrowUpDown, stringResource(R.string.ui_sort), icon = 19.dp, color = if (counts != null) LocalAccent.current else Ink.text) { Sheets.show { SortSheet(origin) } }
            })
        }
        head?.let { item(key = "head") { it() } }
        if (tracks.isEmpty()) {
            if (head == null) item(key = "none") { Note(empty) }
            return@LazyColumn
        }
        item(key = "play") {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
                Plain(stringResource(R.string.ui_play), glyph = Glyph.Play, tall = true, color = Ink.text) { Playback.play(tracks, from = title, origin = origin) }
                Plain(stringResource(R.string.ui_shuffle), glyph = Glyph.Shuffle, tall = true) { Playback.play(tracks, from = title, shuffle = true, origin = origin) }
            }
        }
        if (tracks.size > 15) item(key = "find") { FindRow(find, picks) { find = it } }
        val rows = tracks.withIndex().filter { (_, t) -> shows(t) && t.found(find) }
        items(rows, key = { "${it.index}/${it.value.id}" }) { (i, t) ->
            TrackRow(t, Modifier.animateItem().padding(horizontal = 8.dp), place = if (Prefs.playlistNumbers && origin == "liked") i + 1 to tracks.size else null, time = true, picked = if (picks.on) t.id in picks.keys else null, swipe = true, menu = {
                Sheets.show { TrackMenu(t, forget = forget?.let { f -> { f(t) } }, select = { picks.start(t.id) }) }
            }) { if (picks.on) picks.tap(t.id) else Playback.play(tracks, i, title, origin = origin) }
        }
        if (next != null && find.isBlank()) item(key = "more") { Waiting(Modifier.height(70.dp)) }
        if (picks.on) item(key = "bar") { Spacer(Modifier.height(116.dp)) }
    }
    val picked = tracks.filter { it.id in picks.keys }
    SelectBar(picks, tracks.filter { shows(it) && it.found(find) }.map { it.id }.distinct(), picked, Modifier.align(Alignment.BottomCenter).padding(bottom = LocalRoom.current.calculateBottomPadding()), drop?.let { (name, run) -> name to { run(picked) } })
}

@Composable
fun LikedScreen() = SongList(stringResource(R.string.nav_liked_songs), "liked", Local.likes.toList(), stringResource(R.string.no_likes))

@Composable
fun HistoryScreen() {
    val title = stringResource(R.string.nav_history)
    if (!Prefs.signedIn) return SongList(title, "history", Local.history.toList(), stringResource(R.string.no_history), {
        if (Local.history.isNotEmpty()) IconButton(Glyph.Trash2, stringResource(R.string.clear_history), icon = 19.dp) {
            Sheets.show { Confirm(stringResource(R.string.clear_history_ask), stringResource(R.string.clear)) { Local.clearHistory() } }
        }
    }, forget = Local::forgetPlayed)
    val load = rememberLoad("history") { recent() }
    LaunchedEffect(Unit) { load.refresh() }
    var busy by remember(load) { mutableStateOf(false) }
    Loaded(load) { page ->
        SongList(title, "history", page.tracks, stringResource(R.string.no_history), next = page.continuation, more = {
            val next = page.continuation
            if (next != null && !busy) {
                busy = true
                act {
                    try {
                        val p = Engine.ask<TrackPage>("history", "continuation" to next)
                        load.value = TrackPage((load.value?.tracks.orEmpty() + p.tracks).distinctBy { it.id }, continuation = p.continuation)
                        android.util.Log.i("Tunr", "history: ${load.value?.tracks?.size} songs, " + if (p.continuation == null) "the end" else "more to come")
                    } finally {
                        busy = false
                    }
                }
            }
        })
    }
}

// The newest songs, in front of the older ones that were loaded before.
private suspend fun recent(): TrackPage {
    val new = Engine.ask<TrackPage>("history")
    android.util.Log.i("Tunr", "history opened: ${new.tracks.size} songs, " + if (new.continuation == null) "the end" else "more to come")
    val had = Loads.had<TrackPage>("history") ?: return new
    val ids = had.tracks.mapTo(HashSet()) { it.id }
    // A list read to its end before doesn't say how to go on.
    return if (new.tracks.none { it.id in ids }) new else TrackPage((new.tracks + had.tracks).distinctBy { it.id }, continuation = had.continuation ?: new.continuation)
}

// Songs heard before that still play without a connection, until newer ones need their room.
@Composable
fun CachedScreen() {
    var found by remember { mutableStateOf<Pair<List<Track>, Long>?>(null) }
    LaunchedEffect(Playback.track?.id) {
        val history = Local.history.toList()
        found = withContext(Dispatchers.IO) { Streams.played(history) }
    }
    val (songs, bytes) = found ?: return Waiting()
    val size = android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, bytes)
    SongList(stringResource(R.string.cached_songs), "cached", songs, stringResource(R.string.no_cached_songs), {
        if (songs.isNotEmpty()) T(size, Modifier.padding(end = 8.dp), color = Ink.dim, size = 13.sp)
    })
}

@Composable
fun DownloadsScreen() {
    val songs = Downloads.songs
    val waiting = Downloads.waiting
    val size = android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, songs.sumOf { it.bytes })
    val head: (@Composable () -> Unit)? = if (waiting.isEmpty()) null else ({
        Column(Modifier.padding(horizontal = 8.dp)) {
            waiting.forEach { d ->
                TrackRow(d.track, current = false, trailing = {
                    if (d.failed != null) IconButton(Glyph.RotateCcw, stringResource(R.string.ui_try_again), icon = 18.dp) { Downloads.retry(d.track.id) }
                    IconButton(Glyph.X, stringResource(R.string.ui_cancel_download), icon = 18.dp, color = Ink.dim) { Downloads.remove(listOf(d.track.id)) }
                }) { d.failed?.let { Toasts.show(it) } }
            }
        }
    })
    SongList(stringResource(R.string.settings_downloads), "downloads", songs.map { it.track }, stringResource(R.string.no_downloads), {
        if (songs.isNotEmpty()) T(size, Modifier.padding(end = 8.dp), color = Ink.dim, size = 13.sp)
    }, head, drop = R.string.remove_download to { all -> Downloads.remove(all.map { it.id }) })
}
