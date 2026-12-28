package io.github.xnick417x.tunr.play

import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Card
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Target
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.ui.Toasts
import io.github.xnick417x.tunr.ui.act
import io.github.xnick417x.tunr.ui.ui
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// What the account isn't interested in. YouTube Music offers it on what it recommends.
object Unwanted {
    private val offered = mutableStateListOf<String>()
    private val gone = mutableStateListOf<String>()

    fun offers(keys: List<String>) {
        offered.clear()
        offered += keys
    }

    fun key(t: Track) = "v:${t.id}"

    fun key(c: Card) = when (val t = c.target) {
        is Target.Song -> key(t.track)
        is Target.Album -> "b:${t.id}"
        is Target.Playlist -> "p:${t.id}"
        is Target.Artist -> "a:${t.id}"
    }

    fun can(key: String) = Prefs.signedIn && key in offered

    // Greyed out where it was recommended, until the page is loaded again.
    fun grey(key: String) = key in gone

    fun card(c: Card) = say(key(c)) { }

    // A song of the queue leaves it. Without YouTube Music's own offer it's a dislike.
    fun song(t: Track, queued: Long?) {
        val key = key(t)
        val at = Playback.queue.indexOfFirst { it.key == queued }
        val entry = Playback.queue.getOrNull(at)
        if (entry != null && Playback.queue.size > 1) Playback.remove(entry.key)
        val back = { if (entry != null) Playback.putBack(entry, at) }
        if (can(key)) return say(key, back)
        val before = Likes.of(t)
        Likes.rate(t, "dislike")
        told {
            Likes.rate(t, if (before == "dislike") "none" else before)
            back()
        }
    }

    private fun say(key: String, back: () -> Unit) {
        gone += key
        act {
            try {
                Engine.call("unwanted", "key" to key)
            } catch (e: EngineError) {
                gone -= key
                back()
                throw e
            }
            told {
                undo(key)
                back()
            }
        }
    }

    // What hiding a song has told YouTube Music, which only takes it for what it recommended.
    private val told = HashMap<String, Job>()

    fun hidden(t: Track) {
        val key = key(t)
        if (!can(key) || grey(key)) return
        gone += key
        told[key] = ui.launch {
            try {
                Engine.call("unwanted", "key" to key)
                Log.i("Tunr", "$key: hidden, and not interested")
            } catch (e: EngineError) {
                // It's hidden all the same.
                gone -= key
                told -= key
                Log.w("Tunr", "$key: hidden, but YouTube Music wasn't told", e)
            }
        }
    }

    fun unhidden(t: Track) {
        val key = key(t)
        val before = told.remove(key) ?: return
        ui.launch {
            before.join()
            if (grey(key)) undo(key)
            Log.i("Tunr", "$key: shown again, and wanted")
        }
    }

    fun undo(key: String) {
        gone -= key
        act { Engine.call("unwanted", "key" to key, "undo" to true) }
    }

    private fun told(undo: () -> Unit) = Toasts.show(App.text(R.string.not_interested_done), App.text(R.string.undo), undo)
}
