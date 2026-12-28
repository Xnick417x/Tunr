package io.github.xnick417x.tunr.play

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.github.xnick417x.tunr.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// How much is left of the old song at its last note, so it's still heard behind the next one.
private const val LAST = 0.25f

// How loud the song that goes and the one that comes are, "at" from 0 to 1 through a crossfade. Both change evenly.
fun crossfade(at: Float, own: Boolean = false): Pair<Float, Float> {
    val x = at.coerceIn(0f, 1f)
    // A song that fades out by itself isn't faded again on top.
    return (if (own) 1f else 1f - (1f - LAST) * x) to x
}

// Where the music of the song that goes is over, for how long it fades out by itself before that, and where the next one's begins (ms).
class Edges(val end: Long? = null, val start: Long = 0, val fade: Long = 0) {
    // It does so through at least half of what's left of it.
    fun own(left: Long) = left > 0 && fade * 2 >= left
}

// How long both songs sound (ms): it's over when the old one's music is, also when it begins late.
fun overlap(length: Long, left: Long): Long = left.coerceIn(minOf(1_000, length), length)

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
        val length = minOf(LASTS, (long / speed / 3).toLong()) * 2 / 3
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
                Log.i("Tunr", "crossfade: the music ends at ${edge.end} of $long ms after fading for ${edge.fade}, the next starts at ${edge.start} ms")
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
        // The old song has to be there still when they trade places.
        val due = main.currentPosition >= (end - (length * speed).toLong()).coerceAtMost(long - 1_200)
        if (due && next.playbackState == Player.STATE_READY) {
            spare = null
            ready = null
            listening?.cancel()
            val own = edge.own(end - main.currentPosition)
            edge = Edges()
            cutting = false
            missed = null
            Log.i("Tunr", "crossfade from ${main.currentPosition} ms, the music ends at $end${if (own) ", fading out by itself" else ""}")
            job = scope.launch { fade(next, overlap(length, left), own) }
        } else if (due) missed = "the next song is in state ${next.playbackState}, ${next.playerError?.errorCodeName ?: "no error"}, with $rest ms left"
    }

    // Why the last song went over without a fade, for the log.
    var missed: String? = null
        private set

    fun passed() {
        missed?.let { Log.w("Tunr", "no crossfade: $it") }
        missed = null
    }

    private suspend fun fade(next: ExoPlayer, length: Long, own: Boolean) {
        val old = swap(next)
        Log.i("Tunr", "crossfade over $length ms")
        try {
            // The old player would go on into the next song by itself.
            if (old.currentMediaItemIndex + 1 < old.mediaItemCount) old.removeMediaItems(old.currentMediaItemIndex + 1, old.mediaItemCount)
            var gone = 0L
            var last = SystemClock.elapsedRealtime()
            // The next song goes on getting louder when the old one is over first.
            while (gone < length && !cutting && next.playbackState != Player.STATE_IDLE && next.playbackState != Player.STATE_ENDED) {
                // Both stop when the music is paused or a call comes in, and the old song waits for a new one that still loads.
                old.playWhenReady = next.isPlaying
                val now = SystemClock.elapsedRealtime()
                if (next.isPlaying) gone += now - last
                last = now
                val (out, into) = crossfade(gone / length.toFloat(), own)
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

    companion object {
        val LASTS get() = Prefs.crossfade * 1_000L
        private const val AHEAD = 45_000L
        private const val STEP = 20L
    }
}
