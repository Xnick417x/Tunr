package io.github.xnick417x.tunr.play

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.github.xnick417x.tunr.data.Prefs
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// How loud the song that goes and the one that comes are, "at" from 0 to 1 through a crossfade. The new one rises gently, or it seems to start at once.
fun crossfade(at: Float): Pair<Float, Float> = at.coerceIn(0f, 1f).let { sin((1 - it) * PI / 2).toFloat() to sin(it * PI / 2).pow(1.4).toFloat() }

// Where the music of the song that goes is over, and that of the next one begins (ms).
class Edges(val end: Long? = null, val start: Long = 0)

// As Aeri does it: a second player has the queue and the next song ready, and the two trade places when it's due.
// The old one then only plays its song to the end, getting quieter.
class Crossfade(private val scope: CoroutineScope, private val make: () -> ExoPlayer, private val edges: suspend (Int, Int) -> Edges, private val swap: (ExoPlayer) -> ExoPlayer) {
    private var spare: ExoPlayer? = null
    private var ready: Any? = null
    private var job: Job? = null
    private var listening: Job? = null
    private var edge = Edges()
    private var cutting = false

    val fading get() = job?.isActive == true

    // Asked again and again while a song plays. "queue" is what the next song was made ready for, and null when nothing may fade.
    fun look(main: ExoPlayer, queue: Any?) {
        if (fading) return
        val speed = main.playbackParameters.speed
        val long = main.duration
        val length = (Prefs.crossfade * 1000L).coerceAtMost((long / speed / 3).toLong())
        // The music is often over some seconds before the file is, and nothing would be heard to overlap.
        val end = edge.end?.takeIf { ready == queue to main.currentMediaItemIndex && it <= long } ?: long
        val rest = ((long - main.currentPosition) / speed).toLong()
        // Below zero once the music is over, which is as good a moment as any.
        val left = ((end - main.currentPosition) / speed).toLong()
        // The next song is made ready as soon as this one is loaded, as it may take long on a slow connection.
        val loaded = main.bufferedPosition >= long - 1_000 && main.currentPosition > 3_000
        if (Prefs.crossfade == 0 || queue == null || long <= 0 || !main.hasNextMediaItem() || rest < 700) return drop()
        if (ready != queue to main.currentMediaItemIndex && !loaded && left > length + AHEAD) return drop()
        val key = queue to main.currentMediaItemIndex
        if (ready != key) {
            drop()
            ready = key
            val (now, then) = main.currentMediaItemIndex to main.nextMediaItemIndex
            listening = scope.launch {
                edge = edges(now, then)
                Log.i("Tunr", "crossfade: the music ends at ${edge.end} of $long ms, the next starts at ${edge.start} ms")
                if (edge.start > 0) spare?.takeIf { ready == key }?.seekTo(edge.start)
            }
            (spare ?: make().also { spare = it }).run {
                volume = 0f
                playWhenReady = false
                repeatMode = main.repeatMode
                shuffleModeEnabled = main.shuffleModeEnabled
                playbackParameters = main.playbackParameters
                skipSilenceEnabled = main.skipSilenceEnabled
                setMediaItems(List(main.mediaItemCount) { main.getMediaItemAt(it) }, main.nextMediaItemIndex, 0)
                prepare()
            }
        }
        val next = spare ?: return
        if (left <= length && next.playbackState == Player.STATE_READY) {
            spare = null
            ready = null
            listening?.cancel()
            edge = Edges()
            cutting = false
            missed = null
            job = scope.launch { fade(next, minOf(length, (if (left > 1_000) left else rest) - 100)) }
        } else if (left <= length) missed = "the next song is in state ${next.playbackState}, ${next.playerError?.errorCodeName ?: "no error"}, with $rest ms left"
    }

    // Why the last song went over without a fade, for the log.
    var missed: String? = null
        private set

    fun passed() {
        missed?.let { Log.w("Tunr", "no crossfade: $it") }
        missed = null
    }

    private suspend fun fade(next: ExoPlayer, length: Long) {
        val old = swap(next)
        Log.i("Tunr", "crossfade over $length ms")
        try {
            // The old player would go on into the next song by itself.
            if (old.currentMediaItemIndex + 1 < old.mediaItemCount) old.removeMediaItems(old.currentMediaItemIndex + 1, old.mediaItemCount)
            var gone = 0L
            var last = SystemClock.elapsedRealtime()
            while (gone < length && !cutting && old.playbackState == Player.STATE_READY) {
                // Both stop when the music is paused, and the old song waits for a new one that still loads.
                old.playWhenReady = next.playWhenReady
                val now = SystemClock.elapsedRealtime()
                if (next.isPlaying) gone += now - last
                last = now
                val (out, into) = crossfade(gone / length.toFloat())
                old.volume = out
                next.volume = into
                delay(STEP)
            }
            val (out, into) = old.volume to next.volume
            for (n in 1..10) {
                old.volume = out * (10 - n) / 10
                next.volume = into + (1 - into) * n / 10
                delay(12)
            }
        } finally {
            next.volume = 1f
            old.volume = 0f
            old.stop()
            old.clearMediaItems()
            if (Prefs.crossfade == 0) old.release() else spare = old
        }
    }

    // Someone went to another song or place in the middle of it.
    fun cut() {
        cutting = true
    }

    private fun drop() {
        if (ready != null) spare?.run {
            stop()
            clearMediaItems()
        }
        ready = null
        listening?.cancel()
        edge = Edges()
        if (Prefs.crossfade == 0) {
            spare?.release()
            spare = null
        }
    }

    private companion object {
        const val AHEAD = 45_000L
        const val STEP = 20L
    }
}
