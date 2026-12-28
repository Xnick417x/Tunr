package io.github.xnick417x.tunr.play

// A part of a song that plays over and over once it has an end. From Aeri's app.
data class Part(val id: String, val start: Long = 0, val end: Long? = null) {
    fun from(at: Long) = at.coerceAtLeast(0).let { s -> copy(start = s, end = end?.takeIf { it >= s + SHORTEST }) }

    // An end before the start takes the start back to the song's beginning.
    fun to(at: Long, latest: Long): Part {
        val e = minOf(at, latest)
        return if (e < SHORTEST) copy(end = null) else copy(start = if (e < start + SHORTEST) 0 else start, end = e)
    }

    companion object {
        const val SHORTEST = 2_000L
    }
}

// Before which of the songs to come smart shuffle's go: one after every so many.
internal fun mixSlots(upcoming: Int, found: Int, every: Int = 3) = (1..found).map { it * every }.takeWhile { it <= upcoming }
