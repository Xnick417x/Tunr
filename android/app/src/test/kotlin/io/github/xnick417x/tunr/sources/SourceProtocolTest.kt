package io.github.xnick417x.tunr.sources

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Track
import org.junit.Test

// What sources answer, however they write it.
class SourceProtocolTest {
    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    private fun manifest(s: String): Manifest = parseManifest(json(s))

    private fun refusedManifest(s: String): AddError = assertFailsWith<AddFailed>(s) { manifest(s) }.why

    private fun stream(s: String, fromLocal: Boolean = false): SourceAudio? = parseStream(json(s), fromLocal)

    @Test fun numbersAndFlagsAreReadLeniently() {
        val v = json("""{"a":44100,"b":"44100","c":" 16 ","d":0,"e":"","f":"x","g":320.0,"h":-1,"i":null,"j":true,"k":"16d","l":1e400}""")
        assertEquals(listOf(44100L, 44100L, 16L, 320L), listOf("a", "b", "c", "g").map { num(v, it) })
        for (key in listOf("d", "e", "f", "h", "i", "j", "k", "l", "none")) assertNull(num(v, key), key)
        fun yes(s: String) = flag(json("""{"v":$s}""")["v"])
        for (s in listOf("true", "1", "\"1\"", "\"TRUE\"", "\"yes\"")) assertEquals(true, yes(s), s)
        for (s in listOf("false", "0", "\"0\"", "\"false\"", "\"\"")) assertEquals(false, yes(s), s)
        for (s in listOf("\"maybe\"", "null", "{}", "[]")) assertNull(yes(s), s)
    }

    @Test fun manifestsAreReadLeniently() {
        assertEquals(Manifest("mock", "Mock", true, listOf("quality" to "lossless"), true), manifest(MANIFEST))
        // Resources as objects, downloads refused in words, an id that isn't safe as it is.
        assertEquals(Manifest("my_add_on_", "my_add_on_", false, emptyList(), false), manifest("""{"id":"my add/on?","resources":[{"name":"Search"}],"allowDownloads":"false","extra":[1,2]}"""))
        assertTrue(manifest("""{"id":7}""").allowDownloads)
        assertTrue(manifest("""{"id":7,"allowDownloads":null}""").allowDownloads)
        assertFalse(manifest("""{"id":"a","allowDownloads":0}""").allowDownloads)
        assertFalse(manifest("""{"id":"a","allowDownloads":"perhaps"}""").allowDownloads)
        assertEquals(AddError.NotASource, refusedManifest("""{"id":"  ","resources":["search"]}"""))
        assertEquals(AddError.NotASource, refusedManifest("""{"name":"No id"}"""))
        assertEquals(AddError.NotASource, refusedManifest("""[1,2]"""))
        assertEquals(AddError.NoSearch, refusedManifest("""{"id":"a","resources":["stream","lyrics"]}"""))
        // A name is shown as plain text: nothing in it turns the row around, or goes on forever.
        assertEquals("My server", manifest("""{"id":"a","name":" My\u202e \u2066server\u0007\n\u200f "}""").name)
        assertEquals(60, manifest("""{"id":"a","name":"${"x".repeat(500)}"}""").name.length)
        assertEquals(60, manifest("""{"id":"a","name":"${"\ud83c\udfb5".repeat(500)}"}""").name.let { it.codePointCount(0, it.length) })
        assertEquals("_".repeat(64), manifest("""{"id":"${"\ud83c\udfb5".repeat(500)}"}""").id)
        // Its settings go along, but not in place of what's asked.
        val m = manifest("""{"id":"a","settings":[{"key":"q","default":"x"},{"key":"artist","default":"x"},{"key":"region","default":1},{"key":"none"},{"key":"Quality","default":"high","options":[]}]}""")
        assertEquals(listOf("region" to "1", "Quality" to "high"), m.along())
        assertEquals(listOf("quality" to "LOSSLESS"), manifest("""{"id":"a"}""").along())
        assertEquals(16, manifest("""{"id":"a","settings":[${(1..40).joinToString(",") { """{"key":"k$it","default":"v"}""" }}]}""").settings.size)
    }

    @Test fun streamAnswersAreReadLeniently() {
        val a = assertNotNull(stream("""{"url":"https://example.com/a","format":"FLAC","sampleRate":"96000","bitDepth":"24","bitrate":"0","expiresAt":"1900000000","encrypted":"false","new":{}}"""))
        assertEquals(SourceAudio("https://example.com/a", false, "flac", "flac", 96000, 24, null, 1_900_000_000_000), a)
        assertEquals(a.expires, stream("""{"url":"https://example.com/a","expiresAt":1900000000000}""")?.expires)
        assertNull(stream("""{"url":"https://example.com/a","expiresAt":0}""")?.expires)
    }

    @Test fun aDashManifestIsToldFromAFileAndFromOtherManifests() {
        fun dash(manifest: String) = stream("""{"url":"https://example.com/a.mpd","manifest":"$manifest"}""")?.dash
        for (said in listOf("dash", "DASH", "mpd", "application/dash+xml", "Application/DASH+XML")) assertEquals(true, dash(said), said)
        for (said in listOf("none", "None", "")) assertEquals(false, dash(said), said)
        for (said in listOf("hls", "application/vnd.apple.mpegurl", "dash-ish", "bts", "true")) assertNull(dash(said), said)
        for (refused in listOf(
            """{"url":"https://example.com/a.mpd","manifest":"dash","encrypted":true}""", """{"url":"https://example.com/a.mpd","manifest":"dash","error":"gone"}""",
            """{"url":"http://127.0.0.1/a.mpd","manifest":"dash"}""", """{"manifest":"dash"}""",
        )) assertNull(stream(refused), refused)
    }

    @Test fun audioThatCantBePlayedAsAFileIsRefused() {
        assertNotNull(stream("""{"url":"https://example.com/a"}"""))
        assertNotNull(stream("""{"url":"https://example.com/a","encrypted":0,"manifest":"NONE","error":""}"""))
        for (refused in listOf(
            """{"url":"https://example.com/a","encrypted":true}""",
            """{"url":"https://example.com/a","encrypted":1}""",
            """{"url":"https://example.com/a","encrypted":"yes"}""",
            """{"url":"https://example.com/a","encrypted":"widevine"}""",
            """{"url":"https://example.com/a","encrypted":{}}""",
            """{"url":"https://example.com/a.m3u8","manifest":"hls"}""",
            """{"url":"https://example.com/a","error":"not available"}""",
            """{"url":"","codec":"flac"}""",
            """{"codec":"flac"}""",
            """{"url":"/relative/a.flac"}""",
            """{"url":"http://example.com/a.flac"}""",
            """{"url":"http://127.0.0.1:9/a.flac"}""",
            """{"url":"http://192.168.1.5/a.flac"}""",
            """{"url":"file:///C:/a.flac"}""",
        )) assertNull(stream(refused), refused)
        // A local source may give a local address, but still no link-local one.
        assertNotNull(stream("""{"url":"http://127.0.0.1:9/a.flac"}""", fromLocal = true))
        assertNull(stream("""{"url":"http://169.254.1.1/a.flac"}""", fromLocal = true))
    }

    @Test fun theClosestOfASearchsTracksIsTaken() {
        val want = SourceSong("Blue Monday", listOf("New Order"), 447)
        val v = json(
            """{"tracks":[
                {"id":"live","title":"Blue Monday (Live)","artist":"New Order","duration":447},
                {"id":"near","title":"Blue Monday","artist":"New Order","duration":450},
                {"id":7,"title":"Blue Monday","artist":"New Order","duration":447,"streamURL":"https://example.com/7","format":"flac"},
                {"title":"Blue Monday","artist":"New Order","duration":447}
            ]}""",
        )
        val tally = Tally()
        val hits = parseSearch(v, want, tally)
        assertEquals(Hit("7", "https://example.com/7", "flac", 447), hits[0])
        assertEquals(listOf("7", "near"), hits.map { it.id })
        assertEquals(listOf(4, 1, 1, 0, 0), listOf(tally.seen.size, tally.blank, tally.title, tally.artist, tally.length))
    }

    // Why a search gave nothing is told apart in the log.
    @Test fun theLogSaysWhyNothingMatched() {
        val want = SourceSong("Blue Monday", listOf("New Order"), 447)
        fun said(vararg answers: String) = Tally().also { t -> answers.forEach { assertTrue(parseSearch(json(it), want, t).isEmpty()) } }.toString()
        assertEquals("no tracks came back", said("""{"tracks":[]}"""))
        assertEquals("its answer has no list of tracks", said("""{"tracks":"none"}"""))
        assertEquals("its answer has no list of tracks", said("""{"results":[]}"""))
        val others = """{"tracks":[
            {"id":"1","title":"True Faith","artist":"New Order","duration":447},
            {"id":"2","title":"Blue Monday (Live)","artist":"New Order","duration":447},
            {"id":"3","title":"Blue Monday","artist":"Orgy","duration":447},
            {"id":"4","title":"Blue Monday","artist":"New Order","duration":30},
            {"title":"Blue Monday","artist":"New Order","duration":447}
        ]}"""
        assertEquals("5 tracks came back: 2 of another title or version, 1 by another artist, 1 of another length, 1 without an id or a title", said(others))
        // What both of a song's searches gave counts once, and one list of two is a list.
        assertEquals(said(others), said(others, others, """{"results":[]}"""))
    }

    @Test fun lengthsAndArtistsAreReadHoweverTheyreWritten() {
        fun secs(written: String) = seconds(json("""{"duration":$written}"""), "duration")
        for (written in listOf("\"7:28.5\"", "\"0:07:28.25\"", "448", "448.2", "\"448\"", "448000", "\"448000\"", "\"7:28\"", "\"07:28\"", "\"0:07:28\"")) assertEquals(448, secs(written), written)
        assertEquals(3723, secs("\"1:02:03\""))
        assertEquals(10800, secs("10800"), "three hours, not ten seconds")
        for (written in listOf("0", "\"0:00\"", "\"x:10\"", "\"1:2:3:4\"", "\"3:75\"", "\"1:75:00\"", "\"3:45.x\"", "\"3.5:45\"", "\"-3:45\"", "\":\"", "\"99999999:99999999\"", "null", "[]")) assertNull(secs(written), written)
        fun by(written: String) = artistLine(json(written))
        assertEquals("New Order", by("""{"artist":"New Order"}"""))
        assertEquals("New Order", by("""{"artist":{"id":1,"name":"New Order"}}"""))
        assertEquals("Queen, David Bowie", by("""{"artist":["Queen","David Bowie"]}"""))
        assertEquals("Queen, David Bowie", by("""{"artists":[{"name":"Queen"},{"name":"David Bowie"}]}"""))
        assertEquals("New Order", by("""{"artist":"","artists":["New Order"]}"""))
        assertEquals("", by("""{"title":"Blue Monday"}"""))
        // And the song is found by them.
        val v = json("""{"tracks":[{"id":"1","title":"Under Pressure","artists":[{"name":"Queen"},{"name":"David Bowie"}],"duration":248000}]}""")
        assertEquals(1, parseSearch(v, SourceSong("Under Pressure", listOf("Queen", "David Bowie"), 248), Tally()).size)
    }

    @Test fun onlyJsonOfAReasonableShapeIsAnAnswer() {
        assertNotNull(parseAnswer("""{"tracks":[]}"""))
        assertNotNull(parseAnswer("""{"a":"[[[[ \" {{{{"}"""))
        for (not in listOf("", "<html><body>Hello</body></html>", "hello", "12", "{\"a\":", "[".repeat(1_000_000), "{\"tracks\":" + "[".repeat(500) + "]".repeat(500) + "}")) assertNull(parseAnswer(not), not.take(20))
    }

    @Test fun onlyOrdinarySongsAreAskedOfSources() {
        val plain = Track("v", " Blue Monday ", listOf(Link("New Order", "UC1"), Link("")), Link("Substance", "MPREb_1"), 447)
        assertEquals(SourceSong("Blue Monday", listOf("New Order"), 447), plain.asSourceSong())
        // A length not known yet is none, not zero.
        assertNull(assertNotNull(plain.copy(duration = 0).asSourceSong()).duration)
        assertNull(assertNotNull(plain.copy(duration = null).asSourceSong()).duration)
        // A music video, any other video.
        assertNull(plain.copy(musicVideo = true).asSourceSong())
        assertNull(plain.copy(video = true).asSourceSong())
        // A podcast episode: its show stands where the artist does.
        assertNull(plain.copy(artists = listOf(Link("Radiolab", "MPSPPL1")), album = null).asSourceSong())
        // The user's own uploads, by the artist's page or the album's.
        assertNull(plain.copy(artists = listOf(Link("Coldplay", "FEmusic_library_privately_owned_artist_detaila_po_C1"))).asSourceSong())
        assertNull(plain.copy(album = Link("Ghost Stories", "FEmusic_library_privately_owned_release_detailb_po_C1")).asSourceSong())
        // Nothing to look for it by.
        assertNull(plain.copy(title = "  ").asSourceSong())
        assertNull(plain.copy(artists = emptyList()).asSourceSong())
        assertNull(plain.copy(artists = listOf(Link(" ", "UC1"))).asSourceSong())
    }

    @Test fun addressesStayOutOfWhatGetsPrinted() {
        val s = UserSource("https://user:hunter2@example.com/t0ken/abc?key=s3cret", "Mine", "mine")
        val found = FoundAudio(s, SourceAudio("https://example.com/audio/t0ken.flac?sig=s3cret", codec = "flac"), false, "1", 447, SourceSong("Blue Monday", listOf("New Order"), 447))
        val printed = listOf(s, listOf(s), found, found.audio, Hit("1", "https://example.com/t0ken", null, null)).joinToString() + Why.entries.joinToString { SourceFail(it, 5).toString() } + AddError.entries.joinToString { SourceNotAdded(it).toString() }
        assertTrue("example.com" in printed, printed)
        for (secret in listOf("Mine", "t0ken", "s3cret", "hunter2", "abc", "sig=", "/audio")) assertFalse(secret in printed, "$secret in $printed")
        assertEquals("example.com", s.host)
    }

    @Test fun theListIsSavedInOrderAndSurvivesDamage() {
        val list = listOf(
            UserSource("https://example.com/t0ken?key=s3cret", "Second, listed first", "b", enabled = false, allowDownloads = true),
            UserSource("http://127.0.0.1:8080/", "First", "a", enabled = true, allowDownloads = false),
        )
        val saved = UserSource.write(list)
        assertEquals(list, UserSource.read(saved.toByteArray()))
        assertEquals("""[{"url":"https://example.com/t0ken?key=s3cret","name":"Second, listed first","id":"b","enabled":false,"allow_downloads":true},{"url":"http://127.0.0.1:8080/","name":"First","id":"a","enabled":true,"allow_downloads":false}]""", saved)
        assertEquals("[]", UserSource.write(emptyList()))
        for (damaged in listOf("not json", """{"url":1}""", """[{"name":"no url"}]""", "", "[]")) assertTrue(UserSource.read(damaged.toByteArray()).isEmpty(), damaged)
        assertTrue(UserSource.read(byteArrayOf(0xff.toByte(), 0xfe.toByte())).isEmpty())
        // Switches a list doesn't have are off.
        assertEquals(listOf(UserSource("https://example.com/", "A", "a", enabled = false)), UserSource.read("""[{"url":"https://example.com/","name":"A","id":"a"}]""".toByteArray()))
    }

    companion object {
        const val MANIFEST = """{"id":"mock","name":"Mock","version":"1","resources":["search","stream"],"settings":[{"key":"quality","default":"lossless","options":[{"value":"lossless","label":"Lossless"}]}],"allowDownloads":1}"""
        const val TRACKS = """{"tracks":[{"id":"a/b?c","title":"Blue Monday","artist":"New Order","album":"Substance","duration":"448","format":"FLAC"}]}"""
        const val STREAM = """{"url":"https://example.com/audio/secret-token.flac","codec":"flac","container":"flac","manifest":"none","encrypted":false,"sampleRate":"44100","bitDepth":16,"bitrate":0,"expiresAt":0,"error":""}"""
    }
}
