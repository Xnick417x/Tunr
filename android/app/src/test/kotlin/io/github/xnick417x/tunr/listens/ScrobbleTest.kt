package io.github.xnick417x.tunr.listens

import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.transfer.Credentials
import io.github.xnick417x.tunr.transfer.Stored
import io.github.xnick417x.tunr.transfer.long

import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.items
import io.github.xnick417x.tunr.sources.str
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Test
import io.github.xnick417x.tunr.sources.assertEquals
import io.github.xnick417x.tunr.sources.assertFailsWith
import io.github.xnick417x.tunr.sources.assertFalse
import io.github.xnick417x.tunr.sources.assertNull
import io.github.xnick417x.tunr.sources.assertTrue

// Sign-ins kept in memory.
private class Vault : Credentials {
    val kept = HashMap<String, ByteArray>()
    var refuse = false
    var unreadable = false
    override fun get(name: String): Stored<ByteArray> = if (unreadable) Stored.Unreadable else kept[name]?.let { Stored.Found(it) } ?: Stored.None
    override fun set(name: String, secret: ByteArray): Boolean {
        if (refuse) return false
        kept[name] = secret
        return true
    }

    override fun delete(name: String) {
        kept.remove(name)
    }
}

// What a request carried, for a fake server to answer.
private class Sent(val request: Request) {
    val url = request.url
    val form: Map<String, String> = (request.body as? FormBody)?.let { f -> (0 until f.size).associate { f.name(it) to f.value(it) } }.orEmpty()
    val body: String = request.body?.let { b -> Buffer().also(b::writeTo).readUtf8() }.orEmpty()
    fun param(name: String): String? = form[name] ?: url.queryParameter(name)
}

// An HTTP client whose every request is answered by answer (status to body), or fails when it throws.
private fun client(log: MutableList<Sent> = ArrayList(), answer: (Sent) -> Pair<Int, String>): OkHttpClient =
    OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
            val sent = Sent(chain.request())
            log += sent
            val (code, body) = answer(sent)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        },
    ).build()

class ScrobbleTest {
    private fun parse(s: String) = json.parseToJsonElement(s)
    private fun dir(): File = Files.createTempDirectory("scrobble").toFile().also { it.deleteOnExit() }
    private fun play(n: Int) = Scrobble("Artist $n", "Song $n", "Album", 200, 1_700_000_000L + n)
    private fun listen(n: Int) = Listen("Artist $n", "Song $n", "Album", 200, 1_700_000_000L + n, "vid$n")

    // ---- The rule ----

    @Test
    fun aPlayCountsAtHalfOrFourMinutes() {
        // Half of a 3-minute song.
        assertFalse(ScrobbleRule.due(180_000, 89_000))
        assertTrue(ScrobbleRule.due(180_000, 90_000))
        // Four minutes of a long one.
        assertFalse(ScrobbleRule.due(1_200_000, 239_000))
        assertTrue(ScrobbleRule.due(1_200_000, 240_000))
        // Songs under 30 seconds never count; unknown lengths neither.
        assertFalse(ScrobbleRule.due(29_000, 29_000))
        assertTrue(ScrobbleRule.due(30_000, 15_000))
        assertFalse(ScrobbleRule.due(0, 500_000))
    }

    @Test
    fun theStartIsInRealTimeAtAnySpeed() {
        assertEquals(1000L - 90, ScrobbleRule.startedAt(1000, 90_000, 1f))
        // 90 s of the song took a minute at 1.5×.
        assertEquals(1000L - 60, ScrobbleRule.startedAt(1000, 90_000, 1.5f))
        assertEquals(1000L - 180, ScrobbleRule.startedAt(1000, 90_000, 0.5f))
    }

    @Test
    fun eachPlayIsAnnouncedOnceAndCountedOnce() {
        val t = ScrobbleTracker()
        assertEquals(ScrobbleTracker.Step.NowPlaying, t.tick(1, false))
        assertEquals(ScrobbleTracker.Step.None, t.tick(1, false))
        assertEquals(ScrobbleTracker.Step.Scrobble, t.tick(1, true))
        assertEquals(ScrobbleTracker.Step.None, t.tick(1, true))
        // The next song.
        assertEquals(ScrobbleTracker.Step.NowPlaying, t.tick(2, false))
        assertEquals(ScrobbleTracker.Step.Scrobble, t.tick(2, true))
        // One that starts past the mark (picked up where it was left) was counted before.
        assertEquals(ScrobbleTracker.Step.NowPlaying, t.tick(3, true))
        assertEquals(ScrobbleTracker.Step.None, t.tick(3, true))
        // Forgotten, it is announced again.
        t.reset()
        assertEquals(ScrobbleTracker.Step.NowPlaying, t.tick(3, true))
    }

    // ---- The queue file ----

    @Test
    fun theQueueBelongsToItsOwner() {
        val d = dir()
        val f = QueueFile({ File(d, "q.json") }, LastFm::encode, LastFm::decode)
        assertTrue(f.save("ann", listOf(play(1), play(2))))
        val saved = parse(File(d, "q.json").readText())
        assertEquals(1L, saved["version"].long)
        assertEquals("ann", saved["owner"].str)
        assertEquals(listOf(play(1), play(2)), f.restore("ann"))
        // Someone else's, or signed out: nothing, and the file stays for its owner.
        assertEquals(emptyList(), f.restore("bob"))
        assertEquals(emptyList(), f.restore(null))
        assertEquals(listOf(play(1), play(2)), f.prepare("ann"))
        // Signing in as another account discards it.
        assertEquals(emptyList(), f.prepare("bob"))
        assertFalse(File(d, "q.json").exists())
    }

    @Test
    fun anEmptyQueueLeavesNoFileAndABrokenOneIsNothing() {
        val d = dir()
        val f = QueueFile({ File(d, "q.json") }, ListenBrainz::encode, ListenBrainz::decode)
        f.save("ann", listOf(listen(1)))
        assertEquals(listOf(listen(1)), f.restore("ann"))
        f.save("ann", emptyList())
        assertFalse(File(d, "q.json").exists())
        File(d, "q.json").writeText("{ not json")
        assertEquals(emptyList(), f.restore("ann"))
        File(d, "q.json").writeText("""{"version":7,"owner":"ann","items":[]}""")
        assertEquals(emptyList(), f.restore("ann"))
        File(d, "q.json").writeText("""{"version":1,"owner":"ann","items":[{"artist":"A"}]}""")
        assertEquals(emptyList(), f.restore("ann"))
        assertEquals(emptyList(), f.prepare("ann"))
        assertFalse(File(d, "q.json").exists())
        assertTrue(d.listFiles()!!.isEmpty(), "no temporary files left")
    }

    // ---- Last.fm ----

    @Test
    fun theSignatureIsTheMd5OfSortedNamesAndValuesThenTheSecret() {
        assertEquals(
            "66ee63a18da3c919f987b342697d913c",
            LastFm.signature(listOf("method" to "auth.getToken", "api_key" to "KEY"), "SECRET"),
        )
        // UTF-8, whatever order the parameters came in.
        assertEquals(
            "d737587147f2af3af26041be4e17bc1e",
            LastFm.signature(listOf("track" to "Jóga", "sk" to "S", "method" to "track.scrobble", "artist" to "Björk", "api_key" to "K"), "S"),
        )
    }

    @Test
    fun aBatchIsNumberedFields() {
        val params = LastFm.batchParams(listOf(play(1), Scrobble("B", "T", null, null, 5)))
        assertEquals(
            listOf(
                "artist[0]" to "Artist 1", "track[0]" to "Song 1", "timestamp[0]" to "1700000001", "album[0]" to "Album", "duration[0]" to "200",
                "artist[1]" to "B", "track[1]" to "T", "timestamp[1]" to "5",
            ),
            params,
        )
    }

    @Test
    fun theKeyIsUnmasked() {
        val plain = "key123\nsecret456".toByteArray()
        val pad = ByteArray(plain.size) { (it * 37 + 11).toByte() }
        val masked = ByteArray(plain.size) { (plain[it].toInt() xor pad[it].toInt()).toByte() }
        assertEquals("key123" to "secret456", LastFm.unmask(masked, pad))
        assertNull(LastFm.unmask(ByteArray(0), ByteArray(0)))
        assertNull(LastFm.unmask(masked, pad.copyOf(3)))
        assertNull(LastFm.unmask("nonewline".toByteArray(), ByteArray(9)))
        assertEquals("https://www.last.fm/api/auth/?api_key=k&token=t", LastFm.authUrl("k", "t"))
    }

    private fun signedIn(vault: Vault = Vault(), name: String = "ann") = vault.also { it.kept["lastfm"] = "$name\nSK".toByteArray() }

    @Test
    fun withoutAKeyLastFmIsOff() = runBlocking {
        val fm = LastFm(client { error("no request") }, ::dir, signedIn(), api = null)
        fm.load()
        assertFalse(fm.available)
        assertNull(fm.user())
        assertFailsWith<ScrobbleError.Unavailable> { fm.signIn({}) }
        Unit
    }

    @Test
    fun signingInOpensThePageAndWaitsToBeAllowed() = runBlocking {
        val log = ArrayList<Sent>()
        var asked = 0
        val http = client(log) { s ->
            when (s.param("method")) {
                "auth.getToken" -> 200 to """{"token":"TOK"}"""
                else -> if (++asked < 3) 200 to """{"error":14,"message":"not authorized"}""" else 200 to """{"session":{"name":"ann","key":"SK"}}"""
            }
        }
        val vault = Vault()
        val fm = LastFm(http, ::dir, vault, "KEY" to "SECRET")
        var opened = ""
        assertEquals("ann", fm.signIn({ opened = it }, pollMs = 1, waitMs = 1000))
        assertEquals("https://www.last.fm/api/auth/?api_key=KEY&token=TOK", opened)
        assertEquals("ann", fm.user())
        assertEquals("ann\nSK", String(vault.kept["lastfm"]!!))
        // Signed, by GET, with the format outside the signature.
        val first = log.first()
        assertEquals("GET", first.request.method)
        assertEquals("json", first.param("format"))
        assertEquals(LastFm.signature(listOf("method" to "auth.getToken", "api_key" to "KEY"), "SECRET"), first.param("api_sig"))
        assertEquals("TOK", log[1].param("token"))
        assertEquals(4, log.size)
    }

    @Test
    fun notAllowedInTimeIsSaid() = runBlocking {
        val http = client { s -> if (s.param("method") == "auth.getToken") 200 to """{"token":"TOK"}""" else 200 to """{"error":14,"message":"no"}""" }
        val fm = LastFm(http, ::dir, Vault(), "KEY" to "SECRET")
        assertFailsWith<ScrobbleError.NotAllowed> { fm.signIn({}, pollMs = 1, waitMs = 3) }
        assertNull(fm.user())
        // Any other error ends it at once.
        val bad = client { s -> if (s.param("method") == "auth.getToken") 200 to """{"token":"TOK"}""" else 200 to """{"error":4,"message":"bad token"}""" }
        val e = assertFailsWith<ScrobbleApiError> { LastFm(bad, ::dir, Vault(), "KEY" to "SECRET").signIn({}, pollMs = 1, waitMs = 1000) }
        assertEquals(4, e.code)
    }

    @Test
    fun aScrobbleIsSentSignedWithTheSession() = runBlocking {
        val log = ArrayList<Sent>()
        val fm = LastFm(client(log) { 200 to """{"scrobbles":{}}""" }, ::dir, signedIn(), "KEY" to "SECRET")
        fm.load()
        fm.nowPlaying(play(1))
        fm.scrobble(play(1))
        assertEquals(0, fm.waiting())
        val (now, scrobble) = log
        assertEquals("POST", now.request.method)
        assertEquals("track.updateNowPlaying", now.form["method"])
        assertEquals(
            mapOf("artist" to "Artist 1", "track" to "Song 1", "album" to "Album", "duration" to "200"),
            now.form.filterKeys { it in setOf("artist", "track", "album", "duration") },
        )
        assertNull(now.form["timestamp"])
        assertEquals("track.scrobble", scrobble.form["method"])
        assertEquals("SK", scrobble.form["sk"])
        assertEquals("KEY", scrobble.form["api_key"])
        assertEquals("Artist 1", scrobble.form["artist[0]"])
        assertEquals("1700000001", scrobble.form["timestamp[0]"])
        val signed = scrobble.form.filterKeys { it != "api_sig" && it != "format" }.toList()
        assertEquals(LastFm.signature(signed, "SECRET"), scrobble.form["api_sig"])
    }

    @Test
    fun offlinePlaysWaitAndGoOutInOrderWithTheNextOne() = runBlocking {
        val d = dir()
        var online = false
        val log = ArrayList<Sent>()
        val http = client(log) { if (online) 200 to "{}" else throw IOException("offline") }
        val vault = signedIn()
        val fm = LastFm(http, { d }, vault, "KEY" to "SECRET")
        fm.load()
        fm.scrobble(play(1))
        fm.scrobble(play(2))
        assertEquals(2, fm.waiting())
        // Kept across a restart.
        val again = LastFm(http, { d }, vault, "KEY" to "SECRET")
        again.load()
        assertEquals(2, again.waiting())
        online = true
        log.clear()
        again.scrobble(play(3))
        assertEquals(0, again.waiting())
        assertFalse(File(d, "lastfm_queue.json").exists())
        val sent = log.single().form
        assertEquals(listOf("Song 1", "Song 2", "Song 3"), (0..2).map { sent["track[$it]"] })
    }

    @Test
    fun aSignInThatCannotBeReadIsLeftAloneAndComesBack() = runBlocking {
        val d = dir()
        val vault = signedIn()
        vault.kept["listenbrainz"] = "ann\nTOKEN".toByteArray()
        val before = vault.kept.mapValues { it.value.toList() }
        val offline = client { throw IOException("offline") }
        LastFm(offline, { d }, vault, "KEY" to "SECRET").also { it.load() }.scrobble(play(1))
        vault.unreadable = true
        val fm = LastFm(offline, { d }, vault, "KEY" to "SECRET")
        val lb = ListenBrainz(offline, { d }, vault, "1.0")
        assertFalse(fm.load())
        assertFalse(lb.load())
        assertNull(fm.user())
        assertEquals(before, vault.kept.mapValues { it.value.toList() })
        vault.unreadable = false
        assertTrue(fm.load())
        assertTrue(lb.load())
        assertEquals("ann", fm.user())
        // What waited to be sent is still there.
        assertEquals(1, fm.waiting())
        assertEquals("ann", lb.user())
    }

    @Test
    fun signingOutWhileTheSignInCannotBeReadStands() {
        val vault = signedIn()
        vault.unreadable = true
        val fm = LastFm(client { 200 to "{}" }, dir().let { d -> { d } }, vault, "KEY" to "SECRET")
        assertFalse(fm.load())
        fm.signOut()
        assertTrue(vault.kept.isEmpty())
        assertTrue(fm.load())
        assertNull(fm.user())
        // Nothing saved is an answer too.
        assertTrue(LastFm(client { 200 to "{}" }, dir().let { d -> { d } }, Vault(), "KEY" to "SECRET").load())
    }

    @Test
    fun aLongQueueGoesOutFiftyAtATime() = runBlocking {
        val d = dir()
        var online = false
        val log = ArrayList<Sent>()
        val http = client(log) { if (online) 200 to "{}" else 200 to """{"error":16,"message":"try again"}""" }
        val fm = LastFm(http, { d }, signedIn(), "KEY" to "SECRET")
        fm.load()
        repeat(119) { fm.scrobble(play(it)) }
        assertEquals(119, fm.waiting())
        online = true
        log.clear()
        fm.scrobble(play(119))
        assertEquals(0, fm.waiting())
        assertEquals(listOf(50, 50, 20), log.map { s -> s.form.keys.count { it.startsWith("track[") } })
        assertEquals("Song 0", log[0].form["track[0]"])
        assertEquals("Song 50", log[1].form["track[0]"])
        assertEquals("Song 119", log[2].form["track[19]"])
    }

    @Test
    fun aRevokedSessionSignsOutButKeepsThePlaysForThatAccount() = runBlocking {
        val d = dir()
        val vault = signedIn()
        val fm = LastFm(client { 200 to """{"error":9,"message":"Invalid session key"}""" }, { d }, vault, "KEY" to "SECRET")
        fm.load()
        assertFalse(fm.takeRevoked())
        fm.scrobble(play(1))
        assertNull(fm.user())
        assertNull(vault.kept["lastfm"])
        assertTrue(fm.takeRevoked())
        assertFalse(fm.takeRevoked())
        assertTrue(File(d, "lastfm_queue.json").exists())
        // The same account signing in again sends it; another one would discard it.
        val log = ArrayList<Sent>()
        val http = client(log) { s ->
            when (s.param("method")) {
                "auth.getToken" -> 200 to """{"token":"T"}"""
                "auth.getSession" -> 200 to """{"session":{"name":"ann","key":"SK2"}}"""
                else -> 200 to "{}"
            }
        }
        val back = LastFm(http, { d }, vault, "KEY" to "SECRET")
        back.load()
        back.signIn({}, pollMs = 1)
        assertEquals(1, back.waiting())
        back.scrobble(play(2))
        assertEquals(listOf("Song 1", "Song 2"), (0..1).map { log.last().form["track[$it]"] })
        assertEquals("SK2", log.last().form["sk"])
    }

    @Test
    fun signingOutByHandForgetsWhatWaits() = runBlocking {
        val d = dir()
        val vault = signedIn()
        val fm = LastFm(client { throw IOException("offline") }, { d }, vault, "KEY" to "SECRET")
        fm.load()
        fm.scrobble(play(1))
        fm.signOut()
        assertNull(fm.user())
        assertEquals(0, fm.waiting())
        assertFalse(File(d, "lastfm_queue.json").exists())
        assertTrue(vault.kept.isEmpty())
        // Signed out, nothing is sent or kept.
        fm.scrobble(play(2))
        assertEquals(0, fm.waiting())
    }

    // ---- ListenBrainz ----

    @Test
    fun theServerFieldIsAnApiRoot() {
        assertNull(ListenBrainz.apiRoot(""))
        assertNull(ListenBrainz.apiRoot("  "))
        assertNull(ListenBrainz.apiRoot("https://api.listenbrainz.org/1/"))
        assertNull(ListenBrainz.apiRoot("api.listenbrainz.org/1"))
        assertEquals("https://music.example.com/apis/listenbrainz/1/", ListenBrainz.apiRoot("music.example.com/apis/listenbrainz/1"))
        assertEquals("http://192.168.1.5:4533/1/", ListenBrainz.apiRoot(" http://192.168.1.5:4533/1/ "))
        for (bad in listOf("ftp://example.com/1/", "https://example.com/1/?x=1", "https://example.com/1/#top", "https://", "not a url at all")) {
            assertFailsWith<ScrobbleError.ServerInvalid>(bad) { ListenBrainz.apiRoot(bad) }
        }
    }

    @Test
    fun aListenIsDescribedAsTheApiWantsIt() {
        val one = ListenBrainz.listensBody(listOf(listen(1)), "1.2.3")
        assertEquals("single", one["listen_type"].str)
        val item = one["payload"].items.single()
        assertEquals(1_700_000_001L, item["listened_at"].long)
        val meta = item["track_metadata"]
        assertEquals("Artist 1", meta["artist_name"].str)
        assertEquals("Song 1", meta["track_name"].str)
        assertEquals("Album", meta["release_name"].str)
        val info = meta["additional_info"]
        assertEquals("Aeri", info["media_player"].str)
        assertEquals("Aeri", info["submission_client"].str)
        assertEquals("1.2.3", info["submission_client_version"].str)
        assertEquals("music.youtube.com", info["music_service"].str)
        assertEquals("https://music.youtube.com/watch?v=vid1", info["origin_url"].str)
        assertEquals(200_000L, info["duration_ms"].long)
        // More than one is an import; unknown album and length are left out.
        val many = ListenBrainz.listensBody(listOf(listen(1), Listen("A", "T", null, null, 9, "v")), "1.2.3")
        assertEquals("import", many["listen_type"].str)
        val bare = many["payload"].items[1]["track_metadata"]
        assertNull(bare["release_name"])
        assertNull(bare["additional_info"]["duration_ms"])
    }

    @Test
    fun aRefusedTokenIsSaidAndNothingIsKept() = runBlocking {
        val log = ArrayList<Sent>()
        val vault = Vault()
        val lb = ListenBrainz(client(log) { 200 to """{"code":200,"message":"Token invalid.","valid":false}""" }, ::dir, vault, "1.0")
        assertFailsWith<ScrobbleError.TokenRefused> { lb.connect("nope", "") }
        assertEquals("https://api.listenbrainz.org/1/validate-token", log.single().url.toString())
        assertEquals("Token nope", log.single().request.header("Authorization"))
        assertNull(lb.user())
        assertTrue(vault.kept.isEmpty())
        assertFailsWith<ScrobbleError.TokenMissing> { lb.connect("   ", "") }
        assertFailsWith<ScrobbleError.ServerInvalid> { lb.connect("t", "ftp://x") }
        assertEquals(1, log.size)
    }

    @Test
    fun anAddressThatIsNotTheApiIsSaid() = runBlocking {
        assertFailsWith<ScrobbleError.NotAServer> { ListenBrainz(client { 404 to """{"error":"nope"}""" }, ::dir, Vault(), "1.0").connect("t", "example.com") }
        assertFailsWith<ScrobbleError.NotAServer> { ListenBrainz(client { 200 to "<html>hello</html>" }, ::dir, Vault(), "1.0").connect("t", "example.com") }
        Unit
    }

    @Test
    fun connectingKeepsTheTokenAndSendsListens() = runBlocking {
        val log = ArrayList<Sent>()
        val vault = Vault()
        val d = dir()
        val http = client(log) { s ->
            if (s.url.encodedPath.endsWith("validate-token")) 200 to """{"valid":true,"user_name":"ann"}""" else 200 to """{"status":"ok"}"""
        }
        val lb = ListenBrainz(http, { d }, vault, "1.0")
        assertEquals("ann", lb.connect(" TOKEN ", "music.example.com/1"))
        assertEquals("ann\nTOKEN\nhttps://music.example.com/1/", String(vault.kept["listenbrainz"]!!))
        assertEquals("https://music.example.com/1/", lb.server())
        lb.nowPlaying(listen(1))
        lb.submit(listen(1))
        assertEquals(0, lb.waiting())
        assertEquals("https://music.example.com/1/submit-listens", log[1].url.toString())
        assertEquals("Token TOKEN", log[1].request.header("Authorization"))
        val now = parse(log[1].body)
        assertEquals("playing_now", now["listen_type"].str)
        assertNull(now["payload"].items.single()["listened_at"])
        assertEquals("single", parse(log[2].body)["listen_type"].str)
        // The sign-in comes back after a restart.
        val again = ListenBrainz(http, { d }, vault, "1.0")
        again.load()
        assertEquals("ann", again.user())
        assertEquals("https://music.example.com/1/", again.server())
    }

    @Test
    fun `a server at home without https can be used`() = runBlocking {
        java.net.ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1")).use { home ->
            val answers = Thread {
                home.accept().use { c ->
                    c.getInputStream().bufferedReader().let { r -> while (!r.readLine().isNullOrEmpty()) Unit }
                    val body = """{"valid":true,"user_name":"ann"}"""
                    c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                }
            }.apply { isDaemon = true; start() }
            // As the app's own client is made.
            val strict = OkHttpClient.Builder().connectionSpecs(listOf(okhttp3.ConnectionSpec.MODERN_TLS)).build()
            assertEquals("ann", ListenBrainz(strict, ::dir, Vault(), "1.0").connect("t", "http://127.0.0.1:${home.localPort}"))
            answers.join(2_000)
        }
    }

    private fun connected(http: OkHttpClient, d: File, vault: Vault = Vault()): ListenBrainz {
        vault.kept["listenbrainz"] = "ann\nTOKEN".toByteArray()
        return ListenBrainz(http, { d }, vault, "1.0").also { it.load() }
    }

    @Test
    fun aTokenThatCantBeSentIsSignedOutAndKeepsWhatWaits() = runBlocking {
        val d = dir()
        val vault = Vault()
        val http = client { s -> if (s.url.encodedPath.endsWith("validate-token")) 200 to """{"valid":true,"user_name":"ann"}""" else throw IOException("offline") }
        connected(http, d, vault).submit(listen(1))
        vault.kept["listenbrainz"] = "ann\nTOK\u00c9N".toByteArray()
        val lb = ListenBrainz(http, { d }, vault, "1.0")
        assertTrue(lb.load())
        assertNull(lb.user())
        lb.nowPlaying(listen(2))
        lb.submit(listen(2))
        assertFailsWith<ScrobbleError.TokenRefused> { lb.connect("TO\nKEN", "") }
        assertEquals("ann", lb.connect("TOKEN", ""))
        assertEquals(1, lb.waiting())
    }

    @Test
    fun offlineListensWaitAndGoOutInOrder() = runBlocking {
        val d = dir()
        var status = 0
        val log = ArrayList<Sent>()
        val http = client(log) {
            when (status) {
                0 -> throw IOException("offline")
                else -> status to "{}"
            }
        }
        val lb = connected(http, d)
        lb.submit(listen(1))
        status = 503
        lb.submit(listen(2))
        assertEquals(2, lb.waiting())
        assertEquals("ann", parse(File(d, "listenbrainz_queue.json").readText())["owner"].str)
        status = 200
        log.clear()
        lb.submit(listen(3))
        assertEquals(0, lb.waiting())
        val body = parse(log.single().body)
        assertEquals("import", body["listen_type"].str)
        assertEquals(listOf("Song 1", "Song 2", "Song 3"), body["payload"].items.map { it["track_metadata"]["track_name"].str })
        assertFalse(File(d, "listenbrainz_queue.json").exists())
    }

    @Test
    fun aLongQueueGoesOutAHundredAtATime() = runBlocking {
        var online = false
        val log = ArrayList<Sent>()
        val lb = connected(client(log) { if (online) 200 to "{}" else 500 to "{}" }, dir())
        repeat(230) { lb.submit(listen(it)) }
        online = true
        log.clear()
        lb.submit(listen(230))
        assertEquals(listOf(100, 100, 31), log.map { parse(it.body)["payload"].items.size })
        assertEquals(0, lb.waiting())
    }

    @Test
    fun aBatchTheServerWillNeverTakeIsDropped() = runBlocking {
        val lb = connected(client { 400 to """{"error":"bad"}""" }, dir())
        lb.submit(listen(1))
        assertEquals(0, lb.waiting())
        assertEquals("ann", lb.user())
    }

    @Test
    fun aRevokedTokenSignsOutAndKeepsWhatWaits() = runBlocking {
        val d = dir()
        val vault = Vault()
        var valid = false
        val http = client { s -> if (s.url.encodedPath.endsWith("validate-token")) 200 to """{"valid":$valid,"user_name":"ann"}""" else 401 to """{"error":"Invalid authorization token."}""" }
        val lb = connected(http, d, vault)
        lb.submit(listen(1))
        assertNull(lb.user())
        assertTrue(lb.takeRevoked())
        assertFalse(lb.takeRevoked())
        assertTrue(vault.kept.isEmpty())
        valid = true
        assertEquals("ann", lb.connect("TOKEN", ""))
        assertEquals(1, lb.waiting())
    }

    @Test
    fun aGoodTokenWhosePlaysAreRefusedStaysSignedIn() = runBlocking {
        var confirmed = false
        val http = client { s -> if (s.url.encodedPath.endsWith("validate-token")) 200 to """{"valid":true,"user_name":"ann"}""" else if (confirmed) 200 to "{}" else 401 to """{"error":"no verified email address"}""" }
        val lb = connected(http, dir())
        assertNull(lb.held)
        lb.nowPlaying(listen(1))
        lb.submit(listen(1))
        assertEquals(listOf<Any?>("ann", 1, true, false), listOf(lb.user(), lb.waiting(), lb.held, lb.takeRevoked()))
        confirmed = true
        lb.submit(listen(2))
        assertEquals(listOf<Any?>(0, false), listOf(lb.waiting(), lb.held))
    }

    @Test
    fun aRefusalThatCantBeCheckedChangesNothing() = runBlocking {
        val lb = connected(client { s -> if (s.url.encodedPath.endsWith("validate-token")) throw IOException("offline") else 401 to "{}" }, dir())
        lb.submit(listen(1))
        assertEquals(listOf<Any?>("ann", 1, null), listOf(lb.user(), lb.waiting(), lb.held))
    }

    @Test
    fun aSignInThatCannotBeKeptIsNotOne() = runBlocking {
        val vault = Vault().also { it.refuse = true }
        val lb = ListenBrainz(client { 200 to """{"valid":true,"user_name":"ann"}""" }, ::dir, vault, "1.0")
        assertFailsWith<ScrobbleError.NotSaved> { lb.connect("t", "") }
        assertNull(lb.user())
    }
}
