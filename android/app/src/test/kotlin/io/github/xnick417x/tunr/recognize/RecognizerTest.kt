package io.github.xnick417x.tunr.recognize

import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Track
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.Collections
import org.junit.Test
import io.github.xnick417x.tunr.sources.assertEquals
import io.github.xnick417x.tunr.sources.assertTrue

class RecognizerTest {
    private val song = Track("v1", "Glue Song", listOf(Link("beabadoobee")))
    private val heard = Heard("Glue Song", "beabadoobee")
    private val piece = SAMPLE_RATE / 10

    // sound as a microphone gives it, a tenth of a second at a time, a good deal faster than the clock; then nothing more.
    private fun ears(sound: ShortArray): Flow<ShortArray> = flow {
        for (at in sound.indices step piece) {
            emit(sound.copyOfRange(at, minOf(at + piece, sound.size)))
            delay(2)
        }
        awaitCancellation()
    }

    private val music = testSound(13 * SAMPLE_RATE)

    @Test
    fun itStopsAtTheFirstAnswer() = runBlocking<Unit> {
        val phases = ArrayList<Phase>()
        var bars = 0
        val end = Recognizer({ heard }, { song }).listen(ears(music), onPhase = { phases += it }, onBars = { bars++ })
        assertEquals(Phase.Found(song, heard), end)
        assertEquals(Phase.Listening, phases.first())
        assertEquals(Phase.Identifying, phases.last())
        assertTrue(bars >= 38, "$bars")
    }

    @Test
    fun itAsksAboutAllItHasHeardSoFar() = runBlocking<Unit> {
        val asked = Collections.synchronizedList(ArrayList<Int>())
        val end = Recognizer({ asked += it.samples; null }, { error("nothing to find") }).listen(ears(music))
        assertEquals(Phase.NoMatch, end)
        assertTrue(asked.size in 2..3, "$asked")
        assertTrue(asked.first() >= Recognizer.ASK_AT.first())
        assertEquals(asked.sorted().distinct(), asked.toList())
        assertEquals(Recognizer.ASK_AT.last(), asked.last())
    }

    @Test
    fun aSongYouTubeMusicDoesNotSurelyHaveIsOnlyNamed() = runBlocking<Unit> {
        assertEquals(Phase.Unsure(heard), Recognizer({ heard }, { null }).listen(ears(music)))
        assertEquals(Phase.Unsure(heard), Recognizer({ heard }, { throw IOException("offline") }).listen(ears(music)))
    }

    @Test
    fun aQuietRoomIsNotAskedAbout() = runBlocking<Unit> {
        val nobody = Recognizer({ error("asked") }, { null })
        // The microphone switched off for every app gives zeros.
        assertEquals(Phase.Failed(Trouble.Silent), nobody.listen(ears(ShortArray(13 * SAMPLE_RATE))))
        val hum = ShortArray(13 * SAMPLE_RATE) { if (it % 2 == 0) 3 else -3 }
        assertEquals(Phase.Failed(Trouble.TooQuiet), nobody.listen(ears(hum)))
    }

    @Test
    fun whatGoesWrongIsSaid() = runBlocking<Unit> {
        val refused = Recognizer({ throw ShazamFailed(Trouble.Resting) }, { null })
        assertEquals(Phase.Failed(Trouble.Resting), refused.listen(ears(music)))
        val lost = flow<ShortArray> {
            emit(music.copyOf(piece))
            throw EarsLost()
        }
        assertEquals(Phase.Failed(Trouble.Microphone), Recognizer({ null }, { null }).listen(lost))
    }

    @Test
    fun theFirstSoundCanBeSkipped() = runBlocking<Unit> {
        val firsts = Collections.synchronizedList(ArrayList<Fingerprint>())
        // Half a second of something else before the music.
        val sound = ShortArray(SAMPLE_RATE / 2) { 9000 } + music
        Recognizer({ firsts += it; heard }, { song }).listen(ears(sound), skip = SAMPLE_RATE / 2)
        val first = firsts.first()
        assertEquals(Fingerprint.of(music, first.samples).bands, first.bands)
    }
}
