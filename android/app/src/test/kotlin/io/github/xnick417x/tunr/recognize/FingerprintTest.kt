package io.github.xnick417x.tunr.recognize

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Test
import io.github.xnick417x.tunr.sources.assertEquals
import io.github.xnick417x.tunr.sources.assertNull
import io.github.xnick417x.tunr.sources.assertTrue

// Drums over a tone that changes with each beat, all in whole numbers, so it is the same sound everywhere.
internal fun testSound(samples: Int): ShortArray {
    var seed = 20_260_101
    val periods = intArrayOf(40, 27, 16, 11, 7, 4)
    return ShortArray(samples) { i ->
        seed = seed * 1_103_515_245 + 12_345
        val noise = seed shr 20
        val beat = i % 5000
        val period = periods[i / 5000 % 6]
        val hit = if (beat < 1500) noise * (1500 - beat) / 500 else 0
        val tone = (i % period * 2 - period) * 3000 / period * (5000 - beat) / 5000
        (hit + tone).toShort()
    }
}

class FingerprintTest {
    private fun peaks(s: String) = s.split(", ").map { p -> p.split(' ').map { it.toInt() }.let { Peak(it[0], it[1], it[2]) } }

    // Worked out by a second implementation, which gives the peaks of the format's own reference recording.
    @Test
    fun aKnownSoundHasItsKnownPeaks() {
        val sound = testSound(3 * SAMPLE_RATE)
        assertEquals(listOf<Short>(-7812, -8889, -1347, -5021, -442, -3123), sound.take(6))
        assertEquals(listOf<Short>(-4075, 2661, -5975, 4671), sound.slice(5000..5003))
        val print = Fingerprint.of(sound)
        assertEquals(3000, print.durationMs)
        assertEquals(listOf(9, 33, 85, 81), print.bands.map { it.size })
        val low = peaks(
            "12 29005 3276, 88 23431 3195, 127 22454 2851, 165 22249 3705, 167 24221 2228, 205 24462 2573, 247 28832 3280, 284 23967 2165, 322 22973 3765",
        )
        val next = peaks(
            "9 22913 5297, 9 23726 7754, 9 22692 8555, 9 24198 10966, 13 26498 6556, 13 25733 9828, 48 23647 7949, 49 23879 5896, 52 28691 4852, " +
                "55 26200 9708, 87 22510 6311, 92 28742 8198, 126 23015 5507, 127 23679 7242, 127 24081 8675, 127 24189 10375, 165 23198 7641, " +
                "165 24047 10012, 166 23723 8382, 167 23433 5703, 204 22986 5498, 204 23350 10590, 205 23080 7988, 245 24044 8461, 246 25920 9838, " +
                "247 26612 6546, 248 22952 7498, 285 29230 4857, 286 26538 9719, 321 23072 6103, 321 23619 7295, 322 23431 11325, 325 29131 8192",
        )
        for ((want, got) in listOf(low to print.bands[0], next to print.bands[1])) {
            for ((w, g) in want.zip(got)) {
                // Rounding may differ by one step from one machine to another.
                assertTrue(w.pass == g.pass && abs(w.magnitude - g.magnitude) <= 1 && abs(w.bin - g.bin) <= 1, "$g for $w")
            }
        }
    }

    @Test
    fun aFingerprintIsWrittenInShazamsFormat() {
        // Gaps of 254 passes and of more, a band with an odd length, and two empty ones.
        val print = Fingerprint(192_000, listOf(listOf(Peak(3, 1000, 3000)), emptyList(), listOf(Peak(0, 6144, 15_000), Peak(254, 65_535, 20_000), Peak(600, 7, 21_000)), emptyList()))
        assertEquals(
            "8025feca0d354f2334000000009c119400000000000000000000000000000018000000000000000000fd020000007c000000004034000000" +
                "400003600500000003e803b80b0000004200036014000000000018983afeffff204eff580200000007000852",
            print.toBytes().joinToString("") { "%02x".format(it) },
        )
        assertEquals(
            "data:audio/vnd.shazam.sig;base64,gCX+yg01TyM0AAAAAJwRlAAAAAAAAAAAAAAAAAAAABgAAAAAAAAAAAD9AgAAAHwAAAAAQDQAAABAAANgBQAAAAPoA7gLAAAAQgADYBQAAAAAABiYOv7//yBO/1gCAAAABwAIUg==",
            print.toUri(),
        )
        assertEquals(12_000, print.durationMs)
    }

    @Test
    fun aToneIsInItsOwnBand() {
        // 1 kHz that swells and fades: a steady one stands above nothing around it.
        val tone = ShortArray(4 * SAMPLE_RATE) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            ((0.55 + 0.45 * sin(2 * PI * 0.9 * t)) * sin(2 * PI * 1000 * t) * 12_000).toInt().toShort()
        }
        val sizes = Fingerprint.of(tone).bands.map { it.size }
        assertTrue(sizes[1] > 0 && sizes[1] == sizes.max(), "$sizes")
    }

    @Test
    fun silenceAndTooShortASoundHaveNoPeaks() {
        assertEquals(0, Fingerprint.of(ShortArray(4 * SAMPLE_RATE)).peaks)
        assertEquals(0, Fingerprint.of(ShortArray(100) { 9000 }).peaks)
        // Only the first part, when told to.
        val sound = testSound(2 * SAMPLE_RATE)
        assertEquals(Fingerprint.of(sound.copyOf(SAMPLE_RATE)).bands, Fingerprint.of(sound, SAMPLE_RATE).bands)
    }

    @Test
    fun aToneFillsItsOwnBar() {
        val sound = ShortArray(2048) { (sin(2 * PI * 1000 * it / SAMPLE_RATE) * 16_000).toInt().toShort() }
        val bars = SoundMeter().bars(sound, sound.size)!!
        assertEquals(SoundMeter.BARS, bars.size)
        val loudest = bars.indices.maxBy { bars[it] }
        assertTrue(SoundMeter.edge(loudest) <= 1100f && SoundMeter.edge(loudest + 1) >= 900f, "bar $loudest")
        assertTrue(bars[loudest] > 0.9f && bars[0] < 0.2f, bars.toList().toString())
        assertTrue(SoundMeter().bars(ShortArray(2048), 2048)!!.all { it == 0f })
        assertNull(SoundMeter().bars(sound, 2000))
    }
}
