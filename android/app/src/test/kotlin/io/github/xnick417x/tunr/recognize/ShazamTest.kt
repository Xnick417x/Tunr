package io.github.xnick417x.tunr.recognize

import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.transfer.long
import io.github.xnick417x.tunr.sources.get
import io.github.xnick417x.tunr.sources.str
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.net.UnknownHostException
import org.junit.Test
import io.github.xnick417x.tunr.sources.assertEquals
import io.github.xnick417x.tunr.sources.assertFailsWith
import io.github.xnick417x.tunr.sources.assertNull
import io.github.xnick417x.tunr.sources.assertTrue

class ShazamTest {
    private val print = Fingerprint.of(testSound(4 * SAMPLE_RATE))

    // Answers every request with code and body, and keeps what was asked.
    private class Net(var code: Int, var body: String, var retryAfter: String? = null) : Interceptor {
        val asked = ArrayList<Request>()

        override fun intercept(chain: Interceptor.Chain): Response {
            asked += chain.request()
            return Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .apply { retryAfter?.let { header("Retry-After", it) } }
                .body(body.toResponseBody()).build()
        }
    }

    private fun shazam(net: Interceptor) = Shazam(OkHttpClient.Builder().addInterceptor(net).build())

    @Test
    fun theAnswerNamesTheSongOrNothing() = runBlocking<Unit> {
        val net = Net(200, """{"matches":[{}],"track":{"title":"Glue Song","subtitle":"beabadoobee"}}""")
        assertEquals(Heard("Glue Song", "beabadoobee"), shazam(net).identify(print))
        net.body = """{"matches":[],"retryms":6000}"""
        assertNull(shazam(net).identify(print))
        net.body = """{"track":{"title":" "}}"""
        assertNull(shazam(net).identify(print))
    }

    @Test
    fun onlyTheFingerprintIsSent() = runBlocking<Unit> {
        val net = Net(200, "{}")
        shazam(net).identify(print)
        val request = net.asked.single()
        assertEquals("amp.shazam.com", request.url.host)
        assertTrue(request.isHttps)
        val sent = json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
        assertEquals(print.toUri(), sent["signature"]["uri"].str)
        assertEquals(4000L, sent["signature"]["samplems"].long)
        // The same place and time zone for everyone, whatever the phone's own.
        assertEquals(45L, sent["geolocation"]["latitude"].long)
        assertEquals("Europe/Paris", sent["timezone"].str)
        assertTrue(sent.toString().length < 8_000)
    }

    @Test
    fun aRefusalIsFollowedByARest() = runBlocking<Unit> {
        val net = Net(429, "", retryAfter = "90")
        val shazam = shazam(net)
        assertEquals(0L, shazam.restMs())
        assertEquals(Trouble.Resting, assertFailsWith<ShazamFailed> { shazam.identify(print) }.trouble)
        assertTrue(shazam.restMs() in 80_000..90_000, "${shazam.restMs()}")
        // Not asked again until that is over.
        assertEquals(Trouble.Resting, assertFailsWith<ShazamFailed> { shazam.identify(print) }.trouble)
        assertEquals(1, net.asked.size)
    }

    @Test
    fun noAnswerSaysWhy() = runBlocking<Unit> {
        assertEquals(Trouble.NoAnswer, assertFailsWith<ShazamFailed> { shazam(Net(503, "")).identify(print) }.trouble)
        // A network's own sign-in page.
        val page = shazam(Net(200, "<html>Welcome to our Wi-Fi</html>"))
        assertEquals(Trouble.NoAnswer, assertFailsWith<ShazamFailed> { page.identify(print) }.trouble)
        assertTrue(page.restMs() > 0)
        val offline = shazam { throw UnknownHostException() }
        assertEquals(Trouble.Offline, assertFailsWith<ShazamFailed> { offline.identify(print) }.trouble)
        assertEquals(0L, offline.restMs())
    }

    @Test
    fun eachRefusalInARowIsAskedAgainLater() {
        val rest = ShazamRest()
        assertEquals(0L, rest.left(1000))
        val waits = (1..6).map {
            rest.refused(1000, tooMany = false, asked = null)
            rest.left(1000)
        }
        assertEquals(listOf(12_000L, 24_000L, 48_000L, 96_000L, 120_000L, 120_000L), waits)
        assertEquals(20_000L, rest.left(101_000))
        assertEquals(0L, rest.left(500_000))
        // An answer ends it.
        rest.answered()
        assertEquals(0L, rest.left(1000))
        rest.refused(1000, tooMany = true, asked = null)
        assertEquals(60_000L, rest.left(1000))
        rest.refused(1000, tooMany = true, asked = 5_000)
        assertEquals(5_000L, rest.left(1000))
    }

    @Test
    fun retryAfterIsReadAsSecondsOrADate() {
        assertEquals(30_000L, ShazamRest.asked("30", 0))
        assertEquals(30_000L, ShazamRest.asked(" 30 ", 0))
        assertEquals(3_600_000L, ShazamRest.asked("99999999999", 0))
        // Thu, 01 Jan 1970 00:01:00 GMT is 60 s in.
        assertEquals(50_000L, ShazamRest.asked("Thu, 1 Jan 1970 00:01:00 GMT", 10_000))
        assertEquals(0L, ShazamRest.asked("Thu, 1 Jan 1970 00:01:00 GMT", 90_000))
        for (h in listOf(null, "", "-5", "soon")) assertNull(ShazamRest.asked(h, 0), "$h")
    }
}
