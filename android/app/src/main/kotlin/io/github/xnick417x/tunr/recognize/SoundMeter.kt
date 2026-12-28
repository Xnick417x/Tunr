package io.github.xnick417x.tunr.recognize

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

// A few bars of what the microphone hears, from low to high, to show that it is listening.
class SoundMeter {
    private val fft = Fft(SIZE)
    private val input = FloatArray(SIZE)
    private val power = FloatArray(SIZE / 2 + 1)

    // The bars, 0 to 1, for the last of the first size samples of sound; null until there are enough of them.
    fun bars(sound: ShortArray, size: Int): FloatArray? {
        if (size < SIZE) return null
        for (i in 0 until SIZE) input[i] = sound[size - SIZE + i] / 32_768f * WINDOW[i]
        fft.power(input, power)
        return FloatArray(BARS) { b ->
            val low = edge(b)
            val from = (low / STEP_HZ).toInt().coerceAtMost(power.size - 1)
            val to = (edge(b + 1) / STEP_HZ).toInt().coerceIn(from + 1, power.size)
            var most = 0f
            for (i in from until to) most = max(most, power[i])
            // A sine as loud as can be reaches a quarter of the size through the window.
            val db = 20f * log10(max(sqrt(most) / (SIZE / 4f), 1e-9f)) + 3f * log2(low / 1000f)
            ((db - FLOOR_DB) / (FULL_DB - FLOOR_DB)).coerceIn(0f, 1f)
        }
    }

    companion object {
        const val BARS = 24

        private const val SIZE = 2048
        private const val STEP_HZ = SAMPLE_RATE / SIZE.toFloat()
        private const val LOWEST_HZ = 60f
        private const val HIGHEST_HZ = SAMPLE_RATE / 2f

        // Empty and full, in dB below the loudest there is.
        private const val FLOOR_DB = -78f
        private const val FULL_DB = -22f

        private val WINDOW = FloatArray(SIZE) { (0.5 - 0.5 * cos(2.0 * PI * it / SIZE)).toFloat() }

        // Where bar b starts, in Hz.
        internal fun edge(b: Int): Float = LOWEST_HZ * (HIGHEST_HZ / LOWEST_HZ).pow(b / BARS.toFloat())
    }
}
