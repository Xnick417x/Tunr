package io.github.xnick417x.tunr.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Hidden
import io.github.xnick417x.tunr.data.HiddenArtist
import io.github.xnick417x.tunr.data.HiddenList
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.play.Now
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.play.Unwanted

private fun hide(name: String, to: HiddenList, back: () -> Unit) {
    Hidden.set(to)
    val queued = Playback.leaveHidden()
    Toasts.show(App.text(R.string.hidden_done, name), App.text(R.string.undo)) {
        back()
        queued()
    }
}

fun hideSong(t: Track) {
    hide(t.title, Hidden.list.with(t)) { unhide(t) }
    Unwanted.hidden(t)
}

private fun unhide(t: Track) {
    Hidden.set(Hidden.list.without(t))
    Unwanted.unhidden(t)
}

fun hideArtist(a: HiddenArtist) = hide(a.name, Hidden.list.with(a)) { Hidden.set(Hidden.list.without(a)) }

// The song itself, or any of its artists.
@Composable
fun HideSheet(t: Track) = Sheet(stringResource(R.string.hide_what)) {
    val list = Hidden.list
    val song = list.song(t.id)
    MenuRow(Glyph.Music, stringResource(if (song) R.string.ui_unhide_song else R.string.ui_hide_song), detail = t.title) {
        Sheets.close()
        if (song) unhide(t) else hideSong(t)
    }
    t.artists.forEach { a ->
        val id = a.id ?: return@forEach
        val it = HiddenArtist(a.name, setOf(id))
        val gone = list.artist(id)
        MenuRow(Glyph.User, stringResource(if (gone) R.string.ui_unhide_artist else R.string.ui_hide_artist), detail = a.name) {
            Sheets.close()
            if (gone) Hidden.set(list.without(it)) else hideArtist(it)
        }
    }
}

@Composable
fun HiddenScreen() {
    val list = Hidden.list
    LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalRoom.current) {
        item(key = "top") { TopLine(stringResource(R.string.hidden_title)) }
        item(key = "artists") { Heading(stringResource(R.string.settings_hidden_artists)) }
        if (list.artists.isEmpty()) item(key = "no artists") { None(stringResource(R.string.settings_hidden_artists_none)) }
        items(list.artists, key = { it.ids.first() }) { a ->
            val place = remember { Place() }
            Row(Modifier.animateItem().at(place).fillMaxWidth().heightIn(min = 54.dp).tap { place.opens { Nav.open(Page.Artist(a.ids.first())) } }.padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyph.User, size = 19.dp, color = Ink.dim)
                T(a.name, Modifier.weight(1f).padding(horizontal = 14.dp), size = 15.sp, weight = FontWeight.Medium)
                Pill(stringResource(R.string.settings_hidden_home_show), small = true) { Hidden.set(Hidden.list.without(a)) }
            }
        }
        item(key = "songs") { Heading(stringResource(R.string.settings_hidden_songs)) }
        if (list.songs.isEmpty()) item(key = "no songs") { None(stringResource(R.string.settings_hidden_songs_none)) }
        items(list.songs, key = { it.id }) { t ->
            TrackRow(t, Modifier.animateItem().padding(start = 8.dp, end = 12.dp), dim = false, trailing = {
                Pill(stringResource(R.string.settings_hidden_home_show), small = true) { unhide(t) }
            }) { Now.playSong(t) }
        }
    }
}

@Composable
private fun None(text: String) = T(text, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), size = 13.5.sp, color = Ink.dim, lines = 4, height = 19.sp)
