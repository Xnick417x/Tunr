package io.github.xnick417x.tunr.play

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.media3.common.Player
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Collection
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.RadioPage
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.TrackPage
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.link.Computers
import io.github.xnick417x.tunr.link.LinkCmd
import io.github.xnick417x.tunr.link.LinkQueue
import io.github.xnick417x.tunr.link.LinkQueueView
import io.github.xnick417x.tunr.link.LinkRepeat
import io.github.xnick417x.tunr.link.LinkState
import io.github.xnick417x.tunr.link.LinkTrack
import io.github.xnick417x.tunr.link.LinkWire
import io.github.xnick417x.tunr.ui.Nav
import io.github.xnick417x.tunr.ui.Toasts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.random.Random

// A computer's queue as rows of the app, and which of them plays. "order" is a row's place there.
internal fun rowsOf(q: LinkQueueView?, s: LinkState?): Pair<List<Entry>, Int> {
    val t = s?.track ?: return emptyList<Entry>() to 0
    val items = q?.items.orEmpty()
    // The queue comes a moment after the song, so the song may not be where it will be, or in it at all.
    val at = items.indices.filter { items[it].second.id == t.id }.minByOrNull { abs(items[it].first - s.index) }
    val times = HashMap<String, Int>()
    return (if (at == null) listOf(s.index to t) else items).map { (i, x) ->
        val n = (times[x.id] ?: 0) + 1
        times[x.id] = n
        Entry(x, keyOf(x.id, n), i)
    } to (at ?: 0)
}

// The same for a song wherever it moves, and never one of the phone's own, which count up from 0.
private fun keyOf(id: String, n: Int): Long {
    var h = -3750763034362895579L
    for (c in "$id $n") h = (h xor c.code.toLong()) * 1099511628211L
    return h or Long.MIN_VALUE
}

// What goes to a computer to play all from first on, which comes first when they're mixed.
internal fun handed(all: List<Track>, first: Track, mix: ((List<Track>, List<Track>) -> List<Track>)?, pos: Long, repeat: LinkRepeat, title: String): LinkQueue? {
    val list = all.filter { LinkTrack.isVideo(it.id) }
    val at = list.indexOfFirst { it === first }.takeIf { it >= 0 } ?: return null
    if (mix == null) return LinkQueue(list, at, pos, true, repeat, title = title.ifEmpty { null })
    return LinkQueue(listOf(first) + mix(list.filterIndexed { i, _ -> i != at }, listOf(first)), 0, pos, true, repeat, list.map { it.id }, title.ifEmpty { null })
}

// What the screens show and control: the phone's own player, or in its place the computer picked in "Play on".
object Now {
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val away get() = Computers.picked != null
    val computer get() = Computers.all.firstOrNull { it.id == Computers.picked }
    private val view get() = Computers.view(Computers.picked)?.playing
    internal val there get() = view?.state
    private val reached get() = Computers.picked?.let(Computers::on) == true

    private val rows by derivedStateOf { Computers.view(Computers.picked).let { rowsOf(it?.queue, it?.playing?.state) } }
    private var at by mutableLongStateOf(0L)

    // What a computer is to play is still being looked up, and where in the song it's to start.
    private var asking: Job? = null
    private var start = 0L

    val queue get() = if (away) rows.first else Playback.queue
    val index get() = if (away) rows.second else Playback.index
    val entry get() = queue.getOrNull(index)
    val track get() = entry?.track
    val playing get() = if (away) reached && there?.let { it.playing && !it.loading } == true else Playback.playing
    val loading get() = if (away) there?.loading == true else Playback.loading
    val position get() = if (away) at else Playback.position
    val duration get() = if (away) there?.dur?.takeIf { it > 0 } ?: track?.duration?.times(1000L) ?: 0 else Playback.duration

    // Where the song is at this very moment.
    val place get() = if (away) view?.positionAt(SystemClock.elapsedRealtime()) ?: 0 else Playback.place
    val speed get() = if (away) there?.speed ?: 1f else Playback.exo.playbackParameters.speed
    val live get() = !away && Playback.live
    val from get() = if (away) "" else Playback.from
    val origin get() = if (away) "" else Playback.origin
    val problem get() = if (away) null else Playback.problem
    val chips get() = if (away) emptyList() else Playback.chips
    val shuffle get() = if (away) there?.shuffle == true else Prefs.shuffle
    val smart get() = !away && Prefs.smart
    val repeat get() = if (away) there?.repeat?.mode ?: Player.REPEAT_MODE_OFF else Prefs.repeat

    fun liked(t: Track) = if (away && t.id == track?.id) there?.liked == true else Likes.liked(t)
    fun disliked(t: Track) = if (away && t.id == track?.id) there?.disliked == true else Likes.of(t) == "dislike"

    fun init(context: Context) {
        app = context.applicationContext
        scope.launch {
            snapshotFlow { view }.collectLatest {
                while (it != null) {
                    at = it.positionAt(SystemClock.elapsedRealtime())
                    if (!it.state.playing || it.state.loading) return@collectLatest
                    delay(250)
                }
            }
        }
        // The phone's own player asks for the lyrics of its songs itself.
        scope.launch { snapshotFlow { away to track?.id }.distinctUntilChanged().drop(1).collect { Lyric.load(track) } }
        scope.launch {
            snapshotFlow { Computers.picked }.collect {
                asking?.cancel()
                start = 0
            }
        }
    }

    private fun tell(cmd: LinkCmd) {
        Computers.picked?.let { Computers.ask(it, cmd) }
    }

    private fun look(run: suspend () -> Unit) {
        asking?.cancel()
        start = 0
        asking = scope.launch {
            try {
                run()
            } catch (e: EngineError) {
                Toasts.show(e)
            }
        }
    }

    // Without a "first", from the first song that isn't hidden, or from any when they're mixed.
    private fun send(tracks: List<Track>, first: Int?, title: String, mix: Boolean = false) {
        val open = if (first != null) tracks.getOrNull(first) else Playback.allowed(tracks).let { if (mix) it.randomOrNull() else it.firstOrNull() } ?: tracks.firstOrNull()
        val list = Playback.allowed(tracks, open ?: return)
        val order = if (mix || shuffle) { rest: List<Track>, before: List<Track> -> if (Prefs.randomShuffle) rest.shuffled() else spread(rest, before, Random.Default) { it } } else null
        val pos = start
        start = 0
        Computers.give(handed(list, open, order, pos, there?.repeat ?: LinkRepeat.Off, title) ?: return Toasts.show(app.getString(R.string.tv_failed, computer?.name.orEmpty())))
    }

    fun play(tracks: List<Track>, start: Int? = null, from: String = "", shuffle: Boolean = false, radio: Boolean = false, origin: String = "") {
        if (!away) return Playback.play(tracks, start, from, shuffle, radio, origin)
        asking?.cancel()
        this.start = 0
        send(tracks, start, from, shuffle)
    }

    fun reopen(t: Track): Boolean {
        if (!away) return Playback.reopen(t)
        if (track?.id != t.id) return false
        Nav.player = true
        if (!playing && !loading) toggle()
        return true
    }

    // A computer gets the queue in one piece, so what comes after the song is looked up first.
    private suspend fun similar(t: Track): List<Track> = withTimeoutOrNull(5_000) {
        try {
            Playback.allowed(Engine.ask<RadioPage>("radio", "id" to t.id).tracks).filter { it.id != t.id }
        } catch (e: EngineError) {
            Log.w("Tunr", "no similar songs for the computer", e)
            null
        }
    }.orEmpty()

    fun playSong(t: Track, from: String = "", origin: String = "") {
        if (!away) return Playback.playSong(t, from, origin)
        if (reopen(t)) return
        look { send(listOf(t) + if (Prefs.autoplay && !t.episode) similar(t) else emptyList(), 0, from) }
    }

    fun startRadio(t: Track) {
        if (!away) return Playback.startRadio(t)
        look {
            val more = similar(t)
            // The song that's on goes on from where it is.
            if (track?.id == t.id && start == 0L) start = place
            send(listOf(t) + more, 0, app.getString(R.string.ui_radio))
        }
    }

    fun playMix(mix: String, title: String, origin: String = "") {
        if (!away) return Playback.playMix(mix, title, origin)
        look { send(Engine.ask<RadioPage>("radio", "id" to "", "mix" to mix).tracks, null, title) }
    }

    fun playAll(c: Collection, start: Int? = null, shuffle: Boolean = false) {
        if (!away) return Playback.playAll(c, start, shuffle)
        look {
            val all = c.tracks.toMutableList()
            var next = c.continuation
            withTimeoutOrNull(5_000) {
                try {
                    while (next != null && all.size - (start ?: 0) <= LinkWire.AFTER) {
                        val p = Engine.ask<TrackPage>("playlist_more", "continuation" to next!!)
                        all += p.tracks
                        next = p.continuation
                    }
                } catch (e: EngineError) {
                    Log.w("Tunr", "the rest of the playlist didn't load", e)
                }
            }
            send(all, start, c.title, shuffle)
        }
    }

    fun playNext(tracks: List<Track>) = if (away) add(tracks, true) else Playback.playNext(tracks)

    fun enqueue(tracks: List<Track>) = if (away) add(tracks, false) else Playback.enqueue(tracks)

    private fun add(tracks: List<Track>, next: Boolean) {
        if (track == null) return play(tracks)
        val list = Playback.allowed(tracks, tracks.singleOrNull()).filter { LinkTrack.isVideo(it.id) }
        // Each goes in right after the song, so the last one goes first.
        for (t in if (next) list.asReversed() else list) tell(LinkCmd.Add(t, next))
    }

    fun remove(key: Long) {
        if (!away) return Playback.remove(key)
        val e = queue.firstOrNull { it.key == key } ?: return
        tell(if (key == entry?.key) LinkCmd.Next else LinkCmd.Remove(e.order, e.track.id))
    }

    fun putBack(e: Entry, at: Int) {
        if (!away) return Playback.putBack(e, at)
        val i = there?.index ?: return
        tell(LinkCmd.Add(e.track, true))
        if (e.order != i + 1) tell(LinkCmd.Move(i + 1, e.order, e.track.id))
    }

    fun move(key: Long, to: Int) {
        if (!away) return Playback.move(key, to)
        val e = queue.firstOrNull { it.key == key } ?: return
        val end = queue.getOrNull(to) ?: return
        if (e.order != end.order) tell(LinkCmd.Move(e.order, end.order, e.track.id))
    }

    fun jump(i: Int) {
        if (!away) return Playback.jump(i)
        queue.getOrNull(i)?.let { tell(LinkCmd.Jump(it.order, it.track.id)) }
    }

    fun toggle() {
        if (!away) return Playback.toggle()
        tell(if (playing || loading) LinkCmd.Pause else LinkCmd.Play)
    }

    fun seek(ms: Long) {
        if (!away) return Playback.seek(ms)
        // Meant for the song that is still being looked up.
        if (asking?.isActive == true) start = ms else tell(LinkCmd.Seek(ms.coerceAtLeast(0)))
    }

    fun skip(ms: Long) = if (away) seek((place + ms).coerceIn(0, duration.coerceAtLeast(1) - 1)) else Playback.skip(ms)

    fun next() = if (away) tell(LinkCmd.Next) else Playback.next()

    fun previous() = if (away) tell(LinkCmd.Prev) else Playback.previous()

    fun toggleShuffle() = if (away) tell(LinkCmd.Shuffle) else Playback.toggleShuffle()

    fun cycleShuffle() = if (away) tell(LinkCmd.Shuffle) else Playback.cycleShuffle()

    fun cycleRepeat() {
        if (!away) return Playback.cycleRepeat()
        tell(LinkCmd.Repeat(when (there?.repeat) {
            LinkRepeat.All -> LinkRepeat.One
            LinkRepeat.One -> LinkRepeat.Off
            else -> LinkRepeat.All
        }))
    }

    fun like() {
        if (!away) return Playback.like()
        there?.takeIf { it.track != null }?.let { tell(LinkCmd.Like(!it.liked)) }
    }

    fun dislike(t: Track) {
        if (away) tell(LinkCmd.Dislike(!disliked(t))) else Likes.rate(t, if (disliked(t)) "none" else "dislike")
    }
}
