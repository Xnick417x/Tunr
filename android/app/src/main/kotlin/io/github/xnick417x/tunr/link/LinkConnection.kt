// From Aeri for Android (GPL-3.0), made to fit Tunr.
package io.github.xnick417x.tunr.link

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

// Why there is no connection; the app puts these in its own words.
enum class LinkFail {
    // Nothing answers there.
    Unreachable,

    // The same, while a VPN is on that may keep the phone from its own network.
    Vpn,

    // The computer says it does not know this phone.
    Unpaired,

    // No code is on its screen.
    NoCode,

    // Its code was tried too often.
    Tries,

    // The code typed is not the one it shows.
    WrongCode,

    // It has too many connections.
    Busy,

    // What answers is not the computer that was paired, or does not keep to the protocol.
    NotProven,

    // It answered, and then the connection was gone.
    Lost,

    // The phone could not read or save its pairings.
    NotSaved,

    // The phone is on no network a computer could be on.
    NoNetwork,
}

// tried is where the computer was not reached.
class LinkException(val why: LinkFail, val tried: List<LinkAddress> = emptyList()) : IOException(why.name)

// A computer this phone is paired with.
class Paired(val id: String, val name: String, val key: ByteArray, val address: LinkAddress? = null)

// Makes the socket for one address, not connected yet.
fun interface SocketMaker {
    fun make(to: LinkAddress): Socket
}

private suspend fun <T> guarded(socket: Socket, limitMs: Long, block: () -> T): T = coroutineScope {
    val done = AtomicBoolean()
    // At once, before [block] waits: cancelled before it ran, it would leave the socket open for good.
    val dog = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            delay(limitMs)
        } finally {
            if (!done.get()) socket.drop()
        }
    }
    try {
        block().also { done.set(true) }
    } finally {
        dog.cancel()
    }
}

private fun Socket.drop() {
    try {
        close()
    } catch (_: IOException) {
    }
}

// The connection before its keys are made.
private class PlainWire(val socket: Socket, val address: LinkAddress) {
    val input: InputStream = socket.getInputStream()
    val output: OutputStream = socket.getOutputStream()

    fun greet() {
        output.write(LinkWire.MAGIC)
        output.flush()
        val theirs = ByteArray(LinkWire.MAGIC.size)
        DataInputStream(input).readFully(theirs)
        if (!theirs.contentEquals(LinkWire.MAGIC)) throw LinkException(LinkFail.NotProven)
    }

    fun send(o: JsonObject) {
        output.write(LinkWire.frame(o))
        output.flush()
    }

    // The next message, which must be a type; a no in its place says why there will be none.
    fun read(type: String): JsonObject {
        val data = DataInputStream(input)
        val size = data.readInt()
        if (size !in 2..LinkWire.PLAIN_MAX) throw LinkException(LinkFail.NotProven)
        val o = LinkWire.parse(ByteArray(size).also(data::readFully)) ?: throw LinkException(LinkFail.NotProven)
        val t = o["t"].str
        if (t == "no") throw LinkException(refusal(o["code"].str))
        if (t != type) throw LinkException(LinkFail.NotProven)
        return o
    }

    private fun refusal(code: String?): LinkFail = when (code) {
        "unpaired" -> LinkFail.Unpaired
        "closed" -> LinkFail.NoCode
        "tries" -> LinkFail.Tries
        "busy" -> LinkFail.Busy
        else -> LinkFail.NotProven
    }
}

// How long connecting to an address may take, then its greeting, and then the whole handshake.
private const val CONNECT_MS = 5_000
private const val HANDSHAKE_MS = 10_000L

// How long after one address the next is tried.
private const val NEXT_MS = 250L

// Runs block, every failure of which is a LinkException.
private suspend fun <T> failing(why: LinkFail, block: suspend () -> T): T = try {
    block()
} catch (e: LinkException) {
    throw e
} catch (_: IOException) {
    // Cancelled, the socket was closed for it: that is what is told, not a failure.
    currentCoroutineContext().ensureActive()
    throw LinkException(why)
} catch (_: SecurityException) {
    // No permission for the local network.
    throw LinkException(LinkFail.Unreachable)
} catch (_: IllegalArgumentException) {
    throw LinkException(LinkFail.Unreachable)
}

// Connects to address and greets; the socket is closed when that fails.
private suspend fun greet(sockets: SocketMaker, address: LinkAddress): PlainWire {
    val socket = failing(LinkFail.Unreachable) { sockets.make(address) }
    var ok = false
    try {
        failing(LinkFail.Unreachable) {
            guarded(socket, CONNECT_MS + 1_000L) {
                // An address, never a name: nothing is looked up.
                socket.connect(InetSocketAddress(address.host, address.port), CONNECT_MS)
                socket.tcpNoDelay = true
            }
        }
        return failing(LinkFail.Lost) {
            guarded(socket, HANDSHAKE_MS) { PlainWire(socket, address).also { it.greet() } }
        }.also { ok = true }
    } finally {
        if (!ok) socket.drop()
    }
}

// Tries addresses, each a moment after the one before without waiting for that to fail.
private suspend fun first(sockets: SocketMaker, addresses: List<LinkAddress>): PlainWire {
    val won = AtomicReference<PlainWire>()
    val fails = ConcurrentLinkedQueue<LinkFail>()
    try {
        coroutineScope {
            launch {
                val race = this
                addresses.forEachIndexed { i, address ->
                    launch {
                        delay(i * NEXT_MS)
                        try {
                            val wire = greet(sockets, address)
                            if (won.compareAndSet(null, wire)) race.cancel() else wire.socket.drop()
                        } catch (e: LinkException) {
                            fails += e.why
                        }
                    }
                }
            }
        }
    } catch (e: CancellationException) {
        won.get()?.socket?.drop()
        throw e
    }
    return won.get() ?: throw LinkException(fails.firstOrNull { it != LinkFail.Unreachable } ?: LinkFail.Unreachable)
}

private suspend fun <T> handshake(sockets: SocketMaker, addresses: List<LinkAddress>, keep: Boolean, block: (PlainWire) -> T): T = withContext(Dispatchers.IO) {
    try {
        val wire = first(sockets, addresses)
        var ok = false
        try {
            failing(LinkFail.Lost) { guarded(wire.socket, HANDSHAKE_MS) { block(wire) } }.also { ok = keep }
        } finally {
            if (!ok) wire.socket.drop()
        }
    } catch (e: LinkException) {
        throw LinkException(e.why, addresses)
    }
}

object LinkPairing {
    // How long after nothing answered it is tried once more.
    private const val AGAIN_MS = 1_000L

    // Pairs with the computer at one of addresses, which shows code.
    suspend fun pair(sockets: SocketMaker, addresses: () -> List<LinkAddress>, phoneId: String, phoneName: String, code: String): Paired {
        // Before connecting: it is what takes longest on a slow phone, and the handshake's time runs.
        val server = withContext(Dispatchers.Default) { PairServer(code) }
        val at = addresses()
        try {
            return pair(sockets, at, phoneId, phoneName, server)
        } catch (e: LinkException) {
            if (e.why != LinkFail.Unreachable) throw e
        }
        delay(AGAIN_MS)
        val now = addresses()
        try {
            return pair(sockets, now, phoneId, phoneName, server)
        } catch (e: LinkException) {
            throw LinkException(e.why, (at + now).distinct())
        }
    }

    private suspend fun pair(sockets: SocketMaker, addresses: List<LinkAddress>, phoneId: String, phoneName: String, server: PairServer): Paired =
        // This connection ends with the pairing; the first session is a new one.
        handshake(sockets, addresses, keep = false) { wire ->
            wire.send(
                buildJsonObject {
                    put("t", "pair")
                    put("v", LinkWire.VERSION)
                    put("id", phoneId)
                    put("name", phoneName)
                    put("salt", LinkCrypto.b64(server.salt))
                    put("B", LinkCrypto.b64(server.public))
                },
            )
            val answer = wire.read("pair")
            val id = answer["id"].str?.takeIf(LinkCrypto::isId)
            val a = LinkCrypto.unb64(answer["A"].str)
            val m1 = LinkCrypto.unb64(answer["M1"].str)
            if (answer["v"].long != LinkWire.VERSION || id == null || a == null || m1 == null) throw LinkException(LinkFail.NotProven)
            val proven = server.prove(a, m1) ?: throw LinkException(LinkFail.WrongCode)
            wire.send(
                buildJsonObject {
                    put("t", "pair")
                    put("M2", LinkCrypto.b64(proven.answer))
                },
            )
            // Only once the computer says it has saved the phone is it a pairing.
            if (wire.read("pair")["ok"].bool != true) throw LinkException(LinkFail.NotProven)
            Paired(id, LinkWire.name(answer["name"].str, "Computer"), LinkCrypto.pairKey(proven.key, phoneId, id), wire.address).also { proven.key.fill(0) }
        }
}

// One session with a paired computer.
class LinkConnection private constructor(
    private val socket: Socket,
    // Where the computer was reached.
    val address: LinkAddress,
    private val input: InputStream,
    private val output: OutputStream,
    keys: SessionKeys,
    private val timing: Timing,
) {
    // How long a side may stay silent, before it says something and before it counts as gone.
    class Timing(val pingMs: Long = 20_000, val deadMs: Int = 45_000, val clock: () -> Long = { System.nanoTime() / 1_000_000 })

    private val writes = BlockCipher(keys.toDesktop)
    private val reads = BlockCipher(keys.toPhone)
    private val out = Channel<JsonObject>(Channel.UNLIMITED)

    // When it last sent something.
    @Volatile private var wrote = timing.clock()

    // What the computer said about itself.
    lateinit var hello: LinkHello
        private set

    // What has been opened and not read yet.
    private var plain = ByteArray(0)
    private var at = 0

    private fun writeNow(o: JsonObject) {
        output.write(writes.seal(LinkWire.frame(o)))
        output.flush()
        wrote = timing.clock()
    }

    private fun fill() {
        val data = DataInputStream(input)
        val header = ByteArray(2).also(data::readFully)
        val size = (header[0].toInt() and 255) or ((header[1].toInt() and 255) shl 8)
        if (size !in 1..BlockCipher.BLOCK) throw LinkException(LinkFail.NotProven)
        val sealed = ByteArray(size + BlockCipher.TAG).also(data::readFully)
        plain = reads.open(header, sealed) ?: throw LinkException(LinkFail.NotProven)
        at = 0
    }

    private fun read(size: Int): ByteArray {
        val into = ByteArray(size)
        var have = 0
        while (have < size) {
            if (at == plain.size) fill()
            val n = minOf(size - have, plain.size - at)
            plain.copyInto(into, have, at, at + n)
            at += n
            have += n
        }
        return into
    }

    // The next message; null for one the phone has no use for.
    private fun readNow(): LinkIn? {
        var size = 0
        for (b in read(4)) size = (size shl 8) or (b.toInt() and 255)
        if (size !in 2..LinkWire.MAX) throw LinkException(LinkFail.NotProven)
        return LinkWire.read(LinkWire.parse(read(size)) ?: throw LinkException(LinkFail.NotProven))
    }

    // Queues o to be sent, in order.
    fun send(o: JsonObject) {
        out.trySend(o)
    }

    // Ends the session, if run has not.
    fun close() = socket.drop()

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun run(onMessage: (LinkIn) -> Unit): LinkFail = withContext(Dispatchers.IO) {
        try {
            socket.soTimeout = timing.deadMs
            coroutineScope {
                val writer = launch {
                    while (true) {
                        // One or the other: a message taken as the time ran out would be lost with a plain timeout.
                        val o = select<JsonObject> {
                            out.onReceive { it }
                            onTimeout(timing.pingMs) { LinkWire.ping }
                        }
                        try {
                            writeNow(o)
                        } catch (_: IOException) {
                            // The reader hears of it too, and ends the session.
                            socket.drop()
                            return@launch
                        }
                    }
                }
                try {
                    // No limit: it goes on until the connection ends.
                    guarded<Unit>(socket, Long.MAX_VALUE) {
                        while (true) {
                            val m = readNow()
                            // The writer's own timer stands still while the phone sleeps with its music paused; a message wakes it for a moment.
                            if (timing.clock() - wrote >= timing.pingMs) send(LinkWire.ping)
                            m?.let(onMessage)
                        }
                    }
                } finally {
                    writer.cancel()
                }
            }
            LinkFail.Lost
        } catch (e: LinkException) {
            e.why
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            coroutineContext.ensureActive()
            LinkFail.Lost
        } finally {
            out.close()
            socket.drop()
        }
    }

    companion object {
        // Opens a session with computer at one of addresses and says hello.
        suspend fun open(
            sockets: SocketMaker,
            addresses: List<LinkAddress>,
            phoneId: String,
            computer: Paired,
            timing: Timing = Timing(),
            hello: LinkHello,
        ): LinkConnection {
            val once = withContext(Dispatchers.Default) { OneTime() }
            var made: LinkConnection? = null
            return try {
                handshake(sockets, addresses, keep = true) { wire -> open(wire, phoneId, computer, once, timing, hello).also { made = it } }
            } catch (e: CancellationException) {
                // Cancelled just as it was up: nobody would ever close it.
                made?.close()
                throw e
            }
        }

        private fun open(wire: PlainWire, phoneId: String, computer: Paired, once: OneTime, timing: Timing, hello: LinkHello): LinkConnection {
            val mine = LinkCrypto.random(NONCE)
            wire.send(
                buildJsonObject {
                    put("t", "open")
                    put("v", LinkWire.VERSION)
                    put("id", phoneId)
                    put("n", LinkCrypto.b64(mine))
                    put("e", LinkCrypto.b64(once.public))
                },
            )
            val answer = wire.read("open")
            val theirs = LinkCrypto.unb64(answer["n"].str)
            val e = LinkCrypto.unb64(answer["e"].str)
            if (answer["v"].long != LinkWire.VERSION || answer["id"].str != computer.id || theirs?.size != NONCE || e == null) throw LinkException(LinkFail.NotProven)
            val dh = once.agree(e) ?: throw LinkException(LinkFail.NotProven)
            val keys = LinkCrypto.sessionKeys(computer.key, dh, mine, theirs, once.public, e)
            dh.fill(0)
            val c = LinkConnection(wire.socket, wire.address, wire.input, wire.output, keys, timing)
            c.writeNow(LinkWire.hello(hello))
            c.hello = (c.readNow() as? LinkIn.Hello)?.hello ?: throw LinkException(LinkFail.NotProven)
            return c
        }

        private const val NONCE = 32
    }
}
