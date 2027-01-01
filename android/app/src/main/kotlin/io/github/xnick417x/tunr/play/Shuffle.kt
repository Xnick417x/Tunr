package io.github.xnick417x.tunr.play

import io.github.xnick417x.tunr.data.Track
import java.util.PriorityQueue
import kotlin.random.Random

// Aeri's balanced shuffle: songs by one artist are spread out, and so are an artist's albums, with as few in a row as any order manages. "before" is what played last.
internal fun <T> spread(all: List<T>, before: List<T>, rng: Random, track: (T) -> Track): List<T> {
    fun key(name: String?) = name?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    fun artist(t: T) = key(track(t).artists.firstOrNull()?.name)
    val artists = groups(all.indices.toList()) { artist(all[it]) }
    val songs = artists.map { mine -> merge(groups(mine) { key(track(all[it]).album?.name) }.map { it.shuffled(rng) }, null, rng) }
    val last = before.lastOrNull()?.let(::artist)?.let { k ->
        artists.indexOfFirst { artist(all[it[0]]) == k }.takeIf { it >= 0 }?.let { g -> g to before.reversed().takeWhile { artist(it) == k }.size }
    }
    return merge(songs, last, rng).map(all::get)
}

// Each of those that stay keeps its place, and the others are shuffled among theirs.
internal fun <T> around(all: List<T>, stays: (T) -> Boolean, shuffle: (List<T>) -> List<T>): List<T> {
    val moved = shuffle(all.filterNot(stays)).iterator()
    return all.map { if (stays(it)) it else moved.next() }
}

// Songs to mix in, in any order. Those that were in before only come when there are hardly any others.
internal fun others(found: List<Track>, before: Set<String>, rng: Random): List<Track> {
    val (old, new) = found.shuffled(rng).partition { it.id in before }
    return if (new.size >= 5) new else new + old
}

// One of the songs related to another, by someone else when there is one.
internal fun someone(found: List<Track>, seed: Track, have: Set<String>, rng: Random): Track? {
    fun names(t: Track) = t.artists.map { it.name.trim().lowercase() }.toSet()
    val new = found.filter { it.id !in have }
    return new.filter { (names(it) intersect names(seed)).isEmpty() }.ifEmpty { new }.randomOrNull(rng)
}

// Most played first. Songs never played come after those, in the order they had.
internal fun <T> mostPlayed(all: List<T>, plays: Map<String, Int>, track: (T) -> Track): List<T> =
    all.sortedByDescending { x -> track(x).let { t -> (plays[t.id] ?: 0) + (t.standsFor?.takeIf { it != t.id }?.let(plays::get) ?: 0) } }

// The songs smart shuffle's may be like. In a queue made from one song that's any to come, as those like the first are in it already.
internal fun seeds(rest: List<Entry>, now: Entry?): List<Entry> {
    val songs = rest.filter { !it.mixed && !it.track.episode }
    return songs.filter { !it.auto }.ifEmpty { songs }.ifEmpty { listOfNotNull(now) }
}

// The queue as it was before shuffling, without what smart shuffle mixed in. The song that plays stays.
internal fun inOrder(queue: List<Entry>, now: Entry) = queue.filter { !it.mixed || it.key == now.key }.sortedBy { it.order }

// What has no key is a group of its own.
private fun groups(items: List<Int>, key: (Int) -> String?): List<List<Int>> {
    val at = HashMap<String, MutableList<Int>>()
    val out = ArrayList<MutableList<Int>>()
    for (i in items) {
        val k = key(i)
        val g = if (k == null) null else at[k]
        if (g != null) g += i else mutableListOf(i).also { out += it; if (k != null) at[k] = it }
    }
    return out
}

private class Front(val place: Double, val group: Int, val at: Int)

private class Size(val left: Int, val group: Int)

// Every group's items get evenly spaced places, and all are merged by place. "last" is the group just before, and how many of it ended that.
private fun merge(groups: List<List<Int>>, last: Pair<Int, Int>?, rng: Random): List<Int> {
    val places = groups.map { g -> rng.nextDouble().let { start -> List(g.size) { (it + start + (rng.nextDouble() - 0.5) * 0.2) / g.size } } }
    val n = groups.sumOf { it.size }
    // The longest run that no order can avoid.
    val most = groups.withIndex().maxOfOrNull { (g, q) -> Math.ceilDiv(q.size + if (last?.first == g) last.second else 0, n - q.size + 1) }?.coerceAtLeast(1) ?: 1
    val taken = IntArray(groups.size)
    val fronts = PriorityQueue(compareBy<Front>({ it.place }, { it.group }))
    val sizes = PriorityQueue(compareBy<Size>({ -it.left }, { it.group }))
    groups.forEachIndexed { g, q ->
        if (q.isNotEmpty()) fronts += Front(places[g][0], g, 0)
        sizes += Size(q.size, g)
    }
    fun earliest(skip: Int?): Int? {
        var held: Front? = null
        var found: Int? = null
        while (found == null) {
            val f = fronts.peek() ?: break
            if (f.at != taken[f.group]) fronts.poll() else if (f.group == skip && held == null) held = fronts.poll() else found = f.group
        }
        held?.let(fronts::add)
        return found
    }
    val order = ArrayList<Int>(n)
    var now = last?.first
    for (left in n downTo 1) {
        while (sizes.peek()?.let { it.left != groups[it.group].size - taken[it.group] } == true) sizes.poll()
        // One with too many left for the others to keep apart goes first.
        val g = sizes.peek()?.takeIf { it.left > most * (left - it.left) }?.group ?: earliest(now) ?: earliest(null) ?: break
        order += groups[g][taken[g]]
        taken[g]++
        now = g
        places[g].getOrNull(taken[g])?.let { fronts += Front(it, g, taken[g]) }
        sizes += Size(groups[g].size - taken[g], g)
    }
    return order
}
