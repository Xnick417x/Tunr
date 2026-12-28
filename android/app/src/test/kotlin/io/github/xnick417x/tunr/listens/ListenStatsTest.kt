package io.github.xnick417x.tunr.listens


import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Track
import java.time.LocalDate
import org.junit.Test
import io.github.xnick417x.tunr.sources.assertEquals
import io.github.xnick417x.tunr.sources.assertIs
import io.github.xnick417x.tunr.sources.assertNotNull
import io.github.xnick417x.tunr.sources.assertNull
import io.github.xnick417x.tunr.sources.assertTrue

class ListenStatsTest {
    private val minute = StatsMath.MINUTE_MS
    private val hour = StatsMath.HOUR_MS
    private val dayMs = StatsMath.DAY_MS

    // Wednesday, December 23, 2026.
    private val today = LocalDate.of(2026, 12, 23).toEpochDay()

    private fun song(id: String, artist: Link = Link("Ann", "UCann"), album: Link? = null) = Track(id, "Song $id", listOf(artist), album)

    private fun play(song: Track, day: Long, atHour: Int = 12, min: Int = 0, heard: Long = 3 * minute, end: PlayEnd = PlayEnd.Done, length: Long = 3 * minute, offset: Int = 0) =
        Play(song, day * dayMs + atHour * hour + min * minute - offset * minute, offset, heard, length, end)

    private fun stats(plays: List<Play>, period: StatsPeriod = StatsPeriod.Week) = StatsMath.of(plays, period, today)

    @Test
    fun aWeekEndsToday() {
        val s = assertNotNull(stats(listOf(play(song("old"), today - 40), play(song("out"), today - 7), play(song("a"), today - 6), play(song("b"), today))))
        assertEquals(listOf("b", "a"), s.topSongs.map { it.item.id }.sortedDescending())
        assertEquals(today - 6, s.from)
        assertEquals(6 * minute, s.heardMs)
        assertEquals(listOf(3 * minute, 0L, 0L, 0L, 0L, 0L, 3 * minute), s.bars.map { it.heardMs })
        // 6 minutes against 3 the week before is nothing to go by.
        assertNull(s.change)
        assertNull(stats(emptyList()))
        assertNull(stats(listOf(play(song("a"), today - 7))))
    }

    @Test
    fun aYoungHistoryIsAveragedOverItsOwnDays() {
        val s = assertNotNull(stats(listOf(play(song("a"), today - 1), play(song("a"), today)), StatsPeriod.Month))
        assertEquals(today - 1, s.from)
        assertEquals(3 * minute, s.perDayMs)
        // The chart still has the whole month.
        assertEquals(30, s.bars.size)
        assertEquals(today - 29, s.bars.first().from)
    }

    @Test
    fun theYearIsTwelveMonthsAndAllTimeGrowsCoarser() {
        val a = play(song("a"), LocalDate.of(2026, 1, 31).toEpochDay())
        val b = play(song("a"), today)
        val year = assertNotNull(stats(listOf(a, b), StatsPeriod.Year))
        assertEquals(12, year.bars.size)
        assertEquals(LocalDate.of(2026, 1, 1).toEpochDay(), year.bars[0].from)
        assertEquals(LocalDate.of(2026, 1, 31).toEpochDay(), year.bars[0].to)
        assertEquals(3 * minute, year.bars[0].heardMs)
        assertEquals(today, year.bars.last().to)

        assertEquals(1, assertNotNull(stats(listOf(b), StatsPeriod.All)).bars.size)
        assertEquals(12, assertNotNull(stats(listOf(a, b), StatsPeriod.All)).bars.size)
        val old = play(song("a"), LocalDate.of(2023, 6, 5).toEpochDay())
        val all = assertNotNull(stats(listOf(old, a, b), StatsPeriod.All))
        assertEquals(listOf(2023, 2024, 2025, 2026), all.bars.map { LocalDate.ofEpochDay(it.from).year })
        assertEquals(listOf(3 * minute, 0L, 0L, 6 * minute), all.bars.map { it.heardMs })
        assertNull(all.change)
    }

    @Test
    fun timeIsHeardInTheHoursItRanThrough() {
        // 90 minutes from 22:30 New York time.
        val s = assertNotNull(stats(listOf(play(song("mix"), today - 1, 22, 30, heard = 90 * minute, length = 90 * minute, offset = -300))))
        assertEquals(30 * minute, s.byHour[22])
        assertEquals(60 * minute, s.byHour[23])
        assertEquals(90 * minute, s.byHour.sum())
        // Tuesday.
        assertEquals(90 * minute, s.byWeekday[1])
        assertEquals(0, StatsMath.weekday(LocalDate.of(2026, 12, 21).toEpochDay()))
    }

    @Test
    fun onlyWhatCountsIsRankedButAllOfItWasHeard() {
        val a = song("a")
        val b = song("b", Link("Ben"))
        val plays = listOf(
            play(a, today), play(a, today, 13), play(b, today, 14),
            // Skipped at once: heard, not played.
            play(song("c"), today, 15, heard = 10_000, end = PlayEnd.Changed),
        )
        val s = assertNotNull(stats(plays))
        assertEquals(3, s.plays)
        assertEquals(2, s.songs)
        assertEquals(2, s.artists)
        assertEquals(9 * minute + 10_000, s.heardMs)
        assertEquals(listOf(Ranked(a, 2, 6 * minute), Ranked(b, 1, 3 * minute)), s.topSongs)
        assertEquals(listOf("Ann", "Ben"), s.topArtists.map { it.item.link.name })
    }

    @Test
    fun anArtistIsOneWithOrWithoutAChannel() {
        val plays = listOf(play(song("a", Link("ann ")), today), play(song("b"), today, 13), play(song("c", Link("Ann", "UCother")), today, 14))
        val s = assertNotNull(stats(plays))
        assertEquals(listOf(2, 1), s.topArtists.map { it.plays })
        assertEquals("UCann", s.topArtists[0].item.link.id)
        // The same album by name, from a play that knew no id, and none at all.
        val al = listOf(song("a", album = Link("X", "MPRE1")), song("b", album = Link("X", "MPRE1")), song("c", album = Link("X")), song("d"))
        assertEquals(listOf(2, 1), StatsMath.topAlbums(al.map { play(it, today) }).map { it.plays })
    }

    @Test
    fun aPeriodIsComparedOnlyWithOneTheHistoryCovers() {
        val before = (7..13).map { play(song("a"), today - it, heard = 10 * minute, length = 10 * minute) }
        val now = (0..6).map { play(song("a"), today - it, heard = 15 * minute, length = 15 * minute) }
        // It begins inside the week before: half a week is no week.
        assertNull(assertNotNull(stats(before.drop(0).take(5) + now)).change)
        assertEquals(1.5, assertNotNull(stats(before + now)).change)
    }

    @Test
    fun streaksRunOverDays() {
        fun of(vararg d: Long) = StatsMath.streaks(d.toCollection(java.util.TreeSet()), 100)
        assertEquals(Streak(3, 98) to Streak(3, 98), of(90, 98, 99, 100))
        // Today isn't over yet.
        assertEquals(Streak(2, 98), of(98, 99).first)
        assertEquals(null to Streak(3, 90), of(90, 91, 92, 98))
        assertEquals(null to null, of())
        assertEquals(Streak(2, 95), of(90, 91, 95, 96).second)
    }

    private inline fun <reified T : Insight> List<Play>.insight(period: StatsPeriod = StatsPeriod.Month): T? = stats(this, period)?.insights?.filterIsInstance<T>()?.firstOrNull()

    @Test
    fun aSongPlayedOverAndOverIsSaid() {
        val a = song("a")
        val plays = (0..4).map { play(a, today - 2, 10, it * 4) } + play(song("b"), today - 2, 10, 30) + play(a, today - 2, 11)
        assertEquals(Insight.SongOfTheDay(a, 6, today - 2, 5), plays.insight<Insight.SongOfTheDay>())
        assertNull(plays.take(4).insight<Insight.SongOfTheDay>())
    }

    @Test
    fun aSongThatCameBackIsSaid() {
        val a = song("a")
        val back = (0..3).map { play(a, today - 2 * it) }
        assertEquals(Insight.Comeback(a, 44, 4), (listOf(play(a, today - 50)) + back).insight<Insight.Comeback>())
        // Away too short a time.
        assertNull((listOf(play(a, today - 20)) + back).insight<Insight.Comeback>())
    }

    @Test
    fun aSongSkippedAndPlayedIsSaid() {
        val a = song("a")
        val rest = (0..29).map { play(song("r$it"), today - it % 7, it % 12) }
        val mixed = (1..3).flatMap { listOf(play(a, today - it, 14), play(a, today - it, 15, heard = 5_000, end = PlayEnd.Changed)) }
        assertEquals(Insight.LoveHate(a, 3, 3), (rest + mixed).insight<Insight.LoveHate>(StatsPeriod.Week))
        // Too little to say anything about skips.
        assertNull(mixed.insight<Insight.LoveHate>(StatsPeriod.Week))
    }

    @Test
    fun daysAndNightsAreSaid() {
        val long = play(song("mix"), today - 3, 20, heard = 80 * minute, length = 80 * minute)
        val plays = listOf(
            long, play(song("a"), today - 3, 21, 25, heard = 20 * minute, length = 20 * minute),
            play(song("b"), today - 2, 1, 40), play(song("b"), today - 1, 0, 10), play(song("c"), today),
        )
        assertEquals(Insight.BiggestDay(today - 3, 100 * minute), plays.insight<Insight.BiggestDay>())
        // The session is that same day: said once.
        assertNull(plays.insight<Insight.LongestSession>())
        assertEquals(Insight.LateNights(2, 100), plays.insight<Insight.LateNights>())
    }

    @Test
    fun aSessionRunsPastMidnightAndEndsWithSilence() {
        val plays = listOf(play(song("other"), today - 9, 9, heard = 100 * minute, length = 100 * minute), play(song("other"), today - 9, 15, heard = 100 * minute, length = 100 * minute)) +
            listOf(play(song("a"), today - 4, 23, heard = 70 * minute, length = 70 * minute), play(song("b"), today - 3, 0, 20, heard = 60 * minute, length = 60 * minute)) +
            play(song("c"), today)
        assertEquals(Insight.LongestSession(today - 4, 130 * minute), plays.insight<Insight.LongestSession>())
    }

    @Test
    fun whatIsNewNeedsAHistoryBeforeIt() {
        val known = (0..9).map { play(song("k$it"), today - 100 + it) }
        val ben = Link("Ben", "UCben")
        val now = (0..9).map { play(song("k$it"), today - it) } + (0..9).map { play(song("n$it", ben), today - it, 15) }
        val new = assertNotNull((known + now).insight<Insight.NewToYou>())
        assertEquals(0.5, new.share)
        assertEquals(1, new.newArtists)
        assertEquals(Insight.BestFind(ben, today - 9, 10), (known + now).insight<Insight.BestFind>())
        // The history begins with the period: all of it is "new", so nothing is said.
        assertNull(now.insight<Insight.NewToYou>())
    }

    @Test
    fun aRecapNeedsAYearWorthLookingBackOn() {
        val year = (0 until 120).map { play(song("s${it % 30}"), today - it, heard = 3 * minute) }
        assertEquals(listOf(2026), Recaps.years(year, today))
        val r = assertNotNull(Recaps.of(year, 2026, today))
        assertEquals(12, r.stats.bars.size)
        assertEquals(30, r.stats.topSongs.size)
        assertEquals(120, r.stats.longest?.days)
        // Not before December, but for good after it.
        val november = LocalDate.of(2026, 11, 30).toEpochDay()
        assertTrue(Recaps.years(year.filter { it.day <= november }, november).isEmpty())
        assertEquals(listOf(2026), Recaps.years(year, today + 200))
        assertNotNull(Recaps.of(year + play(song("next"), today + 30), 2026, today + 200)).stats.topSongs.let { l -> assertTrue(l.none { it.item.id == "next" }) }
        // Too few plays, or all of them in a few days.
        assertTrue(Recaps.years(year.take(99), today).isEmpty())
        assertTrue(Recaps.years((0 until 120).map { play(song("s$it"), today - it % 10, it % 24) }, today).isEmpty())
        assertNull(Recaps.of(year, 2025, today))
    }

    @Test
    fun theTopOfTheFindingsIsMixed() {
        val a = song("a")
        val plays = (0..9).flatMap { d -> (0..5).map { play(a, today - d, 10, it * 4) } } + play(song("mix"), today - 3, 20, heard = 80 * minute, length = 80 * minute)
        val l = assertNotNull(stats(plays, StatsPeriod.Month)).insights
        assertIs<Insight.SongOfTheDay>(l[0])
        assertTrue(l[1] !is Insight.SongStreak)
        assertTrue(l.any { it is Insight.SongStreak && it.days == 10 })
    }
}
