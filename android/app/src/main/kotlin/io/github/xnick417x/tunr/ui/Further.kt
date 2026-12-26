package io.github.xnick417x.tunr.ui

import androidx.compose.runtime.mutableStateMapOf
import io.github.xnick417x.tunr.data.Card
import io.github.xnick417x.tunr.data.Collection
import io.github.xnick417x.tunr.data.RadioPage
import io.github.xnick417x.tunr.data.Shelf
import io.github.xnick417x.tunr.data.Target
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.play.Unwanted

// What Show more has added to the rows, kept while the app runs.
object Further {
    private val songs = mutableStateMapOf<String, List<Track>>()
    private val cards = mutableStateMapOf<String, List<Card>>()

    private fun name(s: Shelf) = s.title + "/" + (s.kind.songs?.tracks?.firstOrNull()?.let(Unwanted::key) ?: s.kind.cards?.firstOrNull()?.let(Unwanted::key))

    fun songs(s: Shelf) = songs[name(s)].orEmpty()

    fun cards(s: Shelf) = cards[name(s)].orEmpty()

    // Songs like the last one of the row.
    suspend fun addSongs(s: Shelf, shown: List<Track>): Boolean {
        val have = shown.mapTo(HashSet()) { it.id }
        val new = Engine.ask<RadioPage>("radio", "id" to shown.last().id).tracks.shown().filter { have.add(it.id) }
        if (new.isNotEmpty()) songs[name(s)] = songs(s) + new
        return new.isNotEmpty()
    }

    fun can(c: Card) = when (val t = c.target) {
        is Target.Song, is Target.Album -> true
        is Target.Playlist -> !t.id.startsWith("MPSP")
        is Target.Artist -> false
    }

    // Playlists and albums that go with the last one of the row, or the one before it.
    suspend fun addCards(s: Shelf, shown: List<Card>): Boolean {
        val have = shown.mapTo(HashSet()) { Unwanted.key(it) }
        for (c in shown.filter(::can).takeLast(2).reversed()) {
            val song = when (val t = c.target) {
                is Target.Song -> t.track.id
                is Target.Album -> Engine.ask<Collection>("album", "id" to t.id).tracks.firstOrNull()?.id
                is Target.Playlist -> Engine.ask<Collection>("playlist", "id" to t.id).tracks.lastOrNull()?.id
                is Target.Artist -> null
            } ?: continue
            val new = Engine.ask<List<Shelf>>("related", "id" to song).flatMap { it.kind.cards.orEmpty() }.filter { can(it) && have.add(Unwanted.key(it)) }
            if (new.isEmpty()) continue
            cards[name(s)] = cards(s) + new
            return true
        }
        return false
    }
}
