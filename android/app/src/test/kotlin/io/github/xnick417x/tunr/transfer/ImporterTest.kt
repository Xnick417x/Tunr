package io.github.xnick417x.tunr.transfer

import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.sources.assertFalse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Test
import io.github.xnick417x.tunr.sources.assertEquals
import io.github.xnick417x.tunr.sources.assertNotNull
import io.github.xnick417x.tunr.sources.assertNull
import io.github.xnick417x.tunr.sources.assertTrue

private fun track(id: String, title: String, artist: String) = Track(id, title, listOf(Link(artist)), duration = 200)

// Finds what shares the first four letters with the query, the very title first.
private class FakeSearch(private val all: List<Track>) : SongSearch {
    override var signedIn = false
    var fail: IOException? = null
    val gone = HashSet<String>()
    val asked = ArrayList<String>()
    val idRequests = ArrayList<List<String>>()

    override suspend fun songs(query: String, asAccount: Boolean): List<Track> {
        asked += query
        fail?.let { throw it }
        return all.filter { !it.video && query.contains(it.title.take(4), ignoreCase = true) }.sortedByDescending { query.startsWith(it.title + " ") }
    }

    override suspend fun videos(query: String): List<Track> = all.filter { it.video && query.contains(it.title.take(4), ignoreCase = true) }

    override suspend fun byId(ids: List<String>): List<Track> {
        idRequests += ids
        if (ids.any { it in gone }) throw ApiError(404, "not found")
        return ids.mapNotNull { id -> all.firstOrNull { it.id == id } }
    }
}

private class FakeMaker : PlaylistMaker {
    override var account: String? = null
    val made = LinkedHashMap<String, MutableList<String>>()
    val names = ArrayList<String>()
    var createFails: IOException? = null
    var addFails = 0

    // Set: a new playlist is asked for (asking), and made once this is complete.
    var slow: CompletableDeferred<Unit>? = null
    val asking = MutableStateFlow(0)

    override suspend fun create(name: String, ids: List<String>): String {
        asking.value++
        slow?.await()
        createFails?.let { throw it }
        names += name
        return "PL${made.size}".also { made[it] = ids.toMutableList() }
    }

    override suspend fun add(id: String, ids: List<String>) {
        if (addFails-- > 0) throw IOException("cut off")
        val l = made.getValue(id)
        l += ids.filter { it !in l }
    }

    override suspend fun onPhone(name: String, tracks: List<Track>): String {
        names += name
        return "local-${made.size}".also { id -> made[id] = tracks.mapTo(ArrayList()) { it.id } }
    }
}

// Somebody's Spotify: two playlists with a song each, one with none, and one that is gone.
private class FakeLibrary : SpotifyReader {
    var account: String? = "ann"
    var lists = listOf(SpotifyList(SpotifyList.LIKED, "Liked Songs"), SpotifyList("road", "Road"), SpotifyList("empty", "Empty"), SpotifyList("gone", "Gone"))
    val songs = mapOf(
        SpotifyList.LIKED to SpotifySongs(listOf(WantedSong("Alpha", listOf("Ann"))), others = 2),
        "road" to SpotifySongs(listOf(WantedSong("Bravo", listOf("Bo"))), others = 1, skipped = 4, unread = 3),
        "empty" to SpotifySongs(emptyList()),
    )

    // What goes wrong, by the list's id, or "library".
    val trouble = HashMap<String, ImportProblem>()

    // The codes that come with it.
    val codes = HashMap<String, String>()

    // Set: an answer comes once this is complete.
    var slow: CompletableDeferred<Unit>? = null
    val asked = ArrayList<String>()

    private suspend fun ask(what: String) {
        asked += what
        yield()
        slow?.await()
        trouble[what]?.let { throw ImportError(it, code = codes[what]) }
    }

    override suspend fun library(): SpotifyLibrary {
        ask("library")
        return SpotifyLibrary(account, "Ann", lists)
    }

    override suspend fun songs(list: SpotifyList): SpotifySongs? {
        ask(list.id)
        return songs[list.id]
    }

    var forgotten = 0

    // Set: letting go takes until this is complete.
    var holding: CompletableDeferred<Unit>? = null

    override suspend fun forget() {
        holding?.await()
        forgotten++
    }
}

class ImporterTest {
    @get:Rule val tmp = TemporaryFolder()

    private val awake = MutableStateFlow(true)

    private fun file() = File(tmp.root, "import.jsonl")

    private fun lists(vararg songs: WantedSong) = ReadLists(listOf(WantedList("Mine", songs.toList())))

    // Runs test with an importer whose own thread is this one.
    private fun with(search: FakeSearch, maker: FakeMaker, read: ReadLists, library: SpotifyReader = FakeLibrary(), test: suspend (Importer) -> Unit) = runBlocking {
        val own = Job(coroutineContext.job)
        val importer = Importer({ file() }, search, { read }, library, maker, awake, CoroutineScope(coroutineContext + own), Pace(0, { 0 }, {}))
        withTimeout(20_000) { test(importer) }
        own.cancel()
    }

    private suspend fun Importer.at(step: ImportStep) = state.first { it.step == step && !it.running }

    private val one = track("1", "Alpha", "Ann")
    private val two = track("2", "Bravo", "Bo")

    @Test
    fun aLinkFromOutsideLeavesAnImportAlone() {
        with(FakeSearch(listOf(one)), FakeMaker(), lists(WantedSong("Alpha", listOf("Ann")))) { i ->
            i.offerLink("x")
            i.at(ImportStep.Choosing)
            i.tick(0)
            i.state.first { !it.lists.single().chosen }
            // Read again, the playlist would be chosen again.
            i.offerLink("y")
            repeat(20) { yield() }
            assertFalse(i.state.value.lists.single().chosen)
        }
    }

    @Test
    fun sureSongsGoStraightIntoAPlaylist() {
        val search = FakeSearch(listOf(one, two))
        val maker = FakeMaker()
        with(search, maker, lists(WantedSong("Alpha", listOf("Ann")), WantedSong("Bravo", listOf("Bo")), WantedSong("Alpha", listOf("Ann")))) { i ->
            i.readLink("x")
            assertEquals(ImportTo.Phone, i.at(ImportStep.Choosing).to)
            i.start()
            val s = i.at(ImportStep.Done)
            assertEquals(2, s.found)
            assertEquals(listOf("local-0"), s.lists.single().made)
        }
        assertEquals(listOf("1", "2"), maker.made.values.single())
        // One song twice in the list is one search.
        assertEquals(2, search.asked.size)
    }

    @Test
    fun doubtfulSongsWaitForAnAnswer() {
        val other = track("9", "Alphabet", "Somebody")
        val video = Track("v", "Alpha live", listOf(Link("Ann")), video = true)
        val maker = FakeMaker()
        with(FakeSearch(listOf(other, two, video)), maker, lists(WantedSong("Alpha", listOf("Ann")), WantedSong("Bravo", listOf("Bo")), WantedSong("Zulu", listOf("Zed")))) { i ->
            i.readLink("x")
            i.at(ImportStep.Choosing)
            i.start()
            val s = i.at(ImportStep.Review)
            assertEquals(listOf("Alpha"), s.doubtful.map { it.song.title })
            assertEquals(listOf("9" to false, "v" to true), s.doubtful.single().answer.candidates.map { it.track.id to it.video })
            assertEquals(listOf("Zulu"), s.missing.map { it.title })
            i.decide(s.doubtful.single().place, Decision.Use(video))
            i.state.first { it.found == 2 }
            i.save()
            i.at(ImportStep.Done)
        }
        assertEquals(listOf("v", "2"), maker.made.values.single())
    }

    @Test
    fun songsWithIdsNeedNoSearchAndOneGoneDoesNotSinkTheRest() {
        val search = FakeSearch(listOf(one, two, track("3", "Charlie", "Cy"))).apply { gone += "x" }
        val maker = FakeMaker()
        with(search, maker, lists(WantedSong("Alpha", videoId = "1"), WantedSong("Bravo", listOf("Bo"), videoId = "x"), WantedSong("", videoId = "3"))) { i ->
            i.readLink("x")
            i.at(ImportStep.Choosing)
            i.start()
            i.at(ImportStep.Done)
        }
        assertEquals(listOf("1", "2", "3"), maker.made.values.single())
        assertEquals(listOf("Bravo Bo"), search.asked)
    }

    @Test
    fun stopsWhenNothingGetsThroughAndGoesOnFromTheFile() {
        val songs = (0 until 12).map { WantedSong("Song$it", listOf("Ann")) }
        val search = FakeSearch((0 until 12).map { track("$it", "Song$it", "Ann") })
        val maker = FakeMaker()
        with(search, maker, lists(*songs.toTypedArray())) { i ->
            i.readLink("x")
            i.at(ImportStep.Choosing)
            search.fail = IOException("offline")
            i.start()
            assertEquals(ImportProblem.Offline, i.at(ImportStep.Searching).problem)
        }
        search.fail = null
        with(search, maker, lists()) { i ->
            i.load()
            assertEquals(12, i.at(ImportStep.Done).found)
        }
        assertEquals((0 until 12).map { "$it" }, maker.made.values.single())
    }

    @Test
    fun onTheAccountInBatchesOnceEach() {
        val songs = (100 until 550).map { track("$it", "Song$it", "Ann") }
        val maker = FakeMaker().apply { account = "me"; addFails = 1 }
        with(FakeSearch(songs), maker, lists(*songs.map { WantedSong(it.title, videoId = it.id) }.toTypedArray())) { i ->
            i.readLink("x")
            assertEquals(ImportTo.Account, i.at(ImportStep.Choosing).to)
            i.start()
            assertEquals(450, i.at(ImportStep.Done).lists.single().found)
        }
        assertEquals(songs.map { it.id }, maker.made.values.single())
    }

    @Test
    fun aPlaylistThatWasNotMadeIsNotTriedTwiceByItself() {
        val maker = FakeMaker().apply { account = "me"; createFails = IOException("no answer") }
        with(FakeSearch(listOf(one)), maker, lists(WantedSong("Alpha", listOf("Ann")))) { i ->
            i.readLink("x")
            i.at(ImportStep.Choosing)
            i.start()
            assertEquals(ImportProblem.NotSaved, i.at(ImportStep.Saving).problem)
            // Another account since: only when the listener goes on.
            maker.createFails = null
            maker.account = "other"
            i.goOn()
            i.at(ImportStep.Done)
        }
        assertEquals(1, maker.made.size)
    }

    // Pressed while the first of two playlists is being made.
    private fun whileSaving(maker: FakeMaker, test: suspend (Importer, CompletableDeferred<Unit>) -> Unit) {
        val answer = CompletableDeferred<Unit>()
        maker.account = "me"
        maker.slow = answer
        val read = ReadLists(listOf(WantedList("A", listOf(WantedSong("Alpha", listOf("Ann")))), WantedList("B", listOf(WantedSong("Bravo", listOf("Bo"))))))
        with(FakeSearch(listOf(one, two)), maker, read) { i ->
            i.readLink("x")
            i.at(ImportStep.Choosing)
            i.start()
            maker.asking.first { it == 1 }
            test(i, answer)
        }
    }

    @Test
    fun aPlaylistBeingMadeAtAPauseIsNotMadeAgain() {
        val maker = FakeMaker()
        whileSaving(maker) { i, answer ->
            i.pause()
            i.at(ImportStep.Saving)
            // Before the answer is there: it waits for it.
            i.goOn()
            repeat(20) { yield() }
            assertEquals(1, maker.asking.value)
            answer.complete(Unit)
            assertEquals(listOf(listOf("PL0"), listOf("PL1")), i.at(ImportStep.Done).lists.map { it.made })
        }
        assertEquals(listOf("A", "B"), maker.names)
    }

    @Test
    fun noOtherPlaylistIsMadeAfterAPause() {
        val maker = FakeMaker()
        whileSaving(maker) { i, answer ->
            i.pause()
            i.at(ImportStep.Saving)
            answer.complete(Unit)
            assertEquals(listOf("PL0"), i.state.first { it.lists[0].made.isNotEmpty() }.lists[0].made)
            repeat(20) { yield() }
            assertEquals(listOf("A"), maker.names)
        }
        assertTrue(assertNotNull(ImportRun.resume(file())).held)
    }

    @Test
    fun anImportEndedWhileAPlaylistIsMadeLeavesNothingBehind() {
        val maker = FakeMaker()
        whileSaving(maker) { i, answer ->
            i.drop()
            i.at(ImportStep.None)
            answer.complete(Unit)
            repeat(20) { yield() }
            assertEquals(ImportState(), i.state.value)
            assertFalse(file().exists())
        }
        assertEquals(listOf("A"), maker.names)
    }

    // ------------------------------------------------------------------ the listener's own Spotify playlists

    // Runs test with the library of spotify read.
    private fun picking(spotify: FakeLibrary, maker: FakeMaker = FakeMaker(), test: suspend (Importer) -> Unit) = with(FakeSearch(listOf(one, two)), maker, lists(WantedSong("Alpha", listOf("Ann"))), spotify) { i ->
        i.readLibrary()
        i.at(ImportStep.Picking)
        test(i)
    }

    private fun ImportState.ticked() = picks.filter { it.on }.map { it.list.id }

    private suspend fun Importer.pickAndWait(vararg ids: String) {
        for (id in ids) pick(id)
        state.first { s -> s.ticked().containsAll(ids.toList()) }
    }

    // Waits until it stops for problem.
    private suspend fun Importer.failed(problem: ImportProblem) = state.first { it.problem == problem && !it.running }

    @Test
    fun pickedPlaylistsAreReadAndImported() {
        val spotify = FakeLibrary()
        val maker = FakeMaker()
        picking(spotify, maker) { i ->
            val s = i.state.value
            assertEquals("Ann", s.who)
            assertEquals(spotify.lists.map { Pick(it, false) }, s.picks)
            i.pick("road")
            i.pick("nothing")
            i.state.first { it.ticked() == listOf("road") }
            i.pick("road")
            i.state.first { it.ticked().isEmpty() }
            // Nothing is ticked: nothing to read.
            i.readPicks()
            repeat(20) { yield() }
            assertEquals(ImportStep.Picking, i.state.value.step)
            i.pickAll(true)
            i.state.first { it.ticked().size == 4 }
            i.readPicks()
            i.state.first { it.step == ImportStep.Reading && it.total == 4 && it.done == 2 }
            val c = i.at(ImportStep.Choosing)
            assertEquals(listOf("Liked Songs" to 1, "Road" to 1, "Empty" to 0), c.lists.map { it.name to it.songs })
            assertTrue(c.lists.all { it.chosen })
            assertEquals(listOf(3, 4, 3, 1), listOf(c.others, c.skipped, c.unread, c.missed))
            assertTrue(c.picks.isEmpty())
            i.start()
            i.at(ImportStep.Done)
        }
        assertEquals(listOf("library", "liked", "road", "empty", "gone"), spotify.asked)
        assertEquals(listOf("Liked Songs", "Road"), maker.names)
    }

    @Test
    fun withANewSignInTheReadingGoesOnWhereItWas() {
        val spotify = FakeLibrary().apply { trouble["road"] = ImportProblem.SpotifySignedOut }
        picking(spotify) { i ->
            i.pickAndWait(SpotifyList.LIKED, "road")
            i.readPicks()
            val s = i.failed(ImportProblem.SpotifySignedOut)
            assertEquals(ImportStep.Picking, s.step)
            assertEquals(listOf("liked", "road"), s.ticked())
            spotify.trouble.clear()
            i.signedIn()
            assertEquals(listOf("Liked Songs", "Road"), i.at(ImportStep.Choosing).lists.map { it.name })
        }
        // Liked Songs were read before it ended, and only then.
        assertEquals(listOf("library", "liked", "road", "library", "road"), spotify.asked)
    }

    @Test
    fun anotherAccountsListsAreReadAnew() {
        // One Spotify says nothing about may be another one too.
        for (account in listOf("bo", null)) {
            val spotify = FakeLibrary().apply { trouble["road"] = ImportProblem.SpotifySignedOut }
            picking(spotify) { i ->
                i.pickAndWait(SpotifyList.LIKED, "road", "gone")
                i.readPicks()
                i.failed(ImportProblem.SpotifySignedOut)
                spotify.trouble.clear()
                spotify.account = account
                spotify.lists = spotify.lists.filter { it.id != "gone" }
                spotify.asked.clear()
                i.signedIn()
                val s = i.state.first { it.step == ImportStep.Picking && it.problem == null }
                assertEquals(listOf("road"), s.ticked())
                i.pickAndWait(SpotifyList.LIKED)
                i.readPicks()
                i.at(ImportStep.Choosing)
            }
            assertEquals(listOf("library", "liked", "road"), spotify.asked)
            // Not there to be gone on with next time.
            file().delete()
        }
    }

    @Test
    fun withANewSignInNothingIsReadBeforeItIsKnownWhoseItIs() {
        for (account in listOf("ann", "bo")) {
            val spotify = FakeLibrary().apply { trouble["road"] = ImportProblem.SpotifySignedOut }
            picking(spotify) { i ->
                i.pickAndWait(SpotifyList.LIKED, "road")
                i.readPicks()
                i.failed(ImportProblem.SpotifySignedOut)
                spotify.trouble.clear()
                spotify.trouble["library"] = ImportProblem.Offline
                spotify.account = account
                spotify.asked.clear()
                i.signedIn()
                assertEquals(listOf("liked", "road"), i.failed(ImportProblem.Offline).ticked())
                spotify.trouble["library"] = ImportProblem.SpotifyRefused
                i.readPicks()
                i.failed(ImportProblem.SpotifyRefused)
                assertEquals(listOf("library", "library"), spotify.asked)
                spotify.trouble.clear()
                i.readPicks()
                if (account == "ann") {
                    i.at(ImportStep.Choosing)
                    assertEquals(listOf("library", "library", "library", "road"), spotify.asked)
                } else {
                    // Somebody else's: they look at what is ticked first.
                    assertEquals(listOf("road"), i.state.first { it.step == ImportStep.Picking && it.problem == null }.ticked())
                    repeat(20) { yield() }
                    assertEquals(listOf("library", "library", "library"), spotify.asked)
                    i.readPicks()
                    i.at(ImportStep.Choosing)
                    assertEquals(listOf("library", "library", "library", "road"), spotify.asked)
                }
            }
            file().delete()
        }
    }

    @Test
    fun aReadBegunWithAnotherSignInStartsAgain() {
        val spotify = FakeLibrary()
        picking(spotify) { i ->
            i.pickAndWait(SpotifyList.LIKED)
            val answer = CompletableDeferred<Unit>()
            spotify.slow = answer
            i.readPicks()
            i.state.first { it.step == ImportStep.Reading }
            repeat(20) { yield() }
            assertEquals(listOf("library", "liked"), spotify.asked)
            spotify.slow = null
            spotify.account = "bo"
            i.signedIn()
            assertTrue(i.at(ImportStep.Picking).ticked().isEmpty())
            answer.complete(Unit)
            repeat(20) { yield() }
            assertEquals(ImportStep.Picking, i.state.value.step)
        }
        assertEquals(listOf("library", "liked", "library"), spotify.asked)
    }

    @Test
    fun songsReadStayWhenTheImportCantBeWritten() {
        val spotify = FakeLibrary()
        picking(spotify) { i ->
            i.pickAndWait(SpotifyList.LIKED, "road")
            assertTrue(file().mkdir())
            i.readPicks()
            val s = i.failed(ImportProblem.Unreadable)
            assertEquals(ImportStep.Picking, s.step)
            assertEquals(listOf("liked", "road"), s.ticked())
            assertTrue(file().delete())
            i.readPicks()
            i.at(ImportStep.Choosing)
        }
        assertEquals(listOf("library", "liked", "road"), spotify.asked)
    }

    @Test
    fun anImportThatWasCutOffComesBeforeTheLibrary() {
        for (first in listOf<(Importer) -> Unit>({ it.signedIn() }, { it.readLibrary() })) {
            ImportRun.begin(file(), lists(WantedSong("Alpha", listOf("Ann")))).apply {
                choose(setOf(0), ImportTo.Phone, null)
                enter(ImportStep.Searching)
            }
            val spotify = FakeLibrary()
            val maker = FakeMaker()
            with(FakeSearch(listOf(one)), maker, lists(), spotify) { i ->
                first(i)
                assertEquals(1, i.at(ImportStep.Done).found)
            }
            assertEquals(listOf("Mine"), maker.names)
            assertTrue(spotify.asked.isEmpty())
        }
    }

    @Test
    fun aPauseEndsTheReadingOfAFile() {
        val letGo = CountDownLatch(1)
        with(FakeSearch(listOf(one)), FakeMaker(), lists(WantedSong("Alpha", listOf("Ann")))) { i ->
            i.readLink("x")
            i.at(ImportStep.Choosing)
            i.start()
            i.at(ImportStep.Done)
            try {
                i.readFile({ "b.csv" }) {
                    letGo.await(10, TimeUnit.SECONDS)
                    ByteArrayInputStream("title,artist\nBravo,Bo\n".toByteArray())
                }
                i.state.first { it.step == ImportStep.Reading }
                i.pause()
                i.at(ImportStep.Done)
            } finally {
                letGo.countDown()
            }
            // The import that is done is there again, and nothing is left of the file.
            i.goOn()
            repeat(20) { yield() }
            assertEquals("Mine", i.at(ImportStep.Done).lists.single().name)
        }
    }

    @Test
    fun afterAFailureOnlyTheRestIsRead() {
        val spotify = FakeLibrary().apply { trouble["road"] = ImportProblem.Offline }
        picking(spotify) { i ->
            i.pickAndWait(SpotifyList.LIKED, "road")
            i.readPicks()
            assertEquals(ImportStep.Picking, i.failed(ImportProblem.Offline).step)
            spotify.trouble.clear()
            i.readPicks()
            i.at(ImportStep.Choosing)
        }
        assertEquals(listOf("library", "liked", "road", "road"), spotify.asked)
    }

    @Test
    fun picksWithNoSongsAreNoImport() {
        val spotify = FakeLibrary()
        picking(spotify) { i ->
            i.pickAndWait("empty", "gone")
            i.readPicks()
            assertEquals(ImportStep.Picking, i.failed(ImportProblem.NoSongs).step)
            assertFalse(file().exists())
            i.readPicks()
            i.state.first { it.step == ImportStep.Reading }
            i.failed(ImportProblem.NoSongs)
        }
        assertEquals(listOf("library", "empty", "gone", "gone"), spotify.asked)
    }

    @Test
    fun aLibraryThatCantBeReadSaysWhy() {
        val spotify = FakeLibrary().apply { trouble["library"] = ImportProblem.SpotifySignedOut }
        with(FakeSearch(emptyList()), FakeMaker(), lists(), spotify) { i ->
            i.readLibrary()
            assertEquals(ImportState(problem = ImportProblem.SpotifySignedOut), i.failed(ImportProblem.SpotifySignedOut))
            spotify.trouble.clear()
            i.signedIn()
            assertTrue(i.at(ImportStep.Picking).ticked().isEmpty())
            // Read again, what is ticked stays, whether that works or not.
            i.pickAndWait("road")
            spotify.trouble["library"] = ImportProblem.SpotifyRefused
            i.readLibrary()
            val s = i.failed(ImportProblem.SpotifyRefused)
            assertEquals(ImportStep.Picking, s.step)
            assertEquals(listOf("road"), s.ticked())
        }
    }

    @Test
    fun aCodeIsShownAsLongAsItsProblem() {
        val spotify = FakeLibrary().apply {
            trouble["library"] = ImportProblem.SpotifyRefused
            codes["library"] = "library 403"
            codes["road"] = "playlist 429"
        }
        with(FakeSearch(emptyList()), FakeMaker(), lists(), spotify) { i ->
            i.readLibrary()
            assertEquals(ImportState(problem = ImportProblem.SpotifyRefused, code = "library 403"), i.failed(ImportProblem.SpotifyRefused))
            // Tried again, it is gone at once.
            val answer = CompletableDeferred<Unit>()
            spotify.slow = answer
            i.readLibrary()
            val again = i.state.first { it.step == ImportStep.Reading }
            assertNull(again.problem)
            assertNull(again.code)
            // Another problem, with none.
            spotify.trouble["library"] = ImportProblem.Offline
            spotify.codes.remove("library")
            spotify.slow = null
            answer.complete(Unit)
            assertNull(i.failed(ImportProblem.Offline).code)
            spotify.trouble.clear()
            i.readLibrary()
            assertNull(i.at(ImportStep.Picking).code)
            i.pickAndWait("road")
            for (end in listOf<(Importer) -> Unit>({ it.readFile({ "b.csv" }) { throw IOException("gone") } }, { it.signedOut() })) {
                spotify.trouble["road"] = ImportProblem.SpotifyRefused
                i.readPicks()
                val s = i.failed(ImportProblem.SpotifyRefused)
                assertEquals(ImportStep.Picking, s.step)
                assertEquals("playlist 429", s.code)
                end(i)
                assertNull(i.state.first { it.problem != ImportProblem.SpotifyRefused && !it.running }.code)
            }
            assertEquals(ImportState(), i.state.value)
        }
    }

    @Test
    fun aCodeFromTheSearchIsShownToo() {
        val songs = (0 until 12).map { WantedSong("Song$it", listOf("Ann")) }
        val search = FakeSearch((0 until 12).map { track("$it", "Song$it", "Ann") })
        with(search, FakeMaker(), lists(*songs.toTypedArray())) { i ->
            i.readLink("x")
            i.at(ImportStep.Choosing)
            search.fail = ImportError(ImportProblem.Refused, code = "made up 1")
            i.start()
            assertEquals("made up 1", i.failed(ImportProblem.Refused).code)
            search.fail = IOException("offline")
            i.goOn()
            assertNull(i.failed(ImportProblem.Offline).code)
            search.fail = null
            i.goOn()
            assertNull(i.at(ImportStep.Done).problem)
        }
    }

    @Test
    fun aLinkOrAPauseDoesNoHarmWhilePicking() {
        val spotify = FakeLibrary()
        picking(spotify) { i ->
            i.pickAndWait("road")
            i.offerLink("x")
            i.pause()
            i.goOn()
            repeat(20) { yield() }
            assertEquals(ImportStep.Picking, i.state.value.step)
            assertEquals(listOf("road"), i.state.value.ticked())
            val answer = CompletableDeferred<Unit>()
            spotify.slow = answer
            i.readPicks()
            i.state.first { it.step == ImportStep.Reading }
            i.offerLink("x")
            i.pause()
            i.tick(0)
            i.pick("road")
            repeat(20) { yield() }
            assertEquals(ImportStep.Reading, i.state.value.step)
            assertEquals(1, i.state.value.total)
            assertTrue(i.state.value.running)
            answer.complete(Unit)
            assertEquals(listOf("Road"), i.at(ImportStep.Choosing).lists.map { it.name })
        }
    }

    @Test
    fun endedOrSignedOutThereIsNothingToPickFrom() {
        for (end in listOf<(Importer) -> Unit>({ it.drop() }, { it.signedOut() })) {
            val spotify = FakeLibrary()
            picking(spotify) { i ->
                i.pickAndWait("road", "empty")
                end(i)
                i.at(ImportStep.None)
                assertEquals(ImportState(), i.state.value)
                i.readPicks()
                repeat(20) { yield() }
                assertEquals(ImportState(), i.state.value)
                // The same while it reads.
                i.readLibrary()
                assertTrue(i.at(ImportStep.Picking).ticked().isEmpty())
                i.pickAndWait("road", "empty")
                val answer = CompletableDeferred<Unit>()
                spotify.slow = answer
                i.readPicks()
                i.state.first { it.step == ImportStep.Reading }
                end(i)
                i.at(ImportStep.None)
                answer.complete(Unit)
                repeat(20) { yield() }
                assertEquals(ImportState(), i.state.value)
            }
            assertFalse("empty" in spotify.asked)
            assertFalse(file().exists())
        }
    }

    @Test
    fun anImportUnderWayNeedsNoSpotify() {
        val spotify = FakeLibrary()
        picking(spotify) { i ->
            i.pickAndWait("road")
            i.readPicks()
            i.at(ImportStep.Choosing)
            // Letting go of the sign-in may take a while: nothing waits for it.
            val held = CompletableDeferred<Unit>()
            spotify.holding = held
            i.signedOut()
            i.signedIn()
            i.readLibrary()
            repeat(20) { yield() }
            assertEquals(ImportStep.Choosing, i.state.value.step)
            assertEquals(0, spotify.forgotten)
            held.complete(Unit)
            repeat(20) { yield() }
            assertEquals(1, spotify.forgotten)
            assertNull(i.state.value.problem)
            i.start()
            i.at(ImportStep.Done)
            // One that is done makes room for the next.
            i.readLibrary()
            i.at(ImportStep.Picking)
        }
        assertEquals(listOf("library", "road", "library"), spotify.asked)
    }

    @Test
    fun whatWasLeftOutIsKnownAfterAStopToo() {
        ImportRun.begin(file(), lists(WantedSong("Alpha")).copy(skipped = 1, unread = 2, others = 3, missed = 4))
        val again = assertNotNull(ImportRun.resume(file()))
        assertEquals(listOf(1, 2, 3, 4), listOf(again.skipped, again.unread, again.others, again.missed))
        // A file from before these were counted.
        val text = file().readText()
        val older = text.replace("\"others\":3,", "").replace("\"missed\":4,", "")
        assertEquals(text.length - 22, older.length)
        file().writeText(older)
        val old = assertNotNull(ImportRun.resume(file()))
        assertEquals(listOf(1, 2, 0, 0), listOf(old.skipped, old.unread, old.others, old.missed))
        assertEquals("Alpha", old.songs.single().title)
    }

    @Test
    fun aLineCutShortCostsOneAnswer() {
        val run = ImportRun.begin(file(), lists(WantedSong("Alpha"), WantedSong("Bravo")))
        run.choose(setOf(0), ImportTo.Account, "me")
        run.enter(ImportStep.Searching)
        run.answered(0, Answer(Match(one, sure = true)))
        run.answered(1, Answer(Match(two, sure = false), listOf(Candidate(two, false), Candidate(one, true)), checked = true, decision = Decision.LeaveOut))
        run.saved(0, "PL1", 1)
        run.hold(true)
        val again = assertNotNull(ImportRun.resume(file()))
        assertEquals(run.songs, again.songs)
        assertEquals(setOf(0), again.chosen)
        assertEquals("me", again.account)
        assertEquals(ImportStep.Searching, again.step)
        assertEquals(run.answer(1), again.answer(1))
        assertEquals(listOf("PL1"), again.made(0))
        assertTrue(again.held)

        val text = file().readText()
        file().writeText(text.dropLast(12))
        val cut = assertNotNull(ImportRun.resume(file()))
        assertEquals(false, cut.held)
        cut.answered(1, Answer(Match(two, sure = true)))
        assertEquals(true, assertNotNull(ImportRun.resume(file())).answer(1)?.sure)
        file().writeText(text.take(20))
        assertNull(ImportRun.resume(file()))
    }

    @Test
    fun aRefusalMakesEveryoneWaitLongerEachTime() = runBlocking {
        var clock = 0L
        val waits = ArrayList<Long>()
        val pace = Pace(100, { clock }, { waits += it; clock += it })
        pace.turn { }
        pace.turn { }
        repeat(2) { runCatching { pace.turn { throw ApiError(429, "slow down") } } }
        pace.turn { }
        pace.turn { }
        assertEquals(listOf(100L, 100L, 10_000L, 20_000L, 100L), waits)
    }
}
