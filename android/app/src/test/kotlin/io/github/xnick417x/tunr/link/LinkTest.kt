package io.github.xnick417x.tunr.link

import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkTest {
    private fun song(n: Int, explicit: Boolean = false) = Track("aaaaaaaaa%02d".format(n), "Song $n", listOf(Link("Someone", "UC$n")), duration = 200, thumbs = listOf(Thumb("https://lh3.googleusercontent.com/a$n", 60, 60)), explicit = explicit)

    private fun queue(vararg order: Int, index: Int = 0) = LinkQueue(order.map { song(it) }, index, 5_000, true)

    @Test
    fun songsGoThereAndBack() {
        val t = song(1, explicit = true).copy(album = Link("An album", "MPRE1"), number = 3)
        assertEquals(t, LinkTrack.read(LinkTrack.write(t)))
        assertNull(LinkTrack.read(LinkTrack.write(t.copy(id = "local:1"))))
        assertEquals(emptyList<Thumb>(), LinkTrack.read(LinkTrack.write(t.copy(thumbs = listOf(Thumb("https://example.com/ytimg.com", 1, 1)))))!!.thumbs)
    }

    @Test
    fun commandsAndStatesAreReadAsTheyWereWritten() {
        for (c in listOf(LinkCmd.Play, LinkCmd.Moved, LinkCmd.Next, LinkCmd.Seek(61_000), LinkCmd.Volume(0.35f), LinkCmd.Like(true), LinkCmd.Repeat(LinkRepeat.One), LinkCmd.Jump(4, song(4).id), LinkCmd.Add(song(5), true)))
            assertEquals(LinkIn.Cmd(7, c), LinkWire.read(LinkWire.cmd(7, c)))
        val s = LinkState(song(2), 1, 3, true, pos = 1_000, dur = 200_000, liked = true, repeat = LinkRepeat.All, shuffle = true, volume = 0.5f, queue = 9, cmd = 2, speed = 1.25f)
        assertEquals(LinkIn.State(s), LinkWire.read(LinkWire.state(s)))
    }

    @Test
    fun aQueueHandedOverKeepsItsPlaceWithoutSongsOnlyHere() {
        val q = queue(1, 2, 3, index = 2).let { it.copy(items = listOf(it.items[0], it.items[1].copy(id = "local:2"), it.items[2])) }
        val back = (LinkWire.read(LinkWire.answer(4, q)!!) as LinkIn.Give).queue
        assertEquals(listOf(song(1).id, song(3).id), back.items.map { it.id })
        assertEquals(1, back.index)
    }

    @Test
    fun aShuffledQueueKnowsItsOldOrder() {
        val q = queue(3, 1, 2).copy(order = listOf(1, 2, 3).map { song(it).id })
        assertEquals(listOf(2, 0, 1), q.places())
        assertNull(queue(1, 2).places())
    }

    @Test
    fun explicitSongsStayAwayWhenHidden() {
        val q = LinkQueue(listOf(song(1, true), song(2), song(3)), 1, 0, true)
        assertEquals(listOf(song(2).id, song(3).id), q.allowed(true)!!.items.map { it.id })
        assertEquals(0, q.allowed(true)!!.index)
        assertNull(q.copy(index = 0).allowed(true))
        assertTrue(queueNumber(listOf("a"), 0) != queueNumber(listOf("b"), 0))
    }
}
