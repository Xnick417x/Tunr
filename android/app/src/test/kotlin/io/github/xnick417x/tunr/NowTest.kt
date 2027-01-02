package io.github.xnick417x.tunr

import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.link.LinkCmd
import io.github.xnick417x.tunr.link.LinkQueueView
import io.github.xnick417x.tunr.link.LinkRepeat
import io.github.xnick417x.tunr.link.LinkState
import io.github.xnick417x.tunr.play.handed
import io.github.xnick417x.tunr.play.rowsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowTest {
    private fun song(n: Int) = Track("aaaaaaaaa%02d".format(n), "Song $n")
    private fun view(from: Int, vararg songs: Int) = LinkQueueView(1, songs.mapIndexed { i, n -> from + i to song(n) })

    @Test
    fun aComputersQueueKeepsItsPlacesThere() {
        // Only part of a long queue comes across, and a song can be in it twice.
        val (rows, at) = rowsOf(view(70, 1, 2, 3, 2), LinkState(song(2), 73, 100))
        assertEquals(3, at)
        assertEquals(listOf(70, 71, 72, 73), rows.map { it.order })
        assertEquals(4, rows.map { it.key }.toSet().size)
        assertTrue(rows.all { it.key < 0 })
    }

    @Test
    fun aRowIsTheSameOneWhereverItMoves() {
        val q = view(0, 1, 2, 3)
        val before = rowsOf(q, LinkState(song(1), 0, 3)).first
        val after = rowsOf(q.after(LinkCmd.Move(2, 1, song(3).id)), LinkState(song(1), 0, 3)).first
        assertEquals(listOf(1, 3, 2), after.map { it.track.title.removePrefix("Song ").toInt() })
        assertEquals(before[2].key, after[1].key)
    }

    @Test
    fun theSongShowsBeforeItsQueueHasCome() {
        assertEquals(listOf(song(9)), rowsOf(view(0, 1, 2), LinkState(song(9), 0, 5)).first.map { it.track })
        assertEquals(listOf(song(9)), rowsOf(null, LinkState(song(9), 4, 5)).first.map { it.track })
        assertEquals(0, rowsOf(view(0, 1, 2), LinkState()).first.size)
    }

    @Test
    fun whatIsPlayedThereStartsWithTheChosenSong() {
        val all = (1..5).map(::song) + Track("local:1", "Only here")
        val plain = handed(all, all[2], null, 9, LinkRepeat.All, "")!!
        assertEquals(all.take(5), plain.items)
        assertEquals(2, plain.index)
        assertNull(plain.order)
        assertNull(plain.title)
        val mixed = handed(all, all[2], { rest, _ -> rest.reversed() }, 0, LinkRepeat.Off, "A list")!!
        assertEquals(listOf(3, 5, 4, 2, 1).map(::song), mixed.items)
        assertEquals(0, mixed.index)
        assertEquals(all.take(5).map { it.id }, mixed.order)
        assertNull(handed(all, all[5], null, 0, LinkRepeat.Off, ""))
    }
}
