package io.github.xnick417x.tunr.link

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.BuildConfig
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Safe
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.play.Playback
import io.github.xnick417x.tunr.ui.Toasts
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
data class Computer(val id: String, val name: String, val key: String, val addresses: List<String>)

// The computers with Aeri this phone is paired with, each with its own connection while it's of use.
object Computers {
    @Serializable
    private data class Saved(val phone: String, val computers: List<Computer> = emptyList())

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val caps = setOf(LinkCaps.REMOTE, LinkCaps.PLAY, LinkCaps.COME, LinkCaps.SPEED, LinkCaps.CONTROL, LinkCaps.EFFECTS)
    private var saved = Saved("")
    private val lines = mutableStateMapOf<String, Line>()
    private val moves = LinkMoves(SystemClock::elapsedRealtime)

    var all by mutableStateOf<List<Computer>>(emptyList())
        private set
    internal var found by mutableStateOf<List<FoundComputer>>(emptyList())
        private set

    // The one the music is on, which the phone then shows and controls.
    var picked by mutableStateOf<String?>(null)
        private set
    var moving by mutableStateOf<String?>(null)
        private set
    private var front by mutableStateOf(false)
    private var lively by mutableStateOf(false)
    private var handing: Job? = null
    private var watching by mutableStateOf<Set<String>>(emptySet())

    private val file get() = App.folder("computers")

    fun init(context: Context) {
        app = context.applicationContext
        saved = runCatching { Safe.unseal(file.readBytes())?.let { json.decodeFromString<Saved>(it.decodeToString()) } }.getOrNull() ?: Saved("")
        if (!LinkCrypto.isId(saved.phone)) saved = Saved(LinkCrypto.newId())
        all = saved.computers
        scope.launch {
            snapshotFlow { Triple(front || Playback.playing || moving != null, picked.takeIf { lively }, all) }.distinctUntilChanged().collect { (wanted, held, all) ->
                all.forEach { c -> lines.getOrPut(c.id) { Line(c) }.keep(wanted || c.id == held) }
            }
        }
        // With the app away, the notification controls the picked one while it plays and for a while after.
        scope.launch {
            snapshotFlow { picked != null && view(picked)?.playing?.state?.let { it.playing || it.loading } == true }.collectLatest {
                if (!it) delay(10 * 60_000)
                lively = it
            }
        }
        scope.launch { snapshotFlow { picked }.collect { id -> lines.forEach { (k, l) -> l.remote?.wantsQueue = k == id } } }
        // What plays here, for a computer that shows it.
        scope.launch {
            combine(snapshotFlow { listOf(Playback.playing, Playback.loading, Playback.queue, Playback.index, Playback.duration) }, snapshotFlow { Playback.position }) { _, _ -> }
                .collect { lines.values.forEach { it.answers?.changed() } }
        }
    }

    private fun keep(new: List<Computer>): Boolean {
        val next = saved.copy(computers = new)
        val sealed = Safe.seal(json.encodeToString(next).encodeToByteArray()) ?: return false
        if (runCatching { file.writeBytes(sealed) }.isFailure) return false
        saved = next
        all = new
        return true
    }

    fun front(on: Boolean) {
        front = on
    }

    // While a list of computers is open.
    suspend fun look(context: Context) {
        found = emptyList()
        runCatching { findComputers(context.applicationContext) { c -> found = found.filter { it.id != c.id } + c } }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            Log.w("Tunr", "looking for computers failed", it)
        }
    }

    private val phoneName get() = Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME)?.ifBlank { null } ?: Build.MODEL

    // Past a VPN when the computer is on the phone's own Wi-Fi, or on the network the phone shares by cable or hotspot.
    private val sockets = SocketMaker { to ->
        Socket().also { socket ->
            val net = app.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            val near = net.allNetworks.firstOrNull { n ->
                net.getNetworkCapabilities(n)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == false &&
                    net.getLinkProperties(n)?.linkAddresses.orEmpty().any { a -> a.address is Inet4Address && to.within(a.address.hostAddress.orEmpty(), a.prefixLength) }
            }
            runCatching { if (near != null) near.bindSocket(socket) else shared(to)?.let { bind(socket, it) } }.onFailure { Log.w("Tunr", "a computer's network wasn't picked", it) }
        }
    }

    // A network the phone itself shares isn't among Android's own.
    private fun shared(to: LinkAddress): NetworkInterface? = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().firstOrNull { n ->
        n.isUp && !n.isLoopback && !n.isPointToPoint && n.interfaceAddresses.any { a -> a.address is Inet4Address && a.networkPrefixLength < 32 && to.within(a.address.hostAddress.orEmpty(), a.networkPrefixLength.toInt()) }
    }

    private fun bind(socket: Socket, on: NetworkInterface) {
        // There's nothing to set it on before this.
        socket.reuseAddress
        ParcelFileDescriptor.fromSocket(socket).use { Os.setsockoptInt(it.fileDescriptor, OsConstants.SOL_SOCKET, SO_BINDTOIFINDEX, on.index) }
    }

    private const val SO_BINDTOIFINDEX = 62

    // Null once paired, or why not.
    internal suspend fun pair(computer: FoundComputer?, typed: LinkAddress?, code: String): LinkFail? {
        fun at() = computer?.let { c -> found.firstOrNull { it.id == c.id } ?: c }?.addresses ?: listOfNotNull(typed)
        return try {
            val p = LinkPairing.pair(sockets, ::at, saved.phone, phoneName, code)
            val new = Computer(p.id, p.name, LinkCrypto.b64(p.key), (listOfNotNull(p.address) + at()).distinct().map { it.toString() })
            lines.remove(p.id)?.end()
            Log.i("Tunr", "paired with a computer")
            if (keep(all.filter { it.id != p.id } + new)) null else LinkFail.NotSaved
        } catch (e: LinkException) {
            Log.w("Tunr", "pairing failed: ${e.why}")
            e.why
        }
    }

    fun forget(id: String) {
        if (picked == id) picked = null
        lines.remove(id)?.end()
        keep(all.filter { it.id != id })
    }

    fun on(id: String) = lines[id]?.up == true

    fun trouble(id: String) = lines[id]?.trouble

    fun view(id: String?) = lines[id]?.view

    // The ones to be controlled now.
    val up get() = all.filter { on(it.id) }

    fun ask(id: String, cmd: LinkCmd) {
        val line = lines[id] ?: return
        val remote = line.remote
        if (remote == null) {
            // Pressed while the connection is gone: it's made again, and this is the first thing asked then.
            if (cmd == LinkCmd.Play || cmd == LinkCmd.Pause) line.later = cmd
            line.keep(true)
            return line.retry()
        }
        if (cmd is LinkCmd.Volume) remote.volume(cmd.value) else remote.ask(cmd)
    }

    fun wantQueue(id: String, on: Boolean) {
        lines[id]?.remote?.wantsQueue = on || id == picked
    }

    internal fun effects(cmd: LinkCmd.Effects) {
        lines[picked]?.remote?.effects(cmd)
    }

    // Has the picked one play something else.
    internal fun give(queue: LinkQueue) {
        val line = lines[picked] ?: return
        val remote = line.remote ?: return line.retry()
        handing?.cancel()
        handing = scope.launch {
            when (moves.give(queue, remote)) {
                MoveEnd.Jam -> Toasts.show(app.getString(R.string.pc_in_jam, line.computer.name))
                MoveEnd.Failed -> Toasts.show(app.getString(R.string.tv_failed, line.computer.name))
                else -> {}
            }
        }
    }

    // What is paused here goes on there, in the place of what it has.
    fun sendThere() {
        val id = picked ?: return
        val line = lines[id] ?: return
        val remote = line.remote ?: return line.retry()
        if (moving != null) return
        move(id) {
            when (moves.toComputer(Host, remote)) {
                MoveEnd.Done -> remote.ask(LinkCmd.Play)
                MoveEnd.Jam -> Toasts.show(app.getString(R.string.pc_in_jam, line.computer.name))
                else -> Toasts.show(app.getString(R.string.tv_failed, line.computer.name))
            }
        }
    }

    // Shows a computer. What plays on the phone goes on there, unless something plays there already.
    fun playThere(id: String) {
        val line = lines[id] ?: return
        val remote = line.remote ?: return line.retry()
        if (moving != null || picked == id) return
        val theirs = remote.view.playing?.state
        if (Host.queue() == null || (!Playback.playing && theirs?.track != null)) {
            picked = id
            return
        }
        move(id) {
            when (moves.toComputer(Host, remote)) {
                MoveEnd.Done -> picked = id
                MoveEnd.Jam -> Toasts.show(app.getString(R.string.pc_in_jam, line.computer.name))
                else -> Toasts.show(app.getString(R.string.pc_not_there, line.computer.name))
            }
        }
    }

    // What plays there goes on here.
    fun playHere() {
        val id = picked ?: return
        val line = lines[id] ?: return
        val remote = line.remote
        if (moving != null) return
        if (remote?.view?.playing?.state?.track == null) {
            picked = null
            return
        }
        move(id) {
            when (moves.toPhone(Host, remote, Host.hideExplicit)) {
                MoveEnd.Done -> picked = null
                MoveEnd.Jam -> Toasts.show(app.getString(R.string.pc_in_jam, line.computer.name))
                else -> Toasts.show(app.getString(R.string.pc_not_here, line.computer.name))
            }
        }
    }

    // The phone shows its own player again, and the computer goes on.
    fun leave() {
        picked = null
    }

    private fun move(id: String, run: suspend () -> Unit) {
        moving = id
        scope.launch {
            try {
                run()
            } finally {
                moving = null
                lines.values.forEach { it.answers?.changed() }
            }
        }
    }

    // One computer's connection, made again whenever it's lost and still of use.
    private class Line(val computer: Computer) {
        var up by mutableStateOf(false)
        var trouble by mutableStateOf<LinkFail?>(null)
        var view by mutableStateOf(RemoteView())
        var remote: LinkRemote? = null
        var answers: LinkAnswers? = null
        var later: LinkCmd? = null
        private var job: Job? = null
        private var wait: Job? = null
        private var leaving: Job? = null

        fun keep(on: Boolean) {
            leaving?.cancel()
            if (on) {
                if (job?.isActive != true) job = scope.launch { connect() }
            } else leaving = scope.launch {
                // Only a look at another app.
                delay(60_000)
                end()
            }
        }

        fun retry() {
            trouble = null
            wait?.cancel()
        }

        fun end() {
            leaving?.cancel()
            job?.cancel()
        }

        private suspend fun connect() {
            val rests = listOf(1_000L, 2_000, 5_000, 10_000, 20_000)
            var tries = 0
            while (true) {
                val seen = found.firstOrNull { it.id == computer.id }?.addresses.orEmpty()
                val at = (seen + computer.addresses.mapNotNull(LinkAddress::parse)).distinct()
                try {
                    val key = LinkCrypto.unb64(computer.key) ?: return
                    val hello = LinkHello("mobile", BuildConfig.VERSION_NAME, phoneName, System.currentTimeMillis(), caps)
                    val c = LinkConnection.open(sockets, at, saved.phone, Paired(computer.id, computer.name, key), LinkConnection.Timing(clock = SystemClock::elapsedRealtime), hello)
                    tries = 0
                    talk(c)
                } catch (e: LinkException) {
                    trouble = e.why
                    if (e.why == LinkFail.Unpaired) return
                }
                if (picked == computer.id && tries == 3) {
                    picked = null
                    Toasts.show(app.getString(R.string.pc_lost, computer.name))
                }
                val rest = rests[tries.coerceAtMost(rests.lastIndex)]
                tries++
                wait = scope.launch { delay(rest) }.also { it.join() }
            }
        }

        private suspend fun talk(c: LinkConnection) = try {
            coroutineScope {
                val both = LinkCaps.both(caps, c.hello.caps)
                val inbox = Channel<LinkIn>(Channel.UNLIMITED)
                val say = LinkAnswers(SystemClock::elapsedRealtime, { Controls }, Place(computer.id), out = c::send).takeIf { LinkCaps.CONTROL in both }
                val r = LinkRemote(this, SystemClock::elapsedRealtime, view.jumps, c::send, computer.id, say != null, { say?.arrived() }) { view = it }
                remote = r
                answers = say
                r.wantsQueue = picked == computer.id
                trouble = null
                up = true
                Log.i("Tunr", "connected to a computer, Aeri ${c.hello.version}")
                val talker = say?.let { launch { it.run() } }
                val reader = launch {
                    for (m in inbox) when (m) {
                        is LinkIn.Ask -> say?.hear(m)
                        LinkIn.Come -> if (moving == null) move(computer.id) { if (moves.come(Host, r) == MoveEnd.Done) picked = null } else r.stay()
                        else -> {
                            r.hear(m)
                            if (m is LinkIn.State) {
                                moves.heard(r, m.state)
                                later?.let(r::ask)
                                later = null
                            }
                        }
                    }
                }
                val why = c.run { inbox.trySend(it) }
                Log.i("Tunr", "the computer is gone: $why")
                talker?.cancel()
                reader.cancel()
            }
        } finally {
            c.close()
            remote?.gone()
            remote = null
            answers = null
            up = false
            watching = watching - computer.id
            view = view.held(SystemClock.elapsedRealtime())
        }
    }

    private class Place(private val id: String) : LinkPlace {
        override val there get() = picked == id
        override val elsewhere get() = picked != null && picked != id
        override val moving get() = Computers.moving != null
        override fun toHere() {
            picked = null
        }

        override fun toThere() {
            picked = id
        }

        override fun watched(on: Boolean) {
            if (on != id in watching) watching = if (on) watching + id else watching - id
        }
    }

    private object Host : LinkHost {
        override val playing get() = Playback.exo.playWhenReady && Playback.queue.isNotEmpty()
        override val ready get() = Playback.exo.playbackState == androidx.media3.common.Player.STATE_READY
        override val sounding get() = Playback.exo.isPlaying
        override val failed get() = Playback.exo.playerError != null
        override val songId get() = Playback.track?.id
        override val positionMs get() = Playback.exo.currentPosition
        // Android lets an app start music by itself only while it's seen, or its music plays already.
        override val free get() = front || Playback.exo.playWhenReady
        override val hideExplicit get() = io.github.xnick417x.tunr.data.Prefs.hideExplicit
        override fun queue(): LinkQueue? = Playback.handOver()
        override fun load(queue: LinkQueue, play: Boolean) = Playback.takeOver(queue, play)
        override fun has(at: Long): Boolean {
            val exo = Playback.exo
            return at >= exo.currentPosition && (exo.duration in 1..exo.bufferedPosition || exo.bufferedPosition >= at + 1_000)
        }

        override fun seek(at: Long) = Playback.exo.seekTo(at)
        override fun start(at: Long?) {
            if (at != null) Playback.exo.seekTo(at)
            Playback.exo.prepare()
            Playback.exo.play()
        }

        override fun pause() = Playback.exo.pause()
    }

    private object Controls : LinkControls {
        override val up get() = front || Playback.playing
        override fun follow(changed: (() -> Unit)?) {}
        override fun state(): LinkState = Playback.told()
        override fun songs(from: Int, most: Int) = Playback.queue.drop(from).take(most).map { it.track }
        override fun run(cmd: LinkCmd): String? = Playback.asked(cmd, Host.free)
        override fun play(queue: LinkQueue): String? {
            if (queue.playing && !Host.free) return LinkAnswers.AWAY
            Playback.takeOver(queue.allowed(Host.hideExplicit) ?: return LinkAnswers.EMPTY, queue.playing)
            return null
        }

        override fun hand(): LinkQueue? = Host.queue()?.takeIf { LinkTrack.isVideo(it.items[it.index].id) }
        override fun pause() = Host.pause()
    }
}
