package io.github.xnick417x.tunr.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.play.Imports
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.transfer.Decision
import io.github.xnick417x.tunr.transfer.Doubt
import io.github.xnick417x.tunr.transfer.ImportProblem
import io.github.xnick417x.tunr.transfer.ImportState
import io.github.xnick417x.tunr.transfer.ImportStep
import io.github.xnick417x.tunr.transfer.SpotifyPlaylist
import io.github.xnick417x.tunr.transfer.SpotifySignIn
import io.github.xnick417x.tunr.transfer.WantedSong
import java.net.URI

private val importer get() = Imports.importer

@Composable
fun ImportScreen() {
    val s by importer.state.collectAsState()
    val list = rememberLazyListState()
    LaunchedEffect(Unit) {
        Imports.spotify.load()
        importer.load()
    }
    var step by remember { mutableStateOf(s.step) }
    LaunchedEffect(s.step) {
        if (step != s.step) list.scrollToItem(0)
        step = s.step
    }
    LazyColumn(Modifier.fillMaxSize(), list, LocalRoom.current) {
        item(key = "top") { TopLine(stringResource(R.string.import_title)) }
        if (!Prefs.signedIn && s.step == ImportStep.None) {
            item { Note(stringResource(R.string.transfer_youtube_account), glyph = Glyph.CircleUser, action = stringResource(R.string.nav_sign_in)) { Nav.open(Page.SignIn) } }
            return@LazyColumn
        }
        s.problem?.let { p -> item(key = "problem") { Words(said(p) + (s.code?.let { " ($it)" } ?: ""), strong = true) } }
        when (s.step) {
            ImportStep.None -> item(key = "start") { Start(s) }
            ImportStep.Reading -> item(key = "reading") {
                Progress(stringResource(if (s.total > 0) R.string.transfer_reading_spotify else R.string.transfer_reading), s)
                Two(stringResource(R.string.ui_cancel), importer::drop)
            }
            ImportStep.Picking -> picking(s)
            ImportStep.Choosing -> choosing(s)
            ImportStep.Searching, ImportStep.Checking, ImportStep.Saving -> item(key = "work") { Work(s) }
            ImportStep.Review -> review(s)
            ImportStep.Done -> done(s)
        }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth().clip(PanelShape).background(Ink.fill).padding(vertical = 4.dp), content = content)

@Composable
private fun Words(text: String, strong: Boolean = false) = T(text, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), size = 13.5.sp, color = if (strong) LocalAccent.current else Ink.dim, lines = 8, height = 18.5.sp)

// The way out on the left, the way on at its right.
@Composable
private fun Two(no: String, onNo: () -> Unit, yes: String? = null, able: Boolean = true, onYes: () -> Unit = {}) = Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(10.dp)) {
    Pill(no, Modifier.weight(1f), onTap = onNo)
    if (yes != null) Pill(yes, Modifier.weight(1f), bright = able) { if (able) onYes() }
}

@Composable
private fun Start(s: ImportState) = Column {
    val spotify by Imports.spotify.state.collectAsState()
    val signedIn = spotify == SpotifySignIn.State.SignedIn && s.problem != ImportProblem.SpotifySignedOut
    var link by remember { mutableStateOf("") }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) Imports.read(it) }
    val wrong = stringResource(R.string.transfer_error_not_spotify_playlist)
    fun go() = if (SpotifyPlaylist.isLink(link)) importer.readLink(link) else Toasts.show(wrong)
    Heading("Spotify")
    Panel {
        if (signedIn) {
            Action(Glyph.ListMusic, stringResource(R.string.import_yours), stringResource(R.string.import_yours_desc)) { importer.readLibrary() }
            Action(Glyph.LogOut, stringResource(R.string.sign_out), stringResource(R.string.transfer_spotify_account)) { Imports.signOut() }
        } else Action(Glyph.CircleUser, stringResource(R.string.transfer_sign_in_spotify), stringResource(R.string.transfer_private_sign_in)) { Nav.open(Page.SpotifySignIn) }
        T(stringResource(R.string.transfer_paste_link), Modifier.padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 8.dp), size = 13.sp, color = Ink.dim)
        Row(Modifier.padding(horizontal = 12.dp).padding(bottom = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Field(link, "https://open.spotify.com/playlist/…", Glyph.Link, onDone = ::go) { link = it } }
            IconButton(Glyph.ChevronRight, stringResource(R.string.transfer_import), color = if (link.isBlank()) Ink.faint else Ink.text) { go() }
        }
    }
    Heading(stringResource(R.string.import_files))
    Panel { Action(Glyph.FolderOpen, stringResource(R.string.import_file), stringResource(R.string.import_file_desc)) { runCatching { file.launch(arrayOf("*/*")) } } }
    Words(stringResource(R.string.import_file_note))
}

@Composable
private fun counted(label: Int, n: Int) = stringResource(R.string.transfer_numbered_label, stringResource(label), "$n")

private fun LazyListScope.picking(s: ImportState) {
    item(key = "what") {
        Heading(stringResource(R.string.transfer_step_what))
        s.who?.takeIf { it.isNotEmpty() }?.let { Words(stringResource(R.string.transfer_signed_in_as, it)) }
        if (s.picks.isEmpty()) Words(stringResource(R.string.transfer_empty_library))
        else Tick(stringResource(R.string.transfer_all), null, s.picks.all { it.on }) { on -> importer.pickAll(on) }
    }
    items(s.picks, key = { it.list.id }) { p ->
        Tick(p.list.name, listOfNotNull(p.list.songs?.let { counted(R.string.nav_songs, it) }, p.list.owner).joinToString(" • ").ifEmpty { null }, p.on) { importer.pick(p.list.id) }
    }
    item(key = "on") {
        if (s.problem == ImportProblem.SpotifySignedOut) Two(stringResource(R.string.ui_cancel), importer::drop, stringResource(R.string.nav_sign_in)) { Nav.open(Page.SpotifySignIn) }
        else Two(stringResource(R.string.ui_cancel), importer::drop, stringResource(R.string.transfer_import), s.picks.any { it.on }, importer::readPicks)
    }
}

private fun LazyListScope.choosing(s: ImportState) {
    item(key = "what") { Heading(stringResource(R.string.transfer_step_what)) }
    itemsIndexed(s.lists) { i, l -> Tick(l.name, counted(R.string.nav_songs, l.songs), l.chosen) { importer.tick(i) } }
    item(key = "on") {
        Left(s)
        if (s.songs > 0) Words(stringResource(R.string.transfer_estimate, "${s.songs}", stringResource(R.string.transfer_minutes, "${((s.songs + 119) / 120).coerceAtLeast(1)}")))
        Words(stringResource(R.string.transfer_private_playlist))
        Two(stringResource(R.string.ui_cancel), importer::drop, stringResource(R.string.transfer_import), s.songs > 0, importer::start)
    }
}

// What the other service has that isn't here.
@Composable
private fun Left(s: ImportState) {
    if (s.unread == SpotifyPlaylist.UNKNOWN) Words(stringResource(R.string.import_first), strong = true)
    if (s.unread > 0) Words(stringResource(R.string.import_unread, "${s.unread}"), strong = true)
    if (s.missed > 0) Words(stringResource(R.string.import_missed, "${s.missed}"), strong = true)
    if (s.others + s.skipped > 0) Words(stringResource(R.string.import_others, "${s.others + s.skipped}"))
}

@Composable
private fun Tick(title: String, about: String?, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 54.dp).toggleable(on, null, Press, role = Role.Checkbox, onValueChange = onChange).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 14.dp)) {
        T(title, size = 15.sp, weight = FontWeight.Medium, lines = 2, height = 19.sp)
        if (about != null) T(about, Modifier.padding(top = 2.dp), size = 12.5.sp, color = Ink.dim)
    }
    Box(Modifier.size(24.dp).clip(CircleShape).background(if (on) Ink.bright else Ink.fillStrong), Alignment.Center) { if (on) Icon(Glyph.Check, size = 15.dp, color = Ink.bg) }
}

@Composable
private fun Progress(what: String, s: ImportState) = Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        T(what, Modifier.weight(1f), size = 16.sp, weight = FontWeight.SemiBold, lines = 2, height = 20.sp)
        if (s.total > 0) T("${s.done} / ${s.total}", size = 13.sp, color = Ink.dim) else Spinner(Modifier.size(18.dp))
    }
    if (s.total > 0) Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(5.dp).clip(CircleShape).background(Ink.fillStrong)) {
        Box(Modifier.fillMaxWidth((s.done.toFloat() / s.total).coerceIn(0f, 1f)).height(5.dp).clip(CircleShape).background(LocalAccent.current))
    }
}

@Composable
private fun Work(s: ImportState) = Column {
    Progress(stringResource(when (s.step) {
        ImportStep.Searching -> R.string.transfer_search_youtube
        ImportStep.Checking -> R.string.transfer_check_doubtful
        else -> R.string.transfer_create_playlist
    }), s)
    Words(stringResource(if (s.running) R.string.transfer_listen_while_running else R.string.transfer_paused))
    if (s.running) Two(stringResource(R.string.transfer_discard), ::askDrop, stringResource(R.string.ui_pause), onYes = importer::pause)
    else Two(stringResource(R.string.transfer_discard), ::askDrop, stringResource(R.string.transfer_resume), onYes = importer::goOn)
}

private fun askDrop() = Sheets.show { Confirm(stringResource(R.string.import_drop_ask), stringResource(R.string.transfer_discard), importer::drop) }

private fun LazyListScope.review(s: ImportState) {
    item(key = "check") {
        Heading(counted(R.string.transfer_needs_review, s.doubtful.size))
        Words(stringResource(R.string.import_check_desc))
        if (s.doubtful.any { it.answer.decision == null && it.answer.match != null }) Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { Pill(stringResource(R.string.transfer_keep_rest), small = true) { importer.useLikeliest() } }
    }
    items(s.doubtful, key = { it.place }) { d -> DoubtRow(d) }
    notIn(s.missing)
    item(key = "save") { Two(stringResource(R.string.transfer_discard), ::askDrop, stringResource(R.string.transfer_create_playlist), s.found > 0, importer::save) }
}

@Composable
private fun DoubtRow(d: Doubt) = Row(Modifier.fillMaxWidth().tap { Sheets.show { DoubtSheet(d) } }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    val pick = d.answer.track
    val now = pick ?: d.answer.match?.track
    Cover(now?.thumbs.orEmpty(), 46.dp, Modifier.size(46.dp), ThumbShape)
    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
        T(d.song.line, size = 14.5.sp, weight = FontWeight.SemiBold)
        T(
            when {
                d.answer.decision == Decision.LeaveOut -> stringResource(R.string.transfer_skipped)
                now == null -> stringResource(R.string.transfer_no_result)
                else -> "${now.title} • ${now.artist}"
            },
            Modifier.padding(top = 2.dp), size = 12.5.sp, color = if (pick != null) LocalAccent.current else Ink.dim,
        )
    }
    Icon(if (pick != null) Glyph.Check else Glyph.ChevronRight, size = 18.dp, color = if (pick != null) LocalAccent.current else Ink.faint)
}

private val WantedSong.line get() = listOf(title, artistLine).filter { it.isNotEmpty() }.joinToString(" • ")

@Composable
private fun DoubtSheet(d: Doubt) = Sheet(stringResource(R.string.transfer_pick_youtube_match)) {
    fun pick(by: Decision) {
        importer.decide(d.place, by)
        Sheets.close()
    }
    T(d.song.line, Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp), size = 13.5.sp, color = Ink.dim, lines = 2, height = 18.sp)
    d.answer.candidates.forEach { c ->
        val on = d.answer.track?.id == c.track.id
        TrackRow(c.track, Modifier.padding(horizontal = 8.dp), current = on, time = true, menu = {}, dim = false, trailing = {
            IconButton(Glyph.Play, stringResource(R.string.transfer_play_match), icon = 17.dp, color = Ink.dim) { Playback.playSong(c.track) }
        }) { pick(Decision.Use(c.track)) }
    }
    MenuRow(Glyph.X, stringResource(R.string.transfer_leave_out)) { pick(Decision.LeaveOut) }
}

private fun LazyListScope.notIn(songs: List<WantedSong>) {
    if (songs.isEmpty()) return
    item(key = "not in") { Heading(counted(R.string.transfer_not_added, songs.size)) }
    items(songs) { T(it.line, Modifier.padding(horizontal = 16.dp, vertical = 5.dp), size = 13.5.sp, color = Ink.dim) }
}

private fun LazyListScope.done(s: ImportState) {
    item(key = "done") {
        Heading(stringResource(R.string.transfer_complete))
        Left(s)
    }
    items(s.lists.filter { it.chosen }) { l ->
        val about = "${stringResource(R.string.transfer_added)}: ${l.found} / ${l.songs}"
        if (l.made.isEmpty()) Panel { Action(Glyph.ListMusic, l.name, about) {} }
        else Panel { l.made.forEachIndexed { n, id -> Action(Glyph.ListMusic, if (n == 0) l.name else "${l.name} (${n + 1})", about) { Nav.open(Page.Playlist(id)) } } }
    }
    notIn(s.doubtful.filter { it.answer.track == null }.map { it.song } + s.missing)
    item(key = "again") { Two(stringResource(R.string.transfer_another), importer::drop) }
}

private fun said(p: ImportProblem) = App.text(when (p) {
    ImportProblem.Empty, ImportProblem.NotText, ImportProblem.NoTitles, ImportProblem.NotSongs, ImportProblem.Unreadable, ImportProblem.Backup -> R.string.import_bad_file
    ImportProblem.NoSongs -> R.string.import_none
    ImportProblem.TooBig -> R.string.import_big
    ImportProblem.NotALink -> R.string.transfer_error_not_spotify_playlist
    ImportProblem.NotPublic -> R.string.transfer_error_playlist_not_found
    ImportProblem.Offline -> R.string.nav_offline
    ImportProblem.Refused -> R.string.import_refused
    ImportProblem.SpotifySignedOut -> R.string.transfer_error_expired
    ImportProblem.SpotifyRefused -> R.string.import_spotify_refused
    ImportProblem.Account -> R.string.transfer_error_account_changed
    ImportProblem.NotSaved -> R.string.transfer_error_create
})

private const val SPOTIFY = "https://open.spotify.com/"

private fun host(url: String) = runCatching { URI(url.substringBefore('?').substringBefore('#')).host?.lowercase() }.getOrNull().orEmpty()

// Spotify's own page. Only its session is kept, and everything else the page stored is wiped.
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SpotifySignInScreen() {
    var web by remember { mutableStateOf<WebView?>(null) }
    var broken by remember { mutableStateOf(false) }
    var other by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    fun look(url: String?) {
        if (done || url?.startsWith(SPOTIFY) != true) return
        val session = CookieManager.getInstance().getCookie(SPOTIFY)?.split(';')?.map { it.trim() }?.find { it.startsWith("sp_dc=") }?.removePrefix("sp_dc=")
        if (session.isNullOrEmpty()) return
        done = true
        Imports.signIn(session)
        if (Nav.page == Page.SpotifySignIn) Nav.back()
    }
    DisposableEffect(Unit) {
        onDispose {
            web?.apply {
                clearCache(true)
                destroy()
            }
            // Tunr keeps the Google session itself, so the page's own cookies aren't needed.
            CookieManager.getInstance().removeAllCookies(null)
            WebStorage.getInstance().deleteAllData()
        }
    }
    androidx.activity.compose.BackHandler(!done && web?.canGoBack() == true) { web?.goBack() }
    val room = LocalRoom.current
    val keyboard = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    Column(Modifier.fillMaxSize().padding(top = room.calculateTopPadding(), bottom = maxOf(room.calculateBottomPadding(), keyboard))) {
        TopLine(stringResource(R.string.transfer_sign_in_spotify))
        if (other) Words(stringResource(R.string.import_email), strong = true)
        Box(Modifier.weight(1f)) {
            if (broken) Note(stringResource(R.string.nav_load_failed), action = stringResource(R.string.ui_try_again)) { broken = false }
            else AndroidView({ context ->
                WebView(context).apply {
                    web = this
                    // Spotify measures its page by the height of the window, which is none without this.
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    webViewClient = object : WebViewClient() {
                        // Google, Facebook and Apple don't let people sign in inside an app.
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame) return false
                            val h = host(request.url.toString())
                            if (request.url.scheme == "https" && (h == "spotify.com" || h.endsWith(".spotify.com"))) return false
                            other = true
                            return true
                        }

                        override fun onPageFinished(view: WebView, url: String) = look(url)

                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            web = null
                            broken = true
                            view.destroy()
                            return true
                        }
                    }
                    loadUrl("https://accounts.spotify.com/en/login?continue=https%3A%2F%2Fopen.spotify.com%2F")
                }
            }, Modifier.fillMaxSize())
        }
    }
}
