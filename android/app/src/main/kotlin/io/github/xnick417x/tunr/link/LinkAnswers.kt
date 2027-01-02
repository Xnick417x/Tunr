// From Aeri for Android (GPL-3.0), made to fit Tunr.
package io.github.xnick417x.tunr.link

import io.github.xnick417x.tunr.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlin.math.abs

// The phone's own player, as far as a computer that controls it needs it.
internal interface LinkControls {
    // Android leaves the app its network.
    val up: Boolean

    // changed hears of everything that may make state another; null for no more.
    fun follow(changed: (() -> Unit)?)

    // What it plays now.
    fun state(): LinkState

    // Its queue in the order it plays.
    fun songs(from: Int, most: Int): List<Track>

    // Does what the phone's own button for cmd does.
    fun run(cmd: LinkCmd): String?

    // Plays queue in the place of what there is, as run.
    fun play(queue: LinkQueue): String?

    // What it plays, for the computer to go on with; null for nothing it could play.
    fun hand(): LinkQueue?

    // Pauses, wherever it plays.
    fun pause()
}

// Where the music is, as one computer and the phone have it.
internal interface LinkPlace {
    // The phone shows and controls this computer.
    val there: Boolean

    // It shows and controls another one.
    val elsewhere: Boolean

    // It is on its way from one to the other.
    val moving: Boolean

    // The phone shows its own player again.
    fun toHere()

    // The phone shows this computer.
    fun toThere()

    // The computer shows and controls the phone, or no more.
    fun watched(on: Boolean)
}

// The phone as one computer's to show and control.
internal class LinkAnswers(
    private val now: () -> Long,
    // The phone's player, while there is one.
    private val controls: () -> LinkControls?,
    private val place: LinkPlace,
    private val rest: suspend (Long) -> Unit = { delay(it) },
    private val out: (JsonObject) -> Unit,
) {
    private val news = Channel<Unit>(Channel.CONFLATED)
    private val watched = MutableStateFlow(false)

    // What the computer was last told, and when.
    private var said = LinkState()
    private var saidAt = 0L

    // It is to be told, changed or not.
    private var due = true

    // The computer's last number that was dealt with.
    private var done = 0L
    private var queueWanted = false

    // Whether it is to play after the last Play or Pause, and how long that may take to show.
    private var expected: Boolean? = null
    private var expectedUntil = 0L

    // What plays may be something else now.
    fun changed() {
        news.trySend(Unit)
    }

    suspend fun run() = coroutineScope {
        launch {
            watched.collectLatest { on ->
                while (on) {
                    rest(TICK_MS)
                    tick()
                }
            }
        }
        changed()
        for (n in news) {
            look()
            tellQueue()
            rest(EVERY_MS)
            if (expected != null) changed()
        }
    }

    // What the phone plays; null while that is not this computer's to know.
    private fun state(): LinkState? = when {
        place.there || place.moving -> null
        place.elsewhere -> LinkState()
        else -> controls()?.state() ?: LinkState()
    }

    // Tells the computer what plays, unless it knows.
    fun look() {
        val s = state()
        if (s == null) {
            due = true
            return
        }
        val at = now()
        if (expected != null) {
            if ((s.playing || s.loading) != expected && at < expectedUntil) return
            expected = null
        }
        if (due || !knows(s, at)) tell(s, at)
    }

    // Whether s is what the computer comes to by itself, counting on from what it was told.
    private fun knows(s: LinkState, at: Long): Boolean =
        s.copy(pos = said.pos, cmd = said.cmd) == said && abs(LinkView(said, at = saidAt).positionAt(at) - s.pos) <= OFF_MS

    private fun tell(s: LinkState, at: Long) {
        said = s.copy(cmd = done)
        saidAt = at
        due = false
        out(LinkWire.state(said))
    }

    // The music is here now.
    fun arrived() {
        expected = null
        tell(controls()?.state() ?: LinkState(), now())
    }

    // Where the song is, while the computer shows it.
    fun tick() {
        // The service may have left the foreground.
        place.watched(true)
        val s = state()?.takeIf { it.playing && !it.loading } ?: return
        if (!due && s.track?.id == said.track?.id) {
            said = said.copy(pos = s.pos)
            saidAt = now()
            out(LinkWire.tick(s.pos))
        }
    }

    private suspend fun tellQueue() {
        if (!queueWanted) return
        // Asked for as the music gets here, it is told once it has.
        val s = state() ?: return
        queueWanted = false
        val first = (s.index - LinkWire.BEFORE).coerceAtLeast(0)
        val songs = controls()?.songs(first, s.index - first + 1 + LinkWire.AFTER).orEmpty()
        out(withContext(Dispatchers.Default) { LinkWire.queue(s.queue, first, songs) })
    }

    // Does what the computer asks.
    fun hear(m: LinkIn.Ask) {
        when (m) {
            is LinkIn.Watch -> {
                // It was there, and is wanted here now.
                if (m.on && place.there && !place.moving) place.toHere()
                watched.value = m.on
                place.watched(m.on)
            }
            LinkIn.AskQueue -> queueWanted = true
            is LinkIn.Cmd -> if (m.cmd == LinkCmd.Moved) moved(m.n) else answer(m.n, run(m.cmd))
            is LinkIn.Take -> take(m.n)
            is LinkIn.Play -> answer(m.n, play(m.queue))
            is LinkIn.Bad -> answer(m.n, BAD)
        }
        changed()
    }

    private fun answer(n: Long, why: String?) {
        out(if (why == null) LinkWire.ok(n) else LinkWire.no(n, why))
        dealtWith(n)
    }

    private fun dealtWith(n: Long) {
        done = maxOf(done, n)
        due = true
    }

    private fun run(cmd: LinkCmd): String? {
        // Nothing here is to start while the phone shows a computer, nor to get between a move.
        if (place.there || place.elsewhere || place.moving) return AWAY
        val c = controls() ?: return AWAY
        val why = c.run(cmd)
        if (why == null && (cmd == LinkCmd.Play || cmd == LinkCmd.Pause)) {
            expected = cmd == LinkCmd.Play
            expectedUntil = now() + SHOWS_MS
        }
        return why
    }

    private fun play(queue: LinkQueue): String? {
        val c = controls()
        if (c == null || place.moving) return AWAY
        val why = c.play(queue)
        if (why == null && (place.there || place.elsewhere)) place.toHere()
        return why
    }

    private fun take(n: Long) {
        val c = controls()
        if (c == null || place.there || place.elsewhere || place.moving) return answer(n, AWAY)
        val m = c.hand()?.let { LinkWire.answer(n, it) } ?: return answer(n, EMPTY)
        // It plays on here until the computer has it.
        out(m)
        dealtWith(n)
    }

    // The music plays on the computer now.
    private fun moved(n: Long) {
        val c = controls()
        answer(n, null)
        c?.pause()
        place.toThere()
    }

    companion object {
        // Why something is not done.
        const val EMPTY = "empty"
        const val MOVED = "moved"
        const val BAD = "bad"
        const val AWAY = "away"

        // What plays is said this often at most.
        private const val EVERY_MS = 100L
        private const val TICK_MS = 10_000L

        // Off by less than this, the computer counts right.
        private const val OFF_MS = 1_000L
        private const val SHOWS_MS = 400L
    }
}
