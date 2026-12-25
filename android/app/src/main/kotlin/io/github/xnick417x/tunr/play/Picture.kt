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

    fun wanted(t: Track?) = Prefs.pictures && t != null && t.moves && t.id != failed

    fun ask() {
        failed = null
        Prefs.pictures = true
    }

    fun open(context: Context, t: Track) {
        close()
        val app = context.applicationContext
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
    }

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

    private suspend fun show(app: Context, t: Track, segments: Boolean) {
        val metered = app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
        val s = Engine.ask<Stream>("video", "id" to t.id, "height" to if (metered) 480 else 1080, "segments" to segments).also { Streams.held(it) }
        val data = DataSource.Factory { PictureData(s) }
        val parts = s.segments.isNotEmpty()
        val item = MediaItem.fromUri("tunr://${t.id}/" + if (parts) "video.m3u8" else "video")
        val made = ExoPlayer.Builder(app).build()
        exo = made
        made.trackSelectionParameters = made.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        made.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) ratio = size.width * size.pixelWidthHeightRatio / size.height
            }

            override fun onRenderedFirstFrame() {
                ready = true
            }

            override fun onPlayerError(e: PlaybackException) {
                val refused = generateSequence<Throwable>(e) { it.cause }.any { it is Refused }
                Log.w("Tunr", "the picture of ${t.id} stopped: ${e.errorCodeName}")
                if (!refused || segments) return gone(app, t)
                // Files are cut off on some networks; the same picture in parts isn't.
                close()
                job = scope.launch { runCatching { show(app, t, true) }.onFailure { if (it is EngineError) gone(app, t) } }
            }
        })
        view?.let(made::setVideoTextureView)
        made.setMediaSource(if (parts) HlsMediaSource.Factory(data).setAllowChunklessPreparation(false).createMediaSource(item) else ProgressiveMediaSource.Factory(data).createMediaSource(item))
        made.seekTo(Playback.exo.currentPosition)
        made.prepare()
        follow(made)
    }

    // Small gaps close by playing a touch faster or slower, large ones with a jump.
    private suspend fun follow(p: ExoPlayer) {
        val song = Playback.exo
        var jumped = SystemClock.elapsedRealtime()
        var lead = 300L
        var landing = false
        while (true) {
            val on = song.isPlaying
            if (p.playWhenReady != on) p.playWhenReady = on
            val now = SystemClock.elapsedRealtime()
            if (p.playbackState == Player.STATE_READY) {
                if (landing) {
                    lead = (now - jumped).coerceIn(100, 2_500)
                    landing = false
                }
                val gap = song.currentPosition - p.currentPosition
                if (abs(gap) > if (on) 900 else 60) {
                    p.seekTo(song.currentPosition + if (on) lead else 0)
                    jumped = now
                    landing = true
                } else {
                    val base = song.playbackParameters.speed
                    val speed = if (abs(gap) < 40) base else base * (1 + (gap / 2_000f).coerceIn(-0.15f, 0.15f))
                    if (p.playbackParameters.speed != speed) p.playbackParameters = PlaybackParameters(speed)
                }
            } else if (p.playbackState == Player.STATE_ENDED && song.currentPosition < p.duration - 1_000) {
                p.seekTo(song.currentPosition)
            }
            delay(250)
        }
    }
}

// The list of a picture's parts, or its bytes from YouTube.
private class PictureData(private val stream: Stream) : DataSource {
    private var open: DataSource? = null
    private val listeners = mutableListOf<TransferListener>()

    override fun addTransferListener(l: TransferListener) {
        listeners += l
    }

    override fun open(spec: DataSpec): Long {
        val source = if (spec.uri.lastPathSegment == "video.m3u8") ByteArrayDataSource(Streams.playlist(stream, "ts")) else Fetch(stream)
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
