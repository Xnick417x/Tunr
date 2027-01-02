// From Aeri for Android (GPL-3.0), made to fit Tunr.
package io.github.xnick417x.tunr.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlin.math.abs

// What a computer plays, as the phone shows it.
data class RemoteView(
    // Null until the computer has said something.
    val playing: LinkView? = null,
    // Its queue, once it was asked for.
    val queue: LinkQueueView? = null,
    // Counts up when the place in the song jumps.
    val jumps: Int = 0,
) {
    // The same, standing still where it is at now.
    fun held(now: Long): RemoteView = playing?.let { v ->
        copy(playing = LinkView(v.said.copy(pos = v.positionAt(now), playing = false, loading = v.state.playing || v.state.loading), at = now))
    } ?: this
}

// The remote control of one connected computer.
internal class LinkRemote(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    // Where RemoteView.jumps starts.
    jumps: Int = 0,
    private val out: (JsonObject) -> Unit,
    // The computer's id.
    val computer: String = "",
    // The computer shows and controls what plays here, too.
    val controls: Boolean = false,
    // The phone is the place again, and the computer is told what it plays.
    private val here: () -> Unit = {},
    private val changed: (RemoteView) -> Unit,
) {
    private var n = 0L

    // The connection is gone.
    var over = false
        private set

    var view = RemoteView(jumps = jumps)
        private set(v) {
            if (over || field == v) return
            field = v
            changed(v)
        }

    // Whether the queue is of use.
    var wantsQueue = false
        set(v) {
            field = v
            if (v) askQueue()
        }

    // The number of the queue that was asked for and has not come yet.
    private var asked: Long? = null

    // The queue shown is what a command will make of it.
    private var guessed = false

    private val heard = MutableSharedFlow<LinkIn>(extraBufferCapacity = 64)
    private var settling: Job? = null

    // What a slider asks for many times a second.
    private inner class Drag<C : LinkCmd>(private val join: (C, C) -> C) {
        // The one to send next; the last one sent went out a moment ago.
        private var next: C? = null
        private var job: Job? = null

        // v with the one that waits.
        fun withNext(v: LinkView): LinkView = next?.let { v.show(it, now()) } ?: v

        fun ask(cmd: C) {
            if (over) return
            if (job?.isActive == true) {
                next = next?.let { join(it, cmd) } ?: cmd
                view = view.copy(playing = view.playing?.show(cmd, now()))
                return
            }
            this@LinkRemote.ask(cmd)
            job = scope.launch {
                while (true) {
                    delay(DRAG_EVERY_MS)
                    val c = next ?: break
                    next = null
                    this@LinkRemote.ask(c)
                }
            }
        }
    }

    private val volumes = Drag<LinkCmd.Volume> { _, later -> later }
    private val effects = Drag<LinkCmd.Effects> { first, later -> first + later }

    // A number for the next thing asked for.
    fun next(): Long = ++n

    // Asks for cmd, and shows what it will come to.
    fun ask(cmd: LinkCmd): Long {
        val n = next()
        if (over) return n
        out(LinkWire.cmd(n, cmd))
        val v = view.playing
        if (v != null) {
            val queue = view.queue?.after(cmd)
            if (queue != view.queue) guessed = true
            view = view.copy(playing = v.ask(n, cmd, now()), queue = queue, jumps = if (cmd is LinkCmd.Seek) view.jumps + 1 else view.jumps)
            settling?.cancel()
            settling = scope.launch {
                delay(LinkView.PATIENCE_MS)
                view = view.copy(playing = view.playing?.settle(now()))
            }
        }
        return n
    }

    // The music plays here now, or is here paused.
    fun moved(): Long {
        if (!controls) return ask(LinkCmd.Pause)
        here()
        return ask(LinkCmd.Moved)
    }

    // Sets the volume; a slider asks for many a second, and only some of them are sent.
    fun volume(value: Float) = volumes.ask(LinkCmd.Volume(value))

    // Sets the speed and effects cmd names, as sparingly as the volume.
    fun effects(cmd: LinkCmd.Effects) = effects.ask(cmd)

    // What it plays can't come here (LinkIn.Come).
    fun stay() {
        if (!over) out(LinkWire.stay)
    }

    fun hear(m: LinkIn) {
        val at = now()
        when (m) {
            is LinkIn.State -> {
                val before = view.playing
                val after = effects.withNext(volumes.withNext(before?.hear(m.state, at) ?: LinkView(m.state, at = at)))
                view = view.copy(playing = after, jumps = view.jumps + if (before != null && jumped(before, after, at)) 1 else 0)
                askQueue()
            }
            is LinkIn.Tick -> view.playing?.let { before ->
                val after = before.tick(m.pos, at)
                view = view.copy(playing = after, jumps = view.jumps + if (jumped(before, after, at)) 1 else 0)
            }
            is LinkIn.Queue -> {
                asked = null
                guessed = false
                view = view.copy(queue = LinkQueueView(m.version, m.items))
            }
            is LinkIn.No -> {
                val number = m.n
                if (number != null) {
                    view = view.copy(playing = view.playing?.refused(number, at))
                    // It stayed as it was.
                    if (guessed) askQueue(again = true)
                }
            }
            else -> {}
        }
        heard.tryEmit(m)
    }

    // The connection is gone.
    fun gone() {
        over = true
        heard.tryEmit(GONE)
    }

    private fun jumped(before: LinkView, after: LinkView, at: Long): Boolean =
        before.state.track?.id == after.state.track?.id && abs(before.positionAt(at) - after.positionAt(at)) > JUMP_MS

    // Asks for the queue when it is of use and the one here is not the one that plays there.
    private fun askQueue(again: Boolean = false) {
        val number = view.playing?.said?.queue ?: return
        if (!wantsQueue || (!again && (number == asked || number == view.queue?.version))) return
        asked = number
        out(LinkWire.queue)
    }

    // Sends message and waits for the one that read makes something of.
    suspend fun <T : Any> answer(ms: Long, message: JsonObject, read: (LinkIn) -> T?): T? {
        if (over) return read(GONE)
        return withTimeoutOrNull(ms) {
            heard.onSubscription { out(message) }.mapNotNull { read(it) }.first()
        }
    }

    companion object {
        // In place of an answer that will not come.
        val GONE = LinkIn.No(null, "gone")

        // Off by more than this, the position was moved.
        private const val JUMP_MS = 1_000L
        private const val DRAG_EVERY_MS = 80L
    }
}
