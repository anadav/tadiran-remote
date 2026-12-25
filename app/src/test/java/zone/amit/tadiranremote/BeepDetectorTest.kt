package zone.amit.tadiranremote

import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Test

class BeepDetectorTest {
    private val rate = BeepDetector.SAMPLE_RATE

    private fun silence(seconds: Double) = DoubleArray((seconds * rate).toInt())

    private fun DoubleArray.tone(hz: Int, at: Double, seconds: Double, level: Double = 1000.0) = also {
        val from = (at * rate).toInt()
        for (i in 0 until (seconds * rate).toInt()) it[from + i] += level * sin(2 * PI * hz * i / rate)
    }

    /** One reply of the console: two beeps. */
    private fun DoubleArray.reply(at: Double, hz: Int = 3996) = tone(hz, at, 0.18).tone(hz, at + 0.25, 0.18)

    private fun DoubleArray.noise(level: Double, seed: Long = 1) = also {
        val random = Random(seed)
        for (i in it.indices) it[i] += level * random.nextGaussian()
    }

    private fun DoubleArray.count() = BeepDetector.countReplies(ShortArray(size) { this[it].toInt().toShort() })

    @Test
    fun countsReplies() {
        assertEquals(0, silence(2.0).count())
        assertEquals(1, silence(2.0).reply(0.5).count())
        assertEquals(2, silence(3.0).reply(0.5).reply(1.4).count())
    }

    /** Only the second beep of the first reply was recorded. */
    @Test
    fun aPartCountsNextToAWholeReply() {
        assertEquals(2, silence(3.0).tone(3996, 0.0, 0.12).reply(0.9).count())
        assertEquals(2, silence(3.0).reply(0.5).tone(3996, 1.4, 0.12).count())
        assertEquals("a click", 1, silence(3.0).reply(0.5).tone(3996, 1.4, 0.03).count())
    }

    @Test
    fun hearsRepliesOverNoise() {
        for (seed in 1L..20L) assertEquals(1, silence(2.0).reply(0.5).noise(1000.0, seed).count())
    }

    @Test
    fun ignoresOtherSounds() {
        for (seed in 1L..50L) assertEquals(0, silence(2.0).noise(1000.0, seed).count())
        assertEquals("one beep", 0, silence(2.0).tone(4000, 0.5, 0.18).count())
        assertEquals("a long tone", 0, silence(2.0).tone(4000, 0.5, 1.2).count())
        assertEquals("another pitch", 0, silence(2.0).reply(0.5, hz = 3000).count())
    }
}
