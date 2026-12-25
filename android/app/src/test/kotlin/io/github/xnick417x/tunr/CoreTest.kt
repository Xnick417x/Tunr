package io.github.xnick417x.tunr

import io.github.xnick417x.tunr.data.Card
import io.github.xnick417x.tunr.data.Stream
import io.github.xnick417x.tunr.data.Target
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.at
import io.github.xnick417x.tunr.data.clock
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.play.BANDS
import io.github.xnick417x.tunr.play.EqMath
import io.github.xnick417x.tunr.play.Fetch
import io.github.xnick417x.tunr.play.Streams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    @Test
    fun equalizerMeetsEverySlider() {
        val shapes = listOf(floatArrayOf(6f, 5f, 4f, 2f, 0.5f, 0f, 0f, 0f, 0f, 0f), floatArrayOf(-2f, -2f, -1f, 0f, 2f, 3f, 3f, 2f, 0f, -1f), FloatArray(10) { if (it % 2 == 0) 12f else -12f })
        for (rate in listOf(44_100.0, 48_000.0)) for (gains in shapes) {
            val coefs = EqMath.design(gains, rate)
            BANDS.forEachIndexed { i, f -> assertEquals("$rate $f", gains[i].toDouble(), EqMath.curve(coefs, f.toDouble(), rate), 0.4) }
            val room = EqMath.headroom(coefs, rate)
            for (f in 20..20_000 step 50) assertTrue(EqMath.curve(coefs, f.toDouble(), rate) + room <= 0.05)
        }
    }

    @Test
    fun playlistCoversTheWholeSong() {
        val s = json.decodeFromString(Stream.serializer(), """{"source":"hls","duration_ms":25000,"segments":[[0.0,"https://a"],[10.01,"https://b"],[20.02,"https://c"]]}""")
        val text = Streams.playlist(s).decodeToString()
        val lengths = Regex("#EXTINF:([\\d.]+)").findAll(text).map { it.groupValues[1].toDouble() }.toList()
        assertEquals(3, lengths.size)
        assertEquals(25.0, lengths.sum(), 0.01)
        assertTrue(text.endsWith("#EXT-X-ENDLIST\n"))
    }

    @Test
    fun targetsReadBackAsWritten() {
        val card = Card("A", target = Target.Album("MPREb_x"))
        val text = json.encodeToString(Card.serializer(), card)
        assertTrue(""""target":{"Album":"MPREb_x"}""" in text)
        assertEquals(card, json.decodeFromString(Card.serializer(), text))
    }

    @Test
    fun streamsGoOverTheAddressTheyWereMadeFor() {
        val six = Fetch.client("https://r1.googlevideo.com/videoplayback?ip=2a00%3A1450%3A1&x=1")
        val four = Fetch.client("https://r1.googlevideo.com/videoplayback?expire=1&ip=81.2.69.142")
        assertNotSame(six, four)
        assertSame(four, Fetch.client("https://m.googlevideo.com/videoplayback/id/1/ip/81.2.69.142/file/seg.ts"))
        assertSame(six, Fetch.client("https://m.googlevideo.com/videoplayback/id/1/ip/2a00:1450:4001::1/file/seg.ts"))
    }

    @Test
    fun coversAndTimes() {
        val small = listOf(Thumb("https://lh3.googleusercontent.com/abc=w60-h60-l90-rj", 60, 60))
        assertEquals("https://lh3.googleusercontent.com/abc=w544-h544-l90-rj", small.at(544))
        assertEquals("3:05", clock(185))
        assertEquals("1:01:01", clock(3661))
    }
}
