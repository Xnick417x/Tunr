package io.github.xnick417x.tunr.sources

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl

// A song at a source, as what's remembered of it is kept: every character of what was asked, not as it's compared.
private data class SongAt(val url: String, val song: SourceSong) {
    override fun toString(): String = "SongAt"
}

// A track at a source.
private data class TrackAt(val url: String, val track: String) {
    override fun toString(): String = "TrackAt"
}

// Lookups found a source too slow, one song after another: how many songs, which the last was, and when.
internal class Slow(val songs: Int, val last: Any?, val at: Long)

// Downloads found a source unavailable, one after another: how many, and when the last did.
internal class Strikes(val songs: Int, val at: Long)

// What's remembered of the sources between songs.
internal class SourceState(internal val now: () -> Long, private val log: (String) -> Unit) {
    val manifests = Kept<Manifest>(now)

    // By source and song: the tracks found, or that there were none.
    val searches = Kept<List<Hit>>(now)

    // By source and track.
    val streams = Kept<SourceAudio>(now)

    // By source and song: that it has the song but no audio of it that can be played.
    val noUse = Kept<Unit>(now)

    // Sources that couldn't be reached, or declined.
    val cooling = Kept<Unit>(now)

    // The ones of those that declined: not for a download to wait out.
    val turnedAway = Kept<Unit>(now)

    // For plays alone: one that's asked too much.
    val leftAlone = Kept<Unit>(now)

    // For downloads alone: one that asked for time.
    val resting = Kept<Unit>(now)

    // The ones downloads don't wait for.
    val givenUp = Kept<Unit>(now)

    // By source and song: a failure there that the log has had already.
    private val said = Kept<Unit>(now)

    val slow = HashMap<String, Slow>()
    val strikes = HashMap<String, Strikes>()

    fun clear() {
        listOf(manifests, searches, streams, noUse, cooling, turnedAway, leftAlone, resting, givenUp, said).forEach { it.clear() }
        synchronized(this) {
            slow.clear()
            strikes.clear()
        }
    }

    fun coolOff(s: UserSource) {
        log("source ${s.host}: can't be reached, left out for a minute")
        cooling.keep(s.url, COOL_OFF, Unit)
    }

    // A source didn't answer in time, asked from started on.
    fun tooSlow(s: UserSource, song: Any, started: Long) {
        val songs = synchronized(this) {
            val last = slow[s.url]
            if (last != null && (last.last == song || started <= last.at)) return
            ((last?.songs ?: 0) + 1).also { slow[s.url] = Slow(it, song, now()) }
        }
        log("source ${s.host}: didn't answer in time" + if (songs >= 2) " for two songs running, left out for a minute" else "")
        if (songs >= 2) cooling.keep(s.url, COOL_OFF, Unit)
    }

    fun answeredInTime(s: UserSource) {
        synchronized(this) { slow.remove(s.url) }
    }

    // A source that turns the app away isn't asked again for every song.
    fun declined(s: UserSource) {
        log("source ${s.host}: declined the request, left out for ten minutes")
        cooling.keep(s.url, DECLINED_FOR, Unit)
        turnedAway.keep(s.url, DECLINED_FOR, Unit)
    }

    // A source said it's asked too much: playing leaves it out for as long as it asked for, within reason.
    fun leaveAlone(s: UserSource, asked: Long?) {
        val wait = (asked?.takeIf { it > 0 } ?: COOL_OFF).coerceAtMost(LEFT_ALONE)
        log("source ${s.host}: asked too much, left out of playing for ${wait / 1000} s")
        val already = (leftAlone.until(s.url) ?: 0) - now()
        leftAlone.keep(s.url, maxOf(wait, already), Unit)
    }

    // The source at url answers after all: it's asked again from the next song on.
    fun lift(url: String) {
        cooling.remove(url)
        turnedAway.remove(url)
        leftAlone.remove(url)
        synchronized(this) { slow.remove(url) }
    }

    // Downloads leave the source at url be for wait; playing from it goes on.
    fun rest(url: String, wait: Long) = resting.keep(url, wait.coerceIn(0, WAITED), Unit)

    // A download found a source unavailable, at its second go, which it started on then.
    fun struck(s: UserSource, started: Long) {
        val songs = synchronized(this) {
            val last = strikes[s.url]
            if (last != null && started <= last.at) return
            ((last?.songs ?: 0) + 1).also { strikes[s.url] = Strikes(it, now()) }
        }
        if (songs >= 2) {
            log("source ${s.host}: unavailable for two downloads running, not waited for for ten minutes")
            givenUp.keep(s.url, GIVEN_UP, Unit)
        }
    }

    // A download got what it asked of the source at url: it's waited for again.
    fun answered(url: String) {
        synchronized(this) { strikes.remove(url) }
        givenUp.remove(url)
    }

    // Until when a download does well to wait before asking the sources of list that skip doesn't leave out, WAITED at most.
    fun backAt(list: List<UserSource>, skip: (Long) -> Boolean): Long? = list
        .filter { it.enabled && it.allowDownloads && !skip(it.mark) && it.url !in givenUp }
        .mapNotNull { s -> listOfNotNull(cooling.until(s.url).takeIf { s.url !in turnedAway }, resting.until(s.url)).maxOrNull() }
        .maxOrNull()?.coerceAtMost(now() + WAITED)

    // The sources of list a download isn't asking just now, though it would: the host of each, for the log.
    fun out(list: List<UserSource>, skip: (Long) -> Boolean): List<String> =
        list.filter { it.enabled && it.allowDownloads && !skip(it.mark) && (it.url in cooling || it.url in resting) }.map { it.host }

    // Whether this is the first time lately that s is said to have failed at a song: said once, not for its prefetch and its play each.
    fun firstSaid(s: UserSource, title: String): Boolean {
        val key = TrackAt(s.url, norm(title))
        return (key !in said).also { if (it) said.keep(key, SourceClient.REMEMBER, Unit) }
    }

    internal companion object {
        // A source that couldn't be reached, or was too slow for two songs running, isn't asked again for this long.
        const val COOL_OFF = 60_000L

        // How long a source that declines what it's asked is left out.
        const val DECLINED_FOR = 10 * 60_000L

        // The longest playing leaves out a source that said it's asked too much, however long it asked for.
        const val LEFT_ALONE = 10 * 60_000L

        // The longest a download waits for a source that can't answer just now.
        const val WAITED = 60_000L

        // How long downloads don't wait for a source that two of them, one after the other, found unavailable.
        const val GIVEN_UP = 10 * 60_000L

        // How long an audio address is used at most; less when the source says it expires sooner.
        const val STREAM_FOR = 5 * 60_000L
    }
}

class Go(internal val started: Long, private val again: MutableList<Long> = ArrayList()) {
    internal fun next(started: Long) = Go(started, again)

    // How often the source with this mark is in it.
    fun times(mark: Long): Int = synchronized(again) { again.count { it == mark } }

    fun add(mark: Long) {
        synchronized(again) { again.add(mark) }
    }
}

// Looks songs up at the user's sources: small web services at addresses the user gave, asked for a song's audio before YouTube is.
class SourceFinder(val client: SourceClient, private val wall: () -> Long = System::currentTimeMillis, private val log: (String) -> Unit = {}) {
    private val now = client.now
    internal val state = SourceState(now, log)
    private val times get() = client.times

    // The list changed: nothing remembered of the old one counts.
    fun clear() = state.clear()

    private suspend fun manifest(base: HttpUrl, local: Boolean, turn: Turn): Manifest {
        val key = base.toString()
        state.manifests[key]?.let { return it }
        val m = try {
            parseManifest(client.jsonPatient(endpoint(base, listOf("manifest.json")), local, times.request, turn))
        } catch (_: AddFailed) {
            throw SourceFail(Why.Unusable)
        }
        state.manifests.keep(key, SourceClient.REMEMBER, m)
        return m
    }

    private fun searchUrl(base: HttpUrl, m: Manifest, q: String) = endpoint(base, listOf("search"), listOf("q" to q) + m.along())

    // The source's tracks that are the song: searched for by title and artist, and where that finds none, by the title alone, if there's time for it.
    private suspend fun lookFor(base: HttpUrl, local: Boolean, m: Manifest, want: SourceSong, source: UserSource, turn: Turn): Pair<List<Hit>, Boolean> {
        val title = searched(want.title).trim()
        val both = "$title ${want.artists.firstOrNull().orEmpty()}".trim()
        var sure = true
        val tally = Tally()
        var hits = parseSearch(client.jsonPatient(searchUrl(base, m, both), local, times.request, turn), want, tally)
        val wait = minOf(times.request, turn.until - now())
        if (hits.isEmpty() && title != both && wait > 0) {
            try {
                hits = parseSearch(client.jsonPatient(searchUrl(base, m, title), local, wait, turn), want, tally)
            } catch (e: SourceFail) {
                if (e.why == Why.TooMany && turn.play) throw e
                sure = false
            }
        }
        if (hits.isEmpty()) log("source ${source.host}: no match by title and artist ($tally)")
        return hits to sure
    }

    // Asks one source for the song, in its turn.
    internal suspend fun ask(s: UserSource, want: SourceSong, purpose: Purpose, turn: Turn, heard: () -> Unit): FoundAudio? {
        val base = addressOf(s.url) ?: throw SourceFail(Why.Refused)
        permitted(base, fromLocal = true)
        val place = stoppable { client.whereIs(base) }
        if (place == Place.Never) throw SourceFail(Why.Refused)
        val local = place == Place.Local
        val m = manifest(base, local, turn)
        if (purpose == Purpose.Download && !m.allowDownloads) return null
        val key = SongAt(s.url, want)
        if (purpose == Purpose.Play && key in state.noUse) return null
        // Twice at most: an address that came with a search, and has since run out, means searching again.
        repeat(2) {
            val remembered = state.searches[key]
            val hits = remembered ?: lookFor(base, local, m, want, s, turn).let { (hits, sure) ->
                heard()
                if (sure) state.searches.keep(key, SourceClient.REMEMBER, hits)
                hits
            }
            if (hits.isEmpty()) return null
            var unusable: SourceFail? = null
            var ranOut = false
            var unsaved = false
            for ((at, hit) in hits.take(TRIES).withIndex()) {
                val track = TrackAt(s.url, hit.id)
                val kept = state.streams[track]
                val audio = when {
                    kept != null -> kept
                    hit.inline != null -> {
                        if (remembered != null) {
                            ranOut = true
                            break
                        }
                        val url = audioAddress(hit.inline, local) ?: continue
                        SourceAudio(url.toString(), codec = hit.format, container = hit.format)
                    }
                    // "." and ".." wouldn't stay a segment of their own.
                    !m.stream || hit.id == "." || hit.id == ".." -> continue
                    else -> {
                        val answer = try {
                            client.jsonPatient(endpoint(base, listOf("stream", hit.id), m.along()), local, times.request, turn)
                        } catch (e: SourceFail) {
                            // That track's matter: the next one that's the song may do.
                            if (e.why != Why.Unusable && e.why != Why.Refused) throw e
                            unusable = e
                            continue
                        }
                        heard()
                        val said = parseStream(answer, local) ?: continue
                        said.copy(codec = said.codec ?: hit.format, container = said.container ?: hit.format)
                    }
                }
                // Saved as the file it came in, which a DASH stream isn't: the next may be one.
                if (audio.dash && purpose == Purpose.Download) {
                    unsaved = true
                    continue
                }
                // The ones before it were no use: not asked for again.
                if (at > 0 && !unsaved) state.searches.keep(key, SourceClient.REMEMBER, hits.drop(at))
                val left = audio.expires?.let { (it - wall()).coerceIn(0, SourceState.STREAM_FOR) } ?: SourceState.STREAM_FOR
                if (left > 0 && kept == null) state.streams.keep(track, left, audio)
                return FoundAudio(s, audio, local, hit.id, hit.duration, want)
            }
            if (!ranOut) {
                if (purpose == Purpose.Play) state.noUse.keep(key, SourceState.COOL_OFF, Unit)
                unusable?.let { throw it }
                if (state.firstSaid(s, want.title)) log("source ${s.host}: has the song, but not as a file that can be ${if (unsaved) "saved" else "played"}")
                return null
            }
            state.searches.remove(key)
        }
        return null
    }

    // The song's audio at the first source of list that has it, in its order, or null (within SourceTimes.budget) when none does.
    suspend fun find(list: List<UserSource>, want: SourceSong, purpose: Purpose, skip: (Long) -> Boolean = { false }, go: Go? = null): FoundAudio? {
        val until = now() + times.budget
        // The source being asked when time runs out is one that didn't answer.
        var asking: Pair<UserSource, Long>? = null
        var found: FoundAudio? = null
        val finished = withTimeoutOrNull(times.budget) {
            for (s in list) {
                if (!s.enabled || (purpose == Purpose.Download && !s.allowDownloads)) continue
                if (skip(s.mark) || s.url in state.cooling || s.url in (if (go != null) state.resting else state.leftAlone)) continue
                // The one before it took what time there was: that isn't slow of this one.
                if (now() >= until) break
                val started = now()
                asking = s to started
                var heard = false
                try {
                    found = ask(s, want, purpose, Turn(until, play = go == null)) { heard = true }
                    if (heard) state.answeredInTime(s)
                    if (found != null) break
                    if (go != null) state.answered(s.url)
                } catch (e: SourceFail) {
                    // An error it answered with is an answer in time too.
                    if (e.why in ANSWERS) state.answeredInTime(s)
                    failed(s, e, want, started, go)
                }
                asking = null
            }
            true
        }
        if (finished == null) asking?.let { (s, started) -> failed(s, SourceFail(Why.Slow), want, started, go) }
        return found
    }

    private fun failed(s: UserSource, e: SourceFail, want: SourceSong, started: Long, go: Go?) {
        when (e.why) {
            Why.Declined -> return state.declined(s)
            Why.Refused, Why.Unusable -> return tell(s, want)
            else -> Unit
        }
        if (go == null) {
            when (e.why) {
                Why.Unreachable -> state.coolOff(s)
                Why.Slow -> state.tooSlow(s, SongAt(s.url, want), started)
                Why.TooMany -> state.leaveAlone(s, e.after)
                // A play goes on to the next.
                else -> tell(s, want)
            }
            return
        }
        // (No time at all is as good as none said: it's asked once more, not at once.)
        val rest = e.after?.takeIf { e.why == Why.TooMany && it > 0 } ?: times.rest
        // One that took all its time and said nothing would take as long again: the once is enough.
        if (e.why == Why.Slow && go.times(s.mark) == 0) go.add(s.mark)
        val again = go.times(s.mark) > 0
        go.add(s.mark)
        if (!again) return state.rest(s.url, rest)
        if (e.why == Why.Busy || e.why == Why.TooMany) state.rest(s.url, rest) else state.coolOff(s)
        state.struck(s, go.started)
    }

    private fun tell(s: UserSource, want: SourceSong) {
        if (state.firstSaid(s, want.title)) log("source ${s.host}: its answer can't be used")
    }

    // How many sources of list a song would still be asked of for playing.
    fun left(list: List<UserSource>, skip: (Long) -> Boolean = { false }): Int =
        list.count { it.enabled && !skip(it.mark) && it.url !in state.cooling && it.url !in state.leftAlone }

    // Forgets where a song's audio was (after a refusal, or when it ran out), so its source is asked again.
    fun forget(found: FoundAudio) {
        val key = SongAt(found.source.url, found.song)
        state.searches.remove(key)
        state.noUse.remove(key)
        state.streams.remove(TrackAt(found.source.url, found.track))
    }

    // Leaves a source out for a minute: the server its file is on couldn't be reached, or went quiet, and the next song's would be asked of it too.
    fun coolOff(found: FoundAudio) = state.coolOff(found.source)

    // A new go at the sources, for one download.
    fun go(): Go = Go(now())

    // The next of a download's goes: the same sources have had their first already.
    fun again(go: Go): Go = go.next(now())

    // Waits for the sources a download would ask and that are left out for a while or left be: a minute at most.
    suspend fun waitOut(list: List<UserSource>, skip: (Long) -> Boolean) {
        state.backAt(list, skip)?.let { delay((it - now()).coerceAtLeast(0)) }
    }

    // Whether waitOut would wait.
    fun dueBack(list: List<UserSource>, skip: (Long) -> Boolean): Boolean = state.backAt(list, skip) != null

    // The sources a download would ask, but that are left out or left be just now: the host of each, for the log.
    fun unavailable(list: List<UserSource>, skip: (Long) -> Boolean): List<String> = state.out(list, skip)

    // The source found is from couldn't give the file just now: downloads leave it be for wait, then ask again.
    fun rest(found: FoundAudio, wait: Long? = null) = state.rest(found.source.url, wait?.takeIf { it > 0 } ?: times.rest)

    // A song couldn't be had from found's source, asked twice, the second time from go on, though it may be another time.
    fun failedTwice(found: FoundAudio, go: Go) = state.struck(found.source, go.started)

    // The song was downloaded from found's source.
    fun worked(found: FoundAudio) = state.answered(found.source.url)

    // Checks an address the user pasted, by asking it for its manifest and trying one search: the source to add to the list (switched on), unless one of there has the address.
    suspend fun check(pasted: String, there: List<UserSource> = emptyList()): UserSource {
        var atHome = false
        try {
            val base = normalize(pasted)
            if (there.any { it.url == base.toString() }) throw AddFailed(AddError.AlreadyAdded)
            val until = now() + times.adding
            val (m, answer) = withTimeoutOrNull(times.adding) {
                val place = stoppable { client.whereIs(base) }
                if (place == Place.Never) throw AddFailed(AddError.BadAddress)
                val local = place == Place.Local
                atHome = local && !onThisPhone(base)
                val m = parseManifest(client.json(endpoint(base, listOf("manifest.json")), local, times.adding))
                // One that describes itself and then answers no search would leave every song to YouTube without a word.
                m to client.json(searchUrl(base, m, TRIAL), local, (until - now()).coerceAtLeast(1))
            } ?: throw AddFailed(AddError.Unreachable)
            if ((answer as? JsonObject)?.get("tracks") !is JsonArray) throw AddFailed(AddError.NotASource)
            state.manifests.keep(base.toString(), SourceClient.REMEMBER, m)
            return UserSource(base.toString(), m.name, m.id, enabled = true, allowDownloads = m.allowDownloads)
        } catch (e: AddFailed) {
            throw SourceNotAdded(e.why, atHome)
        } catch (e: SourceFail) {
            // Not now (429, 5xx) is said as not reached: it may answer another time.
            throw SourceNotAdded(
                when (e.why) {
                    Why.Unreachable, Why.Slow, Why.Busy, Why.TooMany -> AddError.Unreachable
                    Why.Declined -> AddError.Declined
                    Why.Refused, Why.Unusable, Why.Gone -> AddError.NotASource
                },
                atHome,
            )
        }
    }

    // Tries a source that's in the list already, as one is before it's added.
    suspend fun test(source: UserSource) {
        check(source.url)
        state.lift(source.url)
    }

    private companion object {
        // How many of a source's tracks that are the song are asked for their audio before the source is passed over.
        const val TRIES = 3

        // The search an address is tried with: a fixed one, of a work long in the public domain, and none of the user's songs.
        const val TRIAL = "Clair de Lune Claude Debussy"

        val ANSWERS = setOf(Why.Unusable, Why.Busy, Why.TooMany, Why.Declined)
    }
}

// Why an address the user gave can't be added, for the settings page to say.
class SourceNotAdded(val why: AddError, val atHome: Boolean = false) : Exception(why.name)
