package io.github.xnick417x.tunr.transfer

import io.github.xnick417x.tunr.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.Locale

// The searches a song is looked for with.
interface SongSearch {
    // Whether songs and videos can be asked as the account.
    val signedIn: Boolean

    suspend fun songs(query: String, asAccount: Boolean): List<Track>

    suspend fun videos(query: String): List<Track>

    // The songs with these ids; those that are gone are left out.
    suspend fun byId(ids: List<String>): List<Track>
}

// One thing a doubtful song may be; video is one found among the videos.
data class Candidate(val track: Track, val video: Boolean)

// Looks songs up on YouTube Music the way the desktop app does.
class SongFinder(private val search: SongSearch, private val pace: Pace) {
    // The best result for t, or null when nothing at all came up.
    suspend fun find(t: WantedSong): Match? {
        val hits = ArrayList<Track>()
        val queries = ImportMatch.queries(t)
        for (q in queries) {
            val found = try {
                pace.turn { search.songs(q, asAccount = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                // Turned down: the account's search may still answer.
                if (e !is ApiError || !search.signedIn) throw e
                pace.turn { search.songs(q, asAccount = true) }
            }
            hits.addNew(found)
            ImportMatch.best(hits, t)?.takeIf { it.sure }?.let { return it }
        }
        if (search.signedIn) {
            try {
                hits.addNew(pace.turn { search.songs(queries.first(), asAccount = true) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (hits.isEmpty()) throw e
            }
        }
        return ImportMatch.best(hits, t)
    }

    private fun MutableList<Track>.addNew(found: List<Track>) {
        for (h in found.take(FIRST)) if (none { it.id == h.id }) add(h)
    }

    // What to offer for a doubtful song: up to five songs, likeliest first, then up to three videos.
    suspend fun candidates(t: WantedSong): List<Candidate> {
        val q = ImportMatch.queries(t).first()
        val signedOut = attempt { search.songs(q, asAccount = false) }
        val mine = if (search.signedIn) attempt { search.songs(q, asAccount = true) } else null
        val videos = attempt { search.videos(q) }
        if (signedOut == null && mine == null && videos == null) throw IOException("no answer")
        val songs = (mine.orEmpty().take(FIRST) + signedOut.orEmpty().take(FIRST))
            .distinctBy { it.id }
            // The same song is often listed twice, from the album and as a single.
            .distinctBy { it.title.lowercase(Locale.ROOT) to it.artistLine.lowercase(Locale.ROOT) }
            .sortedByDescending { ImportMatch.score(it, t) }
            .take(FIRST)
        return songs.map { Candidate(it, false) } + videos.orEmpty().filter { v -> songs.none { it.id == v.id } }.take(VIDEOS).map { Candidate(it, true) }
    }

    private suspend fun attempt(what: suspend () -> List<Track>): List<Track>? = try {
        pace.turn(what)
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        null
    }

    private companion object {
        // How many results of one search are looked at.
        const val FIRST = 5
        const val VIDEOS = 3
    }
}

// Keeps searches apart, whoever asks for them, and waits longer each time YouTube turns one down. wait is replaced in tests.
class Pace(
    private val spacingMs: Long = 350,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val lock = Mutex()
    @Volatile private var next = now()
    @Volatile private var refusals = 0

    // Runs what when it is its turn.
    suspend fun <T> turn(what: suspend () -> T): T {
        lock.withLock {
            while (true) {
                val left = next - now()
                if (left <= 0) break
                wait(left)
            }
            next = now() + spacingMs
        }
        return try {
            what().also { refusals = 0 }
        } catch (e: ApiError) {
            // Several under way at once are turned down together: that is one refusal, already waited for.
            if ((e.status == 403 || e.status == 429) && next - now() < FIRST_PAUSE_MS / 2) {
                next = now() + (FIRST_PAUSE_MS shl refusals.coerceAtMost(4)).coerceAtMost(LONGEST_PAUSE_MS)
                refusals++
            }
            throw e
        }
    }

    private companion object {
        const val FIRST_PAUSE_MS = 10_000L
        const val LONGEST_PAUSE_MS = 120_000L
    }
}
