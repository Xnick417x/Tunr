package io.github.xnick417x.tunr.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.listens.ScrobbleApiError
import io.github.xnick417x.tunr.listens.ScrobbleError
import io.github.xnick417x.tunr.listens.Scrobbler
import io.github.xnick417x.tunr.play.Plays
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.IOException

private fun said(e: Exception) = App.text(when (e) {
    is ScrobbleError.NotAllowed -> R.string.settings_lastfm_not_allowed
    is ScrobbleError.TokenMissing, is ScrobbleError.TokenRefused, is ScrobbleApiError -> R.string.settings_listenbrainz_token_refused
    is ScrobbleError.ServerInvalid, is ScrobbleError.NotAServer -> R.string.settings_listenbrainz_not_a_server
    is IOException -> R.string.nav_offline
    else -> R.string.went_wrong
})

private fun tried(run: suspend () -> Unit) = ui.launch {
    try {
        run()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Toasts.show(said(e))
    }
}

private fun trouble(service: String, what: String) = when (what) {
    Scrobbler.LOST -> App.text(R.string.scrobble_lost, service)
    Scrobbler.HELD -> App.text(R.string.scrobble_held, service)
    else -> null
}

private fun open(url: String) = runCatching { App.context().startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

private fun connectLastFm() = tried { Plays.scrobbler.connectLastFm(::open) }

// Says once, wherever the app is, that a service takes no plays any more.
@Composable
fun ScrobbleTold() {
    val now = "${Prefs.lastFmTrouble} ${Prefs.listenBrainzTrouble}"
    LaunchedEffect(now) {
        if (now == Prefs.toldTrouble) return@LaunchedEffect
        val (fm, lb) = Prefs.toldTrouble.split(' ').let { it.first() to it.last() }
        Prefs.toldTrouble = now
        if (Prefs.listenBrainzTrouble != lb) trouble(Scrobbler.LISTENBRAINZ, Prefs.listenBrainzTrouble)?.let {
            if (Prefs.listenBrainzTrouble == Scrobbler.LOST) return@LaunchedEffect Toasts.show(it, App.text(R.string.settings_connect)) { Sheets.show { TokenSheet() } }
            return@LaunchedEffect Toasts.show(it, Scrobbler.LISTENBRAINZ) { open("https://listenbrainz.org/settings/") }
        }
        if (Prefs.lastFmTrouble != fm) trouble(Scrobbler.LASTFM, Prefs.lastFmTrouble)?.let { Toasts.show(it, App.text(R.string.settings_connect)) { connectLastFm() } }
    }
}

// Last.fm is only there in a build that has a key for it.
@Composable
fun ScrobbleRows() {
    val s by Plays.scrobbler.state.collectAsState()
    val off = stringResource(R.string.settings_disconnect)
    if (s.lastFmAvailable) Action(Glyph.Radio, "Last.fm", trouble(Scrobbler.LASTFM, Prefs.lastFmTrouble) ?: s.lastFmUser?.let { stringResource(R.string.scrobble_as, it) } ?: stringResource(R.string.settings_lastfm_desc)) {
        val who = s.lastFmUser
        if (who != null) Sheets.show { Confirm("Last.fm • $who", off) { tried { Plays.scrobbler.disconnectLastFm() } } }
        else connectLastFm()
    }
    Action(Glyph.Radio, "ListenBrainz", trouble(Scrobbler.LISTENBRAINZ, Prefs.listenBrainzTrouble) ?: s.listenBrainzUser?.let { stringResource(R.string.scrobble_as, it) } ?: stringResource(R.string.settings_listenbrainz_desc)) {
        val who = s.listenBrainzUser
        Sheets.show { if (who != null) Confirm("ListenBrainz • $who", off) { tried { Plays.scrobbler.disconnectListenBrainz() } } else TokenSheet() }
    }
}

@Composable
private fun TokenSheet() = Sheet("ListenBrainz") {
    val context = LocalContext.current
    var token by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    // Said in the sheet itself: a notice would be behind it.
    var wrong by remember { mutableStateOf("") }
    fun go() {
        if (busy || token.isBlank()) return
        busy = true
        wrong = ""
        ui.launch {
            try {
                Plays.scrobbler.connectListenBrainz(token.trim(), server.trim())
                Sheets.close()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                wrong = said(e).replaceFirstChar { it.uppercase() }
            } finally {
                busy = false
            }
        }
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
        Field(token, stringResource(R.string.settings_listenbrainz_token_hint), Glyph.Lock, onDone = ::go) { token = it }
        Field(server, stringResource(R.string.settings_listenbrainz_server_hint), Glyph.Globe, onDone = ::go) { server = it }
        if (wrong.isNotEmpty()) T(wrong, Modifier.padding(horizontal = 4.dp), lines = 3, height = 18.sp, weight = FontWeight.Medium, color = LocalAccent.current)
        Pill(stringResource(R.string.settings_connect), Modifier.fillMaxWidth(), bright = token.isNotBlank() && !busy) { go() }
    }
    MenuRow(Glyph.Globe, stringResource(R.string.settings_listenbrainz_token_link)) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://listenbrainz.org/settings/"))) } }
}
