package io.github.xnick417x.tunr.listens


import java.time.LocalDate

// A calendar year's listening, worth looking back on. stats has its top songs, artists and albums, its months and what stood out.
data class Recap(val year: Int, val stats: ListenStats)

// Which years have enough in them for a recap, and what goes in it.
object Recaps {
    // A year needs this much of each before it is shown at all.
    const val MIN_PLAYS = 100
    const val MIN_DAYS = 20
    const val MIN_HEARD_MS = 5 * StatsMath.HOUR_MS

    // Songs "Your top songs" plays.
    const val TOP_SONGS = 100

    // The years with a recap, newest first: this year's from December on, earlier ones for good.
    fun years(plays: List<Play>, today: Long): List<Int> {
        val now = LocalDate.ofEpochDay(today)
        return plays.groupBy { LocalDate.ofEpochDay(it.day).year }
            .filter { (year, own) -> (year < now.year || (year == now.year && now.monthValue == 12)) && enough(own) }
            .keys.sortedDescending()
    }

    private fun enough(own: List<Play>): Boolean {
        val counted = own.filter { it.counts }
        return counted.size >= MIN_PLAYS && counted.mapTo(HashSet()) { it.day }.size >= MIN_DAYS && own.sumOf { it.heardMs } >= MIN_HEARD_MS
    }

    // year's recap, or null when there is not enough for one.
    fun of(plays: List<Play>, year: Int, today: Long): Recap? {
        if (year !in years(plays, today)) return null
        val from = LocalDate.of(year, 1, 1).toEpochDay()
        val to = minOf(LocalDate.of(year, 12, 31).toEpochDay(), today)
        val own = plays.filter { it.day <= to }
        // The year seen from its last day: its own longest streak, its months from January.
        val stats = StatsMath.between(own, StatsPeriod.Year, from, to, to, TOP_SONGS) ?: return null
        val days = own.filter { it.counts && it.day >= from }.mapTo(java.util.TreeSet()) { it.day }
        return Recap(year, stats.copy(longest = StatsMath.streaks(days, to).second))
    }
}
