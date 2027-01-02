package io.github.xnick417x.tunr.play

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.ShuffleOrder
import io.github.xnick417x.tunr.App
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.listens.PlayEnd
import io.github.xnick417x.tunr.data.Collection
import io.github.xnick417x.tunr.data.Eq
import io.github.xnick417x.tunr.data.Kept
import io.github.xnick417x.tunr.data.Hidden
import io.github.xnick417x.tunr.data.Local
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.RadioChip
import io.github.xnick417x.tunr.data.RadioPage
import io.github.xnick417x.tunr.data.SavedQueue
import io.github.xnick417x.tunr.data.SongSound
import io.github.xnick417x.tunr.data.Tempo
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.TrackPage
import io.github.xnick417x.tunr.data.at
import io.github.xnick417x.tunr.data.leveled
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.link.LinkAnswers
import io.github.xnick417x.tunr.link.LinkCmd
import io.github.xnick417x.tunr.link.LinkQueue
import io.github.xnick417x.tunr.link.LinkRepeat
import io.github.xnick417x.tunr.link.LinkState
import io.github.xnick417x.tunr.link.places
import io.github.xnick417x.tunr.link.queueNumber
import io.github.xnick417x.tunr.ui.Nav
import io.github.xnick417x.tunr.ui.Toasts
import kotlin.math.pow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlin.random.Random

// One place in the queue. "order" is where it was before shuffling.
data class Entry(val track: Track, val key: Long, val order: Int, val auto: Boolean = false, val queued: Boolean = false, val mixed: Boolean = false)

@Serializable
private data class Watch(val first: List<Double> = emptyList(), val every: Double = 40.0)

// Where the music begins, in ms. "Previous" counts its 3 seconds from there.
internal fun opening(skips: List<List<Double>>): Long {
    var end = 0.0
    skips.filter { it.size == 2 }.sortedBy { it[0] }.forEach { if (it[0] <= end + 3) end = maxOf(end, it[1]) }
    return (end * 1000).toLong()
}

internal val LinkRepeat.mode get() = when (this) {
    LinkRepeat.Off -> Player.REPEAT_MODE_OFF
    LinkRepeat.One -> Player.REPEAT_MODE_ONE
    LinkRepeat.All -> Player.REPEAT_MODE_ALL
}

// The phone's own player. The screens go through Now, which has a computer in its place when one is picked.
object Playback {
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // Each of the two players of a crossfade has its own, as songs differ in loudness.
    private var sound = SoundProcessor()
    private var spareSound = SoundProcessor()
    private lateinit var fade: Crossfade
    private var keys = 0L

    lateinit var exo: ExoPlayer
        private set

    // Told when another player goes on with the queue.
    var onSwap: ((ExoPlayer) -> Unit)? = null
    private lateinit var music: AudioAttributes

    var queue by mutableStateOf<List<Entry>>(emptyList())
        private set
    var index by mutableIntStateOf(0)
        private set
    var playing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var position by mutableLongStateOf(0L)
        private set
    var duration by mutableLongStateOf(0L)
        private set
    var from by mutableStateOf("")
        private set

    // The page they play from, such as "album/<id>", if there is one to open.
    var origin by mutableStateOf("")
        private set
    var sleepAt by mutableLongStateOf(0L)
        private set
    var sleepAtEnd by mutableStateOf(false)
        private set
    var problem by mutableStateOf<EngineError?>(null)
        private set

    // What plays is broadcast right now, so it has no length and no place in it to go to.
    var live by mutableStateOf(false)
        private set

    // The other mixes of the radio in the queue, and the one asked for just now.
    var chips by mutableStateOf<List<RadioChip>>(emptyList())
        private set
    var choosing by mutableStateOf<String?>(null)
        private set

    val place get() = if (exo.isCurrentMediaItemLive) 0 else exo.currentPosition
    val entry get() = queue.getOrNull(index)
    val track get() = entry?.track

    // Bumped by each new queue, so a slow answer for the old one is dropped.
    private var round = 0
    private var filling: Job? = null
    private var mixing: Job? = null
    private var sleeper: Job? = null
    private var skips: List<List<Double>> = emptyList()
    private var tries = 0
    private val turnedDown = HashSet<Pair<String, String>>()
    private var triedAt = 0.0
    private var failures = 0
    private var offline = false
    private var heard = 0.0
    private var heardAt = 0.0
    private var watch: Watch? = null
    private var watched = 0.0
    private var watchStart = 0.0
    private var watchBegan = 0L
    private var reported: String? = null
    private var noted: String? = null

    fun init(context: Context) {
        app = context.applicationContext
        fun renderers(sound: SoundProcessor) = object : DefaultRenderersFactory(app) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(sound, TvProcessor())).setAudioOutputProvider(Cast.outputs(context)).build()
        }
        fun songs() = SongSource.Factory(CoroutineScope(SupervisorJob() + Dispatchers.IO))
        music = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
        fun player(sound: SoundProcessor, first: Boolean) = ExoPlayer.Builder(app, renderers(sound))
            .setMediaSourceFactory(songs())
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(60_000, 180_000, 500, 1_500).build())
            .setAudioAttributes(music, first)
            .setHandleAudioBecomingNoisy(first)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            // A TV takes some seconds to begin.
            .setStuckPlayingDetectionTimeoutMs(60_000)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build().apply {
                // Shuffling moves the songs themselves, so the player always goes in order.
                // Some live streams only come with their picture, which is never shown.
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
                setShuffleOrder(ShuffleOrder.UnshuffledShuffleOrder(0))
            }
        exo = player(sound, true)
        exo.addListener(Events)
        exo.repeatMode = Prefs.repeat
        exo.shuffleModeEnabled = Prefs.shuffle
        fade = Crossfade(scope, { spareSound = SoundProcessor().also(::shape); player(spareSound, false) }, ::edges, ::swap)
        sounds = runCatching { json.decodeFromString<Kept>(keptFile.readText()) }.getOrElse { Kept(tone.first, tone.second) }
        restore()
        tune()
        watchOutputs()
        applySound()
        watchNetwork()
        scope.launch {
            while (true) {
                tick()
                delay(if (playing) 200 else 500)
            }
        }
    }

    // What the notification, lock screen and other devices show.
    private fun item(e: Entry): MediaItem {
        val t = e.track
        val meta = MediaMetadata.Builder()
            .setTitle(t.title)
            .setArtist(t.artist)
            .setAlbumTitle(t.album?.name)
            .setArtworkUri(Downloads.cover(t.id)?.let(Uri::fromFile) ?: t.thumbs.at(544)?.toUri())
            .setDurationMs(t.duration?.times(1000L))
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setMediaType(if (t.episode) MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE else MediaMetadata.MEDIA_TYPE_MUSIC)
            .setExtras(Bundle().apply { putBoolean("explicit", t.explicit) })
            .build()
        return MediaItem.Builder().setMediaId(t.id).setUri("tunr://${t.id}/").setMediaMetadata(meta).setTag(e).build()
    }

    private fun entries(tracks: List<Track>, order: Int, auto: Boolean = false, queued: Boolean = false) = tracks.mapIndexed { i, t -> Entry(t, ++keys, order + i, auto, queued) }

    // Whatever was still being added belongs to the old queue.
    private fun renew(): Int {
        filling?.cancel()
        filling = null
        mixing?.cancel()
        mixing = null
        chips = emptyList()
        choosing = null
        return ++round
    }

    // Items for songs asked for from outside the app, and which of them to start with.
    fun adopt(tracks: List<Track>, start: Int = 0, from: String = ""): Pair<List<MediaItem>, Int> {
        renew()
        this.from = from
        origin = ""
        val all = entries(tracks, 0)
        val first = all.getOrNull(start) ?: return all.map(::item) to 0
        if (!Prefs.shuffle) return all.map(::item) to start
        return (listOf(first) + shuffled(all - first, listOf(first))).map(::item) to 0
    }

    // Puts another version of a song in its place, as far in as it was.
    // The entry that last took its own song's place, as a song and its video do.
    var swapped = 0L
        private set

    fun swap(key: Long, t: Track, shift: Long = 0) {
        val i = queue.indexOfFirst { it.key == key }
        val old = queue.getOrNull(i) ?: return
        // A shorter version starts over rather than ending at once.
        val at = (exo.currentPosition + shift).coerceAtLeast(0).takeIf { it < (t.duration ?: Int.MAX_VALUE) * 1000L - 5_000 } ?: 0
        val mine = i == index
        swapped = ++keys
        exo.replaceMediaItem(i, item(old.copy(track = t, key = swapped)))
        if (mine) exo.seekTo(i, at)
    }

    fun skip(ms: Long) = seek((exo.currentPosition + ms).coerceIn(0, duration.coerceAtLeast(1) - 1))

    private fun nextOrder() = (queue.maxOfOrNull { it.order } ?: -1) + 1

    internal fun allowed(tracks: List<Track>, picked: Track? = null) = Hidden.list.leaves(tracks, picked).filter { it === picked || !Prefs.hideExplicit || !it.explicit }

    // What was just hidden leaves the queue, and stops playing.
    // What it returns puts them back where they were, unless something else plays by then.
    fun leaveHidden(): () -> Unit {
        val now = entry
        val gone = queue.withIndex().filter { (_, e) -> e.key != now?.key && Hidden.hides(e.track) }
        gone.forEach { remove(it.value.key) }
        if (now != null && Hidden.hides(now.track) && exo.hasNextMediaItem()) exo.seekToNextMediaItem()
        return { if (queue.any { it.key == now?.key }) gone.forEach { (at, e) -> putBack(e, at) } }
    }

    private fun shuffled(all: List<Entry>, before: List<Entry>) = if (Prefs.randomShuffle) all.shuffled() else spread(all, before, Random.Default) { it.track }

    // The songs queued by hand that are still to come, if they stay when something else is played.
    private fun kept(first: Track) = if (Prefs.keepQueued) queue.drop(index + 1).filter { it.queued && it.track.id != first.id } else emptyList()

    // Without a "start", from the first song that isn't hidden.
    fun play(tracks: List<Track>, start: Int? = null, from: String = "", shuffle: Boolean = false, radio: Boolean = false, origin: String = "") {
        val first = (if (start != null) tracks.getOrNull(start) else allowed(tracks).firstOrNull() ?: tracks.firstOrNull()) ?: return
        val list = allowed(tracks, first)
        val open = if (start == null && shuffle) null else first
        val kept = open?.let(::kept) ?: if (Prefs.keepQueued) queue.drop(index + 1).filter { it.queued } else emptyList()
        renew()
        problem = null
        failures = 0
        this.from = from
        this.origin = origin
        // A song that was queued already doesn't come twice.
        val ids = kept.mapTo(HashSet()) { it.track.id }
        var all = entries(list.filter { it === open || it.id !in ids }.ifEmpty { list }, 0, auto = radio)
        var at = all.indexOfFirst { it.track === first }.coerceAtLeast(0)
        if (shuffle) {
            all = shuffled(all, emptyList())
            at = 0
        } else if (Prefs.shuffle) {
            all = listOf(all[at]) + shuffled(all - all[at], listOf(all[at]))
            at = 0
        }
        if (shuffle && !Prefs.shuffle) {
            // Set first, so the old queue isn't shuffled on its way out.
            Prefs.shuffle = true
            exo.shuffleModeEnabled = true
        }
        val soon = kept.map { it.copy(key = ++keys, order = all[at].order) }
        exo.setMediaItems((all.take(at + 1) + soon + all.drop(at + 1)).map(::item), at, 0)
        go()
    }

    // One song, then more like it. Asked for again while it plays, it opens the player.
    // The song that's already on isn't started over: its player opens, and it goes on if it was paused.
    fun reopen(t: Track): Boolean {
        if (track?.id != t.id || problem != null) return false
        Nav.player = true
        if (!playing && !exo.playWhenReady) toggle()
        return true
    }

    fun playSong(t: Track, from: String = "", origin: String = "") {
        if (reopen(t)) return
        play(listOf(t), 0, from, origin = origin)
        if (Prefs.autoplay) fill(like = t)
    }

    fun startRadio(t: Track) {
        if (track?.id == t.id && queue.size > 1) {
            val kept = kept(t)
            renew()
            exo.removeMediaItems(index + 1, exo.mediaItemCount)
            exo.addMediaItems(kept.map(::item))
            if (index > 0) exo.removeMediaItems(0, index)
            from = app.getString(R.string.ui_radio)
            origin = ""
            go()
        } else {
            play(listOf(t), from = app.getString(R.string.ui_radio))
        }
        fill(force = true, like = t)
    }

    fun playMix(mix: String, title: String, origin: String = "") {
        val mine = renew()
        scope.launch {
            try {
                val r = Engine.ask<RadioPage>("radio", "id" to "", "mix" to mix)
                if (mine != round) return@launch
                play(allowed(r.tracks), from = title, radio = true, origin = origin)
                chips = r.chips
            } catch (e: EngineError) {
                Toasts.show(e)
            }
        }
    }

    // A playlist longer than its first page keeps being added while it plays.
    fun playAll(c: Collection, start: Int? = null, shuffle: Boolean = false) {
        play(c.tracks, start, c.title, shuffle, origin = (if (c.album) "album/" else "playlist/") + c.id)
        more(c.continuation ?: return)
    }

    // The songs just adopted are only in the queue once the media session puts them there.
    fun moreOnce(items: List<MediaItem>, next: String) = more(next) { exo.mediaItemCount > 0 && exo.getMediaItemAt(0).mediaId == items[0].mediaId }

    private fun more(first: String, there: () -> Boolean = { true }) {
        val mine = round
        var next = first
        filling = scope.launch {
            withTimeoutOrNull(10_000) { while (!there()) delay(50) } ?: return@launch
            try {
                while (true) {
                    val p = Engine.ask<TrackPage>("playlist_more", "continuation" to next)
                    if (mine != round) return@launch
                    val more = entries(allowed(p.tracks), nextOrder())
                    if (Prefs.shuffle) {
                        // Past the next song, which may be loading already, and those queued by hand.
                        var at = (index + 2).coerceAtMost(queue.size)
                        while (queue.getOrNull(at)?.queued == true) at++
                        exo.replaceMediaItems(at, exo.mediaItemCount, around(queue.drop(at) + more, ::stays) { shuffled(it, queue.take(at)) }.map(::item))
                    } else exo.addMediaItems(more.map(::item))
                    next = p.continuation ?: return@launch
                }
            } catch (e: EngineError) {
                Log.w("Tunr", "the rest of the playlist didn't load", e)
            }
        }
    }

    fun playNext(tracks: List<Track>) {
        if (queue.isEmpty()) return play(tracks)
        val list = allowed(tracks, tracks.singleOrNull())
        // A song that was still to come moves up instead of coming twice.
        val ids = list.mapTo(HashSet()) { it.id }
        queue.drop(index + 1).filter { it.track.id in ids }.forEach { remove(it.key) }
        exo.addMediaItems(index + 1, entries(list, nextOrder(), queued = true).map(::item))
    }

    // After what was picked, before what autoplay added; or before both, in the order added.
    fun enqueue(tracks: List<Track>) {
        if (queue.isEmpty()) return play(tracks)
        val soon = Prefs.queueNext
        val at = queue.withIndex().firstOrNull { (i, e) -> i > index && if (soon) !e.queued else e.auto }?.index ?: exo.mediaItemCount
        exo.addMediaItems(at, entries(allowed(tracks, tracks.singleOrNull()), nextOrder(), queued = true).map(::item))
    }

    fun remove(key: Long) {
        val i = queue.indexOfFirst { it.key == key }
        if (i >= 0) exo.removeMediaItem(i)
    }

    fun putBack(e: Entry, at: Int) {
        if (queue.none { it.key == e.key }) exo.addMediaItem(at.coerceIn(0, exo.mediaItemCount), item(e))
    }

    fun move(key: Long, to: Int) {
        val i = queue.indexOfFirst { it.key == key }
        if (i >= 0 && i != to) exo.moveMediaItem(i, to.coerceIn(0, queue.lastIndex))
    }

    fun clear() {
        renew()
        exo.stop()
        exo.clearMediaItems()
        Local.saveQueue(SavedQueue())
    }

    fun clearUpcoming() {
        renew()
        if (index + 1 < exo.mediaItemCount) exo.removeMediaItems(index + 1, exo.mediaItemCount)
    }

    fun jump(i: Int) {
        failures = 0
        exo.seekTo(i, 0)
        go()
    }

    private fun go() {
        exo.prepare()
        exo.play()
    }

    private var letGo = -MINUTE
    private var asked = -MINUTE

    // Play was pressed on the phone soon after something else, such as headphones, paused it.
    fun pressedPlay() {
        val now = SystemClock.elapsedRealtime()
        if (now - letGo < 30_000) asked = now
    }

    fun toggle() {
        if (exo.isPlaying || (exo.playWhenReady && exo.playbackState == Player.STATE_BUFFERING)) {
            exo.pause()
            letGo = -MINUTE
            return
        }
        pressedPlay()
        failures = 0
        problem = null
        if (exo.playbackState == Player.STATE_ENDED) exo.seekToDefaultPosition(if (queue.size > 1 && index == queue.lastIndex) 0 else index)
        go()
    }

    fun seek(ms: Long) {
        if (live) return
        exo.seekTo(ms)
        position = ms
    }

    fun next() {
        failures = 0
        if (exo.hasNextMediaItem()) {
            exo.seekToNextMediaItem()
            go()
        }
    }

    fun previous() {
        failures = 0
        exo.seekToPrevious()
        go()
    }

    fun toggleShuffle() {
        exo.shuffleModeEnabled = !exo.shuffleModeEnabled
    }

    // Off, on, and on with similar songs mixed in.
    fun cycleShuffle() {
        if (!Prefs.shuffle || Prefs.smart) return exo.setShuffleModeEnabled(!Prefs.shuffle)
        Prefs.smart = true
        mix()
        Toasts.show(app.getString(R.string.smart_on))
    }

    fun mixEvery(songs: Int) {
        if (songs == Prefs.smartEvery) return
        Prefs.smartEvery = songs
        if (!Prefs.smart) return
        mixing?.cancel()
        mixing = null
        queue.drop(index + 1).filter { it.mixed }.forEach { remove(it.key) }
        mix()
    }

    // Similar songs for the next time smart shuffle is turned on in this queue, and those it already had.
    private var similar: Pair<Int, Deferred<Result<List<Track>>>>? = null
    private val lately = HashSet<String>()
    private var latelyOf = -1

    // They are like any one of the listener's own songs, so it's others every time.
    private fun similar(): Deferred<Result<List<Track>>> {
        similar?.takeIf { it.first == round }?.let { return it.second }
        val id = seeds(queue.drop(index + 1), entry).random().track.id
        val mine = round
        return scope.async { runCatching { Engine.ask<RadioPage>("radio", "id" to id).tracks }.onFailure { if (similar?.first == mine) similar = null } }.also { similar = mine to it }
    }

    // Asked for while the player is open, so smart shuffle has them at once.
    fun warmMix() {
        if (track?.episode == false && !live && queue.size - index > Prefs.smartEvery) similar()
    }

    // Songs like the one that plays go between those to come, once none are left there.
    private fun mix() {
        val seed = track ?: return
        val rest = queue.drop(index + 1)
        if (!Prefs.smart || !Prefs.shuffle || seed.episode || live || mixing?.isActive == true) return
        if (rest.size < Prefs.smartEvery || rest.any { it.mixed }) return
        val mine = round
        mixing = scope.launch {
            try {
                val found = ArrayList<Track>()
                var tries = 0
                // Songs like one of them can all be in the queue already.
                while (found.size < 5 && tries++ < 3) {
                    val more = similar().await().getOrThrow()
                    if (mine != round || !Prefs.smart) return@launch
                    similar = null
                    val have = (queue.map { it.track.id } + found.map { it.id }).toHashSet()
                    found += allowed(more).filter { have.add(it.id) }
                }
                if (latelyOf != mine) lately.clear()
                latelyOf = mine
                val new = others(found, lately, Random.Default)
                val at = index + 1
                // From the last one on, so the places before it stay right.
                val slots = mixSlots(queue.size - at, new.size, Prefs.smartEvery)
                lately += new.take(slots.size).map { it.id }
                slots.zip(new).reversed().forEach { (n, t) -> exo.addMediaItem(at + n, item(Entry(t, ++keys, queue[at + n - 1].order, mixed = true))) }
                Log.i("Tunr", "smart shuffle mixed in ${slots.size} songs: ${new.take(slots.size).joinToString(" ") { it.id }}")
            } catch (e: EngineError) {
                Log.w("Tunr", "no songs to mix in", e)
            }
        }
    }

    // The part of this song that plays over and over.
    var part by mutableStateOf<Part?>(null)
        private set
    private var again: Job? = null

    private fun here() = track?.takeIf { !live }?.let { t -> part?.takeIf { it.id == t.id } ?: Part(t.id) }

    fun partFrom(at: Long) {
        part = here()?.from(at.coerceAtMost(duration - Part.SHORTEST))
    }

    fun partTo(at: Long) {
        part = here()?.to(at, duration - (500 * Prefs.speed).toLong())
    }

    fun partOff() {
        part = null
    }

    private fun repeatPart(p: Part) {
        val left = (((p.end ?: return) - exo.currentPosition) / Prefs.speed).toLong()
        if (left <= 0) return exo.seekTo(p.start)
        // The clock ticks too seldom to go back at the right moment.
        if (left < 260 && again?.isActive != true) again = scope.launch {
            delay(left)
            if (part == p && playing && exo.currentPosition >= p.end - 80) exo.seekTo(p.start)
        }
    }

    fun cycleRepeat() {
        exo.repeatMode = when (exo.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    private fun stays(e: Entry) = e.queued || e.mixed

    // The songs to come in another order. Those queued by hand and smart shuffle's stay where they are.
    fun mixUp() {
        val rest = queue.drop(index + 1)
        if (rest.size > 1) exo.replaceMediaItems(index + 1, queue.size, around(rest, ::stays) { shuffled(it, queue.take(index + 1)) }.map(::item))
    }

    private fun reshuffle(on: Boolean) {
        if (queue.size < 2) return
        val now = entry ?: return
        if (on) {
            mixUp()
        } else {
            // The queue here only follows the player after this, so it's read once and nothing is removed before.
            val sorted = inOrder(queue, now)
            val at = sorted.indexOf(now)
            val was = index
            val rest = queue.size - was - 1
            // The front goes first: the media session fails on a queue that ends before the song.
            exo.replaceMediaItems(0, was, sorted.take(at).map(::item))
            exo.replaceMediaItems(at + 1, at + 1 + rest, sorted.drop(at + 1).map(::item))
        }
    }

    // Songs that are as loud as each other blend better.
    fun setCrossfade(seconds: Int) {
        val before = Prefs.loudnessMode
        val (mode, byFade) = leveled(Prefs.crossfade, seconds, before, Prefs.fadeLevels)
        Prefs.crossfade = seconds
        Prefs.fadeLevels = byFade
        if (mode == before) return
        Prefs.loudness = mode.name
        applySound()
        Toasts.show("${app.getString(R.string.volume_leveling)}: ${app.getString(if (mode == io.github.xnick417x.tunr.data.Loudness.Off) R.string.level_off else R.string.level_normal)}")
    }

    fun setLeveling(mode: io.github.xnick417x.tunr.data.Loudness) {
        Prefs.loudness = mode.name
        Prefs.fadeLevels = false
        applySound()
    }

    fun setSpeed(speed: Float, semitones: Float) {
        Prefs.speed = speed
        Prefs.pitch = semitones
        applySound()
    }

    // The sounds of songs and outputs of their own. The settings hold the one that is in.
    var sounds by mutableStateOf(Kept())
        private set
    private var before = Eq() to Tempo()
    private var tuned: String? = null
    var output by mutableStateOf<Pair<String, String>?>(null)
        private set

    private var tone: Pair<Eq, Tempo>
        get() = Eq(Prefs.eqOn, Prefs.eq) to Tempo(Prefs.speed, Prefs.pitch, Prefs.bass, Prefs.reverb, Prefs.room)
        set(v) {
            val (eq, t) = v
            Prefs.eqOn = eq.on
            Prefs.eq = eq.gains
            Prefs.speed = t.speed
            Prefs.pitch = t.pitch
            Prefs.bass = t.bass
            Prefs.reverb = t.reverb
            Prefs.room = t.room
        }

    private val keptFile get() = App.folder("sounds.json")

    private fun store(k: Kept) {
        if (k == sounds) return
        sounds = k
        scope.launch(Dispatchers.IO) { synchronized(keptFile.path.intern()) { runCatching { keptFile.writeText(json.encodeToString(sounds)) }.onFailure { Log.w("Tunr", "the sounds aren't saved", it) } } }
    }

    // What this song has here comes in. What it had when it came on is what the next ones go on with.
    private fun tune() {
        tuned = track?.id
        before = sounds.usual(output?.first)
        tone = sounds.live(tuned, output?.first)
    }

    // Back to normal is for the next songs too, also when this one gets a sound of its own after it.
    fun settle() {
        before = sounds.usual(output?.first)
    }

    fun remember(on: Boolean) {
        val t = track ?: return
        store(if (on) sounds.remember(SongSound(t.id, t.title, t.artist, tone.first, tone.second), output?.first, before) else sounds.forget(t.id))
        tune()
        applySound()
    }

    fun forget(id: String) {
        store(sounds.forget(id))
        tune()
        applySound()
    }

    fun keepHere(on: Boolean) {
        val o = output ?: return
        store(sounds.keep(o.first, on, tone.first))
        tune()
        applySound()
    }

    // Headphones and speakers come and go. The one Android plays on is the one that was connected for it.
    private fun watchOutputs() {
        val audio = app.getSystemService(AudioManager::class.java)
        fun look() {
            val all = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val d = OUTPUTS.firstNotNullOfOrNull { types -> all.find { it.type in types } }
            val wired = d != null && d.type in OUTPUTS[2]
            val name = if (wired) App.text(R.string.headphones) else d?.productName?.toString().orEmpty()
            val now = d?.let { (if (wired) "wired" else if (it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) "speaker" else name) to name }
            if (now == output) return
            output = now
            if (now != null) store(sounds.arrive(now.first))
            tune()
            applySound()
        }
        audio.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = look()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = look()
        }, null)
        look()
    }

    private val OUTPUTS = listOf(
        listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID),
        listOf(AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE),
        listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET),
        listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER),
    )

    // The same song at the same place, with its sound going where it now should.
    fun reopen() {
        fade.cut()
        if (exo.playbackState != Player.STATE_IDLE) {
            exo.stop()
            exo.prepare()
        }
        onSwap?.invoke(exo)
    }

    fun playOn(screen: Screen?) = Cast.play(scope, app, screen)

    fun tvVolume(v: Float) = Cast.setVolume(scope, v)

    fun applySound() {
        // A change of the controls is kept where the sound that's in comes from.
        if (tuned == track?.id) store(sounds.change(tuned, output?.first, tone))
        // A live stream has nothing ahead to play faster into.
        exo.playbackParameters = PlaybackParameters(if (exo.isCurrentMediaItemLive) 1f else Prefs.speed, 2f.pow(Prefs.pitch / 12))
        exo.skipSilenceEnabled = Prefs.skipSilence
        shape(sound)
    }

    private fun shape(s: SoundProcessor) {
        val mode = Prefs.loudnessMode
        val loud = track?.let { Streams.known[it.id]?.loudness }
        val gain = if (mode == io.github.xnick417x.tunr.data.Loudness.Off || loud == null) 0f else (mode.offset - loud).coerceAtMost(6f)
        s.set(gain, Prefs.gains.takeIf { Prefs.eqOn }, Prefs.bass, Reverb.Want(Prefs.reverb, Prefs.room), Stereo.Want(Prefs.crossfeed, Prefs.mono, Prefs.balance))
    }

    private suspend fun edges(now: Int, then: Int): Edges = coroutineScope {
        val (a, b) = (queue.getOrNull(now)?.track ?: return@coroutineScope Edges()) to (queue.getOrNull(then)?.track ?: return@coroutineScope Edges())
        val end = async { Listen.ending(a.id)?.let { (end, fade) -> (end * 1000).toLong() to (fade * 1000).toLong() } }
        val start = async { Listen.beginning(b.id)?.let { (it * 1000).toLong() } ?: 0 }
        // An opening without music is left out but for its end, so the music begins in the middle of the fade.
        val left = async { if (Prefs.skipNonMusic && b.moves) withTimeoutOrNull(4_000) { runCatching { parts(b) }.getOrNull() }.orEmpty() else emptyList() }
        val last = skips.filter { it.size == 2 && it[1] * 1000 > duration - 3_000 }.minOfOrNull { (it[0] * 1000).toLong() }
        val (over, fade) = end.await() ?: (null to 0L)
        val sooner = last != null && (over == null || last < over)
        Edges(if (sooner) last else over, maxOf(start.await(), opening(left.await()) - Crossfade.LASTS / 3), if (sooner) 0 else fade)
    }

    private suspend fun parts(t: Track) = Engine.ask<List<List<Double>>>("sponsor", "id" to t.id, "duration" to (t.duration ?: 0))

    // The queue goes on in "next", for the screens and for Android. Gives back the player that had it.
    private fun swap(next: ExoPlayer): ExoPlayer {
        val old = exo
        old.removeListener(Events)
        old.setHandleAudioBecomingNoisy(false)
        old.setAudioAttributes(music, false)
        exo = next
        sound = spareSound.also { spareSound = sound }
        next.setAudioAttributes(music, true)
        next.setHandleAudioBecomingNoisy(true)
        // They can have been changed after it was made ready.
        next.repeatMode = Prefs.repeat
        next.shuffleModeEnabled = Prefs.shuffle
        next.playWhenReady = true
        next.addListener(Events)
        onSwap?.invoke(next)
        Events.onTimelineChanged(next.currentTimeline, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED)
        swapping = true
        Events.onMediaItemTransition(next.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        swapping = false
        cameIn = true
        live = false
        playing = true
        return old
    }

    private var swapping = false

    // This song came in by a crossfade, which left out what it should of its opening.
    private var cameIn = false

    fun sleep(minutes: Int) {
        sleeper?.cancel()
        sleepAtEnd = minutes < 0
        exo.pauseAtEndOfMediaItems = minutes < 0
        sleepAt = if (minutes > 0) SystemClock.elapsedRealtime() + minutes * 60_000L else 0
        if (minutes > 0) sleeper = scope.launch {
            delay(minutes * 60_000L)
            exo.pause()
            sleepAt = 0
        }
    }

    // Songs like the last one or the given one, once the queue is about to run out.
    private fun fill(force: Boolean = false, like: Track? = null) {
        if (filling?.isActive == true || queue.isEmpty()) return
        if (!force && (!Prefs.autoplay || exo.repeatMode != Player.REPEAT_MODE_OFF || queue.size - index > 2)) return
        val seed = like ?: queue.last().track
        if (seed.episode && !force) return
        val mine = round
        filling = scope.launch {
            try {
                val have = queue.mapTo(HashSet()) { it.track.id }
                if (!force && Prefs.autoplayRelated) {
                    val next = related(seed, have)
                    if (mine != round) return@launch
                    if (next != null) {
                        exo.addMediaItems(entries(listOf(next), nextOrder(), auto = true).map(::item))
                        return@launch mix()
                    }
                }
                val r = Engine.ask<RadioPage>("radio", "id" to seed.id)
                val more = allowed(r.tracks).filter { have.add(it.id) }
                if (mine != round) return@launch
                exo.addMediaItems(entries(more, nextOrder(), auto = true).map(::item))
                chips = r.chips
                mix()
            } catch (e: EngineError) {
                Log.w("Tunr", "no similar songs", e)
            }
        }
    }

    private suspend fun related(seed: Track, have: Set<String>): Track? = try {
        someone(allowed(Engine.ask<List<Track>>("related_songs", "id" to seed.id)), seed, have, Random.Default).also { Log.i("Tunr", "autoplay from related: ${it?.id}") }
    } catch (e: EngineError) {
        Log.w("Tunr", "nothing related, asking a radio", e)
        null
    }

    // Another mix takes the place of the radio's songs to come; the ones picked by hand stay.
    fun pick(c: RadioChip) {
        val seed = track ?: return
        filling?.cancel()
        val mine = ++round
        choosing = c.mix
        filling = scope.launch {
            try {
                suspend fun songs(mix: String?) = allowed(Engine.ask<RadioPage>("radio", "id" to seed.id, "mix" to mix).tracks).filter { it.id != seed.id }
                val mixed = songs(c.mix)
                val found = mixed.ifEmpty { songs(null) }
                if (mine != round) return@launch
                val kept = queue.drop(index + 1).filterNot { it.auto }
                val have = (queue.take(index + 1) + kept).mapTo(HashSet()) { it.track.id }
                // A mix with nothing new leaves the songs to come where they are.
                val fresh = found.filter { have.add(it.id) }.ifEmpty { return@launch }
                val rest = kept + entries(fresh, nextOrder(), auto = true)
                exo.replaceMediaItems(index + 1, exo.mediaItemCount, rest.map(::item))
                // Without songs of its own it is the song's radio again, which comes first.
                chips = chips.mapIndexed { i, x -> x.copy(selected = if (mixed.isEmpty()) i == 0 else x.mix == c.mix) }
            } catch (e: EngineError) {
                if (mine == round) Toasts.show(e)
            } finally {
                if (mine == round) choosing = null
            }
        }
    }

    // For a computer: what there is to play, in the order it plays.
    internal fun handOver(): LinkQueue? {
        if (track == null || live) return null
        val order = if (Prefs.shuffle) queue.sortedBy { it.order }.map { it.track.id } else null
        return LinkQueue(queue.map { it.track }, index, exo.currentPosition.coerceAtLeast(0), exo.playWhenReady, repeats, order, from.ifEmpty { null })
    }

    internal fun takeOver(q: LinkQueue, play: Boolean) {
        renew()
        problem = null
        failures = 0
        from = q.title.orEmpty()
        origin = ""
        val places = q.places()
        // Emptied first, as switching shuffle would reorder the old queue.
        exo.clearMediaItems()
        exo.shuffleModeEnabled = places != null
        exo.repeatMode = q.repeat.mode
        exo.setMediaItems(q.items.mapIndexed { i, t -> Entry(t, ++keys, places?.get(i) ?: i) }.map(::item), q.index, q.pos)
        exo.playWhenReady = play
        exo.prepare()
    }

    private val repeats get() = LinkRepeat.entries.first { it.mode == exo.repeatMode }

    private val audio get() = app.getSystemService(android.media.AudioManager::class.java)
    private val loudest get() = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    private var volumeAsked = -1 to 0f

    // For a computer that shows this phone: what plays here.
    internal fun told(): LinkState {
        val step = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        // A slider there stays where it was put, though the phone has fewer steps.
        val volume = if (Cast.on) Cast.volume else if (volumeAsked.first == step) volumeAsked.second else step / loudest.toFloat()
        val t = track ?: return LinkState(volume = volume)
        val waits = !exo.isPlaying && exo.playWhenReady && exo.playbackState == Player.STATE_BUFFERING
        return LinkState(
            t, index, queue.size, exo.isPlaying, waits, exo.currentPosition.coerceAtLeast(0), if (live) 0 else duration, Likes.liked(t), Likes.of(t) == "dislike", repeats,
            Prefs.shuffle, volume, queue = queueNumber(queue.map { it.track.id }, index), speed = exo.playbackParameters.speed,
        )
    }

    // What a computer asks of the phone. Null when it's done, or why not.
    internal fun asked(cmd: LinkCmd, mayStart: Boolean): String? {
        if (cmd is LinkCmd.Volume) {
            if (Cast.on) {
                tvVolume(cmd.value)
                return null
            }
            val step = Math.round(cmd.value * loudest).coerceAtLeast(if (cmd.value > 0) 1 else 0)
            runCatching { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, step, 0) }
            volumeAsked = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) to cmd.value
            return null
        }
        val t = track ?: return LinkAnswers.EMPTY
        fun there(i: Int, id: String) = queue.getOrNull(i)?.takeIf { it.track.id == id }
        when (cmd) {
            LinkCmd.Pause, LinkCmd.Moved -> exo.pause()
            LinkCmd.Shuffle -> toggleShuffle()
            is LinkCmd.Seek -> seek(if (duration > 0) cmd.pos.coerceAtMost(duration) else cmd.pos)
            is LinkCmd.Repeat -> exo.repeatMode = cmd.mode.mode
            is LinkCmd.Like -> Likes.rate(t, if (cmd.on) "like" else "none")
            is LinkCmd.Dislike -> Likes.rate(t, if (cmd.on) "dislike" else "none")
            is LinkCmd.Remove -> remove(there(cmd.index, cmd.id)?.takeIf { cmd.index != index }?.key ?: return LinkAnswers.MOVED)
            is LinkCmd.Move -> move(there(cmd.from, cmd.id)?.key ?: return LinkAnswers.MOVED, cmd.to)
            is LinkCmd.Add -> if (cmd.next) playNext(listOf(cmd.track)) else enqueue(listOf(cmd.track))
            is LinkCmd.Effects -> return LinkAnswers.BAD
            else -> {
                if (!mayStart) return LinkAnswers.AWAY
                when (cmd) {
                    LinkCmd.Next -> next()
                    LinkCmd.Prev -> previous()
                    is LinkCmd.Jump -> if (there(cmd.index, cmd.id) == null) return LinkAnswers.MOVED else jump(cmd.index)
                    else -> if (!exo.isPlaying) toggle()
                }
            }
        }
        return null
    }

    private fun restore() {
        val saved = Local.loadQueue() ?: return
        if (saved.tracks.isEmpty()) return
        from = saved.from
        origin = saved.origin
        val all = saved.tracks.mapIndexed { i, t -> Entry(t, ++keys, saved.order.getOrElse(i) { i }, auto = i in saved.auto, queued = i in saved.queued, mixed = i in saved.mixed) }
        exo.setMediaItems(all.map(::item), saved.index.coerceIn(all.indices), saved.position)
        position = saved.position
    }

    fun save() {
        if (!::exo.isInitialized) return
        Local.saveQueue(SavedQueue(queue.map { it.track }, queue.map { it.order }, index, place, from, queue.indices.filter { queue[it].mixed }, queue.indices.filter { queue[it].queued }, origin, queue.indices.filter { queue[it].auto }))
    }

    fun like(on: Boolean? = null) {
        val t = track ?: return
        Likes.rate(t, if (on ?: !Likes.liked(t)) "like" else "none")
    }

    private fun watchNetwork() {
        val net = app.getSystemService(ConnectivityManager::class.java)
        net.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    if (!offline) return@launch
                    offline = false
                    problem = null
                    delay(800)
                    if (exo.playbackState == Player.STATE_IDLE && queue.isNotEmpty()) exo.prepare()
                }
            }
        })
    }

    private var lastTick = 0L
    private var kept = 0L

    private fun tick() {
        position = place
        duration = if (live) 0 else exo.duration.takeIf { it > 0 } ?: track?.duration?.times(1000L) ?: 0
        val now = SystemClock.elapsedRealtime()
        val step = ((now - lastTick) / 1000.0).coerceAtMost(1.0)
        lastTick = now
        val t = track ?: return
        if (!playing) return
        val s = position / 1000.0
        val may = !live && !t.episode && !sleepAtEnd && exo.repeatMode != Player.REPEAT_MODE_ONE && part?.end == null
        // With a crossfade, an ending without music isn't jumped over, as the next song comes in there.
        val fades = may && Prefs.crossfade > 0 && !Cast.on && exo.hasNextMediaItem()
        val loop = part?.takeIf { it.end != null && it.id == t.id }
        if (loop != null) repeatPart(loop)
        else skips.firstOrNull { it.size == 2 && s >= it[0] && s < it[1] - 0.5 && !(cameIn && it[1] * 1000 <= opening(skips)) && !(fades && it[1] * 1000 > duration - 3_000) }?.let { exo.seekTo((it[1] * 1000).toLong()) }
        heardAt = s
        fade.look(exo, queue.takeIf { may && !Cast.on })
        // It went on to the next song just now.
        if (track !== t) return
        if (t.episode && now - kept > 5_000) {
            kept = now
            Local.leave(t.id, position.takeIf { it < duration - 20_000 })
        }
        val before = heard
        heard += step
        Plays.tick(t, (step * 1000).toLong(), position, duration, live)
        if (before < 10 && heard >= 10 && noted != t.id) {
            noted = t.id
            Local.played(t)
            if (!live) Streams.heard(t)
        }
        report(t, s)
    }

    // Tells YouTube Music what was heard, as its web player does.
    private fun report(t: Track, s: Double) {
        if (!Prefs.signedIn || !Prefs.reportPlays) return
        if (reported != t.id) {
            reported = t.id
            watch = null
            watched = 0.0
            watchStart = s
            watchBegan = SystemClock.elapsedRealtime()
            scope.launch {
                runCatching { Engine.ask<Watch>("report_play", "id" to t.id) }.onSuccess { if (reported == t.id) watch = it }
            }
            return
        }
        val w = watch ?: return
        val due = w.first.firstOrNull { it > watched } ?: (watched + w.every)
        if (heard >= due) {
            flush(t.id, s, false)
            watched = heard
        }
    }

    private fun flush(id: String, to: Double, last: Boolean) {
        if (watch == null || reported != id || to <= watchStart) return
        val start = watchStart
        watchStart = to
        val gone = (SystemClock.elapsedRealtime() - watchBegan) / 1000.0
        scope.launch { runCatching { Engine.call("report_time", "id" to id, "from" to start, "to" to to, "elapsed" to gone, "last" to last) } }
    }

    private fun started(t: Track?) {
        heard = 0.0
        tries = 0
        triedAt = 0.0
        skips = emptyList()
        if (part?.id != t?.id) part = null
        exo.setMaxSeekToPreviousPositionMs(3_000)
        reported = null
        noted = null
        tune()
        applySound()
        if (!Now.away) Lyric.load(t)
        t ?: return
        if (t.episode && exo.currentPosition < 1_000) Local.place(t.id).takeIf { it > 15_000 }?.let(::seek)
        Likes.look(t)
        if (Prefs.skipNonMusic && (t.video || t.musicVideo)) scope.launch {
            val found = runCatching { parts(t) }.getOrDefault(emptyList())
            if (track?.id != t.id) return@launch
            skips = found
            exo.setMaxSeekToPreviousPositionMs(opening(found) + 3_000)
        }
        // The next song's is looked for early.
        if (exo.hasNextMediaItem()) queue.getOrNull(exo.nextMediaItemIndex)?.track?.let(Sources::look)
        fill()
        mix()
    }

    private fun failed(e: PlaybackException) {
        val causes = generateSequence<Throwable>(e) { it.cause }.toList()
        val t = track ?: return
        val refused = causes.firstNotNullOfOrNull { it as? Refused }
        val why = causes.firstNotNullOfOrNull { it as? EngineError }
        val lost = causes.any { it is Unreached } && tries < 3
        val unreachable = !lost && (why?.offline == true || (refused == null && why == null && causes.any { it is java.net.UnknownHostException || it is java.net.SocketException || it is java.net.SocketTimeoutException }))
        Log.w("Tunr", "can't play ${t.id}: ${refused?.message ?: why?.message ?: e.errorCodeName}", e.takeIf { refused == null && why == null })
        if (unreachable) {
            offline = true
            problem = EngineError("offline", app.getString(R.string.nav_offline))
            Toasts.show(problem!!)
            return
        }
        // Paused or cut off for longer than a live stream looks back: on from what is live.
        if (exo.isCurrentMediaItemLive) exo.seekToDefaultPosition()
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            exo.prepare()
            return
        }
        // One that has played on since the last trouble gets all its chances again.
        if (heard - triedAt > 60) tries = 0
        triedAt = heard
        // Refused for the first time, the next try is of another stream, and there are only so many.
        val another = refused != null && Streams.known[t.id]?.let { turnedDown.add(t.id to it.source) } == true
        // A new address, or another kind of stream, usually plays.
        if (why == null && (another || tries++ < 3)) {
            scope.launch {
                if (lost) runCatching { Engine.call("ipv6_lost") }
                Streams.known[t.id]?.takeIf { it.source == Sources.MINE }?.let { Sources.failed(t.id, it, e) }
                Streams.known[t.id]?.let { s -> if (refused != null) runCatching { Engine.call("stream_refused", "id" to t.id, "source" to s.source) } }
                Streams.forget(t.id)
                if (track?.id == t.id) exo.prepare()
            }
            return
        }
        val told = why ?: EngineError("other", app.getString(R.string.cant_play, t.title))
        problem = told
        Toasts.show(told)
        if (++failures < 3 && exo.hasNextMediaItem() && exo.playWhenReady) {
            exo.seekToNextMediaItem()
            exo.prepare()
        }
    }

    private const val MINUTE = 60_000L

    private object Events : Player.Listener {
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
            queue = List(exo.mediaItemCount) { exo.getMediaItemAt(it).localConfiguration?.tag as Entry }
            index = exo.currentMediaItemIndex
            save()
        }

        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            reported?.let { flush(it, heardAt, true) }
            index = exo.currentMediaItemIndex
            live = exo.isCurrentMediaItemLive
            position = place
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) failures = 0
            val entry = item?.localConfiguration?.tag as? Entry
            // A queue edit around the same song isn't a new play of it.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && entry != null && entry.key == current) return
            current = entry?.key ?: 0
            if (!swapping) {
                fade.cut()
                cameIn = false
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) fade.passed()
            }
            Plays.over(if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) PlayEnd.Done else PlayEnd.Changed)
            started(entry?.track)
            save()
        }

        private var current = 0L
        private var paused = 0L

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            position = if (live) 0 else new.positionMs
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                fade.cut()
                cameIn = false
            }
            if (reason == Player.DISCONTINUITY_REASON_SEEK && old.mediaItemIndex == new.mediaItemIndex) watchStart = new.positionMs / 1000.0
        }

        override fun onEvents(player: Player, events: Player.Events) {
            live = player.isCurrentMediaItemLive
            playing = player.isPlaying
            if (player.playbackState == Player.STATE_ENDED) Plays.over(PlayEnd.Done)
            loading = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING
            index = player.currentMediaItemIndex
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                problem = null
                applySound()
            } else {
                save()
            }
        }

        override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) {
            Log.i("Tunr", "${if (on) "play" else "pause"}, reason $reason")
            if (on && exo.isCurrentMediaItemLive && SystemClock.elapsedRealtime() - paused > 5_000) exo.seekToDefaultPosition()
            if (!on) {
                val now = SystemClock.elapsedRealtime()
                paused = now
                // Headphones put away pause first and disconnect seconds later, which would pause again.
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY && now - asked < 12_000) {
                    asked = -MINUTE
                    scope.launch { exo.play() }
                    return
                }
                letGo = now
            }
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                sleep(0)
                if (exo.hasNextMediaItem()) exo.seekToNextMediaItem()
            }
        }

        override fun onRepeatModeChanged(mode: Int) {
            Prefs.repeat = mode
            fill()
        }

        override fun onShuffleModeEnabledChanged(on: Boolean) {
            if (Prefs.shuffle == on) return
            Prefs.shuffle = on
            if (!on) Prefs.smart = false
            reshuffle(on)
        }

        override fun onPlayerError(error: PlaybackException) = failed(error)
    }
}
