package io.github.xnick417x.tunr.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.play.Downloads
import io.github.xnick417x.tunr.play.Playback

// The songs picked in a list, by whatever tells its rows apart.
class Selection {
    var on by mutableStateOf(false)
        private set
    val keys = mutableStateListOf<Any>()

    fun start(first: Any? = null) {
        keys.clear()
        if (first != null) keys += first
        on = true
    }

    fun tap(key: Any) {
        if (!keys.remove(key)) keys += key
    }

    fun all(of: List<Any>) {
        val none = keys.containsAll(of)
        keys.clear()
        if (!none) keys.addAll(of)
    }

    fun stop() {
        on = false
        keys.clear()
    }
}

// Finding a song in a long list, and picking several.
@Composable
fun FindRow(find: String, picks: Selection, onFind: (String) -> Unit) = Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.weight(1f)) { Find(find, onFind) }
    IconButton(Glyph.ListChecks, stringResource(if (picks.on) R.string.ui_done_selecting else R.string.ui_select_songs), color = if (picks.on) LocalAccent.current else Ink.dim) { if (picks.on) picks.stop() else picks.start() }
}

@Composable
fun Tick(on: Boolean) = Box(Modifier.size(44.dp), Alignment.Center) {
    if (on) Icon(Glyph.CircleCheck, size = 21.dp, color = LocalAccent.current) else Box(Modifier.size(18.dp).border(1.5.dp, Ink.faint, CircleShape))
}

// What can be done with all of them, over the end of the list. "drop" takes them out of it.
@Composable
fun SelectBar(picks: Selection, all: List<Any>, tracks: List<Track>, modifier: Modifier, drop: Pair<Int, () -> Unit>? = null) = AnimatedVisibility(picks.on, modifier, fadeIn() + slideInVertically { it / 2 }, fadeOut() + slideOutVertically { it / 2 }) {
    androidx.activity.compose.BackHandler { picks.stop() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        Nav.picking = true
        onDispose { Nav.picking = false }
    }
    val next = stringResource(R.string.plays_next)
    val queued = stringResource(R.string.added_to_queue)
    val some = tracks.isNotEmpty()
    fun done(run: () -> Unit) {
        run()
        picks.stop()
    }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 520.dp).fillMaxWidth().clip(PanelShape).background(Ink.menu).border(0.8.dp, Themes.now.edgeBrush, PanelShape).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(stringResource(R.string.ui_selected_count, "${picks.keys.size}"), Modifier.weight(1f), size = 14.5.sp, weight = FontWeight.SemiBold)
            Pill(stringResource(if (picks.keys.containsAll(all)) R.string.ui_select_none else R.string.ui_select_all), small = true) { picks.all(all) }
            IconButton(Glyph.X, stringResource(R.string.ui_done_selecting), icon = 18.dp, color = Ink.dim) { picks.stop() }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            IconButton(Glyph.ListStart, stringResource(R.string.player_play_next), enabled = some) { done { Playback.playNext(tracks).also { Toasts.show(next) } } }
            IconButton(Glyph.ListEnd, stringResource(R.string.ui_add_queue), enabled = some) { done { Playback.enqueue(tracks).also { Toasts.show(queued) } } }
            if (Prefs.signedIn) IconButton(Glyph.ListPlus, stringResource(R.string.ui_add_playlist), enabled = some) { done { Sheets.show { AddToPlaylist(tracks) } } }
            if (tracks.any { !Downloads.has(it.id) } || !some) IconButton(Glyph.Download, stringResource(R.string.settings_download), enabled = some) { done { Downloads.add(tracks.filterNot { Downloads.has(it.id) }) } }
            if (drop != null) IconButton(Glyph.Trash2, stringResource(drop.first), enabled = some) { done(drop.second) }
        }
    }
}
