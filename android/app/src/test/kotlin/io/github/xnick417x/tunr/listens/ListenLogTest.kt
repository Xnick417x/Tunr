package io.github.xnick417x.tunr.listens

import io.github.xnick417x.tunr.transfer.artistLine
import io.github.xnick417x.tunr.transfer.TrackJson

import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Test
import io.github.xnick417x.tunr.sources.assertEquals
import io.github.xnick417x.tunr.sources.assertFalse
import io.github.xnick417x.tunr.sources.assertNull
import io.github.xnick417x.tunr.sources.assertTrue

class ListenLogTest {
    private val dir = createTempDirectory("plays").toFile()
    private val file = File(dir, ListenLog.FILE)
    private val openFile = File(dir, ListenLog.OPEN)

    @org.junit.After
    fun tidy() {
        dir.deleteRecursively()
    }

    private fun log(max: Long = ListenLog.MAX_BYTES, now: Long = 9_000) = ListenLog({ dir }, max) { now }

    private fun play(id: String, at: Long, heard: Long = 100_000, end: PlayEnd = PlayEnd.Done) = Play(
        song = Track(
            id, "Song \"$id\"\nof two lines", listOf(Link("Ann", "UC1"), Link("Ben")), Link("Album", "MPRE1"), duration = 200,
            thumbs = listOf(Thumb("https://art/$id", 1200, 1200)), explicit = true,
        ),
        startedMs = at, utcOffsetMin = 120, heardMs = heard, lengthMs = 200_000, ended = end, endedMs = at + heard,
        context = PlayContext(PlayFrom.PLAYLIST, "PL1", "Road trip"), account = "0123456789abcdef",
    )

    @Test
    fun aPlaySurvivesItsLine() {
        val p = play("a", 1_000)
        val line = TrackJson.write(PlayJson.encode(p))
        assertFalse('\n' in line)
        assertEquals(p, PlayJson.decode(TrackJson.read(line)))
        val bare = Play(Track("b", "B"), 5, -300, 0, null, PlayEnd.Quit)
        assertEquals(bare, PlayJson.decode(PlayJson.encode(bare)))
        assertNull(PlayJson.decode(TrackJson.read("""{"started_ms":1}""")))
    }

    @Test
    fun theDesktopsExportReads() {
        val p = PlayJson.decode(
            TrackJson.read(
                """{"account":null,"album":"Discovery","artists":["Daft Punk","Romanthony"],"context":"album","context_id":"MPREb_1","counted":true,
                "ended":"changed","heard_ms":151000,"length_ms":320000,"skipped":false,"started_ms":1766480000000,"title":"One More Time","utc_offset_min":60,"video_id":"abcdefghijk"}""",
            ),
        )!!
        assertEquals("abcdefghijk", p.song.id)
        assertEquals("Daft Punk, Romanthony", p.song.artistLine)
        assertEquals(Link("Discovery"), p.song.album)
        assertEquals(320, p.song.duration)
        assertEquals(PlayEnd.Changed, p.ended)
        assertEquals(PlayContext("album", "MPREb_1"), p.context)
        assertNull(p.account)
        assertFalse(p.counts)
        assertFalse(p.skipped)
    }

    @Test
    fun whatCountsIsTheDesktopsRule() {
        assertTrue(PlayRule.counts(100_000, 200_000))
        assertFalse(PlayRule.counts(99_999, 200_000))
        // Long songs: four minutes is enough.
        assertTrue(PlayRule.counts(240_000, 3_600_000))
        // Too short to count at all.
        assertFalse(PlayRule.counts(29_000, 29_000))
        assertFalse(PlayRule.counts(239_000, null))
        assertTrue(PlayRule.counts(240_000, null))
        assertTrue(PlayRule.skipped(10_000, PlayEnd.Changed))
        assertFalse(PlayRule.skipped(10_000, PlayEnd.Done))
        assertFalse(PlayRule.skipped(31_000, PlayEnd.Changed))
    }

    @Test
    fun playsAreKeptInOrder() {
        val l = log()
        l.saveOpen(play("a", 1_000, heard = 5))
        assertTrue(openFile.exists())
        l.finish(play("a", 1_000))
        assertFalse(openFile.exists())
        l.finish(play("b", 2_000))
        assertEquals(listOf(play("a", 1_000), play("b", 2_000)), log().read().plays)
    }

    @Test
    fun aLineCutShortCostsOnlyItself() {
        log().finish(play("a", 1_000))
        val whole = file.readText()
        log().finish(play("b", 2_000))
        // The phone went off part way into the second line.
        file.writeText(file.readText().take(whole.length + 40))
        assertEquals(listOf("a"), log().read().plays.map { it.song.id })
        log().finish(play("c", 3_000))
        assertEquals(listOf("a", "c"), log().read().plays.map { it.song.id })
        // A letter of two bytes cut in half, and bytes that are no text at all.
        file.appendBytes(byteArrayOf('{'.code.toByte(), 0xC3.toByte()))
        log().finish(play("d", 4_000))
        file.appendBytes(ByteArray(300) { 0 })
        log().finish(play("e", 5_000))
        assertEquals(listOf("a", "c", "d", "e"), log().read().plays.map { it.song.id })
    }

    @Test
    fun aPlayTheAppDiedInEndsAsACrash() {
        log().finish(play("a", 1_000))
        log().saveOpen(play("b", 2_000, heard = 42_000, end = PlayEnd.Quit))
        val back = log().read().plays
        assertEquals(play("b", 2_000, heard = 42_000, end = PlayEnd.Crash), back.last())
        assertFalse(openFile.exists())
        // Once: not again on the launch after.
        assertEquals(2, log().read().plays.size)
    }

    @Test
    fun aPlayWrittenJustBeforeTheAppDiedIsNotWrittenTwice() {
        log().finish(play("a", 1_000))
        // The line went in, the copy beside it was still there.
        openFile.writeText(TrackJson.write(PlayJson.encode(play("a", 1_000, heard = 60_000))))
        assertEquals(listOf(play("a", 1_000)), log().read().plays)
    }

    @Test
    fun anOpenPlayThatDoesNotReadIsLetGo() {
        dir.mkdirs()
        openFile.writeText("""{"started_ms":12,"vide""")
        assertEquals(emptyList(), log().read().plays)
        assertFalse(openFile.exists())
    }

    @Test
    fun pastItsSizeTheOldestGo() {
        val l = log(max = 20_000)
        for (i in 1..200) l.finish(play("s$i", i * 1_000L))
        assertTrue(file.length() <= 20_000)
        val ids = l.read().plays.map { it.song.id }
        assertEquals("s200", ids.last())
        assertTrue(ids.size > 20)
        // What is left is whole and in one stretch.
        assertEquals((200 - ids.size + 1..200).map { "s$it" }, ids)
        assertFalse(File(dir, "${ListenLog.FILE}.tmp").exists())
    }

    @Test
    fun aRemovedPlayIsGoneFromTheFileAndComesBackOnUndo() {
        val l = log()
        for (i in 1..3) l.finish(play("s$i", i * 1_000L))
        l.remove(setOf(PlayKey(2_000, "s2")))
        assertEquals(listOf("s1", "s3"), l.read().plays.map { it.song.id })
        assertFalse("https://art/s2" in file.readText())
        assertEquals(setOf(PlayKey(2_000, "s2")), l.read().removed)
        // A copy from another device does not bring it back.
        assertEquals(0, l.merge(listOf(play("s2", 2_000))))
        l.restore(play("s2", 2_000))
        assertEquals(listOf("s1", "s2", "s3"), l.read().plays.map { it.song.id })
        assertEquals(emptySet(), l.read().removed)
    }

    @Test
    fun clearForgetsAll() {
        val l = log()
        l.finish(play("a", 1_000))
        l.saveOpen(play("b", 2_000))
        l.clear()
        assertEquals(emptyList(), l.read().plays)
        assertFalse(openFile.exists())
        assertFalse("Song" in file.readText())
        assertEquals(9_000, l.read().clearedMs)
        // From before it was cleared, or after.
        assertEquals(1, l.merge(listOf(play("a", 1_000), play("c", 9_500))))
        assertEquals(listOf("c"), l.read().plays.map { it.song.id })
    }

    @Test
    fun aComputersBacklogNeverPushesThePhonesOwnOut() {
        // Long enough after them all for none to be recent.
        val l = log(max = 20_000, now = 10_000_000_000)
        var own = 0
        while (file.length() < 12_000) l.finish(play("o${++own}", 1_000_000L + own))
        // Older than the phone's own, and far more than fits.
        val theirs = (1..200).map { play("c$it", it * 1_000L) }
        val came = l.mergeWithin(theirs)!!
        assertTrue(came in 1..199)
        assertTrue(file.length() <= 15_000)
        val ids = l.read().plays.map { it.song.id }
        assertEquals((200 - came + 1..200).map { "c$it" } + (1..own).map { "o$it" }, ids)
        // Full: no more of them come in, and nothing goes.
        assertEquals(0, l.mergeWithin(theirs))
        assertEquals(ids, l.read().plays.map { it.song.id })
    }

    @Test
    fun aLogPastThreeQuartersStillTakesAComputersRecentPlay() {
        val day = 24L * 60 * 60 * 1000
        val now = 1_000 * day
        val l = log(max = 20_000, now = now)
        var own = 0
        while (file.length() <= 15_000) l.finish(play("o${++own}", now - 2 * day + own))
        assertEquals(1, l.mergeWithin(listOf(play("lastYear", now - 365 * day), play("yesterday", now - day))))
        val ids = l.read().plays.map { it.song.id }
        assertTrue("yesterday" in ids)
        assertFalse("lastYear" in ids)
        assertEquals(own + 1, ids.size)
        // Past the size, a recent one still counts as new, and the oldest go.
        var more = 0
        while (file.length() + 1_000 <= 20_000) l.finish(play("m${++more}", now - day + more))
        assertEquals(5, l.mergeWithin((1..5).map { play("r$it", now - 1_000 + it) }))
        assertTrue(file.length() <= 15_000)
        assertEquals("r5", l.read().plays.last().song.id)
    }

    @Test
    fun aTrimLetsThoseGoThatStartedFirstWhereverTheyAre() {
        val l = log(max = 20_000)
        var newer = 0
        while (file.length() < 12_000) l.finish(play("n${++newer}", 1_000_000L + newer))
        // Older ones, added last and past the size.
        l.merge((1..40).map { play("c$it", it * 1_000L) })
        assertTrue(file.length() <= 15_000)
        val ids = l.read().plays.map { it.song.id }
        assertEquals((1..newer).map { "n$it" }, ids.takeLast(newer))
        val older = ids.dropLast(newer)
        assertTrue(older.size in 1..39)
        assertEquals((40 - older.size + 1..40).map { "c$it" }, older)
    }

    @Test
    fun whatWasClearedOrRemovedIsStillSaidAfterATrim() {
        val l = log(max = 20_000)
        l.finish(play("a", 1_000))
        l.clear()
        l.finish(play("gone", 10_000))
        l.remove(setOf(PlayKey(10_000, "gone")))
        // A later clearing, not on the first line.
        file.appendText("{\"cleared_ms\":9500}\n")
        for (i in 1..100) l.finish(play("s$i", 20_000L + i))
        assertTrue(file.length() <= 20_000)
        val back = l.read()
        assertEquals(9_500, back.clearedMs)
        assertEquals(setOf(PlayKey(10_000, "gone")), back.removed)
        assertEquals("s100", back.plays.last().song.id)
        assertTrue(file.readText().startsWith("{\"cleared_ms\":9500}\n"))
    }

    @Test
    fun aBackupsPlaysAllComeInWithoutARoomLimit() {
        val l = log(max = 20_000)
        var own = 0
        while (file.length() < 15_000) l.finish(play("o${++own}", 1_000_000L + own))
        assertEquals(3, l.merge((1..3).map { play("c$it", it * 1_000L) }))
        assertEquals(own + 3, l.read().plays.size)
    }

    @Test
    fun mergedPlaysAreAddedOnceAndSorted() {
        val l = log()
        l.finish(play("b", 2_000))
        assertEquals(2, l.merge(listOf(play("a", 1_000), play("b", 2_000), play("c", 3_000), play("c", 3_000))))
        assertEquals(listOf("a", "b", "c"), l.read().plays.map { it.song.id })
        assertEquals(0, l.merge(l.read().plays))
    }
}
