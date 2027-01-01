package io.github.xnick417x.tunr

import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.play.Entry
import io.github.xnick417x.tunr.play.around
import io.github.xnick417x.tunr.play.inOrder
import io.github.xnick417x.tunr.play.mixSlots
import io.github.xnick417x.tunr.play.mostPlayed
import io.github.xnick417x.tunr.play.others
import io.github.xnick417x.tunr.play.seeds
import io.github.xnick417x.tunr.play.someone
import io.github.xnick417x.tunr.play.spread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ShuffleTest {
    private var n = 0

    private fun song(by: String?, album: String? = null) = Track(id = "s${n++}", title = "Song", artists = listOfNotNull(by?.let { Link(it) }), album = album?.let { Link(it) })

    private fun List<Track>.by() = map { it.artists.firstOrNull()?.name }

    private fun runs(names: List<String?>): Int {
        var most = 0
        var now = 0
        names.forEachIndexed { i, a ->
            now = if (i > 0 && a != null && a == names[i - 1]) now + 1 else 1
            most = maxOf(most, now)
        }
        return most
    }

    @Test
    fun nobodyComesTwiceInARowWhenThatCanBe() = repeat(200) { seed ->
        val all = List(10) { song("A") } + List(6) { song("B") } + List(4) { song("C") } + List(3) { song(null) }
        val got = spread(all, listOf(song("A")), Random(seed)) { it }
        assertEquals(all.toSet(), got.toSet())
        assertEquals(all.size, got.size)
        assertEquals(1, runs(listOf("A") + got.by()))
    }

    @Test
    fun oneArtistInMostSongsComesInRunsAsShortAsCanBe() = repeat(100) { seed ->
        val got = spread(List(9) { song("A") } + List(2) { song("B") }, emptyList(), Random(seed)) { it }
        assertEquals(3, runs(got.by()))
    }

    @Test
    fun theAlbumsOfOneArtistTakeTurns() = repeat(100) { seed ->
        val got = spread(List(5) { song("A", "One") } + List(5) { song("A", "Two") }, emptyList(), Random(seed)) { it }
        assertEquals(1, runs(got.map { it.album?.name }))
    }

    @Test
    fun aBigListIsQuickAndTheOrderChanges() {
        val all = List(8_000) { song("A${it % 900}") }
        val start = System.nanoTime()
        val one = spread(all, emptyList(), Random(1)) { it }
        assertTrue((System.nanoTime() - start) / 1e9 < 3)
        assertTrue(one != spread(all, emptyList(), Random(2)) { it })
        assertEquals(emptyList<Track>(), spread(emptyList<Track>(), all, Random(1)) { it })
    }

    @Test
    fun whatStaysKeepsItsPlace() {
        assertEquals(listOf(5, -1, 4, 3, -2, 1), around(listOf(1, -1, 3, 4, -2, 5), { it < 0 }) { it.reversed() })
        assertEquals(listOf(-1, -2), around(listOf(-1, -2), { it < 0 }) { it.reversed() })
    }

    @Test
    fun withShuffleOffNoneOfTheMixedInOnesAreLeft() {
        fun at(key: Long, order: Int, mixed: Boolean = false) = Entry(song("A"), key, order, mixed = mixed)
        val queue = listOf(at(1, 4), at(2, 4, true), at(3, 0), at(4, 0, true), at(5, 2), at(6, 2, true), at(7, 1))
        assertEquals(listOf(3L, 7L, 5L, 1L), inOrder(queue, queue[2]).map { it.key })
        // One that plays right now stays until it's over.
        assertEquals(listOf(3L, 4L, 7L, 5L, 1L), inOrder(queue, queue[3]).map { it.key })
    }

    @Test
    fun smartShuffleBringsOtherSongsTheNextTime() {
        val found = List(20) { song("A") }
        val first = others(found, emptySet(), Random(1))
        assertEquals(found.toSet(), first.toSet())
        assertTrue(first != others(found, emptySet(), Random(2)))
        val before = first.take(8).mapTo(HashSet()) { it.id }
        assertTrue(others(found, before, Random(3)).none { it.id in before })
        // With too few others the old ones follow them.
        val most = first.take(17).mapTo(HashSet()) { it.id }
        val got = others(found, most, Random(4))
        assertEquals(20, got.size)
        assertTrue(got.take(3).none { it.id in most })
    }

    @Test
    fun smartShuffleAlsoWorksInAQueueMadeFromOneSong() {
        var key = 0L
        fun entry(auto: Boolean = false, mixed: Boolean = false) = Entry(song("A"), ++key, 0, auto = auto, mixed = mixed)
        val now = entry()
        val radio = List(3) { entry(auto = true) }
        assertEquals(radio, seeds(radio + entry(mixed = true), now))
        val own = entry()
        assertEquals(listOf(own), seeds(radio + own, now))
        assertEquals(listOf(now), seeds(emptyList(), now))
    }

    @Test
    fun similarSongsComeAsOftenAsAskedFor() {
        assertEquals(listOf(1, 2, 3), mixSlots(3, 9, 1))
        assertEquals(listOf(5, 10), mixSlots(12, 9, 5))
    }

    @Test
    fun aRelatedSongIsBySomeoneElseWhenThatCanBe() = repeat(50) { seed ->
        val now = song("A")
        val (same, other, queued) = listOf(song("a "), song("B"), song("C"))
        assertEquals(other, someone(listOf(same, other, queued), now, setOf(queued.id), Random(seed)))
        assertEquals(same, someone(listOf(same, queued), now, setOf(queued.id), Random(seed)))
        assertEquals(null, someone(listOf(queued), now, setOf(queued.id), Random(seed)))
    }

    @Test
    fun theMostPlayedComeFirstAndTheRestKeepTheirOrder() {
        val all = List(5) { song("A") }
        // The second stands for a video that was played more.
        val list = all.mapIndexed { i, t -> if (i == 1) t.copy(standsFor = "video") else t }
        val got = mostPlayed(list, mapOf(all[3].id to 4, all[1].id to 1, "video" to 6)) { it }
        assertEquals(listOf(1, 3, 0, 2, 4), got.map(list::indexOf))
        assertEquals(list, mostPlayed(list, emptyMap()) { it })
    }
}
