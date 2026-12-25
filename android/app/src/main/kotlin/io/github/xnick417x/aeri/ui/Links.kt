package io.github.xnick417x.aeri.ui

import io.github.xnick417x.aeri.App
import io.github.xnick417x.aeri.data.Collection
import io.github.xnick417x.aeri.data.Target
import io.github.xnick417x.aeri.data.Track
import io.github.xnick417x.aeri.R
import io.github.xnick417x.aeri.engine.Engine
import io.github.xnick417x.aeri.play.Playback
import kotlinx.serialization.Serializable

@Serializable
private data class Opened(val target: Target? = null, val song: String? = null, val list: String? = null, val start: Int? = null)

// A YouTube Music address, tapped, shared or pasted.
fun openLink(url: String) {
    act {
        val found = Engine.ask<Opened?>("link", "url" to url)
        val song = found?.song?.let { Engine.ask<Track?>("song", "id" to it) }
        when {
            found?.target != null -> Nav.open(found.target)
            song != null -> {
                val list = found.list?.takeIf { !it.startsWith("RD") }?.let { runCatching { Engine.ask<Collection>("playlist", "id" to it) }.getOrNull() }
                val at = list?.tracks?.indexOfFirst { it.id == song.id } ?: -1
                if (list != null && at >= 0) Playback.playAll(list, at) else Playback.playSong(song)
                found.start?.let { Playback.seek(it * 1000L) }
                Nav.player = true
            }
            else -> Toasts.show(App.text(R.string.link_not_found))
        }
    }
}
