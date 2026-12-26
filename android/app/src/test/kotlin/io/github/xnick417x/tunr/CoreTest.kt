package io.github.xnick417x.tunr

import io.github.xnick417x.tunr.data.Card
import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.Stream
import io.github.xnick417x.tunr.data.Target
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.at
import io.github.xnick417x.tunr.data.clock
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.play.BANDS
import io.github.xnick417x.tunr.play.Bass
import io.github.xnick417x.tunr.play.EqMath
import io.github.xnick417x.tunr.play.Fetch
import io.github.xnick417x.tunr.play.Joined
import io.github.xnick417x.tunr.play.SongFiles
import io.github.xnick417x.tunr.play.Streams
import io.github.xnick417x.tunr.ui.Theme
import androidx.compose.ui.graphics.luminance
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import io.github.xnick417x.tunr.play.SoundProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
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

    private fun tone(hz: Double, loud: Double, n: Int) = loud * kotlin.math.sin(2 * Math.PI * hz * n / 48_000)

    @Test
    fun `bass boost lifts the lows only`() {
        fun lift(hz: Double): Double {
            val bass = Bass(48_000.0, 2, 100)
            val top = (0 until 48_000).maxOf { n -> DoubleArray(2) { tone(hz, 0.2, n) }.also(bass::process).let { f -> if (n > 24_000) kotlin.math.abs(f[0]) else 0.0 } }
            return 20 * kotlin.math.log10(top / 0.2)
        }
        assertEquals(10.0, lift(20.0), 0.3)
        assertEquals(5.0, lift(100.0), 0.3)
        assertEquals(0.0, lift(2_000.0), 0.1)
    }

    // The sound as the phone gets it: 16-bit stereo through the player's own processor.
    private fun played(hz: Double, bass: Int): Double {
        val sound = SoundProcessor()
        sound.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        sound.flush(AudioProcessor.StreamMetadata.DEFAULT)
        sound.set(0f, null, bass)
        var power = 0.0
        for (part in 0 until 50) {
            val given = ByteBuffer.allocateDirect(960 * 4).order(ByteOrder.nativeOrder())
            for (n in 0 until 960) repeat(2) { given.putShort((tone(hz, 0.2, part * 960 + n) * 32767).toInt().toShort()) }
            given.flip()
            sound.queueInput(given)
            val got = sound.output
            while (got.hasRemaining()) (got.short / 32768.0).let { if (part >= 25) power += it * it }
        }
        return 10 * kotlin.math.log10(power)
    }

    @Test
    fun `bass boost is heard in what the player puts out`() {
        assertEquals(9.0, played(50.0, 100) - played(50.0, 0), 1.0)
        assertEquals(0.0, played(1_000.0, 100) - played(1_000.0, 0), 0.1)
        println("lift at 40, 60, 100, 200, 1000 Hz: " + listOf(40.0, 60.0, 100.0, 200.0, 1000.0).map { "%.1f".format(played(it, 100) - played(it, 0)) })
    }

    @Test
    fun `bass boost keeps loud songs clean`() {
        val bass = Bass(48_000.0, 1, 100)
        val out = DoubleArray(96_000) { n -> doubleArrayOf(tone(50.0, 0.9, n)).also(bass::process)[0] }.copyOfRange(48_000, 96_000)
        assertTrue(out.all { kotlin.math.abs(it) <= 0.9001 })
        // How much of the second to tenth overtone there is, against the tone itself.
        fun part(hz: Double) = kotlin.math.hypot(out.indices.sumOf { out[it] * kotlin.math.sin(2 * Math.PI * hz * it / 48_000) }, out.indices.sumOf { out[it] * kotlin.math.cos(2 * Math.PI * hz * it / 48_000) })
        val dirt = kotlin.math.sqrt((2..10).sumOf { part(50.0 * it).let { p -> p * p } }) / part(50.0)
        assertTrue("$dirt", dirt < 0.03)
    }

    @Test
    fun `bass boost glides, and leaves no trace once off`() {
        val bass = Bass(48_000.0, 1, 0)
        assertFalse(bass.on)
        var last = 0.0
        for (n in 0 until 144_000) {
            if (n == 0) bass.set(100)
            if (n == 48_000) bass.set(0)
            val f = doubleArrayOf(tone(50.0, 0.25, n))
            if (bass.on) bass.process(f)
            assertTrue("a click at $n", kotlin.math.abs(f[0] - last) < 0.006)
            last = f[0]
        }
        assertFalse(bass.on)
        assertEquals(tone(50.0, 0.25, 143_999), last, 0.0)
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

    @Test
    fun everyThemeIsReadable() {
        val themes = listOf(Theme()) + json.decodeFromString<List<Theme>>(java.io.File("src/main/assets/themes.json").readText())
        assertEquals(42, themes.map { it.id }.toSet().size)
        for (t in themes) {
            fun light(c: androidx.compose.ui.graphics.Color) = c.luminance() + 0.05f
            for (c in listOf(t.textColor, t.dimColor)) (light(c) / light(t.bgColor)).let { assertTrue("${t.id}: text", (if (t.light) 1 / it else it) >= 4.5f) }
            for (c in listOf(t.sheetColor, t.sheetOnPlayer, t.faintColor)) assertTrue(t.id, c.alpha > 0.4f)
            (t.lightColors + t.seekColors + t.singerColors + t.bandColors + listOfNotNull(t.seekColor, t.strokeColor, t.washColor, t.sungColor)).forEach { assertEquals(t.id, 1f, it.alpha) }
            assertTrue(t.id, (t.past + t.upcoming).all { it.size == 2 && it[0] in 0f..1f })
            assertTrue(t.id, t.back in setOf("moving", "still", "accent", "cover") && t.page in setOf("moving", "still", "accent", "solid"))
            assertTrue(t.id, t.font in FONTS && t.lyricFont in FONTS && t.cover in setOf("plain", "wide", "full", "record"))
        }
    }

    private companion object {
        val FONTS = setOf("inter", "google", "figtree", "dm", "instrument")
    }

    @Test
    fun `a newer version is told from an older one`() {
        assertTrue(Updates.newer("0.2.0", "0.1.9-debug"))
        assertTrue(Updates.newer("1.0", "0.9.9"))
        assertTrue(Updates.newer("0.1.10", "0.1.9"))
        assertFalse(Updates.newer("0.1.0", "0.1.0-debug"))
        assertFalse(Updates.newer("", "0.1.0"))
        assertFalse(Updates.newer("0.1.0", "0.2.0"))
        assertTrue(Updates.newer("0.1.0a", "0.1.0"))
        assertTrue(Updates.newer("0.1.0b", "0.1.0a-debug"))
        assertTrue(Updates.newer("0.1.1", "0.1.0b"))
        assertFalse(Updates.newer("0.1.0", "0.1.0a"))
    }

    @Test
    fun `only fixes signed by Tunr are taken`() {
        val signature = "MEYCIQCdIdaN62kgS3l3YFJfaJv36ueFnN/EXT6TbOLwfICXxQIhAJ4mRgbLOKT80TciRHgU5XWXtO5yWDJs/MDi+xq96F7+"
        val said = """{"serial":1,"below":0,"clients":[]}"""
        assertEquals(1, Fixes.read("$signature\n$said\n")?.serial)
        assertEquals(null, Fixes.read("$signature\n${said.replace("1", "2")}"))
        assertEquals(null, Fixes.read("AAAA\n$said"))
        assertEquals(null, Fixes.read(said))
        assertEquals(null, Fixes.read(""))
    }

    @Test
    fun `a crash report holds no addresses`() {
        val said = Crash.clean("can't load https://a.test/videoplayback?key=SECRET now, tunr://abc/ for me@mail.test")
        assertEquals("can't load [address] now, [address] for [email]", said)
    }

    @Test
    fun `a song's pieces read as one file without their tags`() {
        val dir = java.nio.file.Files.createTempDirectory("pieces").toFile()
        val tag = "ID3".encodeToByteArray() + byteArrayOf(3, 0, 0, 0, 0, 1, 2) + ByteArray(130) { 9 }
        val sound = ByteArray(5_000) { (it * 31).toByte() }
        val pieces = listOf(tag + sound.copyOfRange(0, 1_000), tag, sound.copyOfRange(1_000, 1_001), tag + sound.copyOfRange(1_001, 5_000))
        val song = Joined(pieces.mapIndexed { i, b -> dir.resolve("$i.aac").apply { writeBytes(b) } })
        assertEquals(5_000L, song.size)
        for ((from, count) in listOf(0 to 5_000, 990 to 20, 4_990 to 100, 1_000 to 1, 0 to 1_000, 5_000 to 10)) {
            val into = ByteArray(count)
            val n = song.read(from.toLong(), into, count)
            assertEquals(minOf(count, 5_000 - from), n)
            assertTrue(sound.copyOfRange(from, from + n).contentEquals(into.copyOf(n)))
        }
        song.close()
        dir.deleteRecursively()
    }

    @Test
    fun `a song's file name fits every phone`() {
        fun name(artist: String, title: String) = SongFiles.fileName(Track("abc123def45", title, listOf(Link(artist))), "m4a")
        assertEquals("AC_DC - What_ _Live_.m4a", name("AC/DC", "What? \"Live\""))
        assertEquals("Alone.m4a", name("", "Alone"))
        assertEquals("abc123def45.m4a", name("", " "))
        assertTrue(name("歌".repeat(90), "🎵".repeat(90)).encodeToByteArray().size <= 205)
        assertFalse(name("", "🎵".repeat(90)).contains('?'))
    }
}
