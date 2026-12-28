package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Card
import io.github.xnick417x.tunr.data.CardPage
import io.github.xnick417x.tunr.data.Charts
import io.github.xnick417x.tunr.data.Chip
import io.github.xnick417x.tunr.data.HomePage
import io.github.xnick417x.tunr.data.Local
import io.github.xnick417x.tunr.data.MoodGroup
import io.github.xnick417x.tunr.data.MoodPage
import io.github.xnick417x.tunr.data.Hidden
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Shelf
import io.github.xnick417x.tunr.data.sized
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.play.Downloads
import io.github.xnick417x.tunr.play.Unwanted
import kotlinx.serialization.json.JsonElement

// Runs once the list is scrolled near its end.
@Composable
fun NearEnd(state: LazyListState, key: Any?, run: () -> Unit) {
    val near by remember(state) { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 4 } }
    LaunchedEffect(near, key) { if (near) run() }
}

@Composable
fun ToTop(state: LazyListState) {
    val at = Nav.toTop
    var seen by remember { mutableStateOf(at) }
    LaunchedEffect(at) {
        if (seen != at) state.animateScrollToItem(0)
        seen = at
    }
}

@Composable
fun Chips(chips: List<Pair<String, Boolean>>, modifier: Modifier = Modifier, onTap: (Int) -> Unit) = LazyRow(modifier, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    itemsIndexed(chips) { i, (title, on) -> Pill(title, small = true, on = on) { onTap(i) } }
}

@Composable
fun HomeScreen() {
    var mood by rememberSaveable { mutableStateOf<String?>(null) }
    val load = rememberLoad("home/$mood") { Engine.ask<HomePage>("home", "params" to mood) }
    val state = rememberPageList()
    ToTop(state)
    var chips by remember { mutableStateOf<List<Chip>>(emptyList()) }
    load.value?.let { if (it.chips.isNotEmpty()) chips = it.chips }
    LaunchedEffect(load.value) { load.value?.let { Unwanted.offers(it.unwanted) } }
    var more by remember(load) { mutableStateOf(false) }
    NearEnd(state, load.value) {
        val page = load.value ?: return@NearEnd
        val next = page.continuation ?: return@NearEnd
        if (more) return@NearEnd
        more = true
        act {
            try {
                val p = Engine.ask<HomePage>("home", "continuation" to next)
                load.value = page.copy(shelves = page.shelves + p.shelves, continuation = p.continuation, unwanted = p.unwanted)
            } finally {
                more = false
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state, LocalRoom.current) {
        item(key = "top") {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(painterResource(if (Themes.now.light) R.drawable.ic_logo_dark else R.drawable.ic_logo), null, Modifier.size(34.dp))
                T(stringResource(R.string.app_name), Modifier.weight(1f).padding(start = 8.dp), size = 22.sp, weight = FontWeight.ExtraBold)
                IconButton(Glyph.RefreshCw, stringResource(R.string.nav_refresh), icon = 19.dp) { load.refresh() }
                AccountButton()
            }
        }
        item(key = "chips") {
            val history = stringResource(R.string.nav_history) to false
            Chips(listOf(history) + chips.map { it.title to (mood != null && it.params == mood) }) { i ->
                if (i == 0) Nav.open(Page.History) else mood = chips[i - 1].params.takeIf { it != mood }
            }
        }
        val page = load.value
        val problem = load.problem
        if (page != null) {
            itemsIndexed(page.shelves) { _, s -> ShelfView(s) }
            if (page.continuation != null) item(key = "more") { Waiting(Modifier.height(80.dp)) }
        } else if (problem != null) {
            item(key = "problem") {
                Problem(problem) { load.refresh() }
                if (Downloads.songs.isNotEmpty()) Box(Modifier.fillMaxWidth(), Alignment.Center) { Pill(stringResource(R.string.settings_downloads), glyph = Glyph.Download) { Nav.open(Page.Downloaded) } }
            }
        } else {
            item(key = "wait") { Waiting() }
        }
    }
}

@Composable
fun AccountButton() {
    val label = stringResource(R.string.settings_title)
    val place = remember { Place() }
    val open = { Nav.from(place.rect?.let { Nav.Origin(it, emptyList(), true) }) { Nav.open(Page.Settings) } }
    if (Prefs.signedIn && Prefs.accountPhoto.isNotEmpty()) {
        Box(Modifier.at(place).size(44.dp).clip(CircleShape).semantics { contentDescription = label }.tap(onTap = open), Alignment.Center) {
            AsyncImage(sized(Prefs.accountPhoto, 96), null, Modifier.size(28.dp).clip(CircleShape))
        }
    } else {
        Box(Modifier.at(place)) { IconButton(Glyph.Settings, label, onTap = open) }
    }
}

@Composable
fun ExploreScreen() {
    val state = rememberPageList()
    ToTop(state)
    val country = Prefs.chartCountry
    val charts = rememberLoad("charts/$country") { Engine.ask<Charts>("charts", "country" to country) }
    val fresh = rememberLoad("new") { Engine.ask<List<Card>>("new_albums") }
    val moods = rememberLoad("moods") { Engine.ask<List<MoodGroup>>("moods") }
    LazyColumn(Modifier.fillMaxSize(), state, LocalRoom.current) {
        item { T(stringResource(R.string.nav_explore), Modifier.padding(start = 16.dp, top = 14.dp, bottom = 2.dp), size = 26.sp, weight = FontWeight.ExtraBold) }
        val problem = moods.problem ?: fresh.problem ?: charts.problem
        if (problem != null && moods.value == null && fresh.value == null && charts.value == null) item {
            Problem(problem) { listOf(moods, fresh, charts).forEach { it.refresh() } }
        }
        fresh.value?.takeIf { it.isNotEmpty() }?.let { cards ->
            item {
                Heading(stringResource(R.string.nav_new_albums_singles), action = stringResource(R.string.player_more)) { Nav.open(Page.NewReleases) }
                CardRow(cards.take(20))
            }
        }
        charts.value?.let { c ->
            item {
                Heading(stringResource(R.string.nav_charts), action = countryName(country)) { Sheets.show { CountrySheet(c) } }
                if (c.top.isNotEmpty()) SongColumns(c.top.shown(), from = stringResource(R.string.nav_charts), radio = false)
                if (c.playlists.isNotEmpty()) CardRow(c.playlists)
            }
        }
        moods.value?.let { groups ->
            groups.forEach { g ->
                item { Heading(g.title) }
                items(g.moods.chunked(2)) { pair ->
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { m ->
                            Row(Modifier.weight(1f).height(48.dp).clip(CardShape).background(Ink.fill).tap { Nav.open(Page.Mood(m.params, m.title)) }, verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(5.dp).height(48.dp).background(Color((m.color ?: 0xFFFFFF) or 0xFF000000)))
                                T(m.title, Modifier.padding(horizontal = 12.dp), weight = FontWeight.SemiBold)
                            }
                        }
                        if (pair.size == 1) Box(Modifier.weight(1f))
                    }
                }
            }
        }
        if (listOf(moods, fresh, charts).any { it.loading && it.value == null }) item { Waiting() }
    }
}

@Composable
fun countryName(code: String) = if (code == "ZZ") stringResource(R.string.nav_charts_global) else java.util.Locale.Builder().setRegion(code).build().displayCountry

@Composable
private fun CountrySheet(c: Charts) = Sheet(stringResource(R.string.nav_charts_country), scroll = false) {
    val codes = c.countries.mapNotNull { runCatching { io.github.xnick417x.tunr.engine.json.decodeFromJsonElement(JsonElement.serializer(), it).let { v -> (v as kotlinx.serialization.json.JsonArray)[0].let { s -> (s as kotlinx.serialization.json.JsonPrimitive).content } } }.getOrNull() }
    val names = codes.map { it to countryName(it) }.sortedWith(compareBy({ it.first != "ZZ" }, { it.second }))
    LazyColumn(Modifier.heightIn(max = sheetRoom())) {
        items(names) { (code, name) ->
            MenuRow(if (code == Prefs.chartCountry) Glyph.Check else null, name) {
                Prefs.chartCountry = code
                Sheets.close()
            }
        }
    }
}

@Composable
fun MoodScreen(p: Page.Mood) {
    val load = rememberLoad("mood/${p.params}") { Engine.ask<MoodPage>("mood", "params" to p.params) }
    Shelves(p.title, load.value?.shelves, load.problem) { load.refresh() }
}

@Composable
fun Shelves(title: String, shelves: List<Shelf>?, problem: EngineError?, again: () -> Unit) = LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current) {
    item { TopLine(title) }
    if (shelves != null) items(shelves) { ShelfView(it) } else item { if (problem != null) Problem(problem, again = again) else Waiting() }
    if (shelves?.isEmpty() == true) item { Note(stringResource(R.string.nav_empty)) }
}

@Composable
fun CardGrid(title: String, cards: List<Card>?, problem: EngineError? = null, again: () -> Unit = {}, more: (() -> Unit)? = null) {
    val state = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val near by remember(state) { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.layoutInfo.totalItemsCount - 6 } }
    LaunchedEffect(near, cards?.size) { if (near && cards != null) more?.invoke() }
    LazyVerticalGrid(
        GridCells.Adaptive(140.dp),
        Modifier.fillMaxSize(),
        state,
        LocalRoom.current.plusSides(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { TopLine(title, Modifier.padding(start = 0.dp)) }
        if (cards != null) items(cards.filterNot(Hidden::hides)) { c -> androidx.compose.foundation.layout.BoxWithConstraints { CardItem(c, maxWidth) } }
        else item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { if (problem != null) Problem(problem, again = again) else Waiting() }
    }
}

@Composable
fun PaddingValues.plusSides(side: androidx.compose.ui.unit.Dp) = PaddingValues(start = side, end = side, top = calculateTopPadding(), bottom = calculateBottomPadding())

@Composable
fun NewReleasesScreen() {
    val load = rememberLoad("new") { Engine.ask<List<Card>>("new_albums") }
    CardGrid(stringResource(R.string.nav_new_albums_singles), load.value, load.problem, load::refresh)
}

// A long list of cards that comes in pages.
@Composable
fun PagedCards(title: String, key: String, first: suspend () -> CardPage, next: suspend (String) -> CardPage) {
    val load = rememberLoad(key, first)
    var busy by remember { mutableStateOf(false) }
    CardGrid(title, load.value?.cards, load.problem, load::refresh) {
        val page = load.value
        val token = page?.continuation
        if (token != null && !busy) {
            busy = true
            act {
                try {
                    val p = next(token)
                    load.value = CardPage(page.cards + p.cards, p.continuation)
                } finally {
                    busy = false
                }
            }
        }
    }
}

@Composable
fun LibraryScreen() {
    val state = rememberPageList()
    ToTop(state)
    var tab by rememberSaveable { mutableStateOf(0) }
    val signedIn = Prefs.signedIn
    LazyColumn(Modifier.fillMaxSize(), state, LocalRoom.current) {
        item {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                T(stringResource(R.string.nav_library), Modifier.weight(1f), size = 26.sp, weight = FontWeight.ExtraBold)
                if (signedIn) IconButton(Glyph.Plus, stringResource(R.string.ui_new_playlist)) { Sheets.show { NewPlaylist(emptyList()) } }
                AccountButton()
            }
        }
        item {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
                LibraryRow(Glyph.Heart, stringResource(R.string.nav_liked_songs), if (signedIn) null else Local.likes.size) { Nav.open(if (signedIn) Page.Playlist("LM") else Page.Liked) }
                LibraryRow(Glyph.Download, stringResource(R.string.settings_downloads), Downloads.all.size) { Nav.open(Page.Downloaded) }
                LibraryRow(Glyph.History, stringResource(R.string.nav_history), null) { Nav.open(Page.History) }
            }
        }
        if (!signedIn) {
            item { Note(stringResource(R.string.nav_library_sign_in), action = stringResource(R.string.nav_sign_in)) { Nav.open(Page.SignIn) } }
            return@LazyColumn
        }
        item {
            val names = listOfNotNull(R.string.nav_playlists, R.string.nav_albums, R.string.nav_artists, R.string.nav_podcasts.takeIf { Prefs.podcasts }).map { stringResource(it) }
            Chips(names.mapIndexed { i, n -> n to (i == tab) }) { tab = it }
        }
        item(key = "cards/$tab") { LibraryCards(if (Prefs.podcasts) tab else tab.coerceAtMost(2)) }
    }
}

@Composable
private fun LibraryCards(tab: Int) {
    val method = listOf("saved_playlists", "saved_albums", "saved_artists", "saved_podcasts")[tab]
    val load = rememberLoad("library/$method") { Engine.ask<List<Card>>(method) }
    val cards = load.value
    val problem = load.problem
    when {
        cards?.isEmpty() == true -> Note(stringResource(R.string.nav_empty))
        cards != null -> Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) { cards.forEach { CardLine(it) } }
        problem != null -> Problem(problem) { load.refresh() }
        else -> Waiting()
    }
}

@Composable
fun CardLine(c: Card) = Row(
    Modifier.fillMaxWidth().height(68.dp).clip(CardShape).tap(hold = { Sheets.show { CardMenu(c) } }) { openCard(c) }.padding(horizontal = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Cover(c.thumbs, 52.dp, Modifier.size(52.dp), if (c.round) CircleShape else ThumbShape)
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
        T(c.title, size = 14.5.sp, weight = FontWeight.SemiBold)
        if (c.subtitle.isNotEmpty()) T(c.subtitle, Modifier.padding(top = 3.dp), size = 12.5.sp, color = Ink.dim)
    }
    IconButton(Glyph.EllipsisVertical, stringResource(R.string.ui_options), icon = 18.dp, color = Ink.dim) { Sheets.show { CardMenu(c) } }
}

@Composable
private fun LibraryRow(glyph: String, title: String, n: Int?, onTap: () -> Unit) = Row(
    Modifier.fillMaxWidth().height(54.dp).clip(CardShape).tap(onTap = onTap).padding(horizontal = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.size(38.dp).clip(CardShape).background(Ink.fillStrong), Alignment.Center) { Icon(glyph, size = 18.dp) }
    T(title, Modifier.weight(1f).padding(start = 14.dp), size = 15.sp, weight = FontWeight.SemiBold)
    if (n != null && n > 0) T("$n", color = Ink.dim, size = 13.sp)
    Icon(Glyph.ChevronRight, Modifier.padding(start = 6.dp), 18.dp, Ink.faint)
}
