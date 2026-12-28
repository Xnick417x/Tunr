package io.github.xnick417x.tunr.transfer

import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.str
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.IOException
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Test
import io.github.xnick417x.tunr.sources.assertContentEquals
import io.github.xnick417x.tunr.sources.assertEquals
import io.github.xnick417x.tunr.sources.assertFailsWith
import io.github.xnick417x.tunr.sources.assertFalse
import io.github.xnick417x.tunr.sources.assertNotNull
import io.github.xnick417x.tunr.sources.assertNull
import io.github.xnick417x.tunr.sources.assertTrue

private const val COOKIE = "made-up_sign-in.1"
private const val SCRIPT = "https://open.spotifycdn.com/cdn/build/web-player/web-player.0a1b2c3d.js"
private const val NOW = 1_700_000_000_000L

// In every text of an answer that says what went wrong: it must turn up nowhere.
private const val MARK = "zzmark9"

private class Reply(val code: Int, val body: String = "{}", vararg val headers: Pair<String, String>)

// The text of an answer that doesn't come until it is let go.
private class StuckBody : ResponseBody() {
    // Done once somebody waits for it.
    val waitedFor = CompletableDeferred<Unit>()
    val letGo = CountDownLatch(1)
    private val from = object : Source {
        override fun read(sink: Buffer, byteCount: Long): Long {
            waitedFor.complete(Unit)
            letGo.await(20, TimeUnit.SECONDS)
            return -1
        }

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() {}
    }.buffer()

    override fun contentType(): MediaType? = null

    override fun contentLength(): Long = -1

    override fun source(): BufferedSource = from
}

// Spotify, as far as it is asked here.
private class FakeSpotify(private val clock: () -> Long) : Interceptor {
    val asked = ArrayList<Pair<String, Request>>()

    // What it says once instead of the usual; null is no answer at all.
    val once = HashMap<String, ArrayDeque<Reply?>>()

    // What it says every time instead.
    val always = HashMap<String, Reply>()

    // The answers to the web player's questions, by the variables.
    val answers = HashMap<String, (JsonElement?) -> String>()

    // The text of the next answer, whatever that is.
    val stuck = HashMap<String, StuckBody>()
    var call: Call? = null

    // Runs before a request for this is answered.
    var before: (String) -> Unit = {}
    var script = ""
    private var passes = 0

    fun next(kind: String, vararg replies: Reply?) {
        once[kind] = ArrayDeque(replies.toList())
    }

    fun count(kind: String) = asked.count { it.first == kind }

    fun last(kind: String): Request = asked.last { it.first == kind }.second

    private fun kind(r: Request): String = when {
        r.url.host == "open.spotify.com" && r.url.encodedPath == "/" -> "home"
        r.url.host == "open.spotify.com" && r.url.encodedPath == "/api/server-time" -> "time"
        r.url.host == "open.spotify.com" && r.url.encodedPath == "/api/token" -> "token"
        r.url.host == "clienttoken.spotify.com" -> "client"
        r.url.toString() == SCRIPT -> "script"
        else -> sent(r)["operationName"].str ?: "other"
    }

    private fun usual(kind: String, r: Request): Reply = when (kind) {
        "home" -> Reply(200, HOME, "Set-Cookie" to "sp_t=made-up-device; path=/; secure", "Set-Cookie" to "sp_new=1; path=/")
        "time" -> Reply(200, """{"serverTime":${clock() / 1000}}""")
        "token" -> Reply(200, """{"clientId":"made-up-client","accessToken":"made-up-pass-${++passes}","accessTokenExpirationTimestampMs":${clock() + 3_600_000},"isAnonymous":false}""")
        "client" -> Reply(200, """{"response_type":"RESPONSE_GRANTED_TOKEN_RESPONSE","granted_token":{"token":"made-up-client-pass"}}""")
        "script" -> Reply(200, script)
        else -> answers[kind]?.let { Reply(200, it(sent(r)["variables"])) } ?: Reply(400)
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val r = chain.request()
        val kind = kind(r)
        asked += kind to r
        call = chain.call()
        before(kind)
        val queue = once[kind]
        val reply = when {
            // As strict as the real one: no charset either.
            kind == "client" && r.body?.contentType().toString() != "application/json" -> Reply(400, "")
            queue != null && queue.isNotEmpty() -> queue.removeFirst()
            else -> always[kind] ?: usual(kind, r)
        }
        if (reply == null) throw IOException("no connection")
        return Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(reply.code).message("x")
            .apply { for ((name, value) in reply.headers) addHeader(name, value) }
            .body(stuck.remove(kind) ?: reply.body.toResponseBody()).build()
    }

    companion object {
        val HOME = """<html><script id="appServerConfig" type="text/plain">${Base64.getEncoder().encodeToString("""{"clientVersion":"1.2.3.made-up"}""".toByteArray())}</script>
            <script src="https://open.spotifycdn.com/cdn/build/web-player/vendor~web-player.99.js"></script><script src="$SCRIPT"></script></html>"""

        fun text(r: Request): String = r.body?.let { b -> Buffer().also(b::writeTo).readUtf8() }.orEmpty()

        fun sent(r: Request): JsonElement? = TrackJson.read(text(r))
    }
}

// A way to be turned down: what is set up for it, what is asked then, and the code that comes of it.
private class Refusal(val code: String, val setUp: FakeSpotify.() -> Unit, val ask: suspend SpotifyAccount.() -> Unit = { library() })

class SpotifyAccountTest {
    private var clock = NOW
    private val waits = ArrayList<Long>()
    private val spotify = FakeSpotify { clock }
    private val vault = SpotifyVault("spotify" to COOKIE)
    private val signIn = SpotifySignIn(vault, emptyList())
    private val account = anAccount()

    // One that knows nothing yet.
    private fun anAccount() = SpotifyAccount(OkHttpClient.Builder().addInterceptor(spotify).build(), signIn, { clock }, { waits += it; clock += it })

    init {
        spotify.answers["profileAttributes"] = { """{"data":{"me":{"profile":{"name":"Ann","username":"ann1","uri":"spotify:user:ann1"}}}}""" }
        spotify.answers["libraryV3"] = { library(1, liked(3)) }
    }

    private val road = SpotifyList("road", "Road")

    // ------------------------------------------------------------------ answers

    private fun library(total: Int, vararg rows: String) = """{"data":{"me":{"libraryV3":{"__typename":"LibraryPage","totalCount":$total,"items":[${rows.joinToString()}]}}}}"""

    private fun liked(count: Int) =
        """{"item":{"__typename":"LibraryPseudoPlaylistResponseWrapper","_uri":"spotify:collection:tracks","data":{"__typename":"PseudoPlaylist","uri":"spotify:user:ann1:collection","name":"Liked Songs","count":$count}}}"""

    private fun playlist(id: String, name: String = id) =
        """{"item":{"__typename":"PlaylistResponseWrapper","_uri":"spotify:playlist:$id","data":{"__typename":"Playlist","uri":"spotify:playlist:$id","name":"$name","ownerV2":{"data":{"name":"Bo"}}}}}"""

    private fun track(name: String) =
        """{"itemV2":{"__typename":"TrackResponseWrapper","data":{"__typename":"Track","name":"$name","artists":{"items":[{"profile":{"name":"Ann"}}]},"albumOfTrack":{"name":"Disc"},"trackDuration":{"totalMilliseconds":200400}}}}"""

    private fun songs(total: Int, rows: List<String>) = """{"data":{"playlistV2":{"__typename":"Playlist","name":"Road","content":{"totalCount":$total,"items":[${rows.joinToString()}]}}}}"""

    private suspend fun problem(what: suspend () -> Unit): ImportProblem = assertFailsWith<ImportError> { what() }.problem

    // The sign-in goes to the one address that gives a pass, in a header, and the pass in no address.
    private fun assertNothingLeaked() {
        for ((kind, r) in spotify.asked) {
            assertTrue(r.isHttps)
            assertFalse(COOKIE in r.url.toString() || "made-up-pass" in r.url.toString(), kind)
            assertFalse(COOKIE in FakeSpotify.text(r), kind)
            if (kind == "token") {
                assertEquals("open.spotify.com", r.url.host)
                assertEquals("sp_t=made-up-device; sp_dc=$COOKIE", r.header("Cookie"))
            } else {
                assertFalse(COOKIE in r.headers.toMultimap().toString(), kind)
                assertNull(r.header("Cookie"), kind)
            }
        }
    }

    // ------------------------------------------------------------------ the web player

    @Test
    fun theCodeAskedForWithASignIn() {
        assertEquals("371599", SpotifyWebPlayer.code(SpotifyWebPlayer.SECRET, 1_699_999_980))
        assertEquals("371599", SpotifyWebPlayer.code(SpotifyWebPlayer.SECRET, 1_700_000_009))
    }

    @Test
    fun theSecretAndTheHashesInAScript() {
        val hash = "0123456789abcdef".repeat(4)
        val now = """x=1;let eB=[{secret:'OmE{ZA.J^":0FG\\Uz?[@WW',version:60},{secret:',7/*F("rLJ2oxaKL^f+E1xvP@N',version:61},{secret:"{iOFn;4}<1PFYKPV",version:59}].map(e=>e);let q=new a.l("libraryV3","query","$hash",null)"""
        val found = assertNotNull(SpotifyWebPlayer.secretIn(now))
        assertEquals(61, found.version)
        assertContentEquals(SpotifyWebPlayer.SECRET.bytes, found.bytes)
        assertEquals(mapOf("libraryV3" to hash), SpotifyWebPlayer.hashesIn(now))
        assertContentEquals("""a\b'c"dAe""".toCharArray().map { it.code }.toIntArray(), SpotifyWebPlayer.secretIn("""{secret:'a\\b\'c"d\x41e',version:7}""")?.bytes)
        assertContentEquals(intArrayOf(12, 34, 56, 78), SpotifyWebPlayer.secretIn("{secret:[12,34,56,78],version:70}")?.bytes)
        assertNull(SpotifyWebPlayer.secretIn("{secret:this.secret,version:61}"))
        assertNull(SpotifyWebPlayer.secretIn(""))
    }

    // ------------------------------------------------------------------ the library

    @Test
    fun aLibrary() = runBlocking<Unit> {
        spotify.answers["libraryV3"] = {
            library(
                7,
                playlist("road", "Road"),
                """{"item":{"__typename":"LibraryFolderResponseWrapper","data":{"__typename":"Folder","uri":"spotify:user:ann1:folder:1","name":"Trips"}}}""",
                liked(812),
                """{"item":{"__typename":"PlaylistResponseWrapper","_uri":"spotify:playlist:gone","data":{"__typename":"NotFound"}}}""",
                """{"item":{"__typename":"LibraryPseudoPlaylistResponseWrapper","data":{"__typename":"PseudoPlaylist","uri":"spotify:collection:your-episodes","name":"Your Episodes","count":4}}}""",
                playlist("sea", "Sea"),
                playlist("road", "Road"),
            )
        }
        val l = account.library()
        assertEquals("ann1", l.account)
        assertEquals("Ann", l.name)
        assertEquals(listOf(SpotifyList(SpotifyList.LIKED, "Liked Songs", songs = 812), SpotifyList("road", "Road", "Bo"), SpotifyList("sea", "Sea", "Bo")), l.lists)
        assertTrue(l.lists.first().liked)
        assertEquals(0, spotify.count("fetchLibraryTracks"))
        val asked = spotify.last("libraryV3")
        assertEquals("Bearer made-up-pass-1", asked.header("Authorization"))
        assertEquals("made-up-client-pass", asked.header("Client-Token"))
        assertEquals("1.2.3.made-up", asked.header("Spotify-App-Version"))
        assertNothingLeaked()
        // Never two requests right after one another.
        assertTrue(waits.isNotEmpty() && waits.all { it == 250L }, "$waits")
    }

    @Test
    fun aLibraryOfSeveralPages() = runBlocking<Unit> {
        val all = (0 until 120).map { playlist("p$it") }
        val offsets = ArrayList<Long?>()
        spotify.answers["libraryV3"] = { v ->
            val from = v["offset"].long
            offsets += from
            library(120, *all.drop(from!!.toInt()).take(50).toTypedArray())
        }
        spotify.answers["fetchLibraryTracks"] = { """{"data":{"me":{"library":{"tracks":{"totalCount":7,"items":[]}}}}}""" }
        val l = account.library()
        assertEquals(listOf<Long?>(0, 50, 100), offsets)
        // Liked Songs were in none of the rows, so they are asked for.
        assertEquals(SpotifyList(SpotifyList.LIKED, "Liked Songs", songs = 7), l.lists.first())
        assertEquals((0 until 120).map { "p$it" }, l.lists.drop(1).map { it.id })
    }

    @Test
    fun aLibraryThatPromisesMoreThanItHasEnds() = runBlocking<Unit> {
        spotify.answers["libraryV3"] = { v -> if (v["offset"].long == 0L) library(900, playlist("road")) else library(900) }
        spotify.answers["fetchLibraryTracks"] = { """{"data":{"me":{"library":{"tracks":{"totalCount":0,"items":[]}}}}}""" }
        assertEquals(listOf("road"), account.library().lists.map { it.id })
        assertEquals(2, spotify.count("libraryV3"))
    }

    @Test
    fun aNameThatIsNotToldIsNoTrouble() = runBlocking<Unit> {
        spotify.always["profileAttributes"] = Reply(400)
        val l = account.library()
        assertNull(l.name)
        assertNull(l.account)
        assertEquals(1, l.lists.size)
    }

    @Test
    fun likedSongsThatAreNotCountedAreLeftOut() = runBlocking<Unit> {
        spotify.answers["libraryV3"] = { library(1, playlist("road")) }
        spotify.always["fetchLibraryTracks"] = Reply(400)
        assertEquals(listOf("road"), account.library().lists.map { it.id })
        spotify.always["fetchLibraryTracks"] = Reply(502)
        assertEquals(ImportProblem.Offline, problem { account.library() })
        spotify.always["fetchLibraryTracks"] = Reply(401)
        assertEquals(ImportProblem.SpotifySignedOut, problem { account.library() })
    }

    @Test
    fun whatIsSentForALibrary() = runBlocking<Unit> {
        account.library()
        assertEquals(
            TrackJson.read("""{"filters":["Playlists"],"order":null,"textFilter":null,"features":["LIKED_SONGS"],"limit":50,"offset":0,"flatten":true,"folderUri":null,"includeFoldersWhenFlattening":true}"""),
            FakeSpotify.sent(spotify.last("libraryV3"))["variables"],
        )
        assertEquals(
            TrackJson.read(
                """{"client_data":{"client_version":"1.2.3.made-up","client_id":"made-up-client","js_sdk_data":{"device_brand":"unknown","device_model":"unknown",
                "os":"windows","os_version":"NT 10.0","device_id":"made-up-device","device_type":"computer"}}}""",
            ),
            FakeSpotify.sent(spotify.last("client")),
        )
    }

    @Test
    fun whatIsSentIsPlainJson() = runBlocking<Unit> {
        // Letters of more than one byte.
        spotify.next("token", Reply(200, """{"clientId":"mäde-üp 歌","accessToken":"made-up-pass","isAnonymous":false}"""))
        account.library()
        for (kind in listOf("client", "libraryV3")) {
            val body = assertNotNull(spotify.last(kind).body)
            assertEquals("application/json", body.contentType().toString(), kind)
            val bytes = Buffer().also(body::writeTo).readByteArray()
            assertEquals(bytes.size.toLong(), body.contentLength(), kind)
            assertNotNull(TrackJson.read(bytes.decodeToString(throwOnInvalidSequence = true)), kind)
        }
        assertEquals("mäde-üp 歌", FakeSpotify.sent(spotify.last("client"))["client_data"]["client_id"].str)
        assertEquals("libraryV3", FakeSpotify.sent(spotify.last("libraryV3"))["operationName"].str)
    }

    // ------------------------------------------------------------------ songs

    @Test
    fun aPlaylistsRows() = runBlocking<Unit> {
        spotify.answers["fetchPlaylist"] = {
            songs(
                9,
                listOf(
                    track("One"),
                    """{"itemV2":{"__typename":"LocalTrackResponseWrapper","data":{"__typename":"LocalTrack","name":"Mine"}}}""",
                    """{"itemV2":{"__typename":"EpisodeOrChapterResponseWrapper","data":{"__typename":"Episode","name":"Talk"}}}""",
                    """{"itemV2":{"__typename":"EpisodeOrChapterResponseWrapper","data":{"__typename":"NotFound"}}}""",
                    "null",
                    """{"itemV2":null}""",
                    """{"itemV2":{"__typename":"TrackResponseWrapper","data":{"__typename":"NotFound"}}}""",
                    """{"itemV2":{"__typename":"TrackResponseWrapper","data":{"__typename":"Track","name":" "}}}""",
                    """{"itemV2":{"__typename":"TrackResponseWrapper","data":{"__typename":"Track","name":"Nobody's"}}}""",
                ),
            )
        }
        val s = assertNotNull(account.songs(road))
        assertEquals(listOf(WantedSong("One", listOf("Ann"), "Disc", 200), WantedSong("Nobody's")), s.songs)
        assertEquals(3, s.others)
        assertEquals(4, s.skipped)
        assertEquals(0, s.unread)
        val v = FakeSpotify.sent(spotify.last("fetchPlaylist"))["variables"]
        assertEquals("spotify:playlist:road", v["uri"].str)
        assertEquals(343L, v["limit"].long)
        assertNothingLeaked()
    }

    @Test
    fun aPlaylistOfSeveralPages() = runBlocking<Unit> {
        val all = (0 until 700).map { track("Song $it") }
        spotify.answers["fetchPlaylist"] = { v -> songs(705, all.drop(v["offset"].long!!.toInt()).take(343)) }
        val s = assertNotNull(account.songs(road))
        assertEquals((0 until 700).map { "Song $it" }, s.songs.map { it.title })
        // Promised, but never there.
        assertEquals(5, s.unread)
    }

    @Test
    fun likedSongsArePutTogetherDifferently() = runBlocking<Unit> {
        spotify.answers["fetchLibraryTracks"] = { v ->
            val from = v["offset"].long!!.toInt()
            val rows = (from until minOf(from + 50, 60)).map {
                """{"addedAt":{},"track":{"_uri":"spotify:track:$it","data":{"__typename":"Track","name":"Song $it","artists":{"items":[{"profile":{"name":"Ann"}}]},"albumOfTrack":{"name":"Disc"},"duration":{"totalMilliseconds":225834}}}}"""
            }
            """{"data":{"me":{"library":{"tracks":{"__typename":"UserLibraryTrackPage","totalCount":60,"items":[${rows.joinToString()}]}}}}}"""
        }
        val s = assertNotNull(account.songs(SpotifyList(SpotifyList.LIKED, "Liked Songs")))
        assertEquals(60, s.songs.size)
        assertEquals(WantedSong("Song 59", listOf("Ann"), "Disc", 226), s.songs.last())
        assertEquals(2, spotify.count("fetchLibraryTracks"))
        assertEquals(0, spotify.count("fetchPlaylist"))
    }

    @Test
    fun aPlaylistThatIsGoneIsNoneAndAFailureIsNot() = runBlocking<Unit> {
        // Something wrong with one playlist is no reason to stop at it every time.
        for (gone in listOf("null", """{"__typename":"NotFound","message":"x"}""", """{"__typename":"Something"}""", """{"__typename":"GenericError"}""", """{"__typename":"Playlist","content":null}""")) {
            spotify.answers["fetchPlaylist"] = { """{"data":{"playlistV2":$gone}}""" }
            assertNull(account.songs(road), gone)
        }
        for (code in listOf(404, 410)) {
            spotify.next("fetchPlaylist", Reply(code))
            assertNull(account.songs(road), "$code")
        }
        for ((code, why) in listOf(400 to ImportProblem.SpotifyRefused, 403 to ImportProblem.SpotifyRefused, 429 to ImportProblem.SpotifyRefused, 502 to ImportProblem.Offline)) {
            spotify.always["fetchPlaylist"] = Reply(code)
            assertEquals(why, problem { account.songs(road) }, "$code")
        }
        spotify.always.clear()
        for (failed in listOf("""{"data":null,"errors":[{"message":"x"}]}""", "<html>")) {
            spotify.answers["fetchPlaylist"] = { failed }
            assertEquals(ImportProblem.SpotifyRefused, problem { account.songs(road) }, failed)
        }
        // Gone half way: no short list.
        val first = Reply(200, songs(400, List(343) { track("Song $it") }))
        for (second in listOf(Reply(200, """{"data":{"playlistV2":null}}"""), Reply(200, """{"data":{"playlistV2":{"__typename":"GenericError"}}}"""), Reply(404))) {
            spotify.next("fetchPlaylist", first, second)
            assertEquals(ImportProblem.SpotifyRefused, problem { account.songs(road) })
        }
    }

    @Test
    fun aPlaylistWithoutEndIsReadSoFar() = runBlocking<Unit> {
        val page = songs(30_000, List(343) { track("Song $it") })
        spotify.answers["fetchPlaylist"] = { page }
        val s = assertNotNull(account.songs(road))
        assertEquals(59, spotify.count("fetchPlaylist"))
        assertEquals(59 * 343, s.songs.size)
        assertEquals(30_000 - 59 * 343, s.unread)
    }

    // ------------------------------------------------------------------ signed out, or not

    @Test
    fun withoutASignInNothingIsAsked() = runBlocking<Unit> {
        signIn.signOut()
        assertEquals(ImportProblem.SpotifySignedOut, problem { account.library() })
        assertEquals(0, spotify.asked.size)
    }

    @Test
    fun aSignInThatIsRefusedIsForgotten() = runBlocking<Unit> {
        for (reply in listOf(Reply(401), Reply(200, """{"accessToken":"made-up-visitor","isAnonymous":true}"""))) {
            signIn.signIn(COOKIE)
            spotify.always["token"] = reply
            assertEquals(ImportProblem.SpotifySignedOut, problem { account.library() })
            assertNull(vault.spotify)
            assertEquals(SpotifySignIn.State.SignedOut, signIn.state.value)
        }
        assertEquals(0, spotify.count("libraryV3"))
        assertNothingLeaked()
    }

    @Test
    fun anAnswerThatDoesNotSayWhoseItIsEndsNoSignIn() = runBlocking<Unit> {
        for (whose in listOf("", ""","isAnonymous":null""", ""","isAnonymous":"true"""")) {
            spotify.always["token"] = Reply(200, """{"clientId":"made-up-client","accessToken":"made-up-visitor"$whose}""")
            assertEquals(ImportProblem.SpotifyRefused, problem { account.library() }, whose)
        }
        assertEquals(COOKIE, vault.spotify)
        assertEquals(SpotifySignIn.State.SignedIn, signIn.state.value)
    }

    @Test
    fun nothingOfASignInIsLeftOnceItIsForgotten() = runBlocking<Unit> {
        account.library()
        account.forget()
        // The same one again: from the start.
        account.library()
        assertEquals(2, spotify.count("home"))
        signIn.signOut()
        account.forget()
        val before = spotify.asked.size
        assertEquals(ImportProblem.SpotifySignedOut, problem { account.library() })
        assertEquals(before, spotify.asked.size)
        signIn.signIn("newer")
        account.library()
        assertEquals(3, spotify.count("home"))
        for ((kind, r) in spotify.asked.drop(before)) {
            val sent = r.headers.toMultimap().toString()
            assertFalse(COOKIE in sent || "made-up-pass-1" in sent || "made-up-pass-2" in sent, kind)
        }
    }

    @Test
    fun aReadThatIsStoppedLetsGoAtOnce() = runBlocking<Unit> {
        // In the text of an answer, the last place it could hang.
        val body = StuckBody()
        spotify.stuck["libraryV3"] = body
        try {
            withTimeout(10_000) {
                val read = launch(Dispatchers.Default) { account.library() }
                body.waitedFor.await()
                read.cancelAndJoin()
                assertTrue(assertNotNull(spotify.call).isCanceled())
                // What it had of the sign-in doesn't come back after this.
                account.forget()
                assertEquals(1, spotify.count("home"))
                assertEquals(1, account.library().lists.size)
                assertEquals(2, spotify.count("home"))
            }
        } finally {
            body.letGo.countDown()
        }
    }

    @Test
    fun anOldRefusalLeavesANewerSignInAlone() = runBlocking<Unit> {
        spotify.next("token", Reply(401))
        spotify.before = { if (it == "token" && spotify.count("token") == 1) runBlocking { signIn.signIn("newer") } }
        assertEquals(ImportProblem.SpotifySignedOut, problem { account.library() })
        assertEquals("newer", vault.spotify)
        assertEquals(SpotifySignIn.State.SignedIn, signIn.state.value)
        assertEquals("Ann", account.library().name)
        assertEquals("sp_t=made-up-device; sp_dc=newer", spotify.last("token").header("Cookie"))
    }

    @Test
    fun aRefusedCodeHasTheScriptReadOnce() = runBlocking<Unit> {
        spotify.always["token"] = Reply(400)
        assertEquals(ImportProblem.SpotifyRefused, problem { account.library() })
        // No secret in it: nothing is guessed.
        assertEquals(1, spotify.count("token"))
        assertEquals(1, spotify.count("script"))
        spotify.script = """[{secret:"made up for a test",version:62}]"""
        assertEquals(ImportProblem.SpotifyRefused, problem { account.library() })
        assertEquals(3, spotify.count("token"))
        assertEquals(2, spotify.count("script"))
        assertEquals("62", spotify.last("token").url.queryParameter("totpVer"))
        assertEquals(COOKIE, vault.spotify)
        assertEquals(SpotifySignIn.State.SignedIn, signIn.state.value)
        // Taken this time, with the secret found before.
        spotify.always.clear()
        assertEquals("Ann", account.library().name)
        assertEquals(2, spotify.count("script"))
        assertEquals("62", spotify.last("token").url.queryParameter("totpVer"))
        assertNothingLeaked()
    }

    @Test
    fun theCodeGoesBySpotifysClock() = runBlocking<Unit> {
        spotify.always["time"] = Reply(200, """{"serverTime":${NOW / 1000 + 5_000}}""")
        account.library()
        assertEquals(SpotifyWebPlayer.code(SpotifyWebPlayer.SECRET, NOW / 1000 + 5_000), spotify.last("token").url.queryParameter("totp"))
        assertEquals("61", spotify.last("token").url.queryParameter("totpVer"))
        // By the phone's when Spotify doesn't tell the time.
        spotify.next("time", null)
        spotify.always.clear()
        signIn.signIn("newer")
        account.library()
        assertEquals(SpotifyWebPlayer.code(SpotifyWebPlayer.SECRET, NOW / 1000), spotify.last("token").url.queryParameter("totp"))
    }

    @Test
    fun aRedirectIsNotFollowed() = runBlocking<Unit> {
        spotify.always["token"] = Reply(302, "", "Location" to "https://elsewhere.example/")
        assertFalse(account.direct.followRedirects)
        assertFalse(account.direct.followSslRedirects)
        assertEquals(ImportProblem.SpotifyRefused, problem { account.library() })
        assertEquals(COOKIE, vault.spotify)
        assertEquals("token", spotify.asked.last().first)
        assertNothingLeaked()
    }

    @Test
    fun aSignInThatRanOutIsSentRoundAgainAndForgotten() = runBlocking<Unit> {
        val where = "/api/token?reason=init&totpVer=61&_authfailed=1"
        val replies = listOf(
            Reply(302, "", "Location" to where, "Set-Cookie" to "sp_dc=; path=/; Max-Age=0"),
            Reply(302, "", "Location" to "https://open.spotify.com/api/token?_authfailed=1&reason=init"),
            Reply(302, "Redirecting to $where.", "Location" to "/api/token"),
            Reply(302, "Redirecting to $where."),
        )
        for ((n, reply) in replies.withIndex()) {
            signIn.signIn(COOKIE)
            spotify.asked.clear()
            spotify.always["token"] = reply
            val e = assertFailsWith<ImportError> { anAccount().library() }
            assertEquals(ImportProblem.SpotifySignedOut, e.problem, "$n")
            assertNull(e.code)
            assertNull(vault.spotify, "$n")
            assertEquals(SpotifySignIn.State.SignedOut, signIn.state.value)
            assertEquals(listOf("home", "time", "token"), spotify.asked.map { it.first }, "$n")
            assertNothingLeaked()
            // The same when a new pass is wanted half way.
            signIn.signIn(COOKIE)
            spotify.asked.clear()
            spotify.always.clear()
            spotify.next("token", Reply(200, """{"accessToken":"made-up-pass","isAnonymous":false}"""), reply)
            spotify.next("fetchPlaylist", Reply(200, songs(400, List(343) { track("Song $it") })), Reply(401))
            assertEquals(ImportProblem.SpotifySignedOut, problem { anAccount().songs(road) }, "$n")
            assertNull(vault.spotify, "$n")
            assertEquals(listOf("home", "time", "token", "client", "fetchPlaylist", "fetchPlaylist", "time", "token"), spotify.asked.map { it.first }, "$n")
            assertNothingLeaked()
        }
    }

    @Test
    fun anyOtherWayRoundIsNoSignOut() = runBlocking<Unit> {
        for (where in listOf("/api/token", "/api/token?_authfailed=10", "/api/token?_authfailed=1.5", "/api/token?a=b&x_authfailed=1", "/api/token?_authfailed=0", "/api/token?_authfailed=", "/_authfailed=1")) {
            spotify.asked.clear()
            spotify.always["token"] = Reply(302, "Redirecting to $where.", "Location" to where)
            val e = assertFailsWith<ImportError> { anAccount().library() }
            assertEquals(ImportProblem.SpotifyRefused, e.problem, where)
            assertEquals("token 302", e.code, where)
            assertEquals(COOKIE, vault.spotify, where)
            assertEquals(SpotifySignIn.State.SignedIn, signIn.state.value)
            assertEquals("token", spotify.asked.last().first)
        }
        // Said by an answer that sends nobody anywhere, it means nothing.
        spotify.always["token"] = Reply(403, "/api/token?_authfailed=1")
        assertEquals(ImportProblem.SpotifyRefused, problem { anAccount().library() })
        assertEquals(COOKIE, vault.spotify)
    }

    // ------------------------------------------------------------------ busy, or no connection

    @Test
    fun aWaitSpotifyAsksForIsKept() = runBlocking<Unit> {
        spotify.next("libraryV3", Reply(429, "", "Retry-After" to "7"), Reply(503))
        assertEquals(1, account.library().lists.size)
        assertEquals(3, spotify.count("libraryV3"))
        assertEquals(listOf(7_000L, 2_000L), waits.filter { it != 250L })
    }

    @Test
    fun aLongWaitIsNotSatOut() = runBlocking<Unit> {
        spotify.always["libraryV3"] = Reply(429, "", "Retry-After" to "3600")
        assertEquals(ImportProblem.SpotifyRefused, problem { account.library() })
        assertEquals(1, spotify.count("libraryV3"))
        assertTrue(waits.all { it == 250L })
        spotify.always["libraryV3"] = Reply(429)
        assertEquals(ImportProblem.SpotifyRefused, problem { account.library() })
        assertEquals(4, spotify.count("libraryV3"))
        assertEquals(COOKIE, vault.spotify)
    }

    @Test
    fun noAnswerIsNotSignedOut() = runBlocking<Unit> {
        for (kind in listOf("home", "token", "client", "libraryV3")) {
            spotify.always[kind] = Reply(502)
            assertEquals(ImportProblem.Offline, problem { account.library() }, kind)
            spotify.always.clear()
            spotify.next(kind, null, null, null)
            assertEquals(ImportProblem.Offline, problem { account.library() }, kind)
        }
        assertEquals(COOKIE, vault.spotify)
        assertEquals(1, account.library().lists.size)
    }

    // ------------------------------------------------------------------ passes and hashes that ran out

    @Test
    fun aPassTurnedDownIsReplacedOnce() = runBlocking<Unit> {
        val nobody = """{"data":{"me":null},"errors":[{"message":"Exception while fetching data (/me) : User is not authorized"}]}"""
        spotify.next("libraryV3", Reply(401))
        assertEquals(1, account.library().lists.size)
        assertEquals(2, spotify.count("token"))
        assertEquals(1, spotify.count("home"))
        assertEquals("Bearer made-up-pass-2", spotify.last("libraryV3").header("Authorization"))
        spotify.next("libraryV3", Reply(200, nobody))
        assertEquals(1, account.library().lists.size)
        assertEquals(3, spotify.count("token"))
        for (reply in listOf(Reply(401), Reply(200, nobody))) {
            spotify.always["libraryV3"] = reply
            val before = spotify.count("token")
            assertEquals(ImportProblem.SpotifySignedOut, problem { account.library() })
            assertTrue(spotify.count("token") <= before + 2)
        }
        spotify.always["libraryV3"] = Reply(200, """{"data":{"me":null}}""")
        assertEquals(ImportProblem.SpotifyRefused, problem { account.library() })
        assertNothingLeaked()
    }

    @Test
    fun aPassIsReplacedBeforeItRunsOut() = runBlocking<Unit> {
        account.library()
        account.library()
        assertEquals(1, spotify.count("token"))
        clock += 3_560_000
        account.library()
        assertEquals(2, spotify.count("token"))
        // Somebody else's sign-in never goes with it.
        signIn.signIn("newer")
        account.library()
        assertEquals(3, spotify.count("token"))
        assertEquals("sp_t=made-up-device; sp_dc=newer", spotify.last("token").header("Cookie"))
    }

    @Test
    fun aNewHashComesFromTheScript() = runBlocking<Unit> {
        val hash = "0123456789abcdef".repeat(4)
        fun sentHash() = FakeSpotify.sent(spotify.last("libraryV3"))["extensions"]["persistedQuery"]["sha256Hash"].str
        spotify.script = """let a=new l("libraryV3","query","$hash",null),b=new l("fetchPlaylist","mutation","$hash",null)"""
        spotify.next("libraryV3", Reply(412, "\"Invalid query hash\""))
        assertEquals(1, account.library().lists.size)
        assertEquals(hash, sentHash())
        account.library()
        assertEquals(hash, sentHash())
        assertEquals(1, spotify.count("script"))
        // Not in the script, which was read already.
        spotify.always["fetchPlaylist"] = Reply(412)
        assertEquals(ImportProblem.SpotifyRefused, problem { account.songs(road) })
        assertEquals(1, spotify.count("script"))
        assertEquals(COOKIE, vault.spotify)
        assertNothingLeaked()
    }

    @Test
    fun aHashSpotifyDoesNotKnowIsReplacedWhateverTheStatus() = runBlocking<Unit> {
        val hash = "0123456789abcdef".repeat(4)
        val unknown = """"errors":[{"message":"PersistedQueryNotFound","extensions":{"code":"PERSISTED_QUERY_NOT_FOUND"}}]"""
        spotify.script = """new l("libraryV3","query","$hash",null)"""
        for (reply in listOf(Reply(200, "{$unknown}"), Reply(200, """{"data":null,$unknown}"""), Reply(200, """{"data":{"me":null},$unknown}"""), Reply(400, "{$unknown}"))) {
            spotify.asked.clear()
            spotify.next("libraryV3", reply)
            assertEquals(1, anAccount().library().lists.size)
            assertEquals(listOf("home", "time", "token", "client", "libraryV3", "script", "libraryV3", "profileAttributes"), spotify.asked.map { it.first })
            assertEquals(hash, FakeSpotify.sent(spotify.last("libraryV3"))["extensions"]["persistedQuery"]["sha256Hash"].str)
        }
    }

    // ------------------------------------------------------------------ what a refusal is called

    private fun errors(message: String, code: String = "") = """"errors":[{"message":"$message $MARK","extensions":{"code":"$code"}}]"""

    // Every way to be turned down when somebody waits for the answer.
    private fun refusals(): List<Refusal> {
        val busy = Reply(429, MARK, "Retry-After" to "3600")
        val noScript = Reply(200, FakeSpotify.HOME.replace(SCRIPT, "/none.js"), "Set-Cookie" to "sp_t=made-up-device; path=/")
        val oldHash = "{${errors("PersistedQueryNotFound")}}"
        val hashes = listOf("libraryV3", "fetchLibraryTracks", "fetchPlaylist").joinToString { """new l("$it","query","${"0123456789abcdef".repeat(4)}",null)""" }
        val all = arrayListOf(
            Refusal("page 403", { always["home"] = Reply(403, MARK) }),
            Refusal("page 429", { always["home"] = Reply(429, MARK) }),
            Refusal("page 429 wait 3600", { always["home"] = busy }),
            Refusal("page config", { always["home"] = Reply(200, "<html> $MARK") }),
            Refusal("token 403", { always["token"] = Reply(403, MARK) }),
            Refusal("token 302", { always["token"] = Reply(302, MARK, "Location" to "https://elsewhere.example/$MARK") }),
            Refusal("token 429", { always["token"] = Reply(429, MARK) }),
            Refusal("token text", { always["token"] = Reply(200, "<html> $MARK") }),
            Refusal("token whose", { always["token"] = Reply(200, """{"accessToken":"made-up-visitor"}""") }),
            Refusal("token pass", { always["token"] = Reply(200, """{"isAnonymous":false}""") }),
            Refusal("token 400 no script", { always["home"] = noScript; always["token"] = Reply(400, MARK) }),
            Refusal("token 400 script 404", { always["script"] = Reply(404, MARK); always["token"] = Reply(400, MARK) }),
            Refusal("token 400 no secret", { always["token"] = Reply(400, MARK) }),
            Refusal("token 400 v62", { script = """[{secret:"made up for a test",version:62}]"""; always["token"] = Reply(400, MARK) }),
            Refusal("token 400 again", {
                // The script was read for a hash, and then the pass was turned down.
                script = hashes
                next("libraryV3", Reply(412), Reply(401))
                next("token", Reply(200, """{"accessToken":"made-up-pass","isAnonymous":false}"""), Reply(400, MARK))
            }),
            Refusal("client 400", { always["client"] = Reply(400, MARK) }),
            Refusal("client 429", { always["client"] = Reply(429, MARK) }),
            Refusal("client pass", { always["client"] = Reply(200, """{"response_type":"$MARK"}""") }),
            Refusal("client challenge", { always["client"] = Reply(200, """{"response_type":"RESPONSE_CHALLENGES_RESPONSE","challenges":{"state":"$MARK"}}""") }),
            Refusal("library 429 wait 86400", { always["libraryV3"] = Reply(429, MARK, "Retry-After" to "99999999999") }),
            Refusal("library 503 wait 3600", { always["libraryV3"] = Reply(503, MARK, "Retry-After" to "3600") }),
            Refusal("library size", { always["libraryV3"] = Reply(200, " ".repeat(8 * 1024 * 1024 + 1)) }),
            Refusal("library count filter", { always["libraryV3"] = Reply(200, """{"data":{"me":{"libraryV3":{"__typename":"LibraryInvalidFilterIdError","message":"$MARK"}}}}""") }),
            Refusal("library count order", { always["libraryV3"] = Reply(200, """{"data":{"me":{"libraryV3":{"__typename":"LibraryInvalidSortOrderIdError"}}}}""") }),
            Refusal("library count gone", { always["libraryV3"] = Reply(200, """{"data":{"me":{"libraryV3":{"__typename":"NotFound"}}}}""") }),
            Refusal("library count null", { always["libraryV3"] = Reply(200, """{"data":{"me":{}}}""") }),
            Refusal("library count null error", { always["libraryV3"] = Reply(200, """{"data":{"me":{"libraryV3":null}},${errors("x")}}""") }),
            Refusal("liked count null", { always["fetchLibraryTracks"] = Reply(200, """{"data":{"me":{"library":null}}}""") }, { songs(SpotifyList(SpotifyList.LIKED, "Liked Songs")) }),
            Refusal("playlist data", { always["fetchPlaylist"] = Reply(200, """{"data":null}""") }, { songs(road) }),
            Refusal("playlist data fetching", { always["fetchPlaylist"] = Reply(200, """{"data":null,${errors("Exception while fetching data (/playlistV2)")}}""") }, { songs(road) }),
            Refusal("playlist cut", { next("fetchPlaylist", Reply(200, songs(400, List(343) { track("Song $it") })), Reply(404, MARK)) }, { songs(road) }),
        )
        val liked = SpotifyList(SpotifyList.LIKED, "Liked Songs")
        // Each question, how it is asked, and an answer to it without the songs or the rows.
        for ((step, kind, ask, empty) in listOf<Question>(
            Question("library", "libraryV3", { library() }, """"data":{"me":{"libraryV3":{"__typename":"$MARK"}}}"""),
            Question("liked", "fetchLibraryTracks", { songs(liked) }, """"data":{"me":{"library":{"tracks":{}}}}"""),
            Question("playlist", "fetchPlaylist", { songs(road) }, """"data":{"playlistV2":{"__typename":"Playlist","content":{}}}"""),
        )) {
            fun add(reason: String, reply: Reply, setUp: FakeSpotify.() -> Unit = {}) {
                all += Refusal("$step $reason", { always[kind] = reply; setUp() }, ask)
            }
            add("403", Reply(403, "{${errors("Forbidden")}}"))
            add("400", Reply(400, MARK))
            add("400 variable", Reply(400, "{${errors("x", "VALIDATION_INVALID_TYPE_VARIABLE")}}"))
            add("400 error", Reply(400, "{${errors("x")}}"))
            add("429", Reply(429, MARK))
            add("429 wait 3600", busy)
            for ((code, body) in listOf(412 to MARK, 400 to oldHash, 200 to oldHash)) {
                add("$code no script", Reply(code, body)) { always["home"] = noScript }
                add("$code script 404", Reply(code, body)) { always["script"] = Reply(404, MARK) }
                add("$code script 429 wait 3600", Reply(code, body)) { always["script"] = busy }
                add("$code no hash", Reply(code, body))
                add("$code again", Reply(code, body)) { script = hashes }
            }
            add("text", Reply(200, "<html> $MARK"))
            add("count", Reply(200, "{$empty}"))
            add("count internal", Reply(200, "{$empty,${errors("Internal server error")}}"))
            if (step != "playlist") {
                add("nobody", Reply(200, """{"data":{"me":null}}"""))
                add("nobody timeout", Reply(200, """{"data":{"me":null},${errors("Timed out")}}"""))
            }
        }
        return all
    }

    // One of the web player's questions, by its step in a code and its name.
    private data class Question(val step: String, val kind: String, val ask: suspend SpotifyAccount.() -> Unit, val empty: String)

    @Test
    fun aRefusalSaysWhereAndHow() = runBlocking<Unit> {
        val refusals = refusals()
        // None can be taken for another.
        assertEquals(refusals.size, refusals.map { it.code }.toSet().size)
        for (r in refusals) {
            spotify.once.clear()
            spotify.always.clear()
            spotify.script = ""
            r.setUp(spotify)
            val account = anAccount()
            val e = assertFailsWith<ImportError>(r.code) { r.ask(account) }
            assertEquals(ImportProblem.SpotifyRefused, e.problem, r.code)
            assertEquals(r.code, e.code)
            assertEquals("SpotifyRefused ${r.code}", e.message)
            assertNull(e.cause)
        }
        assertEquals(COOKIE, vault.spotify)
        assertNothingLeaked()
    }

    @Test
    fun aCodeHasNothingOfAnAnswerInIt() = runBlocking<Unit> {
        for (r in refusals()) {
            spotify.once.clear()
            spotify.always.clear()
            spotify.script = ""
            r.setUp(spotify)
            val account = anAccount()
            val code = assertNotNull(assertFailsWith<ImportError>(r.code) { r.ask(account) }.code)
            assertTrue(Regex("[a-z0-9 ]{1,40}").matches(code), code)
            for (secret in listOf(COOKIE, "made-up", "device", "ann", "road", "song", MARK)) assertFalse(secret in code, code)
        }
    }

    @Test
    fun oneWordForWhatAnAnswerSaysIsWrong() {
        fun word(vararg errors: String) = SpotifyWebPlayer.trouble(TrackJson.read("""{"errors":[${errors.joinToString()}]}"""))
        fun said(message: String, code: String = "") = word("""{"message":"$message","extensions":{"code":"$code"}}""")
        assertNull(SpotifyWebPlayer.trouble(null))
        assertNull(SpotifyWebPlayer.trouble(TrackJson.read("""{"data":{"me":null}}""")))
        assertNull(word())
        assertEquals("hash", said("PersistedQueryNotFound"))
        assertEquals("hash", said("x", "PERSISTED_QUERY_NOT_FOUND"))
        assertEquals("variable", said("x", "VALIDATION_ERROR"))
        assertEquals("variable", said("Query has a missing variable"))
        assertEquals("internal", said("x", "INTERNAL_SERVER_ERROR"))
        assertEquals("timeout", said("Request timeout"))
        assertEquals("timeout", said("The request timed out"))
        assertEquals("denied", said("x", "FORBIDDEN"))
        assertEquals("denied", said("Access denied"))
        assertEquals("denied", said("Exception while fetching data (/me) : User is not authorized"))
        assertEquals("fetching", said("Exception while fetching data (/me)"))
        assertEquals("error", said(MARK, MARK))
        assertEquals("error", word("null"))
        assertEquals("error", word("""{"message":7}"""))
        // Whichever of them it is in.
        assertEquals("hash", word("""{"message":"internal"}""", """{"message":"PersistedQueryNotFound"}"""))
    }

    @Test
    fun aSideQuestionTurnedDownDoesNotStopTheList() = runBlocking<Unit> {
        spotify.answers["libraryV3"] = { library(1, playlist("road")) }
        spotify.answers["fetchLibraryTracks"] = { """{"data":{"me":{"library":{"tracks":{"totalCount":7,"items":[]}}}}}""" }
        val replies = listOf(
            Reply(403), Reply(412), Reply(429), Reply(429, "", "Retry-After" to "3600"), Reply(200, "<html>"),
            Reply(200, "{${errors("Internal server error")}}"), Reply(200, """{"data":{"me":null},${errors("x")}}"""), Reply(200, """{"data":{"me":{}},${errors("x")}}"""),
            Reply(200, "{${errors("PersistedQueryNotFound")}}"), Reply(400, "{${errors("PersistedQueryNotFound")}}"),
        )
        for ((n, reply) in replies.withIndex()) {
            spotify.always.clear()
            spotify.always["fetchLibraryTracks"] = reply
            val uncounted = anAccount().library()
            assertEquals(listOf("road"), uncounted.lists.map { it.id }, "$n")
            assertEquals("Ann", uncounted.name, "$n")
            spotify.always["profileAttributes"] = reply
            val bare = anAccount().library()
            assertEquals(listOf("road"), bare.lists.map { it.id }, "$n")
            assertNull(bare.name, "$n")
            spotify.always.remove("fetchLibraryTracks")
            assertEquals(listOf("liked", "road"), anAccount().library().lists.map { it.id }, "$n")
        }
        assertEquals(COOKIE, vault.spotify)
    }

    @Test
    fun signedOutOrOfflineThereIsNoCode() = runBlocking<Unit> {
        suspend fun failed(problem: ImportProblem) {
            val e = assertFailsWith<ImportError> { anAccount().library() }
            assertEquals(problem, e.problem)
            assertNull(e.code)
            assertEquals(problem.name, e.message)
        }
        for (kind in listOf("home", "token", "client", "libraryV3")) {
            spotify.always.clear()
            spotify.always[kind] = Reply(502)
            failed(ImportProblem.Offline)
        }
        spotify.always.clear()
        spotify.always["libraryV3"] = Reply(401)
        failed(ImportProblem.SpotifySignedOut)
        spotify.always["token"] = Reply(401)
        failed(ImportProblem.SpotifySignedOut)
        // Nobody is signed in any more.
        failed(ImportProblem.SpotifySignedOut)
    }

    @Test
    fun nothingSecretIsSaid() = runBlocking<Unit> {
        account.library()
        val said = arrayListOf(account.toString(), signIn.toString())
        for ((kind, reply) in listOf("libraryV3" to Reply(401), "token" to Reply(400), "token" to Reply(401), "token" to null)) {
            signIn.signIn(COOKIE)
            // A pass that has to be asked for.
            clock += 7_200_000
            spotify.once.clear()
            spotify.always.clear()
            if (reply != null) spotify.always[kind] = reply else spotify.next(kind, null, null, null)
            var e: Throwable? = assertFailsWith<ImportError> { account.library() }
            while (e != null) {
                said += e.toString()
                e = e.cause
            }
        }
        for (s in said) assertFalse(COOKIE in s || "made-up-pass" in s || "made-up-client-pass" in s, s)
    }
}
