package io.github.xnick417x.tunr

import io.github.xnick417x.tunr.data.Card
import io.github.xnick417x.tunr.data.Link
import io.github.xnick417x.tunr.data.HiddenArtist
import io.github.xnick417x.tunr.data.HiddenList
import io.github.xnick417x.tunr.data.Stream
import io.github.xnick417x.tunr.data.Target
import io.github.xnick417x.tunr.data.Thumb
import io.github.xnick417x.tunr.data.Track
import io.github.xnick417x.tunr.data.at
import io.github.xnick417x.tunr.data.places
import io.github.xnick417x.tunr.data.clock
import io.github.xnick417x.tunr.engine.json
import io.github.xnick417x.tunr.data.Loudness
import io.github.xnick417x.tunr.data.holding
import io.github.xnick417x.tunr.data.keptTiming
import io.github.xnick417x.tunr.data.leveled
import io.github.xnick417x.tunr.play.BANDS
import io.github.xnick417x.tunr.play.Bass
import io.github.xnick417x.tunr.play.EqMath
import io.github.xnick417x.tunr.play.Fetch
import io.github.xnick417x.tunr.play.CoverTag
import io.github.xnick417x.tunr.play.Joined
import io.github.xnick417x.tunr.play.Ogg
import io.github.xnick417x.tunr.play.Piece
import io.github.xnick417x.tunr.play.Repack
import io.github.xnick417x.tunr.play.SongFiles
import io.github.xnick417x.tunr.play.Streams
import io.github.xnick417x.tunr.play.opening
import io.github.xnick417x.tunr.play.overlap
import io.github.xnick417x.tunr.data.best
import io.github.xnick417x.tunr.data.early
import io.github.xnick417x.tunr.data.fitted
import io.github.xnick417x.tunr.data.madeForIt
import io.github.xnick417x.tunr.data.moved
import io.github.xnick417x.tunr.data.LyricLine
import io.github.xnick417x.tunr.data.LyricPart
import io.github.xnick417x.tunr.data.Lyrics
import io.github.xnick417x.tunr.data.paced
import io.github.xnick417x.tunr.data.withSingers
import io.github.xnick417x.tunr.data.withWords
import io.github.xnick417x.tunr.data.eased
import io.github.xnick417x.tunr.ui.DESK
import io.github.xnick417x.tunr.ui.Theme
import io.github.xnick417x.tunr.ui.colorShare
import io.github.xnick417x.tunr.ui.pickCovers
import androidx.compose.ui.graphics.luminance
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import io.github.xnick417x.tunr.play.Curves
import io.github.xnick417x.tunr.play.Part
import io.github.xnick417x.tunr.play.Reverb
import io.github.xnick417x.tunr.play.SoundProcessor
import io.github.xnick417x.tunr.play.Stereo
import io.github.xnick417x.tunr.play.Edges
import io.github.xnick417x.tunr.play.crossfade
import io.github.xnick417x.tunr.play.mixSlots
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import io.github.xnick417x.tunr.data.Eq
import io.github.xnick417x.tunr.data.Kept
import io.github.xnick417x.tunr.data.Levels
import io.github.xnick417x.tunr.data.SongSound
import io.github.xnick417x.tunr.data.Tempo
import io.github.xnick417x.tunr.data.LYRIC_SOURCES
import io.github.xnick417x.tunr.data.preferred
import io.github.xnick417x.tunr.data.romanized
import io.github.xnick417x.tunr.data.leftAlone
import io.github.xnick417x.tunr.data.translateInto
import io.github.xnick417x.tunr.data.without
import io.github.xnick417x.tunr.ui.decoded
import io.github.xnick417x.tunr.ui.leaves
import io.github.xnick417x.tunr.data.Sung
import io.github.xnick417x.tunr.data.Twin
import io.github.xnick417x.tunr.data.follow
import io.github.xnick417x.tunr.ui.spans
import io.github.xnick417x.tunr.ui.sprung
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import org.junit.Assert.assertEquals
import io.github.xnick417x.tunr.data.sung
import io.github.xnick417x.tunr.data.names
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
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

    // One side of what comes out of the player for a sound, with the end that was held back.
    private fun heard(eq: FloatArray?, bass: Int, long: Int, of: (Int) -> Double): DoubleArray {
        val sound = SoundProcessor()
        sound.set(0f, eq, bass)
        sound.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        sound.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val out = ArrayList<Double>()
        fun take() = sound.output.let { o -> while (o.hasRemaining()) { out += o.short / 32768.0; o.short } }
        for (from in 0 until long step 960) {
            val given = ByteBuffer.allocateDirect(960 * 4).order(ByteOrder.nativeOrder())
            for (n in from until min(from + 960, long)) repeat(2) { given.putShort((of(n) * 32767).toInt().toShort()) }
            given.flip()
            sound.queueInput(given)
            take()
        }
        sound.queueEndOfStream()
        take()
        assertTrue(sound.isEnded)
        return out.toDoubleArray()
    }

    // Both sides of what comes out, for a sound that differs on each.
    private fun sides(reverb: Reverb.Want, stereo: Stereo.Want, long: Int, of: (Int) -> Pair<Double, Double>): Pair<DoubleArray, DoubleArray> {
        val sound = SoundProcessor()
        sound.set(0f, null, 0, reverb, stereo)
        sound.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        sound.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val (l, r) = ArrayList<Double>() to ArrayList<Double>()
        for (from in 0 until long step 960) {
            val given = ByteBuffer.allocateDirect(960 * 4).order(ByteOrder.nativeOrder())
            for (n in from until from + 960) of(n).let { (a, b) -> given.putShort((a * 32767).toInt().toShort()); given.putShort((b * 32767).toInt().toShort()) }
            given.flip()
            sound.queueInput(given)
            sound.output.let { o -> while (o.hasRemaining()) { l += o.short / 32768.0; r += o.short / 32768.0 } }
        }
        return l.toDoubleArray() to r.toDoubleArray()
    }

    @Test
    fun `a headphone's curve becomes the bands, and is found by its name`() {
        val hd650 = listOf(7.0, 2.6, -1.2, -2.2, 0.5, -1.0, 0.7, -1.2, 5.1, -3.6)
        val hz = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
        val got = Curves.gains("Preamp: -7.4 dB\n" + hz.indices.joinToString("\n") { "Filter ${it + 1}: ON PK Fc ${hz[it]} Hz Gain ${hd650[it]} dB Q 1.41" })!!
        assertTrue(got[0] > 6.5 && got[8] > 4 && got[3] < -1.5)
        // What the equalizer then does is what the headphones need.
        val made = EqMath.design(got.toFloatArray(), 48_000.0)
        got.forEachIndexed { i, db -> assertEquals(db.toDouble(), EqMath.curve(made, BANDS[i].toDouble(), 48_000.0), 0.3) }
        assertNull(Curves.gains("404: Not Found"))
        val all = Curves.list("# Index\n- [Sony WH-1000XM4](./oratory1990/over-ear/Sony%20WH-1000XM4) by oratory1990\n- [Sennheiser HD 650](./x/Sennheiser%20HD%20650) by crinacle on 711")
        assertEquals("Sony WH-1000XM4", Curves.find(all, "wh1000 xm4").single().name)
        assertEquals("crinacle on 711", Curves.find(all, "hd650").single().by)
    }

    @Test
    fun `a song keeps its sound, headphones their equalizer, and the others go on as before`() {
        val (flat, loud, own) = Triple(Eq(), Eq(true, "6,0,0,0,0,0,0,0,0,0"), Eq(true, "0,0,0,0,0,0,0,0,0,6"))
        val slow = Tempo(speed = 0.85f, reverb = 55, room = "hall")
        var k = Kept()
        val before = k.live("a", null)
        k = k.change("a", null, own to slow)
        k = k.remember(SongSound("a", "A", "X", own, slow), null, before)
        assertEquals(own to slow, k.live("a", null))
        assertEquals(flat to Tempo(), k.live("b", null))
        // The headphones' own goes before the usual one, and behind the song's.
        k = k.keep("buds", true, loud)
        assertEquals(loud to Tempo(), k.live("b", "buds"))
        assertEquals(flat to Tempo(), k.live("b", "speaker"))
        assertEquals(own to slow, k.live("a", "buds"))
        // A change goes to the one that is in, and nowhere else.
        k = k.change("b", "buds", own to Tempo(speed = 1.2f))
        assertEquals(own to Tempo(speed = 1.2f), k.live("b", "buds"))
        assertEquals(flat to Tempo(speed = 1.2f), k.live("b", "speaker"))
        assertEquals(own to slow, k.live("a", "speaker"))
        assertEquals(k, json.decodeFromString<Kept>(json.encodeToString(k)))
        k = k.forget("a").keep("buds", false, own)
        assertEquals(flat to Tempo(speed = 1.2f), k.live("a", "buds"))
    }

    @Test
    fun `what was set on headphones before keeping it there doesn't stay on the phone`() {
        val own = Eq(true, "6,0,0,0,0,0,0,0,0,0")
        var k = Kept().arrive("speaker").arrive("buds")
        k = k.change("a", "buds", own to Tempo()).arrive("buds").keep("buds", true, own)
        assertEquals(own, k.live("b", "buds").first)
        assertEquals(Eq(), k.arrive("speaker").live("b", "speaker").first)
    }

    @Test
    fun `where the music ends and begins is found, and a quiet intro stays`() {
        fun of(vararg parts: Pair<Double, Double>) = Levels(12_000, 40).also { l ->
            var n = 0
            for ((seconds, loud) in parts) repeat((seconds * 12_000).toInt()) { l.add((tone(300.0, loud, n++) * 32768).toFloat()) }
        }.starts()
        assertEquals(20f, Levels.end(of(20.0 to 0.3, 10.0 to 0.0005)), 0.1f)
        assertEquals(30f, Levels.end(of(30.0 to 0.3)), 0.1f)
        // Soft last notes are still music.
        assertEquals(26f, Levels.end(of(20.0 to 0.3, 6.0 to 0.02, 5.0 to 0.0005)), 0.1f)
        assertEquals(2.9f, Levels.start(of(3.0 to 0.0, 10.0 to 0.3)), 0.1f)
        assertEquals(0f, Levels.start(of(5.0 to 0.01, 10.0 to 0.3)), 0.01f)
    }

    @Test
    fun `the three rooms sound clearly different`() {
        fun wet(kind: String): DoubleArray {
            val click = sides(Reverb.Want(50, kind), Stereo.Want(), 336_000) { n -> if (n == 100) 0.9 to 0.9 else 0.0 to 0.0 }.first
            return click.drop(4_900).toDoubleArray()
        }
        // Until what's left is 60 dB below all of it.
        fun rings(a: DoubleArray): Double {
            val left = DoubleArray(a.size + 1)
            for (i in a.indices.reversed()) left[i] = left[i + 1] + a[i] * a[i]
            return left.indexOfFirst { it < left[0] * 1e-4 } * 1.5 / 48_000
        }
        val (room, hall, big) = listOf("room", "hall", "big_hall").map { rings(wet(it)) }
        println("rings for $room, $hall, $big s")
        assertTrue("$room", room in 0.15..0.8)
        assertTrue("$hall", hall in 1.4..2.8 && hall > 2.5 * room)
        assertTrue("$big", big in 3.2..6.5 && big > 1.7 * hall)
    }

    @Test
    fun `lyrics whose timing was set by hand stay when Tunr's change`() {
        fun of(p: String, start: Int) = Lyrics(p, "Word", lines = listOf(LyricLine(start = start, text = "a")))
        val (a, b, mine) = listOf(of("A", 0), of("B", 100), of("B", 3_700))
        assertEquals(listOf(a, b) to 0, listOf(a, b).holding(null, 0) { it.provider })
        assertEquals(listOf(a, mine) to 1, listOf(a, b).holding(mine, 0) { it.provider })
        assertEquals(listOf(mine, a) to 0, listOf(a).holding(mine, 0) { it.provider })
    }

    @Test
    fun `a stream's pieces become one file without their tags`() {
        val tag = "ID3".encodeToByteArray() + byteArrayOf(4, 0, 0, 0, 0, 0, 3, 9, 9, 9)
        assertEquals(listOf<Byte>(1, 2, 3, 4, 5), Streams.joined(listOf(tag + byteArrayOf(1, 2), byteArrayOf(3), tag + byteArrayOf(4, 5)))?.toList())
        assertNull(Streams.joined(emptyList()))
        val s = Stream("hls", segments = listOf(0, 5, 10, 15).map { listOf(JsonPrimitive(it), JsonPrimitive("u")) })
        assertEquals(listOf(0, 1, 2), Streams.pieces(s, 11))
        assertEquals(listOf(0, 1), Streams.pieces(s, 10))
    }

    @Test
    fun `timing set by hand looks the same now that lyrics come sooner`() {
        assertEquals(listOf(0, 0, 0) to mapOf("shift a" to 0, "shift b" to 300), keptTiming(listOf(0, 0, 0), mapOf("shift a" to -200, "shift b" to 100)))
        assertEquals(listOf(-100, 0, 0) to mapOf("shift a" to -200), keptTiming(listOf(-300, 0, 0), mapOf("shift a" to -200)))
        assertEquals(listOf(0, 0, 250) to emptyMap<String, Int>(), keptTiming(listOf(0, 0, 50), emptyMap()))
    }

    @Test
    fun `crossfade turns volume leveling on, and off again only if it did`() {
        assertEquals(Loudness.Normal to true, leveled(0, 6, Loudness.Off, false))
        assertEquals(Loudness.Normal to true, leveled(6, 12, Loudness.Normal, true))
        assertEquals(Loudness.Off to false, leveled(12, 0, Loudness.Normal, true))
        // One that was picked by hand stays as it is, before crossfade and during it.
        assertEquals(Loudness.Quiet to false, leveled(0, 6, Loudness.Quiet, false))
        assertEquals(Loudness.Quiet to false, leveled(6, 0, Loudness.Quiet, false))
        assertEquals(Loudness.Off to false, leveled(6, 9, Loudness.Off, false))
        assertEquals(Loudness.Normal to false, leveled(6, 0, Loudness.Normal, false))
    }

    @Test
    fun `a crossfade is over when the music of the old song is`() {
        assertEquals(4_000L, overlap(4_000, 4_000))
        // It began late, as the next song took long to load.
        assertEquals(2_500L, overlap(4_000, 2_500))
        assertEquals(1_000L, overlap(4_000, -300))
    }

    @Test
    fun `a crossfade changes both songs evenly, and the last note of the old one is still heard`() {
        for (n in 0..10) crossfade(n / 10f).let { (a, b) ->
            assertEquals(1 - 0.75f * n / 10f, a, 1e-3f)
            assertEquals(n / 10f, b, 1e-3f)
        }
    }

    @Test
    fun `a song that fades out by itself isn't faded twice`() {
        for (n in 0..10) assertEquals(1f, crossfade(n / 10f, own = true).first, 1e-3f)
        for (n in 0..10) assertEquals(n / 10f, crossfade(n / 10f, own = true).second, 1e-3f)
        assertTrue(Edges(200_000, fade = 2_000).own(4_000))
        assertFalse(Edges(200_000, fade = 1_900).own(4_000))
        assertFalse(Edges(200_000, fade = 9_000).own(-10))
        fun of(vararg loud: Double) = Levels(12_000, 40).also { l ->
            var n = 0
            for (v in loud) repeat(12_000) { l.add((tone(300.0, v, n++) * 32768).toFloat()) }
        }.starts()
        // Eight seconds down to nothing, and one that just stops.
        val down = of(*DoubleArray(20) { 0.3 }, 0.14, 0.1, 0.07, 0.04, 0.02, 0.01, 0.006, 0.003, 0.0, 0.0)
        assertEquals(28f, Levels.end(down), 0.1f)
        assertEquals(8f, Levels.fade(down), 0.2f)
        assertEquals(0f, Levels.fade(of(*DoubleArray(20) { 0.3 }, 0.0, 0.0)), 0.1f)
    }

    @Test
    fun `mono, balance and crossfeed do to each side what they say`() {
        val left = { n: Int -> tone(300.0, 0.3, n) to 0.0 }
        val none = sides(Reverb.Want(), Stereo.Want(), 48_000, left)
        assertEquals(0.0, none.second.maxOf { kotlin.math.abs(it) }, 0.0)
        val mono = sides(Reverb.Want(), Stereo.Want(mono = true), 48_000, left)
        assertTrue(mono.first.contentEquals(mono.second))
        assertEquals(power(none.first) - 6, power(mono.first), 0.1)
        val over = sides(Reverb.Want(), Stereo.Want(balance = 100), 48_000) { n -> tone(300.0, 0.3, n).let { it to it } }
        assertTrue(over.first.all { kotlin.math.abs(it) < 1e-3 })
        assertEquals(power(none.first) + 3, power(over.second), 0.1)
        // The other ear hears the lows, and hardly any of the highs.
        fun other(kind: String, hz: Double) = sides(Reverb.Want(), Stereo.Want(crossfeed = kind), 48_000) { n -> tone(hz, 0.3, n) to 0.0 }.let { (a, b) -> power(b) - power(a) }
        assertTrue(other("strong", 100.0) > other("light", 100.0) + 3)
        assertTrue(other("medium", 100.0) > other("medium", 8_000.0) + 10)
    }

    @Test
    fun `reverb rings on after a sound, longer in a bigger room, and never clips`() {
        val click = { n: Int -> (if (n < 4_800) tone(800.0, 0.5, n) else 0.0).let { it to it } }
        fun tail(w: Reverb.Want) = sides(w, Stereo.Want(), 96_000, click).first.let { a -> a.drop(4_800 + 24_000).take(24_000).sumOf { it * it } }
        assertEquals(0.0, tail(Reverb.Want(0, "hall")), 0.0)
        assertTrue(tail(Reverb.Want(50, "room")) > 0)
        assertTrue(tail(Reverb.Want(50, "hall")) > 4 * tail(Reverb.Want(50, "room")))
        assertTrue(tail(Reverb.Want(50, "big_hall")) > 2 * tail(Reverb.Want(50, "hall")))
        val loud = sides(Reverb.Want(100, "big_hall"), Stereo.Want(), 144_000) { n -> tone(220.0, 0.95, n).let { it to it } }
        assertTrue(loud.first.maxOf { kotlin.math.abs(it) } < 0.99)
    }

    private fun band(i: Int) = FloatArray(10) { if (it == i) 12f else 0f }

    private fun power(a: DoubleArray) = 10 * kotlin.math.log10(a.drop(24_000).sumOf { it * it })

    @Test
    fun `a boosted band is louder and the others stay`() {
        for (i in 1..8) {
            val hz = BANDS[i].toDouble()
            fun lift(at: Double) = { of: (Int) -> Double -> power(heard(band(i), 0, 96_000, of)) - power(heard(null, 0, 96_000, of)) }.let { it { n -> tone(at, 0.1, n) } }
            assertEquals("$hz itself", 12.0, lift(hz), 0.5)
            assertEquals("far from $hz", 0.0, lift(if (i < 5) 12_000.0 else 60.0), 0.5)
        }
    }

    @Test
    fun `a boost never clips or makes a loud song quieter`() {
        val dice = java.util.Random(7)
        val noise = DoubleArray(96_000) { n -> 0.25 * tone(110.0, 1.0, n) + 0.2 * tone(440.0, 1.0, n) + 0.12 * tone(2_000.0, 1.0, n) + 0.08 * tone(9_000.0, 1.0, n) + 0.3 * (dice.nextDouble() - 0.5) }
        val flat = power(heard(null, 0, noise.size) { noise[it] })
        for (i in 0..9) heard(band(i), 0, noise.size) { noise[it] }.let { out ->
            assertTrue("band $i clips at ${out.maxOf { kotlin.math.abs(it) }}", out.all { kotlin.math.abs(it) < 0.93 })
            assertTrue("band $i: ${power(out) - flat}", power(out) > flat - 0.1)
        }
    }

    @Test
    fun `without a boost the sound is untouched`() {
        val dice = java.util.Random(3)
        val song = DoubleArray(20_000) { dice.nextDouble() * 1.99 - 0.995 }
        val out = heard(null, 0, song.size) { song[it] }
        val late = out.size - song.size
        assertEquals(240, late)
        assertTrue(song.indices.all { out[it + late] == (song[it] * 32767).toInt() / 32768.0 })
    }

    // For measuring by hand: puts build/pcm/in*.pcm through the player's sound with some settings.
    @Test
    fun `songs through the equalizer`() {
        val dir = java.io.File("build/pcm")
        val sets = mapOf("flat" to FloatArray(10), "2k" to FloatArray(10) { if (it == 6) 12f else 0f }, "bass" to floatArrayOf(6f, 5f, 4f, 2f, 0.5f, 0f, 0f, 0f, 0f, 0f), "rock" to floatArrayOf(4f, 3f, 2f, 0f, -1f, -1f, 1f, 2f, 3f, 4f), "all" to FloatArray(10) { 12f })
        for (f in dir.listFiles().orEmpty().filter { it.name.matches(Regex("in\\d+\\.pcm")) }) for ((name, eq) in sets) {
            val sound = SoundProcessor()
            sound.set(0f, eq, 0)
            sound.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
            sound.flush(AudioProcessor.StreamMetadata.DEFAULT)
            java.io.File(dir, "$name-${f.name}").outputStream().use { to ->
                f.readBytes().asSequence().chunked(3840).forEach { part ->
                    sound.queueInput(ByteBuffer.allocateDirect(part.size).order(ByteOrder.nativeOrder()).put(part.toByteArray()).apply { flip() })
                    sound.output.let { o -> ByteArray(o.remaining()).also(o::get).let(to::write) }
                }
            }
        }
    }

    @Test
    fun `bass boost is heard in what the player puts out`() {
        assertEquals(9.0, played(50.0, 100) - played(50.0, 0), 1.0)
        assertEquals(0.0, played(1_000.0, 100) - played(1_000.0, 0), 0.1)
        println("lift at 40, 60, 100, 200, 1000 Hz: " + listOf(40.0, 60.0, 100.0, 200.0, 1000.0).map { "%.1f".format(played(it, 100) - played(it, 0)) })
    }

    @Test
    fun `bass boost keeps loud songs clean`() {
        val out = heard(null, 100, 96_000) { tone(50.0, 0.9, it) }.copyOfRange(48_000, 96_000)
        assertTrue(out.all { kotlin.math.abs(it) <= 0.9 })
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
        val themes = listOf(io.github.xnick417x.tunr.ui.Themes.own) + json.decodeFromString<List<Theme>>(java.io.File("src/main/assets/themes.json").readText())
        assertEquals(71, themes.map { it.id }.toSet().size)
        assertEquals(themes.size, themes.map { it.name }.toSet().size)
        for (t in themes) {
            fun light(c: androidx.compose.ui.graphics.Color) = c.luminance() + 0.05f
            for (c in listOf(t.textColor, t.dimColor)) (light(c) / light(t.bgColor)).let { assertTrue("${t.id}: text", (if (t.light) 1 / it else it) >= 4.5f) }
            for (c in listOf(t.sheetColor, t.sheetOnPlayer, t.faintColor)) assertTrue(t.id, c.alpha > 0.4f)
            (t.lightColors + t.seekColors + t.singerColors + t.bandColors + listOfNotNull(t.seekColor, t.strokeColor, t.washColor, t.sungColor)).forEach { assertEquals(t.id, 1f, it.alpha) }
            assertTrue(t.id, (t.past + t.upcoming).all { it.size == 2 && it[0] in 0f..1f })
            assertTrue(t.id, t.back in setOf("moving", "still", "accent", "solid", "cover") && t.page in setOf("moving", "still", "accent", "solid"))
            assertTrue("${t.id}: about", t.about.length > 10 && t.waiting in setOf("sung", "singer", "white"))
            assertTrue(t.id, t.font in FONTS && t.lyricFont in FONTS && t.cover in setOf("plain", "wide", "full", "record"))
        }
    }

    @Test
    fun `a line without word timing is swept word by word`() {
        val line = io.github.xnick417x.tunr.data.LyricLine(start = 1000, dur = 4000, text = "She's right back to being my soldier")
        val parts = line.paced()
        assertEquals(line.text, parts.joinToString("") { it.text })
        assertEquals(7, parts.size)
        assertTrue(parts.zipWithNext().all { (a, b) -> a.start < b.start } && parts.first().start == 1000 && parts.last().let { it.start + it.dur } <= 5000)
        assertTrue(line.copy(dur = 60000).paced().last().start < 8000)
        assertEquals(4, line.copy(text = "君が好き").paced().size)
        assertTrue(line.copy(dur = 0).paced().isEmpty())
    }

    @Test
    fun `lines get the times of their words from another release`() {
        val song = listOf("Golden morning over silver rivers", "Dancing through the empty valley", "Nobody remembers yesterday", "Carry every lantern homeward", "Whisper underneath the thunder")
        // Sung unevenly: the first word is held, then the others follow fast.
        val words = song.mapIndexed { i, s ->
            val from = 10_000 + i * 6_000
            LyricLine(from, 5_000, s, s.split(" ").mapIndexed { n, w -> LyricPart(from + if (n == 0) 0 else 2_500 + n * 300, if (n == 0) 2_800 else 300, "$w ") } + LyricPart(from + 5_000, 0, ""))
        }
        val lines = Lyrics("A", "Line", lines = song.mapIndexed { i, s -> LyricLine(17_000 + i * 6_000 + if (i % 2 == 0) 80 else -80, 6_000, s) })
        val made = lines.withWords(listOf(Lyrics("B", "Word", lines = words, rhythm = true)))
        for ((i, l) in made.lines.withIndex()) for ((n, p) in l.parts.withIndex()) assertEquals(words[i].parts[n].start + 7_000f, p.start.toFloat(), 100f)
        assertEquals(song, made.lines.map { l -> l.parts.joinToString("") { it.text } })
        // Another song's are no use, and then the words are spread over their line.
        val other = words.map { l -> l.copy(parts = l.parts.map { it.copy(text = "else ") }) }
        assertEquals(lines.withWords(emptyList()), lines.withWords(listOf(Lyrics("B", "Word", lines = other))))
        assertTrue(lines.withWords(emptyList()).lines.all { it.parts.size > 2 })
    }

    @Test
    fun `lines that start too early don't make the words late`() {
        val names = "golden silver empty valley lantern thunder river morning candle garden winter shadow".split(" ")
        val song = names.map { "$it drifts over quiet fields tonight" }
        // Sung from two seconds into each line on, a word every 400 ms.
        fun sung(i: Int, n: Int) = 10_000 + i * 5_000 + n * 400
        val early = Lyrics("Q", "Word", lines = song.mapIndexed { i, s ->
            val from = sung(i, 0) - 2_600
            LyricLine(from, 5_000, s, s.split(" ").mapIndexed { n, w -> if (n == 0) LyricPart(from, 3_000, "$w ") else LyricPart(sung(i, n), if (n == 5) 400 + 1_000 else 400, "$w ") })
        })
        val eased = early.eased()
        assertTrue(eased.rough)
        for ((i, l) in eased.lines.withIndex()) for ((n, p) in l.parts.withIndex()) assertEquals(sung(i, n).toFloat(), p.start.toFloat(), 150f)
        assertEquals(eased, eased.eased())
        val lines = Lyrics("A", "Line", lines = song.mapIndexed { i, s -> LyricLine(sung(i, 0), 2_300, s) })
        // Such words aren't lent, and exact lines are shown before them.
        assertEquals(lines.withWords(emptyList()), lines.withWords(listOf(eased)))
        assertEquals(1, listOf(eased, lines).best())
        assertEquals(0, listOf(eased).best())
        // Held words after a rest stay.
        val good = Lyrics("L", "Word", lines = song.mapIndexed { i, s -> LyricLine(sung(i, 0), 2_300, s, s.split(" ").mapIndexed { n, w -> LyricPart(sung(i, n), 380, "$w ") }) })
        assertEquals(lines.withWords(listOf(good)), lines.withWords(listOf(eased, good)))
        assertEquals(good, good.eased())
        val held = good.copy(lines = good.lines.map { l -> l.copy(start = l.start - 1_500, parts = l.parts.mapIndexed { n, p -> if (n == 0) p.copy(start = p.start - 1_500, dur = 1_880) else p }) })
        assertEquals(held, held.eased())
    }

    @Test
    fun `borrowed words are done when the next line starts`() {
        val song = listOf("Golden morning over silver rivers", "Dancing through the empty valley", "Nobody remembers yesterday evening", "Carry every lantern homeward", "Whisper underneath the thunder")
        val words = Lyrics("B", "Word", lines = song.mapIndexed { i, s -> LyricLine(i * 2_500, 2_500, s, s.split(" ").mapIndexed { n, w -> LyricPart(i * 2_500 + n * 500, 500, "$w ") }) })
        val lines = Lyrics("A", "Line", lines = song.mapIndexed { i, s -> LyricLine(i * 2_200, 1_900, s) })
        val made = lines.withWords(listOf(words)).lines
        for ((a, b) in made.zipWithNext()) assertTrue(a.parts.all { it.start + it.dur <= b.start && it.dur > 0 })
    }

    @Test
    fun `lyrics of another song or version are left aside`() {
        val song = listOf("Golden morning over silver rivers", "Dancing through the empty valley", "Nobody remembers yesterday", "Carry every lantern homeward", "Whisper underneath the thunder")
        val other = listOf("Concrete towers burning brightly", "Engines screaming down the highway", "Midnight dealers counting money", "Broken bottles, crooked policemen", "Sirens chasing after shadows")
        fun of(by: String, lines: List<String>, late: Int = 0, sync: String = "Line") =
            io.github.xnick417x.tunr.data.Lyrics(by, sync, lines = lines.mapIndexed { i, s -> io.github.xnick417x.tunr.data.LyricLine(start = 10_000 + i * 5_000 + late, dur = 4_000, text = s) })
        // Two against one, or YouTube Music's own words against it.
        assertEquals(1, listOf(of("A", other, sync = "Word"), of("B", song), of("C", song)).best())
        assertEquals(1, listOf(of("A", other, sync = "Word"), of("YouTube Music", song)).best())
        assertEquals(0, listOf(of("A", other, sync = "Word"), of("B", song)).best())
        // One source with the wrong song twice still has one say.
        assertEquals(0, listOf(of("A", song, sync = "Word"), of("B", other), of("B", other, sync = "None")).best())
        // The same words, but timed for a version with a longer opening.
        assertEquals(1, listOf(of("A", song, 9_000, "Word"), of("B", song), of("C", song, 300)).best())
        assertEquals(0, listOf(of("A", song, 400, "Word"), of("B", song), of("C", song)).best())
        // Each word's own times win over the order, unless they're off.
        assertEquals(1, listOf(of("A", song), of("B", song, 300, "Word")).best())
        assertEquals(0, listOf(of("A", song), of("B", song, 700, "Word")).best())
        // One that starts before the others all say is moved to where they agree, but not on one's word alone.
        val soon = of("A", song, -520, "Word")
        assertEquals(520, soon.early(listOf(soon, of("B", song), of("C", song, 20))))
        assertEquals(0, soon.early(listOf(soon, of("B", song))))
        assertEquals(10_000, soon.moved(520).lines[0].start)
        // A video that starts 1.6 s later than the album's version, which only the one found by length knows.
        val album = listOf(of("A", song, sync = "Word"), of("B", song, 200), of("LRCLib", song, 1_750))
        val mine = album.madeForIt()!!
        val fit = album.fitted(mine, 1_600)
        assertEquals(listOf(11_600, 11_800, 11_750), fit.map { it.lines[0].start })
        assertEquals(0, fit.best())
        assertEquals(null, listOf(of("A", song, sync = "Word"), of("LRCLib", song, 300)).madeForIt())
        // Right at first, and later by the end.
        val drifts = of("A", song, sync = "Word").let { l -> l.copy(lines = l.lines.mapIndexed { i, x -> x.copy(start = x.start + if (i > 2) 2_000 else 0) }) }
        assertEquals(1, listOf(drifts, of("B", song), of("C", song)).best())
        // One that goes on after the song has ended.
        assertEquals(1, listOf(of("A", song, 60_000, "Word"), of("B", song)).best(40_000))
        // Russian has few letters, so unrelated songs share most pairs of them.
        val russian = listOf("Холодный ветер стучится ночами", "Дорога уходит далеко на север", "Никто не вспомнит прошедшее лето", "Останется только старая песня", "Рассвет поднимется над рекою")
        val another = listOf("Танцуем вместе под громкую музыку", "Сердце сгорает быстрее бензина", "Вечером город включает неоны", "Девочка смотрит красивые фильмы", "Забери меня отсюда скорее")
        assertEquals(1, listOf(of("A", another, sync = "Word"), of("B", russian), of("C", russian)).best())
        // Another script says nothing about the words.
        assertEquals(0, listOf(of("A", listOf("君が好きだと叫びたい", "明日を変えてみよう", "凍りついてく時間を"), sync = "Word"), of("YouTube Music", song)).best())
    }

    @Test
    fun `lyrics that lost their accents come after others with times`() {
        val song = listOf("Golden morning over silver rivers", "Dancing through the empty valley", "Nobody remembers yesterday", "Carry every lantern homeward", "Whisper underneath the thunder")
        fun of(by: String, sync: String, garbled: Boolean = false) = Lyrics(by, sync, lines = song.mapIndexed { i, w -> LyricLine(10_000 + i * 5_000, 4_000, w) }, garbled = garbled)
        val bad = of("QQ Music (Portato)", "Word", garbled = true)
        assertEquals(1, listOf(bad, of("LRCLib", "Line")).best())
        assertEquals(1, listOf(bad, of("LRCLib", "Line")).preferred(listOf("QQ Music", "LRCLib")))
        // Without any other times they're still better than none.
        assertEquals(0, listOf(bad, of("YouTube Music", "None")).best())
        assertEquals(0, listOf(bad).best())
    }

    @Test
    fun `lyrics without a language are known by their letters`() {
        fun of(vararg lines: String, language: String? = null) = Lyrics("A", "Line", language, lines = lines.map { LyricLine(text = it) }).spoken
        assertEquals("ja", of("君が好きだと叫びたい", "東京", "明日を変えてみよう", "oh yeah"))
        assertEquals("zh", of("月亮代表我的心", "oh"))
        assertEquals("ko", of("사랑해 너를", "Baby tonight we dance", "보고 싶어"))
        assertEquals("te", of("నీ కోసం"))
        assertEquals("sr", of("Волим те", language = "sr-Cyrl"))
        assertEquals("te", of("నీ కోసం", language = "en"))
        assertEquals("en", of("Nothing but letters we know", language = "en"))
        assertEquals(null, of("Nothing but letters we know"))
    }

    @Test
    fun `the listener's own order of lyrics sources is kept`() {
        val song = listOf("Golden morning over silver rivers", "Dancing through the empty valley", "Nobody remembers yesterday", "Carry every lantern homeward", "Whisper underneath the thunder")
        fun of(by: String, sync: String) = Lyrics(by, sync, lines = song.mapIndexed { i, w -> LyricLine(10_000 + i * 5_000, 4_000, w) })
        val found = listOf(of("Better Lyrics", "Word"), of("QQ Music (Portato)", "Word"), of("LRCLib", "Line"), of("Timed from the original", "Line"), of("YouTube Music", "None"))
        // Untouched, it's what Tunr picks by itself.
        assertEquals(found.best(), found.preferred(LYRIC_SOURCES))
        fun first(vararg by: String) = found.preferred(by.toList() + (LYRIC_SOURCES - by.toSet()))
        assertEquals(1, first("QQ Music"))
        assertEquals(2, first("LRCLib"))
        // One without any times only when nobody has them.
        assertEquals(0, first("YouTube Music"))
        assertEquals(0, listOf(of("YouTube Music", "None")).preferred(listOf("LRCLib")))
        assertEquals(0, emptyList<Lyrics>().preferred(listOf("LRCLib")))
        assertEquals(listOf("Better Lyrics", "QQ Music (Portato)", "YouTube Music"), found.without(setOf("LRCLib")).map { it.provider })
        assertEquals(found, found.without(emptySet()))
    }

    @Test
    fun `lines are only left once they're over`() {
        val lines = listOf(LyricLine(1_000, 3_000, "a"), LyricLine(4_000, 1_000, "b"), LyricLine(9_000, 1_000, "c"), LyricLine(9_100, 1_000, "d"))
        assertEquals(listOf(600, 4_000, 8_600, 9_100), lines.indices.map { leaves(lines, it, "glide") })
        // Right after another it waits for it to end, and after a break it comes a little early.
        assertEquals(listOf(800, 4_000, 8_800, 9_100), lines.indices.map { leaves(lines, it, "fade") })
        assertEquals(listOf(850, 4_000, 8_850, 9_100), lines.indices.map { leaves(lines, it, "spring") })
    }

    @Test
    fun `an album has its other versions, and a broadcast its badge`() {
        val album = json.decodeFromString(io.github.xnick417x.tunr.data.Collection.serializer(), """{"id":"a","is_album":true,"other_versions":[{"title":"Deluxe","subtitle":"Album","thumbs":[],"target":{"Album":"b"}}],"tracks":[{"id":"s","title":"Radio","live":"station"},{"id":"t","title":"Song","duration":9}]}""")
        assertEquals(listOf(io.github.xnick417x.tunr.data.Target.Album("b")), album.versions.map { it.target })
        assertEquals(listOf("station", null), album.tracks.map { it.live })
    }

    @Test
    fun `a singer is known with and without the apostrophe`() {
        fun by(vararg names: String) = Track("a", "Hardaway", names.map { Link(it) })
        assertTrue(by("Derez Deshon").names(by("Derez De'Shon")))
        assertTrue(by("Derez Deshon").names(by("Derez De\u2019Shon")))
        assertTrue(by("Beyonce").names(by("Beyonc\u00e9")))
        assertFalse(by("Derez Deshon").names(by("Someone Else")))
        // Too short to be found inside other words.
        assertFalse(by("Derez Deshon").names(by("Z.D.")))
    }

    @Test
    fun `a video's own lyrics stay, and only those of the album are moved`() {
        val dice = java.util.Random(9)
        fun sound(n: Int) = FloatArray(n) { if (dice.nextInt(20) == 0) dice.nextFloat() * 3 else dice.nextFloat() * 0.3f }
        val album = sound(12_000)
        val twin = Twin.of(album, sound(1_100) + album)!!
        val words = listOf("river", "mountain", "summer", "window", "silver", "thunder", "garden", "morning", "shadow", "candle", "harbour", "winter")
        fun lyrics(by: String, later: Int) = Lyrics(by, "Line", lines = words.mapIndexed { i, w -> LyricLine(9_000 * i + 5_003 + later, 2_000, "$w falling over ${words[(i + 5) % 12]}") })
        fun moved(vararg later: Pair<String, Int>) = later.map { (by, at) -> lyrics(by, at) }.let { all -> twin.fit(all).zip(all) { a, b -> a.lines[6].start - b.lines[6].start } }
        // Nobody sings before the video's music begins, so all of these are the album's, also what LRCLib has for its length.
        assertEquals(listOf(11_000, 11_000, 11_000), moved("QQ Music" to 0, "BiniLyrics" to 600, "LRCLib" to -400))
        assertEquals(listOf(11_000, 0), moved("Better Lyrics" to 0, "LRCLib" to 10_800))
        // One is made for the video, one goes with it, and one is far too late.
        assertEquals(listOf(11_000, 0, 0, 0), moved("KuGou" to 9_000, "LRCLib" to 19_800, "Better Lyrics" to 18_600, "YouTube Music" to 29_800))
        // Timed unevenly, they still go with the one they're near.
        fun uneven(l: Lyrics) = l.copy(lines = l.lines.mapIndexed { i, x -> x.copy(start = x.start + listOf(-900, 0, 900)[i / 2 % 3]) })
        fun stays(l: Lyrics, vararg others: Lyrics) = twin.fit(listOf(l) + others).first() == l
        assertTrue(stays(uneven(lyrics("QQ Music", 12_100)), lyrics("LRCLib", 0)))
        assertTrue(!stays(uneven(lyrics("QQ Music", 600)), lyrics("LRCLib", 11_000)))
        // What the video was given is of another recording, with shorter breaks. The album's own lyrics take its place, and what goes with them stays.
        fun other(by: String) = lyrics(by, 12_000).let { l -> l.copy(lines = l.lines.mapIndexed { i, x -> x.copy(start = x.start - i / 3 * 2_300) }) }
        val fit = twin.fit(listOf(other("QQ Music"), other("Better Lyrics"), lyrics("LRCLib", 11_200)), listOf(lyrics("Better Lyrics", 0)))
        assertEquals(listOf("Better Lyrics", "LRCLib"), fit.map { it.provider })
        assertEquals(listOf(11_000, 11_200), fit.map { it.lines[6].start - lyrics("", 0).lines[6].start })
        assertEquals(twin.fit(listOf(other("QQ Music"))), twin.fit(listOf(other("QQ Music")), listOf(Lyrics("LRCLib", "None"))))
        // Lines after the album's version is over can only be the video's.
        assertTrue(stays(lyrics("QQ Music", 11_000).let { l -> l.copy(lines = l.lines + LyricLine(125_000, 2_000, "the last of them")) }))
    }

    @Test
    fun `lyrics follow a slower video of a song with an even beat`() {
        val dice = java.util.Random(5)
        // A sound's start is seen for about 60 ms.
        fun wide(a: FloatArray) = FloatArray(a.size) { i -> (maxOf(0, i - 5)..i).sumOf { a[it].toDouble() }.toFloat() }
        val own = FloatArray(19_000) { if (dice.nextInt(40) == 0) dice.nextFloat() * 1.4f else 0f }
        val album = wide(FloatArray(own.size) { own[it] + if (it % 47 == 0) 2f else 0f })
        val video = FloatArray(1_147) { dice.nextFloat() } + FloatArray(19_100) { album.getOrElse((it * 0.9948).toInt()) { 0f } }
        val twin = Twin.of(album, video)!!
        for (ms in listOf(5_000, 60_000, 120_000, 180_000)) assertEquals(11_470 + ms * 0.0052, twin.later(ms).toDouble(), 80.0)
    }

    @Test
    fun `lyrics of the album follow a video with scenes in it`() {
        val dice = java.util.Random(7)
        fun sound(n: Int) = FloatArray(n) { if (dice.nextInt(20) == 0) dice.nextFloat() * 3 else dice.nextFloat() * 0.3f }
        val album = sound(12_000)
        // 20 s come before it, and 11 s after its first minute.
        val video = sound(2_000) + album.copyOfRange(0, 6_000) + sound(1_100) + album.copyOfRange(6_000, 12_000) + sound(500)
        val twin = Twin.of(album, video)!!
        assertEquals(listOf(20_000, 20_000, 31_000, 31_000), listOf(5_000, 58_000, 60_500, 110_000).map { twin.later(it) })
        assertEquals(listOf(20_000, 31_000), listOf(5_000, 110_000).map { Twin.read(twin.save())!!.later(it) })
        assertEquals(null, Twin.of(album, sound(14_000)))
        // Its opening is talked over, and sounds like a part that comes later.
        val loop = album.copyOf().also { it.copyInto(it, 7_000, 0, 1_500) }
        val talk = sound(1_500) + loop.copyOfRange(1_500, 12_000)
        assertEquals(listOf(0, 0, 0), listOf(2_000, 30_000, 75_000).map { Twin.of(loop, talk)!!.later(it) })
        // A video without the song's second half minute.
        val short = album.copyOfRange(0, 3_000) + album.copyOfRange(6_000, 12_000)
        assertEquals(listOf(0, -30_000), listOf(20_000, 80_000).map { Twin.of(album, short)!!.later(it) })
        // Words start where the sound does, in the album's version or already in the video's.
        val at = album.indices.filter { album[it] > 2f && it % 100 < 50 }.map { it * 10 }
        val made = Lyrics("A", "Line", lines = at.map { LyricLine(it, 300, "words of it") })
        val fit = twin.fit(made)
        assertEquals(at.map { it + if (it < 60_000) 20_000 else 31_000 }, fit.lines.map { it.start })
        assertEquals(fit, twin.fit(fit))
    }

    @Test
    fun `a source that's off goes by the clearest one`() {
        val song = listOf("Golden morning over silver rivers", "Dancing through the empty valley", "Nobody remembers yesterday", "Carry every lantern homeward", "Whisper underneath the thunder")
        fun of(by: String, late: Int) = Lyrics(by, "Word", lines = song.mapIndexed { i, w -> LyricLine(10_000 + i * 5_000 + late, 4_000, w) })
        val (clear, unclear) = Sung(100, 5.0, 2.0) to Sung(400, 2.5, 2.5)
        assertEquals(listOf(10_100, 10_100, 10_300), listOf(of("A", 0), of("B", -3_200), of("C", 300)).follow(listOf(clear, unclear, null)).map { it.lines[0].start })
        // None is clear, but three agree.
        assertEquals(listOf(10_000, 10_000, 10_100, 9_900), listOf(of("QQ Music", 5_000), of("Better Lyrics", 0), of("BiniLyrics", 100), of("KuGou", -100)).follow(List(4) { null }).map { it.lines[0].start })
        assertEquals(listOf(10_000, 6_800), listOf(of("A", 0), of("B", -3_200)).follow(listOf(unclear, unclear)).map { it.lines[0].start })
    }

    @Test
    fun `a part of a word without letters is no trouble`() {
        val parts = listOf(LyricPart(0, 100, "Hel"), LyricPart(100, 100, "lo "), LyricPart(200, 100, "you"), LyricPart(300, 50, ""), LyricPart(400, 100, "there"))
        assertEquals(listOf(0 to 200, 0 to 200, 200 to 350, 200 to 350, 400 to 500), spans(parts))
        assertEquals(listOf(0 to 10), spans(listOf(LyricPart(0, 10, ""))))
        assertEquals(emptyList<Pair<Int, Int>>(), spans(emptyList()))
    }

    @Test
    fun `a sprung line goes a little past its place and comes to rest`() {
        val way = (0..250).map { sprung(it / 100f, 11f) }
        assertEquals(1f, way[0], 0.001f)
        assertTrue(way.min() in -0.2f..-0.08f)
        assertTrue(way.drop(120).all { kotlin.math.abs(it) < 0.01f })
    }

    @Test
    fun `lyrics are translated into the right language or not at all`() {
        assertEquals("en", translateInto("es", "en", "", emptySet()))
        assertEquals("en", translateInto(null, "en", "", emptySet()))
        assertEquals(null, translateInto("en-US", "en", "", emptySet()))
        assertEquals("de", translateInto("en", "en", "de", emptySet()))
        assertEquals(null, translateInto("en", "en", "en", emptySet()))
        assertEquals(null, translateInto("es-MX", "en", "de", setOf("es")))
        assertEquals(listOf(true, false, false), listOf("es-MX", "en", null).map { leftAlone(it, setOf("es")) })
    }

    @Test
    fun `a romanized line is lit over the time it's sung`() {
        val line = LyricLine(1_000, 6_000, "君が好き", listOf(LyricPart(2_000, 500, "君が"), LyricPart(2_500, 1_500, "好き"), LyricPart(4_500, 900, "ooh", bg = true)))
        val r = line.romanized("Kimi ga suki")
        assertEquals("Kimi ga suki", r.parts.joinToString("") { it.text })
        assertTrue(r.parts.first().start == 2_000 && r.parts.last().let { it.start + it.dur } in 2_800..4_000)
        assertTrue(line.copy(parts = emptyList()).romanized("Kimi").parts.isEmpty())
    }

    @Test
    fun `a lyrics file is read as the text it is`() {
        assertEquals("héllo", decoded("héllo".toByteArray()))
        assertEquals("héllo", decoded("héllo".toByteArray(Charsets.UTF_16)))
        assertEquals(null, decoded(byteArrayOf(0x50, 0x4B, 3, 4, 0, 0)))
        assertEquals(null, decoded(byteArrayOf(0x68, 0xE9.toByte(), 0x6C)))
    }

    @Test
    fun `lyrics learn who sings from a source that says so`() {
        val song = listOf("You ready, let's go get them", "Look for me, young one", "Cruising down the highway tonight", "All I need in this life is me", "Down to ride till the very end")
        fun of(sync: String, vararg by: String?) = Lyrics("x", sync, lines = song.mapIndexed { i, s -> LyricLine(i * 5_000, 5_000, s, agent = by.getOrNull(i)) })
        val told = of("Line", "v1", "v1", "v1", "v2", "v2")
        assertEquals(listOf("v1", "v1", "v1", "v2", "v2"), of("Word").withSingers(listOf(told)).lines.map { it.agent })
        val more = of("Word").let { l -> l.copy(lines = l.lines + LyricLine(25_000, 2_000, "Hey")) }
        assertEquals("v2", more.withSingers(listOf(told)).lines.last().agent)
        val other = Lyrics("y", "Line", lines = song.map { LyricLine(text = "Nothing like it at all", agent = "v1") } + LyricLine(text = "Really not", agent = "v2"))
        assertEquals(of("Word"), of("Word").withSingers(listOf(other)))
    }

    @Test
    fun `lyrics that name the singers come first when timed as well`() {
        fun of(sync: String, vararg singers: String?) = io.github.xnick417x.tunr.data.Lyrics("x", sync, lines = singers.map { io.github.xnick417x.tunr.data.LyricLine(agent = it) })
        assertEquals(1, listOf(of("Word", null, null), of("Word", "v1", "v2")).best())
        assertEquals(0, listOf(of("Word", null), of("Line", "v1", "v2")).best())
        assertEquals(0, listOf(of("Word", null), of("Word", "v1", "v1000")).best())
        assertEquals(0, emptyList<io.github.xnick417x.tunr.data.Lyrics>().best())
    }

    @Test
    fun `only a named singer has a color of their own`() {
        val duet = json.decodeFromString<List<Theme>>(java.io.File("src/main/assets/themes.json").readText()).first { it.id == "duet" }
        assertEquals(duet.singerColors + duet.singerColors[0], listOf(duet.singer("v1"), duet.singer("v2"), duet.singer(null)))
        for (none in listOf("v3", "v1000")) assertEquals(null, duet.singer(none))
        assertEquals("singer", duet.waiting)
    }

    private fun ported(body: String) = io.github.xnick417x.tunr.ui.ThemePort.port(json.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject, "x", "X", "someone", "", "")

    @Test
    fun `a theme from the site becomes one of Tunr's`() {
        val t = ported("""{"background":{"mode":"kawarp","solid":"#101820","np_dim":0.5},"accent":"#80D6FE","app":{"font":"Google Sans Flex","card_radius":90,"page_bg":"same","page_wash":[0.2,700],"page_wash_color":"#27435f"},"cover":{"shape":"record"},"lyrics":{"weight":"semibold","past":[[0.5,1],[0.2,2]],"agent_colors":["#ffcc00","accent"],"dim_from_agent":true}}""")
        assertEquals(listOf("#101820", "#80d6fe", "google", "moving", "moving", "record", "#27435f"), listOf(t.bg, t.accent, t.font, t.back, t.page, t.cover, t.wash))
        assertEquals(20f, t.cardRadius)
        assertEquals(listOf("#ffcc00", "#80d6fe"), t.singers)
        assertEquals("singer", t.waiting)
        assertEquals(listOf(listOf(0.5f, 0.6f), listOf(0.2f, 1.2f)), t.past)
    }

    @Test
    fun `a theme's lights stay near their place and float only when it says so`() {
        fun lights(l: String, solid: String = "#101010") = ported("""{"background":{"solid":"$solid","overlays":$l}}""").floating
        for (still in listOf("[{}]", """[{"drift":[0.1,0.1]}]""", """[{"drift_secs":8}]""", """[{"drift":[0.1,0.1],"drift_secs":-8}]""")) {
            val l = lights(still).single()
            assertTrue(still, !l.floats && (0..50).all { l.away(3, it.toDouble()) == androidx.compose.ui.geometry.Offset.Zero })
        }
        val l = lights("""[{"color":"accent","drift":[0.02,0.05],"drift_secs":8}]""").single()
        val way = (0..1600).map { l.away(0, it / 100.0) }
        assertTrue(way.all { abs(it.x) <= 0.02f && abs(it.y) <= 0.05f } && way.maxOf { it.x } > 0.019f && way.maxOf { it.y } > 0.049f)
        assertTrue("no jumps", way.zipWithNext().all { (a, b) -> (a - b).getDistance() < 0.002f })
        assertTrue("not as one", abs(l.away(0, 1.0).y - l.away(1, 1.0).y) > 0.01f)
        assertEquals("accent", l.color)
        val (red, grey) = androidx.compose.ui.graphics.Color(0xFFFF4040) to androidx.compose.ui.graphics.Color(0xFF909090)
        assertEquals(red, l.tint(red))
        l.copy(color = "accent+120").tint(red).let { assertTrue("$it", it.green > 0.99f && abs(it.red - red.blue) < 0.01f && abs(it.blue - red.blue) < 0.01f) }
        l.copy(color = "accent-120").tint(red).let { assertTrue("$it", it.blue > 0.99f && abs(it.red - red.blue) < 0.01f) }
        assertEquals("a grey cover stays grey", grey, l.copy(color = "accent+45").tint(grey))
        // Dark words stay readable, and what isn't a light is left out.
        assertEquals(2, lights("""[{"rx":0.03,"ry":0.02},{"rx":0.4,"ry":0.4},7,"x",{"rx":0,"ry":0.1}]""").size)
        assertEquals(0.25f, lights("""[{"alpha":9}]""", "#ffffff").single().alpha)
    }

    @Test
    fun `small lights keep their shape on a phone`() {
        fun lights(l: List<String>) = ported("""{"background":{"overlays":[${l.joinToString()}]}}""").floating
        fun dot(x: Double, y: Double, rx: Double, ry: Double) = """{"x":$x,"y":$y,"rx":$rx,"ry":$ry,"alpha":0.9}"""
        // Dots around a cover on the right side of a window: round, and over the whole screen.
        val dots = lights(listOf(dot(0.54, 0.1, 0.0225, 0.04), dot(0.7, 0.05, 0.0225, 0.04), dot(0.97, 0.3, 0.0225, 0.04), dot(0.9, 0.8, 0.0225, 0.04)))
        assertTrue(dots.all { it.small && it.dx == 0f && it.dy == 0f && abs(it.rx - it.ry) < 0.0001f && it.alpha == 0.5f })
        assertEquals(listOf(0.06f, 0.94f), listOf(dots.minOf { it.x }, dots.maxOf { it.x }))
        assertEquals(listOf(0.1f, 0.05f, 0.3f, 0.8f), dots.map { it.y })
        // A branch in the top right corner and one at the bottom left stay whole, each in its corner, beside a large glow.
        val right = (0..4).map { dot(1 - it * 0.03, 0.03 + it * 0.01, 0.034, 0.02) }
        val left = (0..4).map { dot(it * 0.03, 0.9 + it * 0.01, 0.034, 0.02) }
        val all = lights(right + dot(0.5, 0.5, 0.4, 0.5) + left)
        assertEquals(listOf(false) + List(10) { true }, all.map { it.small })
        assertTrue(all.subList(1, 6).all { it.x == 1f && it.y == 0f && it.dx <= 0f && it.dy > 0f })
        assertTrue(all.subList(6, 11).all { it.x == 0f && it.y == 1f && it.dx >= 0f && it.dy < 0f })
        assertEquals("a step along the branch", -0.03f, all[2].dx - all[1].dx, 0.0001f)
        assertEquals("and down", 0.01f / DESK, all[2].dy - all[1].dy, 0.0001f)
        assertEquals("never too many", 96, lights(List(400) { dot(it / 400.0, 0.5, 0.01, 0.01) }).size)
    }

    @Test
    fun `a theme with nonsense in it still opens and can be read`() {
        val odd = listOf(
            "{}",
            """{"background":7,"accent":[1],"app":"x","lyrics":{"past":[["a"],4],"agent_colors":[1],"font_rem":[[]],"line_exit":[]},"chrome":{"progress_px":"9","disc_secs":-4,"progress_gradient":["red"]}}""",
            """{"background":{"solid":"#ffffff"},"app":{"text_color":"#fefefe","text_dim":"#f0f0f0","menu_color":"javascript:"},"lyrics":{"sung_color":"#ffffff","dim_alpha":1e300}}""",
            """{"background":{"solid":"#777777","speed":-1e9},"app":{"text_color":"#777777","card_radius":1e99},"accent":"#777"}""",
        )
        for (t in odd.map(::ported)) {
            val port = io.github.xnick417x.tunr.ui.ThemePort
            assertTrue("$t", port.contrast(t.text, t.bg) >= 4.4 && port.contrast(t.dim, t.bg) >= 4.4 && port.contrast(t.sung, t.bg) >= 4.4)
            assertTrue("$t", t.cardRadius in 0f..20f && t.speed in 0.2f..3f && t.unsung in 0.28f..1f && t.seekBand.size != 1)
            (t.lightColors + t.seekColors + t.singerColors + t.bandColors + listOfNotNull(t.seekColor, t.strokeColor, t.washColor, t.menuColor, t.barColor)).size
        }
    }

    @Test
    fun `a theme brings its own icons`() {
        val icons = ported("""{"app":{"icons":{
            "home":{"view":[48,24],"d":"M0 0h24v24h-24z M6 6v12h12v-12z M30 6h12v12h-12z","moves":[{"pieces":[2],"how":"turn","keys":[0,90,0],"secs":1}]},
            "next":{"view":[24,24],"origin":[0,0],"d":"M2 2L10 12","flip":true,"stroke":2},
            "like":{"view":[24,24],"d":"M2 2h9z","burst":true},
            "lyrics":{"view":[0,24],"d":"M0 0h9z"},"search":{"view":[24,24],"d":"nothing"},"play":7}}}""").icons
        assertEquals(setOf("home", "next", "like"), icons.keys)
        val home = icons.getValue("home")
        // The hole stays with the square it's in, so it isn't a piece of its own.
        assertEquals(listOf(0, 2), home.shapes.indices.filter { io.github.xnick417x.tunr.ui.holeIn(home.shapes, it) == null })
        // A wide one is centered in its box.
        assertEquals(listOf(0f to 6f, 12f to 6f, 12f to 18f, 0f to 18f), home.shapes[0].map { it.x to it.y })
        assertEquals(listOf(0f, 45f, 90f, 0f, 0f), listOf(0f, 0.25f, 0.5f, 1f, 9f).map { home.moves[0].at(it) })
        assertEquals(1f, home.lasts)
        assertEquals(listOf(22f, 14f), icons.getValue("next").shapes[0].map { it.x })
        assertTrue(icons.getValue("like").burst && !home.burst)
        assertTrue(ported("""{"app":{"icons":[1]}}""").icons.isEmpty())
    }

    @Test
    fun `icon paths are read as SVG writes them`() {
        fun ends(d: String) = io.github.xnick417x.tunr.ui.flatten(d).map { s -> s.last().let { it.x to it.y } }
        assertEquals(listOf(3.5f to 2.5f), ends("M1 2l2.5.5"))
        assertEquals(listOf(4f to -1f, 6f to 5f), ends("M1-1H4ZM6,2V5"))
        assertEquals(listOf(9f to 6f), ends("M1 1C2 2 3 3 4 4S8 5 9 6"))
        assertEquals(listOf(8f to 0f), ends("M0 0Q2 4 4 0T8 0"))
        // The two flags of an arc may stand right before the next number.
        val arc = io.github.xnick417x.tunr.ui.flatten("M0 0a5 5 0 0110 0")[0]
        assertEquals(-5f, arc.minOf { it.y }, 0.05f)
        assertEquals(10f, arc.last().x, 0.01f)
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
        val song = Joined(pieces.mapIndexed { i, b -> dir.resolve("$i.aac").apply { writeBytes(b) } }.map { Piece(it, CoverTag.id3Length(it)) })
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

    private fun box(name: String, vararg inside: ByteArray): ByteArray {
        val body = inside.fold(ByteArray(0)) { a, b -> a + b }
        return java.nio.ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(name.encodeToByteArray()).put(body).array()
    }

    private fun ints(vararg v: Int): ByteArray = java.nio.ByteBuffer.allocate(v.size * 4).also { b -> v.forEach(b::putInt) }.array()

    private fun whole(pieces: List<Piece>) = Joined(pieces).let { j -> ByteArray(j.size.toInt()).also { j.read(0, it, it.size) } }

    @Test
    fun `a cover goes into an m4a and its sound is still found`() {
        val file = java.io.File.createTempFile("song", ".m4a")
        val sound = ByteArray(900) { (it * 7).toByte() }
        val cover = CoverTag.Picture(ByteArray(300) { 5 }, false)
        val title = box("xnam", box("data", ints(1, 0), "Song".encodeToByteArray()))
        fun moov(at: Int) = box("moov", box("mvhd", ints(0)), box("trak", box("mdia", box("minf", box("stbl", box("stco", ints(0, 2, at, at + 400)))))), box("udta", box("meta", ints(0), box("ilst", title, box("covr", ints(1))))))
        val start = box("ftyp", ints(1)).size + moov(0).size + 8
        for (first in listOf(true, false)) {
            val parts = if (first) listOf(box("ftyp", ints(1)), moov(start), box("mdat", sound)) else listOf(box("ftyp", ints(1)), box("mdat", sound), moov(20))
            file.writeBytes(parts.reduce { a, b -> a + b })
            val made = whole(CoverTag.m4a(file, cover)!!)
            fun find(name: String) = made.toString(Charsets.ISO_8859_1).let { t -> assertEquals(t.indexOf(name), t.lastIndexOf(name)); t.indexOf(name) }
            val at = java.nio.ByteBuffer.wrap(made).getInt(find("stco") + 12)
            assertTrue(sound.contentEquals(made.copyOfRange(at, at + sound.size)))
            val art = find("covr") + 20
            assertTrue(cover.bytes.contentEquals(made.copyOfRange(art, art + 300)))
            assertTrue(find("nam") > 0)
        }
        // One that is cut off or built in an unknown way is left alone.
        file.writeBytes(box("ftyp", ints(1)) + moov(start).copyOf(60))
        assertEquals(null, CoverTag.m4a(file, cover))
        file.delete()
    }

    @Test
    fun `a cover's tag is as long as it says`() {
        val file = java.io.File.createTempFile("song", ".aac")
        val tag = CoverTag.id3(CoverTag.Picture(ByteArray(70_000) { 5 }, true))
        file.writeBytes(tag + ByteArray(50))
        assertEquals(tag.size.toLong(), CoverTag.id3Length(file))
        file.delete()
    }

    @Test
    fun `a cut cover shows its busy side`() {
        fun side(busy: IntRange) = io.github.xnick417x.tunr.ui.Focus.best(List(400) { i -> if (i % 20 in busy && i / 20 % 2 == 0) 200f else 0f }, 20, 0.7f)
        assertEquals(-1f, side(0..4))
        assertEquals(1f, side(15..19))
        assertEquals(0f, side(3..16), 0.4f)
        assertEquals(0f, side(30..31))
    }

    @Test
    fun `a cover is looked for in more than one place`() {
        val song = listOf(Thumb("https://i.ytimg.com/vi/DeumyOzKqgI/sddefault.jpg?sqp=x", 400, 225)).places(1800)
        assertTrue(song.first().endsWith("/maxresdefault.jpg") && song.last().endsWith("/hqdefault.jpg"))
        assertTrue(listOf(Thumb("https://lh3.googleusercontent.com/abc=w60-h60-l90-rj", 60, 60)).places(1800).first().contains("=w1800-"))
        assertEquals(emptyList<String>(), emptyList<Thumb>().places(100))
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

    @Test
    fun anOpusFileHoldsEveryPacketAndItsCover() {
        val out = java.io.ByteArrayOutputStream()
        val packets = List(300) { i -> ByteArray(1 + i * 3) { 0x7C }.also { it[0] = 0xFC.toByte() } }
        val cover = CoverTag.Picture(ByteArray(200_000) { (it * 7).toByte() }, false)
        val tags = Repack.tags(mapOf("TITLE" to "A song", "ARTIST" to ""), cover)
        Ogg(out, ByteArray(19), tags).run {
            packets.forEach(::add)
            end()
        }
        val b = out.toByteArray()
        val got = mutableListOf<ByteArray>()
        var part = ByteArray(0)
        var at = 0
        var last = 0L
        while (at < b.size) {
            assertEquals("OggS", b.decodeToString(at, at + 4))
            val place = java.nio.ByteBuffer.wrap(b, at + 6, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).long
            if (place >= 0) last = place
            val n = b[at + 26].toInt() and 0xFF
            var from = at + 27 + n
            for (i in 0 until n) {
                val size = b[at + 27 + i].toInt() and 0xFF
                part += b.copyOfRange(from, from + size)
                from += size
                if (size < 255) got += part.also { part = ByteArray(0) }
            }
            at = from
        }
        assertEquals(302, got.size)
        assertTrue(got[1].contentEquals(tags))
        packets.forEachIndexed { i, p -> assertTrue(got[i + 2].contentEquals(p)) }
        assertEquals(300 * 960L, last)
    }

    @Test
    fun aacFramesAreFoundAndBrokenOnesRefused() {
        val frame = byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x50, 0x80.toByte(), 1, 0x7F, 0xFC.toByte(), 9, 9, 9, 9)
        val found = Repack.adts(frame + frame, 0)
        assertEquals(listOf(7, 18), found.map { it.from })
        assertEquals(listOf(4, 44100, 2), found[0].let { listOf(it.size, it.rate, it.channels) })
        assertTrue(found[0].config.contentEquals(byteArrayOf(0x12, 0x10)))
        assertTrue(runCatching { Repack.adts(frame + frame.copyOf(9), 0) }.isFailure)
    }

    @Test
    fun anOpeningIsWhatIsSkippedBeforeTheMusic() {
        assertEquals(0L, opening(emptyList()))
        assertEquals(0L, opening(listOf(listOf(200.0, 230.0))))
        assertEquals(85_781L, opening(listOf(listOf(40.0, 85.781), listOf(0.0, 41.0), listOf(200.0, 230.0))))
        assertEquals(22_000L, opening(listOf(listOf(1.5, 22.0))))
    }

    @Test
    fun onlyAFailedConnectionCountsAsNoWayThere() {
        assertTrue(Fetch.lost(java.net.ConnectException("Failed to connect to /[2001:db8::1]:443")))
        assertTrue(Fetch.lost(java.net.SocketTimeoutException("failed to connect to /2001:db8::1 (port 443) after 4000ms")))
        assertTrue(!Fetch.lost(java.net.SocketTimeoutException("timeout")))
        assertTrue(!Fetch.lost(java.net.UnknownHostException("rr1.googlevideo.com")))
    }

    @Test fun `words are moved to where they are sung, when that is clear`() {
        val random = java.util.Random(7)
        var at = 5_000
        val told = List(120) { at += 250 + random.nextInt(90) * 10; at }
        val lines = told.chunked(6).map { l -> LyricLine(start = l[0], dur = 900, text = "a", parts = l.map { LyricPart(start = it, dur = 200, text = "a") }) }
        val words = Lyrics("Any", "Word", lines = lines)
        // Three sounds at 440 Hz in a hiss, louder where a word is sung, 390 ms later than told.
        val sung = told.map { it + 390 }
        val onsets = io.github.xnick417x.tunr.data.Onsets(12_000, 130)
        var next = 0
        for (i in 0 until 130 * 12_000) {
            val ms = i / 12
            while (next < sung.size - 1 && ms >= sung[next + 1]) next++
            val since = ms - sung[next]
            val loud = if (since in 0..200) 6_000f else 0f
            onsets.add(loud * kotlin.math.sin(i * 2 * Math.PI * 440 / 12_000).toFloat() + random.nextInt(400) - 200)
        }
        assertTrue(onsets.full)
        val starts = onsets.starts()
        val by = words.sung(starts)!!.later
        assertTrue("$by", by in 290..350)
        assertEquals(0, words.sung(FloatArray(13_000) { random.nextFloat() })!!.later)
        val fits = Lyrics("Even", "Word", lines = lines.map { l -> l.copy(parts = l.parts.map { it.copy(start = it.start + 390) }) })
        val uneven = fits.copy(lines = fits.lines.map { l -> l.copy(parts = l.parts.map { it.copy(start = it.start + random.nextInt(500) - 250) }) })
        assertTrue(fits.sung(starts)!!.beats(uneven.sung(starts)!!))
        assertFalse(uneven.sung(starts)!!.beats(fits.sung(starts)!!))
        assertNull(words.sung(FloatArray(13_000)))
        assertNull(words.sung(FloatArray(0)))
        assertNull(words.copy(lines = lines.take(5)).sung(starts))
    }

    @Test fun `the light runs evenly by a clock that jumps`() {
        val random = java.util.Random(3)
        val clock = io.github.xnick417x.tunr.data.Clock()
        var before = -1L
        fun real(ms: Int) = 10_000L + ms + (if (ms / 250 % 2 == 0) 0 else 180) + random.nextInt(60)
        for (n in 0 until 2_400) {
            val ms = (n * 8.333).toInt()
            val at = clock.at(1_000_000_000L + (n * 8_333_333L), real(ms), true, 1f)
            assertTrue("$at after $before", at >= before)
            if (n > 1) assertTrue("${at - before}", at - before <= 13)
            if (n > 300) assertTrue("$ms: $at", at - 10_000 - ms in -40..260)
            before = at
        }
        assertTrue(clock.backward > 10)
        // A jump to another place is followed, also a short one, and a pause holds still.
        var t = 1_000_000_000L + 2_400 * 8_333_333L
        val to = List(20) { t += 8_333_333L; clock.at(t, 90_000L + it * 8, true, 1f) }.last()
        assertTrue("$to", to in 90_100..90_250)
        val near = List(20) { t += 8_333_333L; clock.at(t, 89_000L + it * 8, true, 1f) }.last()
        assertTrue("$near", near in 89_100..89_250)
        val held = List(20) { t += 8_333_333L; clock.at(t, 89_160L + random.nextInt(50), false, 1f) }
        assertEquals(1, held.distinct().size)
    }

    @Test
    fun `lyrics wait while a TV still loads`() {
        val clock = io.github.xnick417x.tunr.data.Clock()
        var t = 1_000_000_000L
        fun frame(real: Long): Long { t += 8_333_333L; return clock.at(t, real, true, 1f) }
        repeat(200) { frame(10_000L + it * 8) }
        // Moved to another place, and there's nothing of it yet for 6 s.
        assertEquals(setOf(49_000L), List(720) { frame(49_000L) }.toSet())
        val on = List(240) { frame(49_000L + it * 8) }
        assertEquals(on.sorted(), on)
        assertTrue("${on.last()}", on.last() in 50_850..51_050)
        // It stops to load in between, and then the lyrics stop too.
        val stuck = List(720) { frame(51_000L) }
        assertEquals(1, stuck.takeLast(500).distinct().size)
        assertTrue("${stuck.last()}", stuck.last() - 51_000 in -150..1_300)
    }

    @Test
    fun `lyrics run evenly when the player tells its place only now and then`() {
        val clock = io.github.xnick417x.tunr.data.Clock()
        for (every in listOf(50, 375)) {
            val at = List(2_400) { n -> clock.at(1_000_000_000L + every * 1_000_000_000L + n * 8_333_333L, every * 1_000L + (n * 8.333).toLong() / every * every, true, 1f) }.drop(200)
            assertTrue("$every", at.zipWithNext().all { (a, b) -> b - a in 4..13 })
            assertTrue("$every: ${at.last() - every * 1_000L}", at.last() - every * 1_000L - 19_990 in -400..40)
        }
    }

    @Test
    fun `hidden songs and artists are left out, unless they were picked`() {
        fun t(id: String, vararg by: String) = Track(id, id, by.map { Link(it, it) })
        val all = listOf(t("1", "a"), t("2", "b"), t("3", "a", "b"), t("4", "c"))
        var h = HiddenList().with(all[3])
        assertEquals(listOf("1", "2", "3"), h.leaves(all).map { it.id })
        assertEquals(listOf("1", "2", "3", "4"), h.leaves(all, all[3]).map { it.id })
        assertEquals(listOf("1", "2", "3"), all.filter(h.shows(all)).map { it.id })
        assertEquals(1, all.takeLast(1).filter(h.shows(all.takeLast(1))).size)
        // Any of a song's artists is enough. A list opened at one of their songs plays theirs.
        h = HiddenList().with(HiddenArtist("a", setOf("a")))
        assertEquals(listOf("2", "4"), h.leaves(all).map { it.id })
        assertEquals(listOf("1", "2", "3", "4"), h.leaves(all, all[0]).map { it.id })
        // The channel and the id in songs are one artist, brought back together.
        h = h.with(HiddenArtist("a", setOf("a", "channel")))
        assertEquals(1, h.artists.size)
        assertTrue(h.without(HiddenArtist("a", setOf("channel"))).artists.isEmpty())
        val said = json.encodeToString(HiddenList.serializer(), h.with(all[1]))
        assertEquals(h.with(all[1]), json.decodeFromString(HiddenList.serializer(), said))
    }

    @Test
    fun `smart shuffle mixes in one song after every three`() {
        assertEquals(listOf(3, 6, 9), mixSlots(10, 20))
        assertEquals(listOf(3, 6), mixSlots(10, 2))
        assertEquals(emptyList<Int>(), mixSlots(2, 20))
    }

    @Test
    fun `a part to repeat always has a start before its end`() {
        val p = Part("a").from(30_000)
        assertNull(p.end)
        assertEquals(Part("a", 30_000, 50_000), p.to(50_000, 200_000))
        // Ended before it starts, it goes from the beginning; started after its end, it has none.
        assertEquals(Part("a", 0, 20_000), p.to(20_000, 200_000))
        assertNull(p.to(50_000, 200_000).from(60_000).end)
        assertEquals(199_500L, p.to(300_000, 199_500).end)
        assertNull(Part("a").to(900, 200_000).end)
    }

    @Test
    fun `a mood takes two covers, first those no other card shows`() {
        val card = { n: String, round: Boolean -> Card(n, thumbs = listOf(Thumb("$n-s", 60, 60), Thumb(n, 544, 544)), target = Target.Playlist(n), round = round) }
        val cards = listOf(card("artist", true), card("a", false), card("a", false), card("b", false), card("c", false))
        assertEquals(listOf("a", "b"), pickCovers(cards, emptySet()).map { it.url })
        assertEquals(listOf("b", "c"), pickCovers(cards, setOf("a")).map { it.url })
        assertEquals(1, pickCovers(cards.take(2), emptySet()).size)
    }

    @Test
    fun `a mood's title can be read on its color`() {
        val (black, white) = androidx.compose.ui.graphics.Color.Black to androidx.compose.ui.graphics.Color.White
        assertEquals(0.8f, colorShare(androidx.compose.ui.graphics.Color(0xFF1030A0), black, white))
        assertTrue(colorShare(androidx.compose.ui.graphics.Color.Yellow, black, white) < 0.6f)
        assertTrue(colorShare(androidx.compose.ui.graphics.Color(0xFF1030A0), white, black) < 0.8f)
    }

    @Test
    fun theNewestThemesComeFirstAndOnlyUnseenOnesCount() {
        val out = mapOf("a" to 100L, "b" to 300L, "c" to 0L, "d" to 200L)
        assertEquals(listOf("b", "d", "a"), io.github.xnick417x.tunr.ui.newestFirst(listOf("a", "b", "c", "d", "e")) { out[it] })
        assertEquals(0, io.github.xnick417x.tunr.ui.unseen(out.values, 0))
        assertEquals(1, io.github.xnick417x.tunr.ui.unseen(out.values, 200))
        assertEquals(0, io.github.xnick417x.tunr.ui.unseen(out.values, 300))
    }

    @Test
    fun theTvsRateKeepsTheSound() {
        for (from in listOf(44_100, 48_000, 96_000, 22_050)) {
            val r = io.github.xnick417x.tunr.data.Resample(from, 44_100)
            fun wave(n: Int, rate: Int) = 10_000 * kotlin.math.sin(2 * Math.PI * 1_000 * n / rate)
            for (n in 0 until from) r.put(wave(n, from).toInt().toShort(), (-wave(n, from)).toInt().toShort())
            r.finish()
            assertEquals(44_100.0, r.size / 2.0, 1.0)
            val worst = (1_000 until 43_000).maxOf { kotlin.math.abs(r.out[2 * it] - wave(it, 44_100)) }
            assertTrue("$from: off by $worst", worst < 40)
            assertTrue((1_000 until 43_000).all { kotlin.math.abs(r.out[2 * it] + r.out[2 * it + 1]) <= 2 })
        }
    }
}
