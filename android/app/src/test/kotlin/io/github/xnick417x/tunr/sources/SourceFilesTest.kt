package io.github.xnick417x.tunr.sources

import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.After as AfterTest
import org.junit.Test

// The files sources point at, before and while they're played.
class SourceFilesTest {
    private val mocks = ArrayList<Mock>()
    private val client = SourceClient(defaultHttpClient(), "9.9")

    private fun mock(route: (String) -> Reply) = Mock(route).also { mocks += it }

    @AfterTest fun close() = mocks.forEach { it.close() }

    private val start = "fLaC".padEnd(64, 'x')

    private fun part(body: String = start, range: String? = "bytes 0-63/1000", code: Int = 206) =
        Reply.Said(code, body, if (range == null) "" else "Content-Range: $range\r\n")

    // Why the file isn't taken when its server answers with reply.
    private suspend fun refused(reply: Reply): SourceFail = assertFailsWith { client.head("http://${mock { reply }.address}/a", fromLocal = true) }

    @Test fun aFilesStartSaysItCanBePlayed() = runBlocking<Unit> {
        val mock = mock { t -> if (t == "/a") Reply.Redirect("/b?token=s3cret") else part() }
        val head = client.head("http://${mock.address}/a", fromLocal = true)
        // Where it was in the end, so that not every read goes round by the redirect.
        assertEquals("http://${mock.address}/b?token=s3cret", head.url)
        assertEquals(1000, head.size)
        assertFalse("s3cret" in head.toString())
        assertTrue(mock.heads().all { "range: bytes=0-63\r\n" in it.lowercase() && "accept-encoding: identity\r\n" in it.lowercase() })
    }

    @Test fun aFileThatIsNoUseIsntTaken() = runBlocking<Unit> {
        val unusable = listOf(
            // The whole of it, whatever was asked for: it couldn't be started from the middle.
            part(code = 200, range = null),
            part(range = null),
            part(range = "bytes 0-63/*"),
            part(range = "bytes 1-64/1000"),
            part(range = "bytes 0-63/63"),
            // Three gigabytes.
            part(range = "bytes 0-63/3221225472"),
            // Less than it says, and more than was asked.
            part(body = "fLaC"),
            part(body = "x".repeat(65)),
            // A page, an error and a playlist, all sent as if they were audio.
            part(body = "<!DOCTYPE html>".padEnd(64)),
            part(body = "{\"error\":\"no\"}".padEnd(64)),
            part(body = "#EXTM3U".padEnd(64)),
        )
        for ((i, reply) in unusable.withIndex()) {
            val e = refused(reply)
            assertEquals(Why.Unusable, e.why, "case $i")
            assertFalse(e.mayPass || e.unreached, "case $i")
        }
    }

    @Test fun aFileThatIsntServedJustNowMayBeLater() = runBlocking<Unit> {
        for (code in listOf(403, 404, 410)) {
            val e = refused(Reply.Said(code))
            assertEquals(Why.Gone, e.why)
            assertTrue(e.mayPass && !e.unreached)
        }
        val busy = refused(Reply.Said(503, headers = "Retry-After: 7\r\n"))
        assertEquals(Why.Busy to 7000L, busy.why to busy.after)
        assertTrue(busy.mayPass && busy.unreached)
        val asked = refused(Reply.Said(429))
        assertEquals(Why.TooMany to null, asked.why to asked.after)
        assertTrue(asked.unreached)
    }

    @Test fun aFileIsReadFromWhereItsAsked() = runBlocking<Unit> {
        val mock = mock { Reply.Said(206, "rest", "Content-Range: bytes 996-999/1000\r\n") }
        val url = "http://${mock.address}/a"
        assertEquals("rest", client.open(url, true, 996, Stop()).use { String(it.readBytes()) })
        assertTrue("range: bytes=996-\r\n" in mock.heads().last().lowercase())
        // Another part than was asked for is no use.
        assertEquals(Why.Unusable, assertFailsWith<SourceFail> { client.open(url, true, 500, Stop()) }.why)
    }

    @Test fun contentRangesAreRead() {
        assertEquals(Triple(0L, 63L, 1000L), contentRange("bytes 0-63/1000"))
        assertEquals(Triple(0L, 63L, 1000L), contentRange(" Bytes 0 - 63 / 1000 "))
        for (s in listOf(null, "", "bytes */1000", "bytes 0-63/*", "bytes 63-0/1000", "bytes 0-1000/1000", "bytes 0-99999999999999999999/1", "items 0-1/2")) assertNull(contentRange(s), "$s")
    }

    @Test fun whatThePlayerReadsWithFollowsTheRules() {
        val other = mock { Reply.Said(200, "audio") }
        val mock = mock { t ->
            when (t) {
                "/moved" -> Reply.Redirect("http://${other.address}/file")
                "/round" -> Reply.Redirect("/round")
                "/out" -> Reply.Redirect("http://example.com/file")
                "/never" -> Reply.Redirect("http://169.254.169.254/file")
                else -> Reply.Said(200, "audio")
            }
        }
        fun get(url: String, fromLocal: Boolean) = client.audio(fromLocal).newCall(Request.Builder().url(url).header("Range", "bytes=5-").build()).execute().use { it.body.string() }
        val at = "http://me:pass@${mock.address}"
        assertEquals("audio", get("$at/file", true))
        assertTrue("authorization: basic bwu6cgfzcw==\r\n" in mock.heads().last().lowercase())
        assertEquals("audio", get("$at/moved", true))
        val asked = other.heads().last().lowercase()
        assertTrue("user-agent: tunr/9.9\r\n" in asked && "range: bytes=5-\r\n" in asked)
        // The name and password are that address's own, and don't go along to another.
        assertFalse("authorization" in asked)
        for (path in listOf("round", "out", "never")) assertEquals(Why.Refused, assertFailsWith<SourceFail>(path) { get("$at/$path", true) }.why, path)
        // A source on the internet can't send the player home, in plain http or any other way.
        val before = mock.targets().size
        assertEquals(Why.Refused, assertFailsWith<SourceFail> { get("http://${mock.address}/file", false) }.why)
        assertEquals(Why.Refused, assertFailsWith<SourceFail> { get("https://${mock.address}/file", false) }.why)
        assertEquals(before, mock.targets().size)
    }

    @Test fun onlyAFileAsLongAsTheSongIsTheSong() {
        // The song's length, what the source says, how long the file runs (ms), and whether it's the song.
        val cases = listOf(
            Case(447, 448, 448_200, true),
            Case(447, null, 452_900, true),
            Case(447, null, 453_100, false),
            Case(447, null, 440_900, false),
            // As near the song as it may be, but not what the source said.
            Case(447, 444, 449_000, false),
            // A preview of half a minute.
            Case(447, 447, 30_000, false),
            Case(null, 200, 201_000, true),
            Case(null, 200, 204_000, false),
            Case(null, 30, 30_000, false),
            Case(null, null, 200_000, false),
            Case(447, 447, null, false),
        )
        for (c in cases) assertEquals(c.right, rightLength(c.want, c.said, c.got), "$c")
    }

    private data class Case(val want: Int?, val said: Int?, val got: Long?, val right: Boolean)
}
