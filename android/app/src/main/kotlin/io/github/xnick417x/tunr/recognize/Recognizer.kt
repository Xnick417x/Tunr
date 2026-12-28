package io.github.xnick417x.tunr.recognize

import io.github.xnick417x.tunr.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.IOException

// How far a listen has come.
sealed interface Phase {
    data object Idle : Phase
    data object Listening : Phase

    // Done listening: asking about all of it, or looking the answer up on YouTube Music.
    data object Identifying : Phase

    // The song, on YouTube Music.
    data class Found(val track: Track, val heard: Heard) : Phase

    // Shazam named it, and YouTube Music has no song that is surely it: worth a search.
    data class Unsure(val heard: Heard) : Phase
    data object NoMatch : Phase
    data class Failed(val trouble: Trouble) : Phase
}

// The microphone stopped giving sound.
class EarsLost(cause: Throwable? = null) : IOException("the microphone went away", cause)

// Works out what song is playing: listens for up to 12 seconds, asks at 4, 8 and 12 about all it has heard so far, and stops at the first answer.
class Recognizer(
    // Shazam's answer for a fingerprint; null when it knows none like it.
    private val identify: suspend (Fingerprint) -> Heard?,
    // The song on YouTube Music, when one is surely it.
    private val find: suspend (Heard) -> Track?,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) {
    // Listens to ears (SAMPLE_RATE samples a second, in pieces as they come) past the first skip samples, and returns how it ended. onPhase and onBars are told on the caller's own thread.
    suspend fun listen(ears: Flow<ShortArray>, skip: Int = 0, onPhase: (Phase) -> Unit = {}, onBars: (FloatArray) -> Unit = {}): Phase = coroutineScope {
        val pieces = Channel<ShortArray>(Channel.UNLIMITED)
        val hearing = launch {
            try {
                ears.collect { pieces.send(it) }
                pieces.close()
            } catch (e: EarsLost) {
                pieces.close(e)
            }
        }
        val sound = ShortArray(ASK_AT.last())
        val meter = SoundMeter()
        var size = 0
        var toSkip = skip
        var silent = true
        // The next of [ASK_AT]; whether a question is due; how much the last one was about.
        var next = 0
        var due = false
        var asked = 0
        var sent = false
        var asking: Deferred<Answer>? = null
        var named: Heard? = null
        var trouble: Trouble? = null

        suspend fun hear(piece: ShortArray) {
            val from = minOf(toSkip, piece.size)
            toSkip -= from
            val n = minOf(piece.size - from, sound.size - size)
            if (n <= 0) return
            piece.copyInto(sound, size, from, from + n)
            if (silent) silent = (size until size + n).all { sound[it].toInt() in -1..1 }
            size += n
            withContext(work) { meter.bars(sound, size) }?.let(onBars)
            while (next < ASK_AT.size && size >= ASK_AT[next]) {
                next++
                due = true
            }
            // Not one sound in four seconds: no room is that quiet.
            if (due && silent) trouble = Trouble.Silent
            if (next == ASK_AT.size) {
                hearing.cancel()
                onPhase(Phase.Identifying)
            }
        }

        onPhase(Phase.Listening)
        try {
            while (named == null && trouble == null) {
                if (due && asking == null) {
                    due = false
                    if (size > asked) {
                        asked = size
                        val soFar = sound.copyOf(size)
                        asking = async(work) { ask(soFar) }
                    }
                }
                val now = asking
                val listening = next < ASK_AT.size
                if (!listening && now == null) break
                select<Unit> {
                    if (listening) pieces.onReceiveCatching { got ->
                        val piece = got.getOrNull()
                        if (piece == null) trouble = Trouble.Microphone else hear(piece)
                    }
                    if (now != null) now.onAwait { answer ->
                        asking = null
                        when (answer) {
                            is Answer.Named -> named = answer.heard
                            is Answer.Failed -> trouble = answer.trouble
                            Answer.Unknown -> sent = true
                            Answer.Faint -> {}
                        }
                    }
                }
            }
        } finally {
            // The microphone goes off now, and a question still under way is dropped.
            coroutineContext.cancelChildren()
        }
        val heard = named
        val wrong = trouble
        when {
            wrong != null -> Phase.Failed(wrong)
            heard != null -> {
                onPhase(Phase.Identifying)
                val track = try {
                    find(heard)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Its name is still worth showing.
                    null
                }
                if (track != null) Phase.Found(track, heard) else Phase.Unsure(heard)
            }
            // Never loud enough to ask about.
            !sent -> Phase.Failed(Trouble.TooQuiet)
            else -> Phase.NoMatch
        }
    }

    private suspend fun ask(sound: ShortArray): Answer {
        val print = Fingerprint.of(sound)
        if (print.peaks < FEWEST_PEAKS) return Answer.Faint
        return try {
            identify(print)?.let { Answer.Named(it) } ?: Answer.Unknown
        } catch (e: ShazamFailed) {
            Answer.Failed(e.trouble)
        }
    }

    private sealed interface Answer {
        class Named(val heard: Heard) : Answer
        class Failed(val trouble: Trouble) : Answer

        // Shazam knows no song like it.
        data object Unknown : Answer

        // Not asked: next to nothing was heard.
        data object Faint : Answer
    }

    companion object {
        // How much sound each question waits for, in samples: 4, 8 and 12 seconds.
        val ASK_AT = listOf(4 * SAMPLE_RATE, 8 * SAMPLE_RATE, 12 * SAMPLE_RATE)

        // Fewer peaks than this are a quiet room, not a song: one across a room gives hundreds.
        const val FEWEST_PEAKS = 30
    }
}
