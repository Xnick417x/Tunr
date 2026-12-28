package io.github.xnick417x.tunr.play

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaConstants
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.ArtistPage
import io.github.xnick417x.tunr.data.Card
import io.github.xnick417x.tunr.data.Collection
import io.github.xnick417x.tunr.data.HomePage
import io.github.xnick417x.tunr.data.Local
import io.github.xnick417x.tunr.data.Hidden
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Target
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.TrackPage
import io.github.xnick417x.tunr.data.at
import io.github.xnick417x.tunr.engine.Engine

// The music as folders and songs, for a car's screen.
class Catalog(private val context: Context) {
    private class Songs(val title: String, val tracks: List<Track>, val next: String? = null)

    // The songs last shown in each folder; tapping one plays the rest after it.
    private val songs = object : LinkedHashMap<String, Songs>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Songs>) = size > 40
    }

    fun root(): MediaItem = folder(ROOT, context.getString(R.string.app_name))

    suspend fun children(id: String): List<MediaItem> {
        val (kind, rest) = id.substringBefore('/') to id.substringAfter('/', "")
        return when (kind) {
            ROOT -> listOf(
                folder("home", context.getString(R.string.nav_home), icon = R.drawable.ic_home, grid = true),
                folder("liked", context.getString(R.string.nav_liked_songs), icon = R.drawable.ic_heart),
                folder("downloads", context.getString(R.string.settings_downloads), icon = R.drawable.ic_down),
                folder("library", context.getString(R.string.nav_library), icon = R.drawable.ic_library),
            )
            "home" -> Engine.ask<HomePage>("home").shelves.flatMap { s ->
                s.kind.cards.orEmpty().take(10).map { card(it, s.title) } + songs("$id/${s.title}", s.title, s.kind.songs?.tracks.orEmpty().take(8), s.title)
            }
            "library" -> library()
            "saved" -> Engine.ask<List<Card>>("saved_$rest").map { card(it, null) }
            else -> list(id).let { songs(id, it.title, it.tracks, null, it.next) }
        }
    }

    private fun library() = buildList {
        add(folder("history", context.getString(R.string.nav_history)))
        if (!Prefs.signedIn) return@buildList
        add(folder("saved/playlists", context.getString(R.string.nav_playlists), grid = true))
        add(folder("saved/albums", context.getString(R.string.nav_albums), grid = true))
        add(folder("saved/artists", context.getString(R.string.nav_artists), grid = true))
        if (Prefs.podcasts) add(folder("saved/podcasts", context.getString(R.string.nav_podcasts), grid = true))
    }

    private suspend fun list(id: String): Songs {
        val rest = id.substringAfter('/', "")
        return when (id.substringBefore('/')) {
            "liked" -> if (Prefs.signedIn) list("playlist/LM") else Songs(context.getString(R.string.nav_liked_songs), Local.likes.toList())
            "downloads" -> Songs(context.getString(R.string.settings_downloads), Downloads.songs.map { it.track })
            "history" -> Songs(context.getString(R.string.nav_history), if (Prefs.signedIn) Engine.ask<TrackPage>("history").tracks else Local.history.toList())
            "album", "playlist" -> Engine.ask<Collection>(id.substringBefore('/'), "id" to rest).let { Songs(it.title, it.tracks, it.continuation) }
            "artist" -> Engine.ask<ArtistPage>("artist", "id" to rest).let { Songs(it.name, it.top) }
            "search" -> Songs(rest, Engine.ask<TrackPage>("search_tracks", "query" to rest).tracks)
            "home" -> songs[id] ?: Engine.ask<HomePage>("home").shelves.first { it.title == rest }.let { Songs(it.title, it.kind.songs?.tracks.orEmpty()) }
            else -> throw IllegalArgumentException(id)
        }
    }

    suspend fun search(words: String) = list("search/$words").let { songs("search/$words", it.title, it.tracks, null) }

    // What to play for an item of this catalog, or nothing when it isn't one.
    suspend fun play(id: String): Pair<List<MediaItem>, Int>? {
        val parts = id.split('\n')
        if (parts.size != 3) return null
        val (parent, at, song) = parts
        if (parent == ONE) return Engine.ask<Track?>("song", "id" to song)?.let { Playback.adopt(listOf(it)) }
        val from = songs[parent] ?: list(parent)
        val start = at.toInt().takeIf { from.tracks.getOrNull(it)?.id == song } ?: from.tracks.indexOfFirst { it.id == song }
        return if (start < 0) null else Playback.adopt(from.tracks, start, from.title).also { (items, _) -> from.next?.let { Playback.moreOnce(items, it) } }
    }

    // Something to play when only music was asked for: liked songs, the last ones, or Home's.
    suspend fun any(): List<Track> = listOf("liked", "history").firstNotNullOfOrNull { id -> runCatching { list(id).tracks }.getOrNull()?.takeIf { it.isNotEmpty() } }
        ?: Engine.ask<HomePage>("home").shelves.firstNotNullOfOrNull { it.kind.songs?.tracks?.takeIf(List<Track>::isNotEmpty) }.orEmpty()

    private fun songs(parent: String, title: String, tracks: List<Track>, group: String?, next: String? = null): List<MediaItem> {
        val shown = Hidden.list.leaves(tracks).filter { !Prefs.hideExplicit || !it.explicit }
        if (shown.isNotEmpty()) songs[parent] = Songs(title, shown, next)
        return shown.mapIndexed { i, t -> item("$parent\n$i\n${t.id}", t.title, t.artist, picture(t.thumbs), group, true) }
    }

    private fun card(c: Card, group: String?): MediaItem = when (val t = c.target) {
        is Target.Song -> item("$ONE\n0\n${t.track.id}", c.title, c.subtitle, picture(c.thumbs), group, true)
        is Target.Album -> item("album/${t.id}", c.title, c.subtitle, picture(c.thumbs), group, false)
        is Target.Playlist -> item("playlist/${t.id}", c.title, c.subtitle, picture(c.thumbs), group, false)
        is Target.Artist -> item("artist/${t.id}", c.title, c.subtitle, picture(c.thumbs), group, false)
    }

    private fun picture(thumbs: List<Thumb>) = Covers.of(context, thumbs.at(320))

    private fun folder(id: String, title: String, icon: Int = 0, grid: Boolean = false): MediaItem {
        val picture = if (icon == 0) null else Uri.parse("android.resource://${context.packageName}/drawable/${context.resources.getResourceEntryName(icon)}")
        val look = Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, if (grid) MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM else MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
        }
        return item(id, title, null, picture, null, false, look)
    }

    private fun item(id: String, title: String, line: String?, picture: Uri?, group: String?, plays: Boolean, extras: Bundle = Bundle()): MediaItem {
        if (group != null) extras.putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group)
        val meta = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(line)
            .setSubtitle(line)
            .setArtworkUri(picture)
            .setIsPlayable(plays)
            .setIsBrowsable(!plays)
            .setMediaType(if (plays) MediaMetadata.MEDIA_TYPE_MUSIC else MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            .setExtras(extras)
            .build()
        return MediaItem.Builder().setMediaId(id).setMediaMetadata(meta).build()
    }

    companion object {
        const val ROOT = "root"
        private const val ONE = "one"
    }
}
