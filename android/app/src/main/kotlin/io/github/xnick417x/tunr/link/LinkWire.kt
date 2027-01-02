// From Aeri for Android (GPL-3.0), made to fit Tunr.
package io.github.xnick417x.tunr.link

import io.github.xnick417x.tunr.data.Track
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// What the two apps can do together; a feature is used only when both list it.
object LinkCaps {
    const val REMOTE = "remote"
    const val PLAY = "play"

    // The computer may ask for its music to go on here (LinkIn.Come).
    const val COME = "come"

    // The phone counts by LinkState.speed.
    const val SPEED = "speed"

    // Each shows and controls what the other plays, not only the phone the computer.
    const val CONTROL = "control"

    // The computer says the speed and effects it plays with (LinkState.effects), and the phone can change them.
    const val EFFECTS = "effects"

    // Those that are no kind that syncs.
    val FEATURES = setOf(REMOTE, PLAY, COME, SPEED, CONTROL, EFFECTS)

    // What two sides that list a and b do together.
    fun both(a: Set<String>, b: Set<String>): Set<String> {
        val both = a intersect b
        return if (REMOTE in both && PLAY in both) both else both - CONTROL
    }
}

// Who a side says it is, first thing in a session.
data class LinkHello(val app: String, val version: String, val name: String, val now: Long, val caps: Set<String>)

enum class LinkRepeat(val wire: String) {
    Off("off"), All("all"), One("one");

    companion object {
        fun of(wire: String?): LinkRepeat = known(wire) ?: Off
        fun known(wire: String?): LinkRepeat? = entries.firstOrNull { it.wire == wire }
    }
}

// The computer's speed and effects, as they are set there.
data class LinkEffects(
    val speed: Float = 1f,
    // The pitch stays as the speed changes.
    val keepPitch: Boolean = true,
    // In semitones.
    val transpose: Int = 0,
    // 0 to 100, as reverb.
    val bass: Int = 0,
    val reverb: Int = 0,
    // The reverb's room, by the name both apps save it under.
    val room: String = "room",
)

// What the computer plays, as it says, or this phone.
data class LinkState(
    val track: Track? = null,
    // The song's place in the whole queue, and how many songs that has.
    val index: Int = 0,
    val count: Int = 0,
    val playing: Boolean = false,
    val loading: Boolean = false,
    val pos: Long = 0,
    // 0 when it is not known.
    val dur: Long = 0,
    val liked: Boolean = false,
    val disliked: Boolean = false,
    val repeat: LinkRepeat = LinkRepeat.Off,
    val shuffle: Boolean = false,
    // 0 to 1.
    val volume: Float = 1f,
    // It is in a jam, as its host or a guest.
    val jam: Boolean = false,
    // Its host.
    val host: Boolean = false,
    // Changes whenever the queue does.
    val queue: Long = 0,
    // The last command it has dealt with.
    val cmd: Long = 0,
    // How fast it plays.
    val speed: Float = 1f,
    // Null when it does not say.
    val effects: LinkEffects? = null,
)

// What the phone asks the computer to do, or the computer the phone.
sealed interface LinkCmd {
    data object Play : LinkCmd
    data object Pause : LinkCmd

    // Pause.
    data object Moved : LinkCmd
    data object Next : LinkCmd
    data object Prev : LinkCmd
    data object Shuffle : LinkCmd
    data class Seek(val pos: Long) : LinkCmd
    data class Volume(val value: Float) : LinkCmd
    data class Like(val on: Boolean) : LinkCmd
    data class Dislike(val on: Boolean) : LinkCmd
    data class Repeat(val mode: LinkRepeat) : LinkCmd
    // index counts in the whole queue; id is the song expected there.
    data class Jump(val index: Int, val id: String) : LinkCmd
    data class Remove(val index: Int, val id: String) : LinkCmd
    // to is the song's place once it has moved.
    data class Move(val from: Int, val to: Int, val id: String) : LinkCmd
    data class Add(val track: Track, val next: Boolean) : LinkCmd

    // Sets those that are not null.
    data class Effects(
        val speed: Float? = null, val transpose: Int? = null, val bass: Int? = null, val reverb: Int? = null, val room: String? = null,
    ) : LinkCmd {
        // Both in one, later over this.
        operator fun plus(later: Effects) =
            Effects(later.speed ?: speed, later.transpose ?: transpose, later.bass ?: bass, later.reverb ?: reverb, later.room ?: room)

        // What e comes to with it.
        fun on(e: LinkEffects): LinkEffects = e.copy(
            speed = speed ?: e.speed, transpose = transpose ?: e.transpose, bass = bass ?: e.bass, reverb = reverb ?: e.reverb, room = room ?: e.room,
        )

        companion object {
            // All of it back to normal.
            val NORMAL = Effects(speed = 1f, transpose = 0, bass = 0, reverb = 0)
        }
    }
}

// A queue handed over, in the order it plays.
data class LinkQueue(
    val items: List<Track>,
    // The song to play, within items.
    val index: Int,
    val pos: Long,
    val playing: Boolean,
    val repeat: LinkRepeat = LinkRepeat.Off,
    // When it is shuffled.
    val order: List<String>? = null,
    // What it is played from, to show.
    val title: String? = null,
)

// A message from the computer.
sealed interface LinkIn {
    data class Hello(val hello: LinkHello) : LinkIn
    data class State(val state: LinkState) : LinkIn
    data class Tick(val pos: Long) : LinkIn
    // Part of the queue.
    data class Queue(val version: Long, val items: List<Pair<Int, Track>>) : LinkIn
    data class Ok(val n: Long) : LinkIn
    data class No(val n: Long?, val code: String) : LinkIn
    // The answer to a take numbered re.
    data class Give(val re: Long, val queue: LinkQueue) : LinkIn
    // The phone was picked there.
    data object Come : LinkIn
    data object Ping : LinkIn

    // The computer controls what this phone plays (LinkCaps.CONTROL).
    sealed interface Ask : LinkIn

    // Whether it shows what the phone plays.
    data class Watch(val on: Boolean) : Ask
    data class Cmd(val n: Long, val cmd: LinkCmd) : Ask

    // To be told the phone's queue.
    data object AskQueue : Ask

    // What the phone plays is to go on there.
    data class Take(val n: Long) : Ask

    // The phone is to play queue.
    data class Play(val n: Long, val queue: LinkQueue) : Ask

    // Something is wrong in it, or this phone doesn't know it.
    data class Bad(val n: Long) : Ask
}

// The messages.
object LinkWire {
    // What each side sends first; the 1 is the handshake's version.
    internal val MAGIC = "AERI".toByteArray() + 1

    // The version in the handshake's messages.
    internal const val VERSION = 1L

    // The largest message before the keys are made, and after.
    const val PLAIN_MAX = 4 * 1024
    const val MAX = 1024 * 1024

    // How much of a queue goes across.
    const val BEFORE = 50
    const val AFTER = 500

    private const val SONGS = 1000
    private const val POS_MAX = 7 * 24 * 3_600_000L
    private const val COUNT_MAX = 100_000

    // How fast a computer can play.
    private val SPEEDS = 0.5..2.0

    // How far it can transpose, in semitones either way.
    private const val OCTAVE = 12

    private const val NAME_MAX = 40
    private const val TITLE_MAX = 200

    // o with its length in front.
    internal fun frame(o: JsonObject): ByteArray {
        val text = o.toString().toByteArray()
        val out = ByteArray(4 + text.size)
        for (i in 0 until 4) out[i] = (text.size ushr (24 - 8 * i)).toByte()
        text.copyInto(out, 4)
        return out
    }

    // The object in text, or null when it is anything else.
    internal fun parse(text: ByteArray): JsonObject? = try {
        Json.parseToJsonElement(text.decodeToString(throwOnInvalidSequence = true)) as? JsonObject
    } catch (_: SerializationException) {
        null
    } catch (_: CharacterCodingException) {
        null
    }

    // A device's name as it is shown.
    fun name(text: String?, otherwise: String): String = shown(text.orEmpty(), NAME_MAX).ifEmpty { otherwise }

    private fun message(t: String, fill: JsonObjectBuilder.() -> Unit = {}): JsonObject = buildJsonObject {
        put("t", t)
        fill()
    }

    fun hello(h: LinkHello): JsonObject = message("hello") {
        put("app", h.app)
        put("ver", h.version)
        put("name", h.name)
        put("now", h.now)
        put("caps", JsonArray(h.caps.map(::JsonPrimitive)))
    }

    val ping: JsonObject = message("ping")

    // Asks for the queue.
    val queue: JsonObject = message("queue")

    fun cmd(n: Long, cmd: LinkCmd): JsonObject = message("cmd") {
        put("n", n)
        when (cmd) {
            LinkCmd.Play -> put("k", "play")
            LinkCmd.Pause -> put("k", "pause")
            LinkCmd.Moved -> {
                put("k", "pause")
                put("moved", true)
            }
            LinkCmd.Next -> put("k", "next")
            LinkCmd.Prev -> put("k", "prev")
            LinkCmd.Shuffle -> put("k", "shuffle")
            is LinkCmd.Seek -> {
                put("k", "seek")
                put("pos", cmd.pos.coerceAtLeast(0))
            }
            is LinkCmd.Volume -> {
                put("k", "volume")
                put("value", hundredths(cmd.value.coerceIn(0f, 1f)))
            }
            is LinkCmd.Like -> {
                put("k", "like")
                put("value", cmd.on)
            }
            is LinkCmd.Dislike -> {
                put("k", "dislike")
                put("value", cmd.on)
            }
            is LinkCmd.Repeat -> {
                put("k", "repeat")
                put("value", cmd.mode.wire)
            }
            is LinkCmd.Jump -> {
                put("k", "jump")
                put("index", cmd.index)
                put("id", cmd.id)
            }
            is LinkCmd.Remove -> {
                put("k", "remove")
                put("index", cmd.index)
                put("id", cmd.id)
            }
            is LinkCmd.Move -> {
                put("k", "move")
                put("from", cmd.from)
                put("to", cmd.to)
                put("id", cmd.id)
            }
            is LinkCmd.Add -> {
                put("k", "add")
                put("track", LinkTrack.write(cmd.track))
                put("next", cmd.next)
            }
            is LinkCmd.Effects -> {
                put("k", "effects")
                cmd.speed?.let { put("speed", hundredths(it).coerceIn(SPEEDS)) }
                cmd.transpose?.let { put("transpose", it.coerceIn(-OCTAVE, OCTAVE)) }
                cmd.bass?.let { put("bass", it.coerceIn(0, 100)) }
                cmd.reverb?.let { put("reverb", it.coerceIn(0, 100)) }
                cmd.room?.let { put("room", it) }
            }
        }
    }

    // To a hundredth, as a decimal.
    private fun hundredths(v: Float): Double = Math.round(v * 100) / 100.0

    // What the phone plays.
    fun state(s: LinkState): JsonObject = message("state") {
        val count = s.count.coerceIn(0, COUNT_MAX)
        val track = s.track?.takeIf { LinkTrack.isVideo(it.id) && s.index in 0 until count }
        put("track", track?.let(LinkTrack::write) ?: JsonNull)
        put("index", s.index.coerceIn(0, (count - 1).coerceAtLeast(0)))
        put("count", count)
        put("playing", s.playing)
        put("loading", s.loading)
        put("pos", s.pos.coerceAtLeast(0))
        put("dur", s.dur.coerceAtLeast(0))
        put("liked", s.liked)
        put("disliked", s.disliked)
        put("repeat", s.repeat.wire)
        put("shuffle", s.shuffle)
        put("volume", hundredths(s.volume.coerceIn(0f, 1f)))
        put("jam", if (!s.jam) JsonNull else JsonPrimitive(if (s.host) "host" else "guest"))
        put("queue", s.queue)
        put("cmd", s.cmd)
        if (s.speed != 1f) put("speed", hundredths(s.speed).coerceIn(SPEEDS))
    }

    fun tick(pos: Long): JsonObject = message("tick") { put("pos", pos.coerceAtLeast(0)) }

    // n, the computer's number for it, is done.
    fun ok(n: Long): JsonObject = message("ok") { put("n", n) }

    // n is not, and why.
    fun no(n: Long, code: String): JsonObject = message("no") {
        put("n", n)
        put("code", code)
    }

    // The phone's queue, numbered version, from place first on.
    fun queue(version: Long, first: Int, songs: List<Track>): JsonObject {
        val items = ArrayList<JsonElement>()
        var size = 0
        for (t in songs) {
            val o = LinkTrack.write(t)
            size += o.toString().toByteArray().size + 1
            if (size > MAX - ROOM) break
            items += o
        }
        return message("queue") {
            put("queue", version)
            put("first", first)
            put("items", JsonArray(items))
        }
    }

    // Asks for what the computer plays, to play it here.
    fun take(n: Long): JsonObject = message("take") { put("n", n) }

    // The answer to LinkIn.Come when the music can't.
    val stay: JsonObject = message("stay")

    // Hands q over, cut to what goes across (window).
    fun give(n: Long, q: LinkQueue): JsonObject? = give("n", n, q)

    // As give, in answer to the computer's take numbered re.
    fun answer(re: Long, q: LinkQueue): JsonObject? = give("re", re, q)

    private fun give(key: String, n: Long, q: LinkQueue): JsonObject? {
        var w = window(q) ?: return null
        while (true) {
            val m = giveOf(key, n, w)
            if (m.toString().toByteArray().size <= MAX) return m
            // Songs with very long texts: fewer of them, from the end.
            val keep = w.index + 1 + (w.items.size - w.index - 1) / 2
            if (keep >= w.items.size) return null
            w = window(w.copy(items = w.items.take(keep))) ?: return null
        }
    }

    private fun giveOf(key: String, n: Long, q: LinkQueue): JsonObject = message("give") {
        put(key, n)
        put("items", JsonArray(q.items.map(LinkTrack::write)))
        put("index", q.index)
        put("pos", q.pos.coerceAtLeast(0))
        put("playing", q.playing)
        put("repeat", q.repeat.wire)
        q.order?.let { put("order", JsonArray(it.map(::JsonPrimitive))) }
        q.title?.let { put("title", it) }
    }

    // The part of q that goes across.
    internal fun window(q: LinkQueue): LinkQueue? {
        val playing = q.items.getOrNull(q.index)?.takeIf { LinkTrack.isVideo(it.id) } ?: return null
        val before = q.items.subList((q.index - BEFORE).coerceAtLeast(0), q.index).filter { LinkTrack.isVideo(it.id) }
        val after = q.items.subList(q.index + 1, minOf(q.index + 1 + AFTER, q.items.size)).filter { LinkTrack.isVideo(it.id) }
        val items = before + playing + after
        // As many of each id as there are among the songs: one can be queued twice.
        val left = items.groupingBy { it.id }.eachCount().toMutableMap()
        val order = q.order?.filter { id ->
            val n = left[id] ?: 0
            left[id] = n - 1
            n > 0
        }
        return q.copy(items = items, index = before.size, order = order)
    }

    // What a put has around its items, with room to spare.
    private const val ROOM = 256

    // A message in a session; null for one the phone has no use for (newer than it, or with a wrong field).
    fun read(o: JsonObject): LinkIn? = when (o["t"].str) {
        "hello" -> LinkIn.Hello(
            LinkHello(
                app = o["app"].str.orEmpty(),
                version = o["ver"].str.orEmpty(),
                name = o["name"].str.orEmpty(),
                now = o["now"].long ?: 0,
                caps = o["caps"].items.mapNotNull { it.str }.toSet(),
            ),
        )
        "state" -> state(o)?.let { LinkIn.State(it) }
        "tick" -> o["pos"].long?.takeIf { it >= 0 }?.let { LinkIn.Tick(it) }
        "queue" -> if ("items" !in o) LinkIn.AskQueue else {
            val first = o["first"].index
            val version = o["queue"].long
            val songs = o["items"] as? JsonArray
            if (first == null || version == null || songs == null) null
            else LinkIn.Queue(version, songs.mapIndexedNotNull { i, t -> LinkTrack.read(t)?.let { first + i to it } })
        }
        "ok" -> o["n"].long?.let { LinkIn.Ok(it) }
        "come" -> LinkIn.Come
        "no" -> LinkIn.No(o["n"].long, o["code"].str.orEmpty())
        "give" -> if (o["n"].long == null) given(o) else ask(o) { play(o) }?.let { (n, q) -> if (q == null) LinkIn.Bad(n) else LinkIn.Play(n, q) }
        "take" -> ask(o) {}?.let { (n) -> LinkIn.Take(n) }
        "cmd" -> ask(o) { command(o) }?.let { (n, cmd) -> if (cmd == null) LinkIn.Bad(n) else LinkIn.Cmd(n, cmd) }
        "watch" -> o["on"].bool?.let { LinkIn.Watch(it) }
        "ping" -> LinkIn.Ping
        else -> null
    }

    private val JsonElement?.index: Int? get() = long?.takeIf { it in 0..Int.MAX_VALUE }?.toInt()

    // What read makes of o, with the number it is answered by; null without one.
    private fun <T> ask(o: JsonObject, read: () -> T): Pair<Long, T>? = o["n"].long?.takeIf { it > 0 }?.let { it to read() }

    private val JsonElement?.pos: Long? get() = long?.takeIf { it >= 0 }?.coerceAtMost(POS_MAX)
    private val JsonElement?.id: String? get() = str?.takeIf(LinkTrack::isVideo)

    // A command to the phone; null for one with anything wrong in it.
    private fun command(o: JsonObject): LinkCmd? {
        val value = o["value"]
        return when (o["k"].str) {
            "play" -> LinkCmd.Play
            "pause" -> if (o["moved"].bool == true) LinkCmd.Moved else LinkCmd.Pause
            "next" -> LinkCmd.Next
            "prev" -> LinkCmd.Prev
            "shuffle" -> LinkCmd.Shuffle
            "seek" -> LinkCmd.Seek(o["pos"].pos ?: return null)
            "volume" -> LinkCmd.Volume(value.double?.takeIf { it in 0.0..1.0 }?.toFloat() ?: return null)
            "like" -> LinkCmd.Like(value.bool ?: return null)
            "dislike" -> LinkCmd.Dislike(value.bool ?: return null)
            "repeat" -> LinkCmd.Repeat(LinkRepeat.known(value.str) ?: return null)
            "jump" -> LinkCmd.Jump(o["index"].index ?: return null, o["id"].id ?: return null)
            "remove" -> LinkCmd.Remove(o["index"].index ?: return null, o["id"].id ?: return null)
            "move" -> LinkCmd.Move(o["from"].index ?: return null, o["to"].index ?: return null, o["id"].id ?: return null)
            "add" -> LinkCmd.Add(LinkTrack.read(o["track"]) ?: return null, o["next"].bool ?: false)
            else -> null
        }
    }

    // A queue the phone is to play; null for one with anything wrong in it.
    private fun play(o: JsonObject): LinkQueue? {
        val order = o["order"]
        val whole = o["items"].items.size <= SONGS && (order.isNull || (order is JsonArray && order.size <= SONGS)) &&
            o["pos"].pos != null && o["playing"].bool != null && LinkRepeat.known(o["repeat"].str) != null
        return if (whole) handed(o, SONGS) else null
    }

    private fun state(o: JsonObject): LinkState? = LinkState(
        track = LinkTrack.read(o["track"]),
        index = o["index"].index ?: 0,
        count = o["count"].index ?: 0,
        playing = o["playing"].bool ?: return null,
        loading = o["loading"].bool ?: false,
        pos = o["pos"].long?.coerceAtLeast(0) ?: 0,
        dur = o["dur"].long?.coerceAtLeast(0) ?: 0,
        liked = o["liked"].bool ?: false,
        disliked = o["disliked"].bool ?: false,
        repeat = LinkRepeat.of(o["repeat"].str),
        shuffle = o["shuffle"].bool ?: false,
        volume = o["volume"].double?.toFloat()?.coerceIn(0f, 1f) ?: 1f,
        jam = o["jam"].str != null,
        host = o["jam"].str == "host",
        queue = o["queue"].long ?: 0,
        cmd = o["cmd"].long ?: 0,
        speed = o["speed"].double?.toFloat()?.takeIf { it in 0.1f..10f } ?: 1f,
        effects = (o["effects"] as? JsonObject)?.let(::effects),
    )

    private fun effects(o: JsonObject) = LinkEffects(
        speed = o["speed"].double?.takeIf { it in SPEEDS }?.toFloat() ?: 1f,
        keepPitch = o["keep_pitch"].bool ?: true,
        transpose = o["transpose"].long?.coerceIn(-OCTAVE.toLong(), OCTAVE.toLong())?.toInt() ?: 0,
        bass = o["bass"].long?.coerceIn(0, 100)?.toInt() ?: 0,
        reverb = o["reverb"].long?.coerceIn(0, 100)?.toInt() ?: 0,
        room = o["room"].str ?: "room",
    )

    private fun given(o: JsonObject): LinkIn.Give? = o["re"].long?.let { re -> handed(o, BEFORE + AFTER + 1)?.let { LinkIn.Give(re, it) } }

    private fun handed(o: JsonObject, most: Int): LinkQueue? {
        val all = (o["items"] as? JsonArray ?: return null).take(most).map(LinkTrack::read)
        val at = o["index"].index ?: return null
        if (all.getOrNull(at) == null) return null
        // A song it can't read is left out, and the one to play keeps its place among the rest.
        return LinkQueue(
            items = all.filterNotNull(),
            index = all.subList(0, at).count { it != null },
            pos = o["pos"].pos ?: 0,
            playing = o["playing"].bool ?: false,
            repeat = LinkRepeat.of(o["repeat"].str),
            order = (o["order"] as? JsonArray)?.mapNotNull { it.str },
            title = o["title"].str?.let { shown(it, TITLE_MAX) }?.ifEmpty { null },
        )
    }
}
