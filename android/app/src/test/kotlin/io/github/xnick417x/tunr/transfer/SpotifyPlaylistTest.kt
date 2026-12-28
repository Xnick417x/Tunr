package io.github.xnick417x.tunr.transfer

import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.str
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Test
import io.github.xnick417x.tunr.sources.assertEquals
import io.github.xnick417x.tunr.sources.assertFalse
import io.github.xnick417x.tunr.sources.assertNotNull
import io.github.xnick417x.tunr.sources.assertNull
import io.github.xnick417x.tunr.sources.assertTrue

class SpotifyPlaylistTest {
    private val id = "37i9dQZF1DXcBWIGoYBM5M"

    @Test
    fun linksPeopleHave() {
        for (l in listOf(
            "https://open.spotify.com/playlist/$id?si=abc", "open.spotify.com/intl-de/playlist/$id", "spotify:playlist:$id",
            "Listen to this: https://open.spotify.com/playlist/$id", "https://open.spotify.com/user/ann/playlist/$id",
        )) assertEquals(id, SpotifyPlaylist.idIn(l), l)
        assertNull(SpotifyPlaylist.idIn("https://open.spotify.com/album/$id"))
        assertTrue(SpotifyPlaylist.isLink("https://spotify.link/AbC123"))
        assertFalse(SpotifyPlaylist.isLink("https://music.youtube.com/playlist?list=PL1"))
    }

    @Test
    fun thePageForOtherSites() {
        val html = """<html><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":{"name":"Hits",
            "trackList":[{"title":"One","subtitle":"Ann,\u00a0Bo","duration":200400,"entityType":"track"},{"title":"Talk","subtitle":"Cy","duration":1,"entityType":"episode"}]}},
            "settings":{"session":{"accessToken":"pass"}}}}}}</script></html>"""
        val p = assertNotNull(SpotifyPlaylist.page(html))
        assertEquals("Hits", p.name)
        assertEquals("pass", p.pass)
        assertEquals(listOf(WantedSong("One", listOf("Ann", "Bo"), duration = 200)), p.songs)
        assertEquals(1, p.others)
        assertEquals(0, p.skipped)
        assertNull(SpotifyPlaylist.page("""<script id="__NEXT_DATA__">{"props":{"pageProps":{"status":404}}}</script>"""))
        assertNull(SpotifyPlaylist.page("<html></html>"))
    }

    @Test
    fun aPageOfTheWholePlaylist() {
        val v = TrackJson.read(
            """{"data":{"playlistV2":{"content":{"totalCount":150,"items":[
            {"itemV2":{"data":{"__typename":"Track","name":"One","artists":{"items":[{"profile":{"name":"Ann"}},{"profile":{"name":"Bo"}}]},
            "albumOfTrack":{"name":"Disc"},"trackDuration":{"totalMilliseconds":215600}}}},
            {"itemV2":{"data":{"__typename":"LocalTrack","name":"Mine"}}},{"itemV2":{"data":{"__typename":"NotFound"}}}]}}}}""",
        )
        val p = assertNotNull(SpotifyPlaylist.part(v))
        assertEquals(150, p.total)
        assertEquals(3, p.rows)
        assertEquals(listOf(WantedSong("One", listOf("Ann", "Bo"), "Disc", 216)), p.songs)
        assertEquals(1, p.others)
        assertEquals(1, p.skipped)
        assertNull(SpotifyPlaylist.part(TrackJson.read("""{"errors":[{"message":"PersistedQueryNotFound"}]}""")))
    }

    @Test
    fun aLinkIsReadWithoutASignIn() = runBlocking<Unit> {
        val asked = ArrayList<Request>()
        val page = """<script id="__NEXT_DATA__">{"props":{"pageProps":{"state":{"data":{"entity":{"name":"Hits","trackList":[{"title":"One"}]}},"settings":{"session":{"accessToken":"pass"}}}}}}</script>"""
        val songs = """{"data":{"playlistV2":{"content":{"totalCount":4,"items":[{"itemV2":{"data":{"__typename":"Track","name":"One"}}},
            {"itemV2":{"__typename":"EpisodeOrChapterResponseWrapper","data":{"__typename":"Episode","name":"Talk"}}},{"itemV2":{"data":{"__typename":"LocalTrack","name":"Mine"}}},null]}}}}"""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            asked += r
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("x").body((if (r.method == "GET") page else songs).toResponseBody()).build()
        }.build()
        assertEquals(ReadLists(listOf(WantedList("Hits", listOf(WantedSong("One")))), skipped = 1, others = 2), SpotifyPlaylist(http).read("https://open.spotify.com/playlist/$id"))
        assertEquals(listOf("/embed/playlist/$id", "/pathfinder/v2/query"), asked.map { it.url.encodedPath })
        assertTrue(asked.all { it.header("Cookie") == null })
        val sent = TrackJson.read(Buffer().also { asked.last().body!!.writeTo(it) }.readUtf8())
        assertEquals("fetchPlaylistContents", sent["operationName"].str)
        assertEquals("e4b2953f160e58e38ac025d79b5a9b3aceee5c4c716598e9830bfceb69faff5f", sent["extensions"]["persistedQuery"]["sha256Hash"].str)
    }
}
