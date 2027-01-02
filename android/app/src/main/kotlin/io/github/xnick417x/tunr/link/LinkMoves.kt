// From Aeri for Android (GPL-3.0), made to fit Tunr.
package io.github.xnick417x.tunr.link

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

// The phone's own player, as far as moving the music to a computer and back needs it.
internal interface LinkHost {
    // Play is on, whether or not the song has loaded.
    val playing: Boolean

    // The song has loaded.
    val ready: Boolean

    // The song can be heard.
    val sounding: Boolean

    // It stopped on an error.
    val failed: Boolean
    val songId: String?
    val positionMs: Long

    // Music may start here without anyone touching the phone.
    val free: Boolean

    // Explicit songs are not to play here.
    val hideExplicit: Boolean

    // What is queued and where it is, or null for nothing.
    fun queue(): LinkQueue?

    // Puts queue in the place of what there is, and plays it if play.
    fun load(queue: LinkQueue, play: Boolean)

    // at in the song is loaded, with enough after it to play on.
    fun has(at: Long): Boolean

    // Goes to at in the song, which may have to load again for it.
    fun seek(at: Long)

    // Plays what is loaded, from at in the song when given.
    fun start(at: Long?)

    // Pauses, wherever it plays.
    fun pause()
}

// How moving the music went.
internal enum class MoveEnd {
    Done,

    // It could not play there.
    Failed,

    // The computer is in a jam, which has a queue of its own.
    Jam,

    // The computer asked for it, and it can't be now.
    Stays,
}

// Moving the music between the phone and a computer.
internal class LinkMoves(
    private val now: () -> Long,
    private val waitMs: Long = LinkHandover.WAIT_MS,
    private val startMs: Long = START_MS,
    private val rest: suspend (Long) -> Unit = { delay(it) },
) {
    private class Owed(val remote: LinkRemote, val n: Long, val songs: Set<String>, val until: Long, val moved: Boolean)

    private var owed: Owed? = null

    // The music is to play here.
    private fun stop(remote: LinkRemote, queue: LinkQueue, moved: Boolean) {
        val n = tell(remote, moved)
        owed = Owed(remote, n, queue.items.mapTo(HashSet()) { it.id }, now() + OWED_MS, moved)
    }

    // Has the computer stop, and with moved show the phone as the place the music is now.
    private fun tell(remote: LinkRemote, moved: Boolean): Long = if (moved) remote.moved() else remote.ask(LinkCmd.Pause)

    // A computer said through remote what it plays.
    fun heard(remote: LinkRemote, state: LinkState) {
        val o = owed ?: return
        if (o.remote.computer != remote.computer) return
        if (o.remote === remote) {
            if (state.cmd >= o.n) owed = null
            return
        }
        owed = null
        // Silent there, one that shows where the music is still has to hear that it is here.
        val plays = state.playing || state.loading || (o.moved && remote.controls)
        if (now() < o.until && plays && state.track?.id in o.songs) tell(remote, o.moved)
    }

    // Whether computer is wanted back, to be told to stop.
    fun waitsFor(computer: String): Boolean = owed?.let { it.remote.computer == computer && now() < it.until } ?: false

    // Nothing is owed by a computer the music moves to or from anew.
    private fun anew(remote: LinkRemote) {
        if (owed?.remote?.computer == remote.computer) owed = null
    }

    // Plays what host has on the computer, from where it is.
    suspend fun toComputer(host: LinkHost, remote: LinkRemote): MoveEnd {
        anew(remote)
        val mine = host.queue() ?: return MoveEnd.Failed
        val end = give(mine, remote)
        // It may still start later, or have started when the connection went, with the phone playing on.
        if (mine.playing && (end == null || (end == MoveEnd.Failed && remote.over))) stop(remote, mine, moved = false)
        if (end != MoveEnd.Done) return end ?: MoveEnd.Failed
        if (!mine.playing) return end.also { host.pause() }
        val here = host.positionMs
        val same = host.songId == mine.items[mine.index].id
        host.pause()
        // It started late: once more to where the phone got.
        val there = remote.view.playing?.positionAt(now())
        if (same && there != null) LinkHandover.catchUp(here, there)?.let { remote.ask(LinkCmd.Seek(it)) }
        return end
    }

    // Has the computer play queue.
    suspend fun give(queue: LinkQueue, remote: LinkRemote): MoveEnd? {
        val n = remote.next()
        // Null for a song that is only on the phone.
        val message = LinkWire.give(n, queue) ?: return MoveEnd.Failed
        val id = queue.items[queue.index].id
        return remote.answer(waitMs, message) { m ->
            when {
                m is LinkIn.No && (m.n == null || m.n == n) -> refused(m)
                m is LinkIn.State && LinkHandover.arrived(m.state, n, id, queue.playing) -> MoveEnd.Done
                else -> null
            }
        }
    }

    // Plays what the computer has on host, from where it is.
    suspend fun toPhone(host: LinkHost, remote: LinkRemote, hideExplicit: Boolean): MoveEnd {
        anew(remote)
        val n = remote.next()
        val answer = remote.answer<Any>(waitMs, LinkWire.take(n)) { m ->
            when {
                m is LinkIn.No && (m.n == null || m.n == n) -> refused(m)
                m is LinkIn.Give && m.re == n -> m.queue
                else -> null
            }
        }
        if (answer is MoveEnd) return answer
        val theirs = answer as? LinkQueue ?: return MoveEnd.Failed
        val queue = theirs.allowed(hideExplicit) ?: return MoveEnd.Failed
        val before = host.queue()
        val song = queue.items[queue.index].id
        host.load(queue, false)
        val started = when {
            // Paused there, it is paused here: nothing to wait for.
            !theirs.playing -> true
            else -> starts(host, remote, theirs, song)
        }
        if (!started) {
            // The computer never stopped. What was here comes back, for later.
            if (before != null) host.load(before, false) else host.pause()
            return MoveEnd.Failed
        }
        // Paused there already, one that shows where the music is hears that it is here.
        if (theirs.playing || remote.controls) stop(remote, theirs, moved = true)
        return MoveEnd.Done
    }

    // The phone was picked on the computer (LinkIn.Come).
    suspend fun come(host: LinkHost, remote: LinkRemote): MoveEnd {
        val end = if (host.free) toPhone(host, remote, host.hideExplicit) else MoveEnd.Stays
        if (end != MoveEnd.Done) remote.stay()
        return end
    }

    private suspend fun starts(host: LinkHost, remote: LinkRemote, theirs: LinkQueue, song: String): Boolean = withTimeoutOrNull(startMs) {
        host.start(meets(host, remote, theirs, song)?.takeIf { it != host.positionMs })
        while (!host.sounding && !host.failed && host.songId == song) rest(POLL_MS)
        host.sounding && host.songId == song
    } ?: false

    // Waits until the phone can go on where the computer is.
    private suspend fun meets(host: LinkHost, remote: LinkRemote, theirs: LinkQueue, song: String): Long? {
        val from = now()
        var asked = from
        var ready: Long? = null
        var tries = 0
        while (true) {
            while (!host.ready && !host.failed) rest(POLL_MS)
            val loaded = ready ?: now().also { ready = it }
            val there = told(remote, song) ?: return theirs.pos
            val at = there.positionAt(now() + JUMP_MS)
            if (!there.state.playing || there.state.loading) return at
            val lead = (loaded - asked + MARGIN_MS).coerceAtMost(MOST_MS)
            // Refused, it loads once more as it is played, and is heard as soon as it can be.
            if (host.failed) return ahead(remote, song, lead) ?: at
            val early = ((host.positionMs - at) / there.state.speed).toLong()
            if (early in -NEAR_MS..0) return null
            if (early in 1..MOST_MS) {
                rest(early.coerceAtMost(POLL_MS))
                continue
            }
            val to = if (there.state.dur > 0) at.coerceAtMost(there.state.dur - END_MS) else at
            if (host.has(to)) return to
            // More of it comes in all the time, and mostly faster than it plays.
            if (to > host.positionMs && now() - loaded < SOON_MS) {
                rest(POLL_MS)
                continue
            }
            val next = ahead(remote, song, lead)
            // Behind, what it has is still sooner heard than what it would have to load.
            if (++tries > TRIES || next == null || now() - from + lead > startMs) return at.takeIf { early > 0 }
            asked = now()
            ready = null
            host.seek(next)
        }
    }

    // Where the computer will be in song in ms, or null when that is not known or too close to its end.
    private fun ahead(remote: LinkRemote, song: String, ms: Long): Long? {
        val there = told(remote, song) ?: return null
        return there.positionAt(now() + ms).takeIf { there.state.dur == 0L || it < there.state.dur - END_MS }
    }

    // What the computer said of song, while that is the one there.
    private fun told(remote: LinkRemote, song: String): LinkView? = remote.view.playing?.takeIf { it.state.track?.id == song }

    private fun refused(m: LinkIn.No): MoveEnd = if (m.code == JAM) MoveEnd.Jam else MoveEnd.Failed

    companion object {
        // Why a computer in a jam turns something down.
        const val JAM = "jam"

        // How long a song may take to start on the phone.
        private const val START_MS = 15_000L
        private const val POLL_MS = 20L

        // From a jump inside what is loaded until it is heard, about.
        const val JUMP_MS = 80L

        // How much further ahead of the computer the phone loads a song than the last time took, and how far at most.
        private const val MARGIN_MS = 250L
        private const val MOST_MS = 5_000L

        // How long a song that has loaded may take to have the computer's place as well.
        private const val SOON_MS = 300L

        // This late is on time.
        private const val NEAR_MS = 150L

        // How often it loads a place further on before it starts late.
        private const val TRIES = 3

        // A song with less than this left could be over before it is seen to have started.
        private const val END_MS = 1_000L

        // How long a computer that is gone may be before what it plays counts as begun there anew.
        private const val OWED_MS = 5 * 60_000L
    }
}
