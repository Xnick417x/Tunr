package io.github.xnick417x.tunr.sources

import io.github.xnick417x.tunr.sources.SourceProtocolTest.Companion.MANIFEST
import io.github.xnick417x.tunr.sources.SourceProtocolTest.Companion.STREAM
import io.github.xnick417x.tunr.sources.SourceProtocolTest.Companion.TRACKS
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After as AfterTest
import org.junit.Test

// What a source of the tests answers.
internal sealed interface Reply {
    class Json(val body: String) : Reply

    // A status, what's said with it, and headers of its own.
    class Said(val code: Int, val body: String = "", val headers: String = "") : Reply
    class Redirect(val to: String) : Reply

    // More than the app reads, with no length given.
    data object Endless : Reply

    // Takes the request and never answers.
    data object Hang : Reply
}

// A source on 127.0.0.1, which notes every request it's sent.
internal class Mock(private val route: (String) -> Reply) : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val held = ArrayList<Socket>()
    private val seen = ArrayList<String>()
    val address = "127.0.0.1:${server.localPort}"

    init {
        Thread {
            while (true) {
                val conn = try {
                    server.accept()
                } catch (_: IOException) {
                    return@Thread
                }
                try {
                    answer(conn)
                } catch (_: IOException) {
                    conn.close()
                }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun answer(conn: Socket) {
        val head = StringBuilder()
        val from = conn.getInputStream()
        while (!head.endsWith("\r\n\r\n")) head.append(from.read().also { if (it < 0) return conn.close() }.toChar())
        synchronized(seen) { seen += head.toString() }
        val out = conn.getOutputStream()
        fun say(code: Int, headers: String, body: ByteArray) {
            out.write("HTTP/1.1 $code Said\r\n${headers}Content-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(body)
        }
        when (val r = route(head.split(' ')[1])) {
            is Reply.Json -> say(200, "Content-Type: application/json\r\n", r.body.toByteArray())
            is Reply.Said -> say(r.code, r.headers, r.body.toByteArray())
            is Reply.Redirect -> say(302, "Location: ${r.to}\r\n", ByteArray(0))
            Reply.Endless -> {
                out.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(ByteArray(3 shl 20) { ' '.code.toByte() })
            }
            Reply.Hang -> {
                held += conn
                return
            }
        }
        out.flush()
        conn.close()
    }

    // What was asked for, in order: each request's path and query.
    fun targets(): List<String> = heads().map { it.split(' ')[1] }

    fun heads(): List<String> = synchronized(seen) { seen.toList() }

    fun source(path: String) = UserSource("http://$address/$path", "Mock $path", "mock", enabled = true, allowDownloads = true)

    override fun close() {
        server.close()
        held.forEach { it.close() }
    }
}

// Asking sources for songs, against ones on this computer.
class SourceFinderTest {
    private val mocks = ArrayList<Mock>()

    // What the clocks of the finders made here are ahead by, in ms.
    @Volatile private var ahead = 0L
    private fun now() = System.nanoTime() / 1_000_000 + ahead

    private fun mock(route: (String) -> Reply) = Mock(route).also { mocks += it }

    // A source that answers as one should, with these tracks and this "/stream" answer.
    private fun addOn(manifest: String = MANIFEST, tracks: String = TRACKS, stream: String = STREAM) = mock { t ->
        when {
            "/manifest.json" in t -> Reply.Json(manifest)
            "/search" in t -> Reply.Json(tracks)
            "/stream/" in t -> Reply.Json(stream)
            else -> Reply.Said(404)
        }
    }

    // One whose manifest is there for anyone, and whose searches are answered with search.
    private fun answersSearches(search: Reply) = mock { t -> if ("/manifest.json" in t) Reply.Json(MANIFEST) else if ("/search" in t) search else Reply.Said(404) }

    // One that has the song, whose answers to the requests with at in their address are HTTP 429 the first times, with after for when to come back.
    private fun tooMany(at: String, times: Int, after: String): Mock {
        val said = AtomicInteger()
        return mock { t ->
            when {
                at in t && said.getAndIncrement() < times -> Reply.Said(429, "", if (after.isEmpty()) "" else "Retry-After: $after\r\n")
                "/manifest.json" in t -> Reply.Json(MANIFEST)
                "/search" in t -> Reply.Json(TRACKS)
                else -> Reply.Json(STREAM)
            }
        }
    }

    private fun finder(times: SourceTimes = SourceTimes(), log: (String) -> Unit = {}) = SourceFinder(SourceClient(HTTP, "9.9", times, now = ::now), log = log)

    private val blueMonday = SourceSong("Blue Monday", listOf("New Order"), 447)
    private val trueFaith = SourceSong("True Faith", listOf("New Order"), 350)

    private suspend fun SourceFinder.play(list: List<UserSource>, song: SourceSong = blueMonday) = find(list, song, Purpose.Play)
    private suspend fun SourceFinder.save(list: List<UserSource>, go: Go? = null) = find(list, blueMonday, Purpose.Download, go = go)

    // An address nothing listens at.
    private fun nowhere(): String = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { "127.0.0.1:${it.localPort}" }

    @AfterTest fun close() = mocks.forEach { it.close() }

    @Test fun aSongIsSearchedForThenItsAudioAsked() = runBlocking<Unit> {
        val mock = addOn()
        val finder = finder()
        val list = listOf(mock.source("t0ken?key=s3cret"))
        val found = assertNotNull(finder.play(list))
        assertEquals("Mock t0ken?key=s3cret", found.source.name)
        assertEquals(SourceAudio("https://example.com/audio/secret-token.flac", false, "flac", "flac", 44100, 16), found.audio)
        // What the source says the track runs, which its file is held to.
        assertEquals(448, found.duration)
        assertTrue(found.local)
        assertEquals(
            listOf(
                "/t0ken/manifest.json?key=s3cret",
                "/t0ken/search?key=s3cret&q=Blue+Monday+New+Order&quality=lossless",
                // The id "a/b?c", as one segment.
                "/t0ken/stream/a%2Fb%3Fc?key=s3cret&quality=lossless",
            ),
            mock.targets(),
        )
        // All of it is remembered: the same song again asks nothing.
        assertEquals(found.audio.url, finder.save(list)?.audio?.url)
        assertEquals(3, mock.targets().size)
        // After a refusal the address is forgotten and asked for again; the manifest isn't.
        finder.forget(found)
        assertNotNull(finder.play(list))
        assertEquals(5, mock.targets().size)
        assertTrue(mock.targets()[3].startsWith("/t0ken/search?") && mock.targets()[4].startsWith("/t0ken/stream/"))
        // An address that ran out by itself is asked for again too, without a new search.
        ahead += SourceState.STREAM_FOR + 1000
        assertNotNull(finder.play(list))
        assertEquals(6, mock.targets().size)
        assertTrue(mock.targets()[5].startsWith("/t0ken/stream/"))
    }

    @Test fun nothingOfYouTubesIsSent() = runBlocking<Unit> {
        val mock = addOn()
        assertNotNull(finder().play(listOf(mock.source("a"))))
        for (head in mock.heads().map { it.lowercase() }) {
            assertTrue("user-agent: tunr/9.9\r\n" in head && "accept: application/json\r\n" in head, head)
            for (header in listOf("cookie", "authorization", "x-goog", "x-youtube", "origin", "referer")) assertFalse(header in head, "$header sent to a source")
        }
        // But a name and password that are part of the address the user gave are its own.
        finder().play(listOf(mock.source("a").copy(url = "http://me:pass@${mock.address}/b")))
        assertTrue("Authorization: Basic bWU6cGFzcw==\r\n" in mock.heads().last())
    }

    @Test fun addingAsksForTheManifestAndOneSearch() = runBlocking<Unit> {
        val mock = addOn()
        val finder = finder()
        val s = finder.check("http://${mock.address}/t0ken/manifest.json?key=s3cret")
        assertEquals(UserSource("http://${mock.address}/t0ken?key=s3cret", "Mock", "mock", enabled = true, allowDownloads = true), s)
        assertEquals(2, mock.targets().size)
        assertEquals("/t0ken/manifest.json?key=s3cret", mock.targets()[0])
        assertTrue(mock.targets()[1].startsWith("/t0ken/search?key=s3cret&q=Clair+de+Lune+") && mock.targets()[1].endsWith("&quality=lossless"))
        suspend fun refused(url: String) = assertFailsWith<SourceNotAdded>(url) { finder.check(url) }.why
        assertEquals(AddError.NotASource, refused("http://${mock { Reply.Json("""{"hello":"world"}""") }.address}"))
        assertEquals(AddError.NotASource, refused("http://${mock { Reply.Json("<html>") }.address}"))
        assertEquals(AddError.NotASource, refused("http://${mock { Reply.Said(404) }.address}"))
        assertEquals(AddError.NotASource, refused("http://${mock { Reply.Endless }.address}"))
        assertEquals(AddError.NoSearch, refused("http://${mock { Reply.Json("""{"id":"x","resources":["stream"]}""") }.address}"))
        assertEquals(AddError.Unreachable, refused("http://${nowhere()}"))
        // This phone is not the home network: nothing to ask Android for.
        assertFalse(assertFailsWith<SourceNotAdded> { finder.check("http://${nowhere()}") }.atHome)
        // One that's in the list, however it's written this time, isn't asked again.
        assertEquals(AddError.AlreadyAdded, assertFailsWith<SourceNotAdded> { finder.check(" http://${mock.address}/t0ken/?key=s3cret", listOf(s)) }.why)
        assertEquals(2, mock.targets().size)
        // Refused before anything is asked.
        assertEquals(AddError.Insecure, refused("http://example.com/manifest.json"))
        assertEquals(AddError.BadAddress, refused("http://169.254.1.1/manifest.json"))
    }

    // A manifest anyone may read says nothing of whether searches are answered: an address is added only once one is.
    @Test fun anAddressIsTriedWithASearchBeforeItsAdded() = runBlocking<Unit> {
        for ((search, wanted) in listOf(
            Reply.Said(401, """{"error":"unauthorized","message":"not for t0ken"}""") to AddError.Declined,
            Reply.Said(403, "<html><body>Blocked</body></html>") to AddError.Declined,
            Reply.Said(200, "<html><body>Hello</body></html>") to AddError.NotASource,
            Reply.Json("""{"error":"no","message":"no"}""") to AddError.NotASource,
            Reply.Json("""{"tracks":"none"}""") to AddError.NotASource,
            Reply.Said(404) to AddError.NotASource,
            // Not now isn't never: said as an address that couldn't be reached.
            Reply.Said(429) to AddError.Unreachable,
            Reply.Said(500) to AddError.Unreachable,
        )) {
            val mock = answersSearches(search)
            val e = assertFailsWith<SourceNotAdded> { finder().check("http://${mock.address}/t0ken") }
            assertEquals(wanted, e.why)
            assertEquals(1, mock.targets().count { "/search" in it })
            assertFalse("t0ken" in e.toString())
        }
        // Nothing found is an answer: the search works.
        assertEquals("Mock", finder().check("http://${answersSearches(Reply.Json("""{"tracks":[]}""")).address}").name)
        // A search never answered: the wait for adding is one for all of it.
        val started = System.nanoTime()
        val hangs = answersSearches(Reply.Hang)
        assertEquals(AddError.Unreachable, assertFailsWith<SourceNotAdded> { finder(SourceTimes(adding = 700)).check("http://${hangs.address}") }.why)
        assertTrue((System.nanoTime() - started) / 1_000_000 in 600..3000)
        assertEquals(10_000, SourceTimes().adding)
    }

    @Test fun anAddressGivenWithTheSearchIsUsedAsItIs() = runBlocking<Unit> {
        val mock = addOn(tracks = """{"tracks":[{"id":"1","title":"Blue Monday","artist":"New Order","duration":447,"format":"flac","streamURL":"https://example.com/inline.flac"}]}""")
        val finder = finder()
        val list = listOf(mock.source("a"))
        assertEquals(SourceAudio("https://example.com/inline.flac", codec = "flac", container = "flac"), finder.play(list)?.audio)
        assertEquals(2, mock.targets().size)
        assertNotNull(finder.play(list))
        assertEquals(2, mock.targets().size)
        // Once it has run out, the search that gave it is made again.
        ahead += SourceState.STREAM_FOR + 1000
        assertNotNull(finder.play(list))
        assertEquals(3, mock.targets().size)
        assertTrue(mock.targets().none { "/stream/" in it })
        // One it may not give is no match, wherever it's written.
        val bad = addOn(tracks = """{"tracks":[{"id":"1","title":"Blue Monday","artist":"New Order","duration":447,"streamURL":"http://169.254.1.1/a.flac"}]}""")
        assertNull(finder().play(listOf(bad.source("a"))))
    }

    @Test fun sourcesAreAskedInOrderUntilOneHasTheSong() = runBlocking<Unit> {
        val without = addOn(tracks = """{"tracks":[{"id":"1","title":"Blue Monday (Live)","artist":"New Order","duration":447},{"id":"2","title":"Blue Monday","artist":"Orgy","duration":447}]}""")
        val playlist = addOn(stream = """{"url":"https://example.com/a.m3u8","manifest":"hls"}""")
        val broken = mock { Reply.Said(500) }
        val first = addOn()
        val second = addOn()
        val finder = finder()
        val list = listOf(first.source("off").copy(enabled = false), without.source("without"), playlist.source("playlist"), broken.source("broken"), first.source("first"), second.source("second"))
        assertEquals("Mock first", finder.play(list)?.source?.name)
        // The ones before it were asked and passed over (the first twice: by title and artist, then by title); the one after never was.
        assertEquals(listOf(3, 3, 1), listOf(without, playlist, broken).map { it.targets().size })
        assertTrue(first.targets().all { it.startsWith("/first/") }, "a source that's off was asked")
        assertTrue(second.targets().isEmpty())
        // That one had nothing is remembered too.
        assertNotNull(finder.play(list))
        assertEquals(3, without.targets().size)
        // An error isn't a reason to leave a source out.
        assertFalse(list[3].url in finder.state.cooling)
        // One left out for this song isn't asked.
        assertEquals("Mock second", finder.find(list, blueMonday, Purpose.Play, skip = { it == list[4].mark })?.source?.name)
    }

    @Test fun withNoSourcesNothingIsAsked() = runBlocking<Unit> {
        assertNull(finder().play(emptyList()))
        assertEquals(0, finder().left(emptyList()))
    }

    @Test fun downloadsOnlyComeFromSourcesThatAllowThem() = runBlocking<Unit> {
        val unticked = addOn()
        val changed = addOn(manifest = """{"id":"mock","resources":["search","stream"],"allowDownloads":"0"}""")
        val allowed = addOn()
        val finder = finder()
        // The second allowed them when it was added and has stopped since.
        val list = listOf(unticked.source("unticked").copy(allowDownloads = false), changed.source("changed"), allowed.source("allowed"))
        assertEquals("Mock allowed", finder.save(list)?.source?.name)
        assertTrue(unticked.targets().isEmpty())
        assertEquals(listOf("/changed/manifest.json"), changed.targets())
        assertNull(finder.save(list.take(2)))
        // Playing is another matter.
        assertEquals("Mock unticked", finder.play(list)?.source?.name)
    }

    // A download has no use for a DASH stream: the source's next track of the song is asked for, and a play after it still has the DASH one.
    @Test fun aDownloadLeavesADashStreamToPlays() = runBlocking<Unit> {
        fun serving(file: Boolean) = mock { t ->
            when {
                "/manifest.json" in t -> Reply.Json(MANIFEST)
                "/search" in t -> Reply.Json("""{"tracks":[{"id":"dash","title":"Blue Monday","artist":"New Order","duration":447},{"id":"file","title":"Blue Monday","artist":"New Order","duration":448}]}""")
                file && "/stream/file" in t -> Reply.Json(STREAM)
                else -> Reply.Json("""{"url":"https://example.com/a.mpd","codec":"flac","manifest":"dash"}""")
            }
        }
        val finder = finder()
        val list = listOf(serving(true).source("a"))
        assertEquals(false to 448, finder.save(list)?.let { it.audio.dash to it.duration })
        assertEquals(true to 447, finder.play(list)?.let { it.audio.dash to it.duration })
        assertEquals(false, finder.save(list)?.audio?.dash)
        val none = listOf(serving(false).source("a"))
        assertNull(finder.save(none))
        assertFalse(none[0].url in finder.state.cooling || none[0].url in finder.state.resting)
        assertEquals(true, finder.play(none)?.audio?.dash)
    }

    @Test fun anAnswerTooLongIsCutOff() = runBlocking<Unit> {
        val huge = mock { Reply.Endless }
        assertEquals(Why.Unusable, assertFailsWith<SourceFail> { finder().client.json(normalize("http://${huge.address}/a"), true, 10_000) }.why)
        assertEquals("Mock second", finder().play(listOf(huge.source("huge"), addOn().source("second")))?.source?.name)
    }

    @Test fun redirectsAreHeldToTheSameRules() = runBlocking<Unit> {
        val mock = mock { t ->
            when {
                t == "/moved/manifest.json" -> Reply.Redirect("/here/manifest.json")
                t == "/here/manifest.json" -> Reply.Json(MANIFEST)
                t == "/out/manifest.json" -> Reply.Redirect("http://example.com/manifest.json")
                t == "/metadata/manifest.json" -> Reply.Redirect("http://169.254.169.254/latest")
                t == "/number/manifest.json" -> Reply.Redirect("http://2852039166/latest")
                t == "/file/manifest.json" -> Reply.Redirect("file:///etc/passwd")
                t.startsWith("/loop/") -> Reply.Redirect("${t}x")
                else -> Reply.Said(404)
            }
        }
        val client = finder().client
        suspend fun ask(path: String): Why? = try {
            client.json(assertNotNull(addressOf("http://${mock.address}/$path/manifest.json")), true, 10_000)
            null
        } catch (e: SourceFail) {
            e.why
        }
        assertNull(ask("moved"))
        for (path in listOf("out", "metadata", "number", "file")) assertEquals(Why.Refused, ask(path), path)
        val before = mock.targets().size
        assertEquals(Why.Refused, ask("loop"))
        assertEquals(4, mock.targets().size - before, "three redirects are followed, no more")
        // The same for the audio itself, and a source on the internet never gets here at all.
        val audio = "http://${mock.address}/moved/manifest.json"
        client.get(audio, true, emptyList(), Stop()).use { assertTrue(it.isSuccessful) }
        val asked = mock.targets().size
        assertFailsWith<SourceFail> { client.get(audio, false, emptyList(), Stop()) }
        assertEquals(asked, mock.targets().size)
    }

    // A name on the internet that answers with a home address after it was checked isn't connected to.
    @Test fun aNameThatLeadsHomeIsntConnectedToForASourceOnTheInternet() {
        val home = object : okhttp3.Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getByName("127.0.0.1"))
        }
        val client = SourceClient(HTTP, "1", dns = home)
        val mock = mock { Reply.Json("{}") }
        val url = "https://example.com:${mock.address.substringAfter(':')}/a"
        assertEquals(Why.Unreachable, assertFailsWith<SourceFail> { client.get(url, false, emptyList(), Stop()) }.why)
        assertTrue(mock.targets().isEmpty())
    }

    // The app's own client never speaks plain http, whatever the network security settings let the sources' one do.
    @Test fun onlyTheSourcesClientSpeaksPlainHttp() {
        val mock = mock { Reply.Json("{}") }
        assertFailsWith<IOException> { HTTP.newCall(okhttp3.Request.Builder().url("http://${mock.address}/a").build()).execute() }
        assertTrue(mock.targets().isEmpty())
        SourceClient(HTTP, "1").get("http://${mock.address}/a", true, emptyList(), Stop()).use { assertEquals(200, it.code) }
    }

    // Two sources that take the request and never answer.
    @Test fun sourcesThatHangAreGivenUpOnTwice() = runBlocking<Unit> {
        val finder = finder(SourceTimes(budget = 900, request = 600))
        val list = listOf(mock { Reply.Hang }.source("a"), mock { Reply.Hang }.source("b"))
        for (song in listOf(blueMonday, trueFaith)) {
            assertTrue(list.none { it.url in finder.state.cooling }, song.title)
            val started = now()
            assertNull(finder.play(list, song))
            // The first given up on after its time, the second when all the time was up.
            assertTrue(now() - started in 850..2500)
        }
        // For the next minute neither is asked at all.
        assertTrue(list.all { it.url in finder.state.cooling })
        val started = now()
        assertNull(finder.play(list))
        assertTrue(now() - started < 300)
    }

    // A download a source hangs on is through with it the first time: asked once more, it would wait as long again, for every song.
    @Test fun aDownloadDoesntWaitTwiceForASourceThatHangs() = runBlocking<Unit> {
        val finder = finder(SourceTimes(budget = 5000, request = 500))
        val list = listOf(mock { Reply.Hang }.source("hangs"))
        val go = finder.go()
        val started = now()
        assertNull(finder.save(list, go))
        assertTrue(now() - started in 450..2000, "one wait of its own")
        assertEquals(2, go.times(list[0].mark), "through with it at once")
        assertEquals(1, finder.state.strikes[list[0].url]?.songs)
        assertTrue(list[0].url in finder.state.cooling && list[0].url !in finder.state.resting)
    }

    @Test fun oneSlowAnswerDoesntLeaveASourceOut() = runBlocking<Unit> {
        for (s in listOf(addOn().source("a"), answersSearches(Reply.Said(500)).source("a"))) {
            val finder = finder()
            fun slow(song: String) {
                ahead += 50
                finder.state.tooSlow(s, song, now())
            }
            val asked = now()
            finder.state.tooSlow(s, "one", asked)
            finder.state.tooSlow(s, "two", asked)
            assertFalse(s.url in finder.state.cooling, "two asked at once")
            finder.play(listOf(s))
            slow("two")
            assertFalse(s.url in finder.state.cooling, "it answered between them")
            slow("two")
            assertFalse(s.url in finder.state.cooling, "the same song twice")
            slow("three")
            assertTrue(s.url in finder.state.cooling)
        }
        // What's remembered isn't an answer.
        val s = addOn().source("a")
        val finder = finder()
        finder.play(listOf(s))
        finder.state.tooSlow(s, "one", now())
        finder.play(listOf(s))
        ahead += 50
        finder.state.tooSlow(s, "two", now())
        assertTrue(s.url in finder.state.cooling, "the song between them was only remembered")
    }

    // With no artist to add, there's one search to make and not the same twice.
    @Test fun theSameSearchIsntMadeTwice() = runBlocking<Unit> {
        for (by in listOf(emptyList(), listOf(" "))) {
            val mock = addOn(tracks = """{"tracks":[]}""")
            assertNull(finder().play(listOf(mock.source("a")), SourceSong("Blue Monday", by, 447)))
            assertEquals(listOf("/a/search?q=Blue+Monday&quality=lossless"), mock.targets().drop(1))
        }
    }

    // A source that finds nothing for a title and an artist is asked for the title alone, once.
    @Test fun aSearchThatFindsNothingIsMadeAgainByTitle() = runBlocking<Unit> {
        fun byTitle(tracks: String) = mock { t ->
            when {
                "/manifest.json" in t -> Reply.Json("""{"id":"mock"}""")
                "New+Order" in t -> Reply.Json("""{"tracks":[]}""")
                "/search" in t -> Reply.Json(tracks)
                else -> Reply.Json(STREAM)
            }
        }
        val mock = byTitle(TRACKS)
        assertNotNull(finder().play(listOf(mock.source("a"))))
        // The quality goes along with all of them, though the manifest has no setting for it.
        assertEquals(listOf("/a/search?q=Blue+Monday+New+Order&quality=LOSSLESS", "/a/search?q=Blue+Monday&quality=LOSSLESS", "/a/stream/a%2Fb%3Fc?quality=LOSSLESS"), mock.targets().drop(1))
        val none = byTitle("""{"tracks":[{"id":"1","title":"Blue Monday","artist":"Orgy","duration":447}]}""")
        val finder = finder()
        repeat(2) {
            assertNull(finder.play(listOf(none.source("a"))))
            assertEquals(3, none.targets().size, "that it has none is remembered")
        }
    }

    // A search by title alone that fails leaves what the first one said: there's no match, and the source isn't left out for it.
    @Test fun aSecondSearchThatFailsIsNoMatch() = runBlocking<Unit> {
        for ((i, second) in listOf(Reply.Hang, Reply.Said(503), Reply.Said(403), Reply.Json("<html>")).withIndex()) {
            val mock = mock { t -> if ("/manifest.json" in t) Reply.Json(MANIFEST) else if ("New+Order" in t) Reply.Json("""{"tracks":[]}""") else second }
            val finder = finder()
            val s = mock.source("a")
            // (The one that hangs has what's left of the time.)
            val turn = Turn(now() + if (i == 0) 1000 else 60_000, play = true)
            assertNull(finder.ask(s, blueMonday, Purpose.Play, turn) {})
            assertEquals(3, mock.targets().size, "case $i")
            assertTrue(s.url !in finder.state.cooling && finder.state.slow.isEmpty(), "case $i")
            if (i == 0) continue
            finder.save(listOf(s))
            assertEquals(5, mock.targets().size, "case $i: that it has none was remembered")
            finder.play(listOf(s))
            assertEquals(7, mock.targets().size, "case $i: that it has none was remembered")
        }
    }

    // A track whose audio can't be had leaves the source's other ones of the song, three in all; the one that did is the one remembered.
    @Test fun theNextTrackIsTriedWhenOnesAudioIsNoUse() = runBlocking<Unit> {
        val four = listOf("gone" to 447, "hls" to 447, "good" to 448, "fourth" to 449).joinToString(",", """{"tracks":[""", "]}") { (id, secs) -> """{"id":"$id","title":"Blue Monday","artist":"New Order","duration":$secs}""" }
        fun serving(good: String) = mock { t ->
            when {
                "/manifest.json" in t -> Reply.Json(MANIFEST)
                "/search" in t -> Reply.Json(four)
                "/stream/hls" in t -> Reply.Json("""{"url":"https://example.com/a.m3u8","manifest":"hls"}""")
                good in t -> Reply.Json(STREAM)
                else -> Reply.Said(404)
            }
        }
        fun asked(mock: Mock) = mock.targets().count { "/stream/" in it }
        val mock = serving("/stream/good")
        val finder = finder()
        assertEquals(448, finder.play(listOf(mock.source("a")))?.duration)
        assertEquals(3, asked(mock))
        finder.state.streams.clear()
        assertNotNull(finder.play(listOf(mock.source("a"))))
        assertEquals(4, asked(mock))
        val last = serving("/stream/fourth")
        repeat(2) {
            assertNull(finder.play(listOf(last.source("a"))))
            assertEquals(3, asked(last), "that none of them will do is remembered")
        }
    }

    // That a source's audio of a song was no use is remembered for plays: a download straight after asks.
    @Test fun aDownloadAsksAgainForAudioAPlayCouldntGet() = runBlocking<Unit> {
        val back = AtomicBoolean()
        val mock = mock { t -> if ("/manifest.json" in t) Reply.Json(MANIFEST) else if ("/search" in t) Reply.Json(TRACKS) else if (back.get()) Reply.Json(STREAM) else Reply.Said(404) }
        val finder = finder()
        val list = listOf(mock.source("a"))
        assertNull(finder.play(list))
        back.set(true)
        val asked = mock.targets().size
        assertNull(finder.play(list))
        assertEquals(asked, mock.targets().size, "a play asked again within the minute")
        assertNotNull(finder.save(list))
    }

    @Test fun aSourceThatCantBeReachedIsLeftOutForAMinute() = runBlocking<Unit> {
        val finder = finder()
        val list = listOf(UserSource("http://${nowhere()}/gone", "Gone", "gone"), addOn().source("second"))
        assertEquals("Mock second", finder.play(list)?.source?.name)
        assertTrue(list[0].url in finder.state.cooling && list[1].url !in finder.state.cooling)
        assertTrue(assertNotNull(finder.state.cooling.until(list[0].url)) - now() in 50_000..60_000)
        assertEquals(1, finder.left(list))
        // Once the minute is over it's asked again.
        ahead += 61_000
        assertFalse(list[0].url in finder.state.cooling)
    }

    // The server a source's file is on can't be reached, or goes quiet: the source is left out for a minute.
    @Test fun aSourceWhoseFilesCantBeReachedIsLeftOutForAMinute() = runBlocking<Unit> {
        val first = addOn()
        val list = listOf(first.source("first"), addOn().source("second"))
        val finder = finder()
        finder.coolOff(assertNotNull(finder.play(list)))
        val asked = first.targets().size
        assertEquals("Mock second", finder.play(list)?.source?.name)
        assertEquals(asked, first.targets().size)
        // A song's file that's only forgotten leaves its source in.
        val other = finder()
        other.forget(assertNotNull(other.play(list)))
        assertEquals("Mock first", other.play(list)?.source?.name)
    }

    // A source that turns a search away is asked once, and left out for ten minutes: the next in line is asked all the same.
    @Test fun aSourceThatDeclinesIsLeftOutForTenMinutes() = runBlocking<Unit> {
        for (code in listOf(401, 403)) {
            val declines = answersSearches(Reply.Said(code, """{"error":"forbidden","message":"s3cret"}"""))
            val second = addOn()
            val finder = finder()
            val list = listOf(declines.source("t0ken"), second.source("second"))
            assertEquals("Mock second", finder.play(list)?.source?.name)
            assertEquals(2, declines.targets().size, "its manifest and one search")
            assertTrue(assertNotNull(finder.state.cooling.until(list[0].url)) > now() + SourceState.COOL_OFF)
            assertFalse(list[1].url in finder.state.cooling)
            // The next song: not asked, and the other one is.
            assertNull(finder.play(list, trueFaith))
            assertEquals(2, declines.targets().size)
            assertTrue(second.targets().any { "True+Faith" in it })
        }
        // An answer that can't be used is another matter: asked again for the next song, and said once for a song.
        val said = ArrayList<String>()
        val finder = finder { said += it }
        val list = listOf(mock { Reply.Said(404) }.source("broken"))
        repeat(2) { assertNull(finder.play(list)) }
        assertFalse(list[0].url in finder.state.cooling)
        assertEquals(listOf("source 127.0.0.1: its answer can't be used"), said)
    }

    // A source that asks for a moment is given it, whichever request it says so to, and the same is asked of it once more.
    @Test fun aPlayWaitsOutAShortWaitOnce() = runBlocking<Unit> {
        for ((i, at) in listOf("/manifest.json", "/search", "/stream/").withIndex()) {
            val first = tooMany(at, 1, "1")
            val finder = finder()
            val list = listOf(first.source("first"), addOn().source("second"))
            val started = now()
            assertEquals("Mock first", finder.play(list)?.source?.name, at)
            assertTrue(now() - started >= 1000)
            assertEquals(4, first.targets().size)
            assertEquals(first.targets()[i], first.targets()[i + 1])
            assertTrue(list[0].url !in finder.state.leftAlone && list[0].url !in finder.state.cooling && finder.state.slow.isEmpty())
        }
        // Still too much, or at another request: not waited for twice.
        val first = tooMany("/", 2, "1")
        val finder = finder()
        val list = listOf(first.source("first"), addOn().source("second"))
        assertEquals("Mock second", finder.play(list)?.source?.name)
        assertEquals(2, first.targets().size)
        assertTrue(list[0].url !in finder.state.cooling && finder.state.slow.isEmpty())
        assertTrue((finder.state.leftAlone.until(list[0].url) ?: 0) <= now() + 1000)
    }

    // There has to be time left for the wait; and one that's cut off in its second go did answer.
    @Test fun aWaitFitsInTheTimeThereIs() = runBlocking<Unit> {
        val asks = AtomicInteger()
        val mock = mock { if (asks.getAndIncrement() % 2 == 0) Reply.Said(429, "", "Retry-After: 1\r\n") else Reply.Hang }
        val client = finder().client
        val url = normalize("http://${mock.address}/search")
        for ((left, asked) in listOf(900L to 1, 1500L to 2)) {
            val before = mock.targets().size
            val e = assertFailsWith<SourceFail> { client.jsonPatient(url, true, 45_000, Turn(now() + left, play = true)) }
            assertEquals(Why.TooMany to 1000L, e.why to e.after)
            assertEquals(asked, mock.targets().size - before)
            // (The next to be asked is told 429 again.)
            if (asked == 1) assertEquals(Why.Slow, assertFailsWith<SourceFail> { client.json(url, true, 300) }.why)
        }
        // Dropped while it waits, it asks nothing more.
        val waits = tooMany("/", 9, "2")
        assertNull(withTimeoutOrNull(1000) { finder().play(listOf(waits.source("a"))) })
        delay(1500)
        assertEquals(1, waits.targets().size)
    }

    // One that asks for longer isn't waited for: it's the next source's song, and the first is left out of playing until its time is over.
    @Test fun aSourceAskedTooMuchIsLeftOutOfPlaying() = runBlocking<Unit> {
        for ((after, wait, asks) in listOf(
            Triple("30", 30L, 1), Triple("5", 5L, 1), Triple("", 60L, 1), Triple("soon", 60L, 1), Triple("-1", 60L, 1), Triple("99999999999999999999", 60L, 1),
            Triple("18446744073709551615", 600L, 1), Triple("Fri, 31 Dec 9999 23:59:59 GMT", 600L, 1), Triple("0", 60L, 2),
        )) {
            val first = tooMany("/search", 9, after)
            val finder = finder()
            val list = listOf(first.source("first"), addOn().source("second"))
            val started = now()
            assertEquals("Mock second", finder.play(list)?.source?.name, after)
            assertEquals(1 + asks, first.targets().size, after)
            assertTrue(assertNotNull(finder.state.leftAlone.until(list[0].url)) in started + wait * 1000..now() + wait * 1000, after)
            // It answered: it's neither slow nor out of reach.
            assertTrue(list[0].url !in finder.state.cooling && finder.state.slow.isEmpty())
            assertEquals(1, finder.left(list))
            // The next song isn't asked of it, until the time is over.
            finder.play(list, trueFaith)
            assertEquals(1 + asks, first.targets().size, after)
            finder.state.leftAlone.clear()
            finder.play(list, trueFaith)
            assertTrue(first.targets().size > 1 + asks, after)
        }
        // Told a shorter time meanwhile, by another lookup, the longer stands.
        val finder = finder()
        val s = addOn().source("a")
        finder.state.leaveAlone(s, 300_000)
        finder.state.leaveAlone(s, null)
        assertTrue(assertNotNull(finder.state.leftAlone.until(s.url)) > now() + 290_000)
        // The second search of a song too, though the first had an answer.
        val second = mock { t -> if ("/manifest.json" in t) Reply.Json(MANIFEST) else if ("New+Order" in t) Reply.Json("""{"tracks":[]}""") else Reply.Said(429, "", "Retry-After: 30\r\n") }
        val list = listOf(second.source("a"))
        assertNull(finder.play(list))
        assertTrue(list[0].url in finder.state.leftAlone)
        assertEquals(0, finder.state.searches.size)
    }

    @Test fun aRetryAfterIsSecondsOrADate() {
        val at = 1_445_412_480_000 // Wed, 21 Oct 2015 07:28:00 GMT
        fun said(value: String?) = SourceClient.retryAfter(value, at)
        assertEquals(120_000, said("120"))
        assertEquals(0, said(" 0 "))
        assertEquals(30_000, said("Wed, 21 Oct 2015 07:28:30 GMT"))
        assertEquals(0, said("Wed, 21 Oct 2015 07:28:00 GMT"))
        assertEquals(0, said("Wed, 21 Oct 2015 07:00:00 GMT"))
        assertEquals(86_400_000, said("Thu, 22 Oct 2015 07:28:00 GMT"))
        assertEquals(86_400_000, SourceClient.retryAfter("Tue, 01 Mar 2016 00:00:00 GMT", 1_456_704_000_000))
        for (not in listOf(null, "", "soon", "-1", "1.5", "Wed, 21 Oct", "Wed, 99 Oct 2015 07:28:00 GMT", "Wed, 21 Foo 2015 07:28:00 GMT", "Wed, 21 Oct 2015 07:28 GMT", "Wed, 21 Oct 99999 07:28:00 GMT")) assertNull(said(not), not)
    }

    @Test fun aDownloadWaitsForASourceThatsOutForNow() = runBlocking<Unit> {
        val busy = answersSearches(Reply.Said(429, "{}"))
        val finder = finder()
        val state = finder.state
        val list = listOf(busy.source("busy"), addOn().source("second"))
        val (first, url) = list[0] to list[0].url
        val all = { _: Long -> false }
        assertFalse(finder.dueBack(list, all))
        // A play of the song goes to the next source, and what it found the first to be is nothing to downloads.
        assertEquals("Mock second", finder.play(list)?.source?.name)
        assertTrue(!finder.dueBack(list, all) && url !in state.resting)
        // A download does too, this once; but the first is to be asked again shortly, and until then a download leaves it be.
        val go = finder.go()
        assertEquals("Mock second", finder.save(list, go)?.source?.name)
        assertEquals(1, go.times(first.mark))
        assertNull(state.strikes[url], "not counted against it the first time")
        assertTrue(assertNotNull(state.resting.until(url)) <= now() + 5000 && url !in state.cooling)
        assertTrue(assertNotNull(state.backAt(list, all)) in now()..now() + 5000)
        assertEquals(listOf("127.0.0.1"), state.out(list, all))
        val asked = busy.targets().size
        assertNotNull(finder.save(list, go))
        assertEquals(asked, busy.targets().size, "left be")
        // Passed over for the song, it isn't waited for.
        assertFalse(finder.dueBack(list) { it == first.mark })
        // Asked again once it's rested, and busy still: now it counts against it.
        ahead += 6000
        val second = finder.again(go)
        assertNotNull(finder.save(list, second))
        assertTrue(busy.targets().size > asked)
        assertEquals(2, go.times(first.mark), "and the download is through with it")
        assertEquals(1, state.strikes[url]?.songs)
        assertTrue(finder.dueBack(list, all))
        // Downloads that were at it when that one was ran into the same trouble: not counted again. One that
        state.struck(first, second.started)
        state.struck(first, second.started - 1000)
        assertEquals(1, state.strikes[url]?.songs)
        assertTrue(finder.dueBack(list, all))
        ahead += 10
        state.struck(first, now())
        assertFalse(finder.dueBack(list, all))
        assertTrue(assertNotNull(state.givenUp.until(url)) > now() + 595_000)
        // Until a download gets an answer from it.
        state.answered(url)
        assertTrue(finder.dueBack(list, all))
        // One left out for a minute is waited for that long and no longer; one that declined isn't at all.
        state.clear()
        state.coolOff(first)
        assertTrue(assertNotNull(state.backAt(list, all)) in now() + 55_000..now() + 60_000)
        state.rest(list[1].url, 3_600_000)
        assertTrue(assertNotNull(state.backAt(list, all)) <= now() + 60_000)
        state.clear()
        state.declined(first)
        assertNull(state.backAt(list, all))
        assertEquals(listOf("127.0.0.1"), state.out(list, all))
        // Nor one that doesn't let its files be downloaded.
        state.clear()
        state.coolOff(first)
        assertNull(state.backAt(listOf(first.copy(allowDownloads = false), list[1]), all))
    }

    // A play leaving a source out doesn't keep a download from asking it, waiting as long as it says and asking it once more.
    @Test fun aDownloadWaitsAsLongAsASourceAsks() = runBlocking<Unit> {
        for ((after, wait) in listOf("30" to 30_000L, "3600" to 60_000L, "0" to 5000L, "soon" to 5000L)) {
            val mock = tooMany("/search", 2, after)
            val finder = finder()
            val state = finder.state
            val list = listOf(mock.source("a"))
            state.leaveAlone(list[0], SourceState.LEFT_ALONE)
            assertFalse(finder.dueBack(list) { false }, "a play's matter")
            var go = finder.go()
            for (time in 1..2) {
                val asked = now()
                assertNull(finder.save(list, go))
                assertEquals(1 + time, mock.targets().size, "once each time: $after")
                assertTrue(assertNotNull(state.resting.until(list[0].url)) in asked + wait..now() + wait, after)
                assertEquals(time == 2, list[0].url in state.strikes)
                assertFalse(list[0].url in state.cooling)
                state.resting.clear()
                go = finder.again(go)
            }
            assertEquals(2, go.times(list[0].mark))
            // It has it the next time.
            assertNotNull(finder.save(list, go))
            state.leftAlone.clear()
            state.rest(list[0].url, 60_000)
            assertNotNull(finder.play(list))
        }
    }

    // Testing a source in the list asks what adding it did.
    @Test fun aTestThatSucceedsLetsASourceBackIn() = runBlocking<Unit> {
        val good = addOn()
        val finder = finder()
        val state = finder.state
        val list = listOf(good.source("t0ken?key=s3cret").copy(enabled = false), tooMany("/search", 9, "30").source("t0ken"))
        for (s in list) {
            state.declined(s)
            state.leaveAlone(s, null)
            state.tooSlow(s, "one", now())
        }
        fun held(s: UserSource) = listOf(s.url in state.cooling, s.url in state.turnedAway, s.url in state.leftAlone, s.url in state.slow).count { it }
        assertEquals(AddError.Unreachable, assertFailsWith<SourceNotAdded> { finder.test(list[1]) }.why)
        assertEquals(listOf(4, 4), list.map(::held), "a test that fails changes nothing")
        finder.test(list[0])
        assertEquals(listOf(0, 4), list.map(::held))
        assertNotNull(finder.play(list.map { it.copy(enabled = true) }))
    }

    private companion object {
        val HTTP = defaultHttpClient()
    }
}
