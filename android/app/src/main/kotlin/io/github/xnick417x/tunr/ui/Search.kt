package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Card
import io.github.xnick417x.tunr.data.Local
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.SearchLead
import io.github.xnick417x.tunr.data.Suggestions
import io.github.xnick417x.tunr.data.Target
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.TrackPage
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.play.Playback
import kotlinx.coroutines.delay

// What is typed and searched for, kept while other tabs are open.
object Searching {
    var text by mutableStateOf(TextFieldValue())
    var query by mutableStateOf("")
    var filter by mutableIntStateOf(0)

    fun run(words: String) {
        val w = words.trim()
        if (w.isEmpty()) return
        text = TextFieldValue(w, TextRange(w.length))
        query = w
        Local.searched(w)
    }
}

private val FILTERS = listOf(null, "songs", "videos", "albums", "artists", "playlists", "community", "podcasts", "episodes")

@Composable
fun SearchScreen() {
    val field = remember { FocusRequester() }
    var typing by remember { mutableStateOf(false) }
    val link = Regex("^(https?://\\S+|\\[[^]]*]\\(https?://\\S+\\))$")
    val keyboard = LocalSoftwareKeyboardController.current
    val touch = remember { MutableInteractionSource() }
    LaunchedEffect(touch) { touch.interactions.collect { if (it is PressInteraction.Press) typing = true } }
    val rest = remember { FocusRequester() }
    // Focus must land somewhere: left to Android, it returns to the field with its keyboard.
    fun leave() {
        typing = false
        rest.requestFocus()
        keyboard?.hide()
    }
    fun go(words: String) {
        leave()
        if (link.matches(words.trim())) return openLink(words.trim())
        Searching.run(words)
    }
    // Tapping the tab again starts a new search.
    val again = Nav.toTop
    var seen by remember { mutableIntStateOf(again) }
    LaunchedEffect(again) {
        if (seen != again) {
            typing = true
            field.requestFocus()
        }
        seen = again
    }
    Column(Modifier.focusRequester(rest).focusTarget().fillMaxSize().padding(top = LocalRoom.current.calculateTopPadding())) {
        val label = stringResource(R.string.nav_search_music)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(46.dp).clip(CircleShape).background(Ink.fillStrong).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Glyph.Search, size = 18.dp, color = Ink.dim)
            Box(Modifier.weight(1f).padding(start = 12.dp), Alignment.CenterStart) {
                if (Searching.text.text.isEmpty()) T(label, color = Ink.dim, size = 15.sp)
                BasicTextField(
                    Searching.text,
                    {
                        if (it.text != Searching.text.text) typing = true
                        Searching.text = it
                    },
                    Modifier.fillMaxWidth().focusRequester(field).onPreviewKeyEvent { e ->
                        val enter = e.key == Key.Enter || e.key == Key.NumPadEnter
                        if (enter && e.type == KeyEventType.KeyDown) go(Searching.text.text)
                        enter
                    }.onFocusChanged { if (!it.isFocused) typing = false }.semantics { contentDescription = label },
                    textStyle = TextStyle(color = Ink.text, fontSize = 15.sp, fontFamily = Fonts.text),
                    cursorBrush = SolidColor(LocalAccent.current),
                    singleLine = true,
                    interactionSource = touch,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { go(Searching.text.text) }),
                )
            }
            if (Searching.text.text.isNotEmpty()) IconButton(Glyph.X, stringResource(R.string.nav_clear_search), size = 38.dp, icon = 17.dp) {
                Searching.text = TextFieldValue()
                Searching.query = ""
                typing = true
                field.requestFocus()
            } else IconButton(Glyph.MicVocal, stringResource(R.string.recognize), size = 38.dp, icon = 18.dp) {
                leave()
                Sheets.show { RecognizeSheet() }
            }
        }
        if (typing || Searching.query.isEmpty()) Suggest { go(it) } else Results()
    }
    androidx.activity.compose.BackHandler(typing && Searching.query.isNotEmpty()) {
        leave()
        Searching.text = TextFieldValue(Searching.query)
    }
}

@Composable
private fun Suggest(go: (String) -> Unit) {
    val typed = Searching.text.text.trim()
    var found by remember { mutableStateOf(Suggestions()) }
    LaunchedEffect(typed) {
        if (typed.isEmpty()) {
            found = Suggestions()
            return@LaunchedEffect
        }
        delay(160)
        runCatching { Engine.ask<Suggestions>("suggest", "input" to typed) }.onSuccess { found = it }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current.below().plusSides(8.dp)) {
        if (typed.isEmpty()) {
            items(Local.searches.toList(), key = { it }) { s -> Term(Glyph.History, s, { Local.forgetSearch(s) }) { go(s) } }
        } else {
            items(found.terms) { t -> Term(Glyph.Search, t.text, null) { go(t.text) } }
            items(found.cards) { c -> Result(c) }
        }
    }
}

@Composable
private fun Term(glyph: String, text: String, forget: (() -> Unit)?, onTap: () -> Unit) = Row(
    Modifier.fillMaxWidth().height(50.dp).clip(CardShape).tap(onTap = onTap).padding(start = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(glyph, size = 17.dp, color = Ink.dim)
    T(text, Modifier.weight(1f).padding(start = 16.dp), size = 15.sp)
    if (forget != null) IconButton(Glyph.X, stringResource(R.string.nav_remove_recent_search), icon = 15.dp, color = Ink.dim, onTap = forget)
}

@Composable
fun androidx.compose.foundation.layout.PaddingValues.below() = androidx.compose.foundation.layout.PaddingValues(bottom = calculateBottomPadding())

@Composable
private fun Result(c: Card) = when (val t = c.target) {
    is Target.Song -> TrackRow(t.track, swipe = true) { playFound(t.track) }
    else -> CardLine(c)
}

@Composable
private fun Results() {
    val names = listOf(R.string.all, R.string.nav_songs, R.string.nav_videos, R.string.nav_albums, R.string.nav_artists, R.string.nav_playlists, R.string.nav_community_playlists, R.string.nav_podcasts, R.string.nav_episodes).map { stringResource(it) }
    val open = names.indices.filter { !(Prefs.hideVideos && FILTERS[it] == "videos") && (Prefs.podcasts || it < 7) }
    Chips(open.map { names[it] to (it == Searching.filter) }, Modifier.padding(top = 4.dp, bottom = 8.dp)) { Searching.filter = open[it] }
    val q = Searching.query
    when (val f = FILTERS[Searching.filter]) {
        null -> Everything(q)
        "songs", "videos" -> TrackResults(q, f == "videos")
        "episodes" -> {
            val load = rememberLoad("search/$f/$q") { Engine.ask<List<Track>>("search_episodes", "query" to q) }
            Loaded(load) { found ->
                LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current.below().plusSides(8.dp)) {
                    items(found.shown()) { t -> TrackRow(t, time = true, swipe = true) { playFound(t) } }
                    if (found.isEmpty()) item { Note(stringResource(R.string.nav_no_results)) }
                }
            }
        }
        else -> {
            val load = rememberLoad("search/$f/$q") { Engine.ask<List<Card>>("search_cards", "query" to q, "filter" to f) }
            Loaded(load) { cards ->
                LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current.below().plusSides(8.dp)) {
                    items(cards) { CardLine(it) }
                    if (cards.isEmpty()) item { Note(stringResource(R.string.nav_no_results)) }
                }
            }
        }
    }
}

@Composable
private fun TrackResults(q: String, videos: Boolean) {
    val load = rememberLoad("search/$videos/$q") { Engine.ask<TrackPage>("search_tracks", "query" to q, "videos" to videos) }
    val state = rememberLazyListState()
    var busy by remember(load) { mutableStateOf(false) }
    NearEnd(state, load.value) {
        val page = load.value ?: return@NearEnd
        val next = page.continuation ?: return@NearEnd
        if (busy) return@NearEnd
        busy = true
        act {
            try {
                val p = Engine.ask<TrackPage>("search_tracks", "continuation" to next, "signed_in" to page.mine)
                load.value = TrackPage((page.tracks + p.tracks).distinctBy { it.id }, continuation = p.continuation, mine = p.mine)
            } finally {
                busy = false
            }
        }
    }
    Loaded(load) { page ->
        LazyColumn(Modifier.fillMaxSize(), state, LocalRoom.current.below().plusSides(8.dp)) {
            val tracks = page.tracks.shown()
            itemsIndexed(tracks) { _, t -> TrackRow(t, time = true, swipe = true) { playFound(t) } }
            if (tracks.isEmpty()) item { Note(stringResource(R.string.nav_no_results)) }
            if (page.continuation != null) item { Waiting(Modifier.height(70.dp)) }
        }
    }
}

@Composable
private fun Everything(q: String) {
    val lead = rememberLoad("search/lead/$q") { Engine.ask<SearchLead>("search_lead", "query" to q) }
    val songs = rememberLoad("search/false/$q") { Engine.ask<TrackPage>("search_tracks", "query" to q, "videos" to false) }
    Loaded(lead) { found ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current.below()) {
            found.words?.let { w ->
                item {
                    T(
                        stringResource(if (found.spelling == "showing") R.string.nav_showing_results_for else R.string.nav_did_you_mean, w),
                        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).tap { Searching.run(w) },
                        color = LocalAccent.current,
                        weight = FontWeight.SemiBold,
                        lines = 2,
                    )
                }
            }
            found.top?.let { c -> item { TopResult(c) } }
            val tracks = songs.value?.tracks?.shown().orEmpty()
            if (tracks.isNotEmpty()) {
                item { Heading(stringResource(R.string.nav_songs), action = stringResource(R.string.player_more)) { Searching.filter = 1 } }
                items(tracks.take(5)) { t -> TrackRow(t, Modifier.padding(horizontal = 8.dp), time = true, swipe = true) { playFound(t) } }
            } else if (songs.loading) {
                item { Waiting(Modifier.height(90.dp)) }
            }
            val rows = listOf(Triple(R.string.nav_artists, found.artists, 4), Triple(R.string.nav_albums, found.albums, 3), Triple(R.string.nav_playlists, found.playlists, 5))
            rows.filter { it.second.isNotEmpty() }.forEach { (title, cards, filter) ->
                item {
                    Heading(stringResource(title), action = stringResource(R.string.player_more)) { Searching.filter = filter }
                    CardRow(cards)
                }
            }
            if (found.top == null && tracks.isEmpty() && !songs.loading && rows.all { it.second.isEmpty() }) item { Note(stringResource(R.string.nav_no_results)) }
        }
    }
}

@Composable
private fun TopResult(c: Card) {
    val song = (c.target as? Target.Song)?.track
    val place = remember { Place() }
    Column {
        Heading(stringResource(R.string.nav_top_result))
        Row(
            Modifier.padding(horizontal = 16.dp).at(place).fillMaxWidth().clip(PanelShape).background(Ink.fill).tap(hold = { Sheets.show { if (song != null) TrackMenu(song) else CardMenu(c) } }) { place.opens { openCard(c) } }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(c.thumbs, 76.dp, Modifier.size(76.dp), if (c.round) CircleShape else CardShape, song?.id)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                T(c.title, size = 18.sp, weight = FontWeight.ExtraBold, lines = 2, height = 22.sp)
                About(c.explicit, Modifier.padding(top = 4.dp)) { T(c.subtitle, size = 13.sp, color = Ink.dim, lines = 2, height = 17.sp) }
                if (song != null) OnAir(song, Modifier.padding(top = 5.dp))
            }
            Box(Modifier.size(44.dp).clip(CircleShape).background(Ink.bright).tap { playCard(c) }, Alignment.Center) { PlayShape(false, Modifier.size(16.dp), Ink.bg) }
        }
    }
}

private fun playFound(t: Track) = Playback.playSong(t, App.text(R.string.search), "search")
