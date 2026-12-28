package io.github.xnick417x.tunr.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable

// An artist can have several ids: the channel, and the one that songs name.
@Serializable
data class HiddenArtist(val name: String, val ids: Set<String>)

// By id, never by name, so another artist of the same name stays.
@Serializable
data class HiddenList(val songs: List<Track> = emptyList(), val artists: List<HiddenArtist> = emptyList()) {
    fun song(id: String) = songs.any { it.id == id }

    fun artist(id: String?) = id != null && artists.any { id in it.ids }

    fun hides(t: Track) = (songs.isNotEmpty() && song(t.id)) || (artists.isNotEmpty() && t.artists.any { artist(it.id) })

    fun with(t: Track) = copy(songs = listOf(t) + songs.filterNot { it.id == t.id })

    fun without(t: Track) = copy(songs = songs.filterNot { it.id == t.id })

    fun with(a: HiddenArtist): HiddenList {
        val (same, others) = artists.partition { old -> old.ids.any { it in a.ids } }
        return copy(artists = listOf(a.copy(ids = a.ids + same.flatMap { it.ids })) + others)
    }

    fun without(a: HiddenArtist) = copy(artists = artists.filterNot { old -> old.ids.any { it in a.ids } })

    // Whether a list shows this song. One with nothing else, such as a hidden artist's album, is shown whole.
    fun shows(tracks: List<Track>): (Track) -> Boolean = if (tracks.all(::hides)) { _ -> true } else { t -> !hides(t) }

    // What of "tracks" plays. A song or list of a hidden artist that was picked itself plays all the same.
    fun leaves(tracks: List<Track>, picked: Track? = null): List<Track> {
        val own = picked?.artists.orEmpty().mapNotNull { it.id }.filter(::artist)
        return tracks.filter { t -> t === picked || (!song(t.id) && t.artists.none { artist(it.id) && it.id !in own }) }
    }
}

object Hidden {
    var list by mutableStateOf(HiddenList())
        private set

    fun init() {
        list = Local.loadHidden() ?: HiddenList()
    }

    fun set(to: HiddenList) {
        list = to
        Local.saveHidden(to)
    }

    fun hides(t: Track) = list.hides(t)

    fun hides(c: Card) = when (val t = c.target) {
        is Target.Song -> list.hides(t.track)
        is Target.Artist -> list.artist(t.id)
        else -> false
    }
}
