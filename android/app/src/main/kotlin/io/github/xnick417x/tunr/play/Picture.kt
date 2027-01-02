package io.github.xnick417x.tunr.play

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import android.util.Log
import android.view.TextureView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.VideoSize
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import io.github.xnick417x.tunr.R
import io.github.xnick417x.tunr.data.Prefs
import io.github.xnick417x.tunr.data.Stream
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.engine.Engine
import io.github.xnick417x.tunr.engine.EngineError
import io.github.xnick417x.tunr.ui.Toasts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

// A music video's picture, kept in step with the sound the song's own player makes.
object Picture {
    var ready by mutableStateOf(false)
        private set
    var ratio by mutableFloatStateOf(16 / 9f)
        private set
    var full by mutableStateOf(false)

    // Whether some part of the screen shows the picture now.
    var shown by mutableStateOf(false)
        private set

    // The video that last failed, whose cover is shown until it is asked for again.
    private var failed by mutableStateOf<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var exo: ExoPlayer? = null
    private var view: TextureView? = null
    private var job: Job? = null

    // What the player has open, and since when it rests.
    private class Held(val id: String, val segments: Boolean, val slow: Boolean, val live: Boolean)
    private var held: Held? = null
    private var resting = 0L
    private var asked = 0L

    // After a rest the picture from before comes first, until the player is where the song is.
    private var old = false

    // The episode or station whose picture was asked for. Others stay with their sound.
    private var episode by mutableStateOf<String?>(null)

    fun wanted(t: Track?) = !Now.away && t != null && t.id != failed && if (alone(t)) t.id == episode else Prefs.pictures && t.moves

    // Lists such as the history don't say what is live, but the player knows.
    private fun alone(t: Track) = t.episode || !t.moves && (t.live != null || Now.live && Now.track?.id == t.id)

    fun ask(t: Track) {
        failed = null
        if (alone(t)) episode = t.id else Prefs.pictures = true
    }

    fun leave(t: Track) {
        if (alone(t)) episode = null else Prefs.pictures = false
    }

    fun open(context: Context, t: Track) {
        asked = SystemClock.elapsedRealtime()
        val app = context.applicationContext
        val (made, had) = exo to held
        if (made != null && had != null && had.id == t.id && resting > 0 && SystemClock.elapsedRealtime() - resting < LONGEST_REST) {
            resting = 0
            old = true
            job = scope.launch {
                try {
                    play(app, t, made, had)
                } catch (e: EngineError) {
                    gone(app, t)
                }
            }
            return
        }
        close()
        job = scope.launch {
            try {
                show(app, t, false)
            } catch (e: EngineError) {
                Log.w("Tunr", "no picture for ${t.id}: ${e.message}")
                gone(app, t)
            }
        }
    }

    fun close() {
        job?.cancel()
        job = null
        ready = false
        exo?.release()
        exo = null
        held = null
        resting = 0
        old = false
    }

    private fun seen(t: Track) {
        ready = true
        if (asked > 0) Log.i("Tunr", "the picture of ${t.id} shows after ${SystemClock.elapsedRealtime() - asked} ms")
        asked = 0
    }

    // Not seen for now: it stands still, and goes on where the song is then.
    fun rest() {
        job?.cancel()
        job = null
        ready = false
        // What was live is soon gone.
        if (held?.live != false) return close()
        exo?.playWhenReady = false
        resting = SystemClock.elapsedRealtime()
    }

    fun rests(of: (String) -> Boolean) = resting > 0 && held?.let { of(it.id) } == true

    fun attach(v: TextureView) {
        view = v
        shown = true
        exo?.setVideoTextureView(v)
    }

    fun detach(v: TextureView) {
        if (view !== v) return
        view = null
        shown = false
        exo?.clearVideoTextureView(v)
    }

    private fun gone(app: Context, t: Track) {
        close()
        failed = t.id
        full = false
        Toasts.show(app.getString(R.string.video_failed))
    }

    private suspend fun show(app: Context, t: Track, segments: Boolean, slow: Boolean = false) {
        val metered = app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
        val s = Engine.ask<Stream>("video", "id" to t.id, "height" to if (slow || Streams.saving) 360 else if (metered) 480 else 1080, "segments" to segments).also { Streams.held(it) }
        if (s.width > 0 && s.height > 0) ratio = s.width.toFloat() / s.height
        val data = DataSource.Factory { PictureData(s) }
        val parts = s.segments.isNotEmpty()
        // Its speed follows the song's, not the broadcast's.
        val steady = MediaItem.LiveConfiguration.Builder().setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build()
        val item = if (s.live) MediaItem.Builder().setUri(s.url).setLiveConfiguration(steady).build() else MediaItem.fromUri("tunr://${t.id}/" + if (parts) "video.m3u8" else "video")
        val made = ExoPlayer.Builder(app).build()
        exo = made
        made.trackSelectionParameters = made.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        made.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) ratio = size.width * size.pixelWidthHeightRatio / size.height
            }

            override fun onRenderedFirstFrame() {
                if (!old) seen(t)
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (!old || state != Player.STATE_READY || resting > 0) return
                old = false
                seen(t)
            }

            override fun onPlayerError(e: PlaybackException) {
                if (resting > 0) return close()
                if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    made.seekToDefaultPosition()
                    return made.prepare()
                }
                val refused = generateSequence<Throwable>(e) { it.cause }.any { it is Refused }
                Log.w("Tunr", "the picture of ${t.id} stopped: ${e.errorCodeName}")
                if (!refused || segments) return gone(app, t)
                // Files are cut off on some networks; the same picture in parts isn't.
                close()
                job = scope.launch { runCatching { show(app, t, true, slow) }.onFailure { if (it is EngineError) gone(app, t) } }
            }
        })
        view?.let(made::setVideoTextureView)
        made.setMediaSource(if (parts || s.live) HlsMediaSource.Factory(data).setAllowChunklessPreparation(false).createMediaSource(item) else ProgressiveMediaSource.Factory(data).createMediaSource(item))
        made.prepare()
        play(app, t, made, Held(t.id, segments, slow, s.live).also { held = it })
    }

    private suspend fun play(app: Context, t: Track, made: ExoPlayer, how: Held) {
        if (!how.live) made.seekTo(Playback.exo.currentPosition + if (Playback.exo.isPlaying) FIRST_LEAD else 0)
        follow(made, how.slow)
        // Too slow for this size: a smaller picture instead.
        close()
        job = scope.launch {
            try {
                show(app, t, how.segments, true)
            } catch (e: EngineError) {
                gone(app, t)
            }
        }
    }

    // Where the song is on the picture's own clock. Two playlists of one broadcast begin at different times.
    private fun there(song: Player, p: Player): Long {
        val at = song.currentPosition
        if (!song.isCurrentMediaItemLive || p.currentTimeline.isEmpty) return at
        val (here, its) = began(song) to began(p)
        return if (here != C.TIME_UNSET && its != C.TIME_UNSET) at + here - its else at + p.duration - song.duration
    }

    private fun began(p: Player) = p.currentTimeline.getWindow(p.currentMediaItemIndex, Timeline.Window()).windowStartTimeMs

    // Small gaps close by playing a touch faster or slower. After a large one the picture
    // lands ahead of the song and waits for it. Returns when it keeps falling behind.
    private suspend fun follow(p: ExoPlayer, last: Boolean) {
        val song = Playback.exo
        val jumps = ArrayDeque<Long>()
        var jumped = SystemClock.elapsedRealtime()
        var lead = FIRST_LEAD
        var landing = true
        var waiting = false
        var heard = there(song, p)
        var looked = jumped
        while (true) {
            val on = song.isPlaying
            val now = SystemClock.elapsedRealtime()
            val base = song.playbackParameters.speed
            val at = there(song, p)
            val sought = abs(at - heard - if (on) ((now - looked) * base).toLong() else 0) > 1_000
            heard = at
            looked = now
            if (p.playbackState == Player.STATE_READY) {
                val gap = at - p.currentPosition
                if (landing) {
                    lead = ((now - jumped) * base * 1.3f).toLong().coerceIn(300, 8_000)
                    landing = false
                    waiting = gap < 0
                }
                waiting = waiting && on && gap < -40
                if (if (waiting) gap < -10_000 else abs(gap) > if (on) 900 else 60) {
                    if (on && !sought) {
                        Log.i("Tunr", "the picture is $gap ms behind")
                        jumps.removeAll { now - it > 20_000 }
                        jumps += now
                        if (jumps.size > 2 && !last) return
                    }
                    // Of a broadcast, nothing is there yet past its end.
                    p.seekTo((at + if (on) lead else 0).let { if (p.isCurrentMediaItemLive && p.duration > 0) it.coerceIn(0, p.duration) else it })
                    jumped = now
                    landing = true
                    waiting = false
                } else {
                    val speed = if (abs(gap) < 40) base else base * (1 + (gap / 2_000f).coerceIn(-0.15f, 0.15f))
                    if (!waiting && p.playbackParameters.speed != speed) p.playbackParameters = PlaybackParameters(speed)
                }
            } else if (p.playbackState == Player.STATE_ENDED && at < p.duration - 1_000) {
                p.seekTo(at)
            }
            val go = on && !waiting && !landing
            if (p.playWhenReady != go) p.playWhenReady = go
            delay(if (waiting || landing) 40 else 250)
        }
    }

    private const val FIRST_LEAD = 1_000L

    // Its address may have run out after longer.
    private const val LONGEST_REST = 600_000L
}

// The list of a picture's parts, or its bytes from YouTube.
private class PictureData(private val stream: Stream) : DataSource {
    private var open: DataSource? = null
    private val listeners = mutableListOf<TransferListener>()

    override fun addTransferListener(l: TransferListener) {
        listeners += l
    }

    override fun open(spec: DataSpec): Long {
        val source = if (!stream.live && spec.uri.lastPathSegment == "video.m3u8") ByteArrayDataSource(Streams.playlist(stream, "ts")) else Fetch(stream)
        listeners.forEach(source::addTransferListener)
        open = source
        return source.open(spec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int) = open!!.read(buffer, offset, length)

    override fun getUri() = open?.uri

    override fun close() {
        open?.close()
        open = null
    }
}
