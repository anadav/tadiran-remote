package zone.amit.tadiranremote

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Finds the AC console's replies in a recording. For each command it accepts, the console of a
 * TAC 297 unit makes two 4 kHz beeps of about 0.2 s that start 0.25 s apart (measured 2026-12).
 */
object BeepDetector {
    const val SAMPLE_RATE = 16_000

    private const val BEEP_HZ = 4000
    private val NEIGHBOURS_HZ = listOf(3400, 3700, 4300, 4600)

    /** How much stronger (in power) the beep must be than each neighbour. */
    private const val MIN_RATIO = 8.0

    private const val WINDOW = SAMPLE_RATE / 50 // 20 ms
    private const val HOP = WINDOW / 2 // 10 ms
    private val HANN = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2 * PI * it / WINDOW) }

    // In hops of 10 ms. Echoes can fill the pause between the two beeps, so they count as one reply.
    private const val MAX_PAUSE = 16
    private const val MAX_REPLY = 70
    private const val MIN_REPLY = 30
    private const val MIN_PART = 8

    /**
     * The number of replies in [samples]. Once there is a whole reply, a part of one also counts:
     * noise or a microphone that started late can hide the rest.
     */
    fun countReplies(samples: ShortArray): Int {
        val beeping = (0..samples.size - WINDOW step HOP).filter { isBeep(samples, it) }.map { it / HOP }
        val lengths = ArrayList<Int>()
        var start = 0
        for (i in beeping.indices) {
            if (i + 1 < beeping.size && beeping[i + 1] - beeping[i] <= MAX_PAUSE) continue
            val length = beeping[i] - beeping[start] + 1
            if (length <= MAX_REPLY && i - start + 1 >= length / 2) lengths += length
            start = i + 1
        }
        return if (lengths.any { it >= MIN_REPLY }) lengths.count { it >= MIN_PART } else 0
    }

    private fun isBeep(samples: ShortArray, at: Int): Boolean {
        val beep = power(samples, at, BEEP_HZ)
        return beep > 0 && NEIGHBOURS_HZ.all { beep > MIN_RATIO * power(samples, at, it) }
    }

    private fun power(samples: ShortArray, at: Int, hz: Int): Double {
        var re = 0.0
        var im = 0.0
        for (i in 0 until WINDOW) {
            val x = samples[at + i] * HANN[i]
            val phase = 2 * PI * hz * i / SAMPLE_RATE
            re += x * cos(phase)
            im += x * sin(phase)
        }
        return re * re + im * im
    }
}
