package io.github.xnick417x.tunr.recognize

import io.github.xnick417x.tunr.transfer.TrackJson
import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class RecognizedSongsTest {
    private val glue = Recognized("Glue Song", "beabadoobee", Track("v1", "Glue Song", listOf(Link("beabadoobee", "UC1")), thumbs = listOf(Thumb("https://x/y", 60, 60))))
    private val boxer = Recognized("The Boxer", "Simon & Garfunkel")

    @Test
    fun theLastOneIsFirstAndEachIsThereOnce() {
        assertEquals(listOf(boxer, glue), RecognizedSongs.add(listOf(glue), boxer))
        assertEquals(listOf(glue, boxer), RecognizedSongs.add(listOf(boxer, glue), glue))
        // Found on YouTube Music this time.
        val found = boxer.copy(title = "the boxer", track = Track("v2", "The Boxer"))
        assertEquals(listOf(found, glue), RecognizedSongs.add(listOf(glue, boxer), found))
        // The same song under another name.
        val renamed = glue.copy(title = "Glue Song (Single)")
        assertEquals(listOf(renamed), RecognizedSongs.add(listOf(glue), renamed))
        // Two that were only named are two songs.
        assertEquals(2, RecognizedSongs.add(listOf(boxer), Recognized("The Boxer", "Mumford & Sons")).size)
    }

    @Test
    fun onlyTheLastFewAreKept() {
        val all = (1..30).fold(emptyList<Recognized>()) { list, i -> RecognizedSongs.add(list, Recognized("Song $i", "Artist")) }
        assertEquals(RecognizedSongs.MAX, all.size)
        assertEquals("Song 30", all.first().title)
        assertEquals("Song 11", all.last().title)
    }

    @Test
    fun theListIsReadBackAsItWasWritten() {
        val list = listOf(glue, boxer)
        assertEquals(list, RecognizedSongs.decode(TrackJson.read(TrackJson.write(RecognizedSongs.encode(list)))))
        assertEquals(emptyList<Recognized>(), RecognizedSongs.decode(null))
        assertEquals(emptyList<Recognized>(), RecognizedSongs.decode(TrackJson.read("""{"a":1}""")))
        // One that can't be read costs only itself.
        assertEquals(listOf(boxer), RecognizedSongs.decode(TrackJson.read("""[{"artist":"x"},7,{"title":"The Boxer","artist":"Simon & Garfunkel"}]""")))
    }
}
