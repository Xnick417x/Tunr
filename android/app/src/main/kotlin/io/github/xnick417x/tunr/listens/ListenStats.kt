// Copyright (C) 2026 InterTune (github.com/ItzSkyeYT/InterTune), GPL-3.0. Changed for Aeri, then for Tunr.

package io.github.xnick417x.tunr.listens


import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import java.time.LocalDate

// How far back the statistics look, up to and including today.
enum class StatsPeriod { Week, Month, Year, All }

// A song, artist or album with how often it was played and how long it was heard.
data class Ranked<T>(val item: T, val plays: Int, val heardMs: Long)

// An album as the plays know it.
data class PlayedAlbum(val link: Link, val artist: Link?, val thumbs: List<Thumb>)

// An artist as the plays know them; thumbs is the cover of the song of theirs played last.
data class PlayedArtist(val link: Link, val thumbs: List<Thumb>)

// What was heard in one stretch of days, for the chart over time. from and to are days since 1970, both counted in.
data class StatsBar(val from: Long, val to: Long, val heardMs: Long)

// Days in a row with a play in them.
data class Streak(val days: Int, val from: Long)

// Everything the statistics page shows for one period.
data class ListenStats(
    val period: StatsPeriod,
    // The days it covers: from the first play on, when the history begins inside it.
    val from: Long,
    val to: Long,
    val heardMs: Long,
    val plays: Int,
    val songs: Int,
    val artists: Int,
    // What was heard, as a share of the same number of days before; null when the history does not cover those.
    val change: Double?,
    val topSongs: List<Ranked<Track>>,
    val topArtists: List<Ranked<PlayedArtist>>,
    val topAlbums: List<Ranked<PlayedAlbum>>,
    // Heard in each hour of the day, 0 to 23, and on each weekday, Monday first.
    val byHour: List<Long>,
    val byWeekday: List<Long>,
    val bars: List<StatsBar>,
    // The streak still going today, and the longest ever.
    val streak: Streak?,
    val longest: Streak?,
    val insights: List<Insight>,
) {
    val perDayMs: Long get() = heardMs / (to - from + 1).coerceAtLeast(1)
}

// The listening statistics, worked out from the plays.
object StatsMath {
    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 86_400_000L

    // Bars the chart over time has at most.
    private const val MAX_BARS = 31

    // The first day of period ending today.
    fun start(period: StatsPeriod, today: Long): Long = when (period) {
        StatsPeriod.Week -> today - 6
        StatsPeriod.Month -> today - 29
        // Twelve whole months, this one as far as it has come.
        StatsPeriod.Year -> LocalDate.ofEpochDay(today).minusMonths(11).withDayOfMonth(1).toEpochDay()
        StatsPeriod.All -> Long.MIN_VALUE
    }

    // The numbers for period; null when nothing was heard in it. plays is the whole history, in any order.
    fun of(plays: List<Play>, period: StatsPeriod, today: Long, top: Int = 50): ListenStats? =
        between(plays, period, start(period, today), today, today, top)

    // The same for the days from to to.
    fun between(plays: List<Play>, period: StatsPeriod, from: Long, to: Long, today: Long, top: Int): ListenStats? {
        val all = plays.sortedBy { it.startedMs }
        // Nothing is later than today, whatever clock it was noted by.
        fun day(p: Play) = minOf(p.day, today)
        val own = all.filter { day(it) in from..to }
        if (own.isEmpty()) return null
        val beginning = day(all.first())
        val first = maxOf(from, beginning)
        val heard = own.sumOf { it.heardMs }
        val counted = own.filter { it.counts }

        val byHour = LongArray(24)
        for (p in own) spread(p, byHour)
        val byWeekday = LongArray(7)
        for (p in own) byWeekday[weekday(day(p))] += p.heardMs

        val names = ArtistNames(own)
        val active = all.filter { it.counts }.mapTo(java.util.TreeSet()) { day(it) }
        val (now, longest) = streaks(active, today)
        return ListenStats(
            period = period, from = first, to = to, heardMs = heard, plays = counted.size,
            songs = counted.mapTo(HashSet()) { it.song.id }.size,
            artists = counted.flatMapTo(HashSet()) { p -> p.song.artists.map(names::key) }.size,
            change = change(all, from, to, beginning, heard, ::day),
            topSongs = topSongs(counted).take(top),
            topArtists = topArtists(counted, names).take(top),
            topAlbums = topAlbums(counted).take(top),
            byHour = byHour.toList(), byWeekday = byWeekday.toList(),
            bars = bars(own, first, to, period, ::day),
            streak = now, longest = longest,
            insights = Insights.of(all.filter { day(it) <= to }, first, to, beginning, names),
        )
    }

    // 0 is Monday: day 0 was a Thursday.
    fun weekday(day: Long): Int = Math.floorMod(day + 3, 7L).toInt()

    // A play's time over the hours it ran through: a two hour mix begun at ten is an hour at ten and one at eleven.
    private fun spread(p: Play, into: LongArray) {
        var at = p.localMs
        var left = p.heardMs
        while (left > 0) {
            val part = minOf(left, HOUR_MS - Math.floorMod(at, HOUR_MS))
            into[(Math.floorMod(at, DAY_MS) / HOUR_MS).toInt()] += part
            at += part
            left -= part
        }
    }

    private fun change(all: List<Play>, from: Long, to: Long, beginning: Long, heard: Long, day: (Play) -> Long): Double? {
        if (from == Long.MIN_VALUE) return null
        val days = to - from + 1
        // A stretch before that the history covers only in part would make any period look like more.
        if (beginning > from - days) return null
        val before = all.filter { day(it) in (from - days) until from }.sumOf { it.heardMs }
        // Under ten minutes, "40 times more" is all there is to say.
        return if (before < 10 * MINUTE_MS) null else heard.toDouble() / before
    }

    private fun <K, T> rank(plays: List<Play>, keys: (Play) -> List<Pair<K, T>>): List<Ranked<T>> {
        class Sum(var item: T, var plays: Int = 0, var ms: Long = 0)
        val sums = LinkedHashMap<K, Sum>()
        for (p in plays) {
            for ((k, item) in keys(p).distinctBy { it.first }) {
                val s = sums.getOrPut(k) { Sum(item) }
                // As it was played last: the newest title and cover.
                s.item = item
                s.plays++
                s.ms += p.heardMs
            }
        }
        return sums.values.map { Ranked(it.item, it.plays, it.ms) }.sortedWith(compareByDescending<Ranked<T>> { it.plays }.thenByDescending { it.heardMs })
    }

    fun topSongs(counted: List<Play>): List<Ranked<Track>> = rank(counted) { listOf(it.song.id to it.song) }

    internal fun topArtists(counted: List<Play>, names: ArtistNames): List<Ranked<PlayedArtist>> =
        rank(counted) { p -> p.song.artists.filter { it.name.isNotBlank() }.map { a -> names.key(a) to PlayedArtist(names.link(a), p.song.thumbs) } }

    fun topAlbums(counted: List<Play>): List<Ranked<PlayedAlbum>> = rank(counted) { p ->
        val a = p.song.album?.takeIf { it.name.isNotBlank() } ?: return@rank emptyList()
        val artist = p.song.artists.firstOrNull()
        listOf((a.id ?: "${a.name.lowercase()}|${artist?.name?.lowercase()}") to PlayedAlbum(a, artist, p.song.thumbs))
    }

    // The streak that still goes on today (a day not over yet does not break it), and the longest.
    fun streaks(days: java.util.SortedSet<Long>, today: Long): Pair<Streak?, Streak?> {
        var longest: Streak? = null
        var run: Streak? = null
        var last = Long.MIN_VALUE
        for (d in days) {
            val r = run
            run = if (r != null && d == last + 1) r.copy(days = r.days + 1) else Streak(1, d)
            if (run.days >= (longest?.days ?: 0)) longest = run
            last = d
        }
        return run?.takeIf { last >= today - 1 } to longest
    }

    // The chart's bars: a day each for a week or a month, a month each beyond, a year each when that is still too many.
    internal fun bars(own: List<Play>, first: Long, to: Long, period: StatsPeriod, day: (Play) -> Long): List<StatsBar> {
        val begin = when (period) {
            // A week and a month always show all their days, a year its months, however young the history is.
            StatsPeriod.Week -> to - 6
            StatsPeriod.Month -> to - 29
            StatsPeriod.Year -> start(StatsPeriod.Year, to)
            StatsPeriod.All -> first
        }
        val end = LocalDate.ofEpochDay(to)
        val start = LocalDate.ofEpochDay(begin)
        val edges = ArrayList<LocalDate>()
        val byDay = period == StatsPeriod.Week || period == StatsPeriod.Month || (period == StatsPeriod.All && to - begin < MAX_BARS)
        if (byDay) {
            var d = start
            while (d <= end) { edges += d; d = d.plusDays(1) }
        } else {
            var m = start.withDayOfMonth(1)
            while (m <= end) { edges += m; m = m.plusMonths(1) }
            if (edges.size > MAX_BARS) {
                edges.clear()
                var y = start.withDayOfYear(1)
                while (y <= end) { edges += y; y = y.plusYears(1) }
            }
        }
        val starts = LongArray(edges.size) { edges[it].toEpochDay() }
        val ms = LongArray(edges.size)
        for (p in own) {
            val i = starts.binarySearch(day(p)).let { if (it >= 0) it else -it - 2 }
            if (i >= 0) ms[i] += p.heardMs
        }
        return starts.indices.map { i -> StatsBar(starts[i], if (i + 1 < starts.size) starts[i + 1] - 1 else to, ms[i]) }
    }
}

// Tells artists apart: by their channel, and by name for a play that came without one (from another device).
class ArtistNames(plays: List<Play>) {
    private val ids = HashMap<String, String>()

    init {
        for (p in plays) for (a in p.song.artists) a.id?.let { ids.putIfAbsent(name(a), it) }
    }

    private fun name(a: Link) = a.name.trim().lowercase()

    fun key(a: Link): String = a.id ?: ids[name(a)] ?: "name:${name(a)}"

    // a with its channel, when any play knew it.
    fun link(a: Link): Link = if (a.id != null) a else ids[name(a)]?.let { a.copy(id = it) } ?: a
}
