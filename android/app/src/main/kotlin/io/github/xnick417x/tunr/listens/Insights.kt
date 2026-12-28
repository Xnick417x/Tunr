// Copyright (C) 2026 InterTune (github.com/ItzSkyeYT/InterTune), GPL-3.0. Changed for Aeri, then for Tunr.

package io.github.xnick417x.tunr.listens


import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Track

// One thing worth saying about how a period was listened to.
sealed interface Insight {
    // The most one song was played in a day, and the most of those that came straight after each other.
    data class SongOfTheDay(val song: Track, val plays: Int, val day: Long, val inARow: Int) : Insight

    // A song back after a long silence, with its plays since.
    data class Comeback(val song: Track, val daysAway: Int, val playsSince: Int) : Insight

    // When the period's most played song was first heard, and its plays since.
    data class TopSongFound(val song: Track, val firstDay: Long, val playsSince: Int) : Insight

    // One song on this many days in a row.
    data class SongStreak(val song: Track, val days: Int) : Insight

    // Skipped again and again, and played through again and again.
    data class LoveHate(val song: Track, val skips: Int, val plays: Int) : Insight

    // An artist played to the end far more than everything else; both are shares.
    data class AlwaysFinish(val artist: Link, val finished: Double) : Insight

    // Heard on a weekend day over heard on a weekday.
    data class Weekends(val ratio: Double) : Insight

    data class BiggestDay(val day: Long, val heardMs: Long) : Insight

    // The longest stretch without a break.
    data class LongestSession(val day: Long, val heardMs: Long) : Insight

    // Nights with a play begun after midnight, and the latest such start in minutes past it.
    data class LateNights(val nights: Int, val latestMinute: Int) : Insight

    // The artist played at night the most, for the share of their plays that are.
    data class NightArtist(val artist: Link, val share: Double) : Insight

    // The share of the time that went to songs never heard before the period, and the artists new in it.
    data class NewToYou(val share: Double, val newArtists: Int) : Insight

    // The artist first heard in the period who was played the most.
    data class BestFind(val artist: Link, val firstDay: Long, val plays: Int) : Insight
}

// Finds the Insights of a period.
object Insights {
    private const val MIN_PLAYS = 3
    private const val SONG_OF_THE_DAY = 5
    private const val COMEBACK_DAYS = 30
    private const val COMEBACK_PLAYS = 3
    private const val TOP_SONG_PLAYS = 5

    // A first play this close to where the history begins may only be where it begins.
    private const val TOP_SONG_LEAD = 14
    private const val SONG_STREAK = 4
    private const val LOVE_HATE = 3
    private const val FINISH_PLAYS = 10
    private const val FINISH_SHARE = 0.6
    private const val FINISH_ABOVE = 0.25

    // Plays needed before anything is said about skips.
    private const val ENOUGH_FOR_SKIPS = 30
    private const val WEEKEND_MS = 2 * StatsMath.HOUR_MS
    private const val WEEKEND_RATIO = 1.25
    private const val BIG_DAY_MS = StatsMath.HOUR_MS
    private const val BIG_DAY_OF = 3
    private const val SESSION_MS = StatsMath.HOUR_MS

    // Silence this long ends a session.
    private const val SESSION_GAP_MS = 30 * StatsMath.MINUTE_MS

    // Before this hour a play is past midnight; from NIGHT_FROM on it is night.
    private const val NIGHT_TO = 5
    private const val NIGHT_FROM = 23
    private const val LATE_NIGHTS = 2
    private const val NIGHT_PLAYS = 10
    private const val NIGHT_SHARE = 0.4
    private const val NEW_LEAD = 30L
    private const val NEW_PLAYS = 20
    private const val FIND_PLAYS = 5

    // What there is to say about the days from to to, of plays up to then (oldest first) in a history that begins on beginning.
    fun of(plays: List<Play>, from: Long, to: Long, beginning: Long, names: ArtistNames): List<Insight> {
        val (before, own) = plays.partition { it.day < from }
        val counted = own.filter { it.counts }
        if (counted.size < MIN_PLAYS) return emptyList()
        val countedBefore = before.filter { it.counts }
        val day = songOfTheDay(counted, own)
        val back = comeback(counted, countedBefore)
        val songs = listOfNotNull(
            day, back,
            topSongFound(counted, countedBefore, beginning)?.takeIf { it.song.id != day?.song?.id && it.song.id != back?.song?.id },
            songStreak(counted),
        )
        val habits = listOfNotNull(loveHate(own), alwaysFinish(own, names))
        val biggest = biggestDay(own)
        val times = listOfNotNull(weekends(own, from, to), biggest, lateNights(counted), longestSession(own)?.takeIf { it.day != biggest?.day })
        val artists = listOfNotNull(nightArtist(counted, names))
        // "New" is new to the history: it has to reach well back before the period.
        val news = if (beginning > from - maxOf(NEW_LEAD, to - from + 1)) {
            emptyList()
        } else {
            val known = before.flatMapTo(HashSet()) { p -> p.song.artists.map(names::key) }
            listOfNotNull(newToYou(own, counted, before.mapTo(HashSet()) { it.song.id }, known, names), bestFind(counted, known, names))
        }
        return mix(listOf(songs, habits, times, artists, news))
    }

    private fun mix(kinds: List<List<Insight>>): List<Insight> =
        (0 until kinds.maxOf { it.size }).flatMap { i -> kinds.mapNotNull { it.getOrNull(i) } }

    private fun songOfTheDay(counted: List<Play>, own: List<Play>): Insight.SongOfTheDay? {
        val best = counted.groupBy { it.song.id to it.day }.entries.maxWithOrNull(compareBy({ it.value.size }, { it.key.second })) ?: return null
        if (best.value.size < SONG_OF_THE_DAY) return null
        val (id, day) = best.key
        // In a row: with nothing else played in between, skipped songs included.
        var run = 0
        var most = 0
        for (p in own) {
            if (p.day != day) continue
            if (p.song.id != id) run = 0 else if (p.counts) most = maxOf(most, ++run)
        }
        return Insight.SongOfTheDay(best.value.last().song, best.value.size, day, most)
    }

    // Of the songs that came back in the period from COMEBACK_DAYS of silence, the one played most since.
    private fun comeback(counted: List<Play>, before: List<Play>): Insight.Comeback? {
        val lastBefore = before.associate { it.song.id to it.startedMs }
        return counted.groupBy { it.song.id }.mapNotNull { (id, own) ->
            val starts = listOfNotNull(lastBefore[id]) + own.map { it.startedMs }
            // The latest return with enough plays after it.
            (starts.size - COMEBACK_PLAYS downTo 1).firstOrNull { starts[it] - starts[it - 1] >= COMEBACK_DAYS * StatsMath.DAY_MS }
                ?.let { Insight.Comeback(own.last().song, ((starts[it] - starts[it - 1]) / StatsMath.DAY_MS).toInt(), starts.size - it) }
        }.maxWithOrNull(compareBy({ it.playsSince }, { it.daysAway }))
    }

    private fun topSongFound(counted: List<Play>, before: List<Play>, beginning: Long): Insight.TopSongFound? {
        val top = StatsMath.topSongs(counted).first()
        if (top.plays < TOP_SONG_PLAYS) return null
        val all = (before + counted).filter { it.song.id == top.item.id }
        val first = all.first().day
        return if (first < beginning + TOP_SONG_LEAD) null else Insight.TopSongFound(top.item, first, all.size)
    }

    private fun songStreak(counted: List<Play>): Insight.SongStreak? = counted.groupBy { it.song.id }.values
        .filter { it.size >= SONG_STREAK }
        .mapNotNull { own -> StatsMath.streaks(own.mapTo(java.util.TreeSet()) { it.day }, Long.MAX_VALUE).second?.let { Insight.SongStreak(own.last().song, it.days) } }
        .maxByOrNull { it.days }?.takeIf { it.days >= SONG_STREAK }

    // Skipped is under half a minute of it, played is half of it: one play is never both.
    private fun loveHate(own: List<Play>): Insight.LoveHate? {
        if (own.size < ENOUGH_FOR_SKIPS) return null
        return own.groupBy { it.song.id }.values
            .map { l -> Insight.LoveHate(l.last().song, l.count { it.skipped }, l.count { it.counts }) }
            .filter { it.skips >= LOVE_HATE && it.plays >= LOVE_HATE }
            .maxWithOrNull(compareBy({ minOf(it.skips, it.plays) }, { it.skips + it.plays }))
    }

    private fun alwaysFinish(own: List<Play>, names: ArtistNames): Insight.AlwaysFinish? {
        if (own.size < ENOUGH_FOR_SKIPS) return null
        val decided = own.filter { it.ended == PlayEnd.Done || it.ended == PlayEnd.Changed }
        if (decided.isEmpty()) return null
        fun done(l: List<Play>) = l.count { it.ended == PlayEnd.Done }.toDouble() / l.size
        val overall = done(decided)
        return byArtist(decided, names, FINISH_PLAYS).map { (a, l) -> Insight.AlwaysFinish(a, done(l)) to l.size }
            .filter { it.first.finished >= maxOf(FINISH_SHARE, overall + FINISH_ABOVE) }
            .maxWithOrNull(compareBy({ it.first.finished }, { it.second }))?.first
    }

    // Plays by their first artist, those with at least min.
    private fun byArtist(plays: List<Play>, names: ArtistNames, min: Int): List<Pair<Link, List<Play>>> =
        plays.filter { p -> !p.song.artists.firstOrNull()?.name.isNullOrBlank() }.groupBy { names.key(it.song.artists.first()) }.values
            .filter { it.size >= min }.map { names.link(it.last().song.artists.first()) to it }

    private fun weekends(own: List<Play>, from: Long, to: Long): Insight.Weekends? {
        val total = own.sumOf { it.heardMs }
        if (total < WEEKEND_MS) return null
        fun weekend(d: Long) = StatsMath.weekday(d) >= 5
        val off = (from..to).count(::weekend)
        val work = (to - from + 1).toInt() - off
        if (off < 2 || work < 4) return null
        val offMs = own.filter { weekend(it.day) }.sumOf { it.heardMs }
        if (offMs == 0L || offMs == total) return null
        val ratio = (offMs.toDouble() / off) / ((total - offMs).toDouble() / work)
        return if (ratio >= WEEKEND_RATIO || ratio <= 1 / WEEKEND_RATIO) Insight.Weekends(ratio) else null
    }

    private fun biggestDay(own: List<Play>): Insight.BiggestDay? {
        val days = own.groupBy { it.day }.mapValues { (_, l) -> l.sumOf { it.heardMs } }
        if (days.size < BIG_DAY_OF) return null
        val best = days.entries.maxWith(compareBy({ it.value }, { it.key }))
        return if (best.value < BIG_DAY_MS) null else Insight.BiggestDay(best.key, best.value)
    }

    // By the time heard, not from first start to last stop, which would count every pause.
    private fun longestSession(own: List<Play>): Insight.LongestSession? {
        var best: Insight.LongestSession? = null
        var day = 0L
        var heard = 0L
        var end = Long.MIN_VALUE
        for (p in own) {
            if (end == Long.MIN_VALUE || p.startedMs - end > SESSION_GAP_MS) {
                day = p.day
                heard = 0
            }
            heard += p.heardMs
            end = maxOf(end, p.endedMs ?: (p.startedMs + p.heardMs))
            if (heard > (best?.heardMs ?: 0)) best = Insight.LongestSession(day, heard)
        }
        return best?.takeIf { it.heardMs >= SESSION_MS }
    }

    private fun minute(p: Play): Int = (Math.floorMod(p.localMs, StatsMath.DAY_MS) / StatsMath.MINUTE_MS).toInt()

    private fun lateNights(counted: List<Play>): Insight.LateNights? {
        val late = counted.filter { minute(it) < NIGHT_TO * 60 }
        val nights = late.mapTo(HashSet()) { it.day }.size
        return if (nights < LATE_NIGHTS) null else Insight.LateNights(nights, late.maxOf(::minute))
    }

    private fun nightArtist(counted: List<Play>, names: ArtistNames): Insight.NightArtist? {
        fun share(l: List<Play>) = l.count { minute(it) >= NIGHT_FROM * 60 || minute(it) < NIGHT_TO * 60 }.toDouble() / l.size
        // Twice as much at night as everything else.
        val least = maxOf(NIGHT_SHARE, share(counted) * 2)
        return byArtist(counted, names, NIGHT_PLAYS).map { (a, l) -> Insight.NightArtist(a, share(l)) to l.size }
            .filter { it.first.share >= least }.maxWithOrNull(compareBy({ it.first.share }, { it.second }))?.first
    }

    private fun newToYou(own: List<Play>, counted: List<Play>, songs: Set<String>, artists: Set<String>, names: ArtistNames): Insight.NewToYou? {
        if (counted.size < NEW_PLAYS) return null
        val share = own.filter { it.song.id !in songs }.sumOf { it.heardMs }.toDouble() / own.sumOf { it.heardMs }.coerceAtLeast(1)
        // Under half a percent reads as 0%.
        if (share < 0.005) return null
        return Insight.NewToYou(share, counted.flatMapTo(HashSet()) { p -> p.song.artists.map(names::key) }.count { it !in artists })
    }

    private fun bestFind(counted: List<Play>, known: Set<String>, names: ArtistNames): Insight.BestFind? =
        byArtist(counted, names, FIND_PLAYS).filter { (a, _) -> names.key(a) !in known }
            .maxByOrNull { it.second.size }?.let { (a, l) -> Insight.BestFind(a, l.first().day, l.size) }
}
