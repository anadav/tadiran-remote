package zone.amit.tadiranremote

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checks the encoder against SmartIR's captures of the real TAC 297 remote
 * (codes/climate/1345.json, converted to Flipper format by tadiran-irdb).
 */
class TadiranProtocolTest {
    private val captures = parseFlipperIr(File("src/test/resources/smartir_1345.ir").readText())

    /** Decodes the first frame of a raw capture: long mark = 1, LSB-first. */
    private fun decode(pattern: IntArray): ByteArray = ByteArray(8) { byte ->
        var v = 0
        for (bit in 0 until 8) if (pattern[2 + 2 * (8 * byte + bit)] > 1100) v = v or (1 shl bit)
        v.toByte()
    }

    private fun stateFor(name: String, frame: ByteArray): AcState {
        // SmartIR recorded some codes with swing on (byte 6 bits 6-7). The name doesn't say so,
        // so it is taken from the capture, and these tests don't check the swing bits.
        val swing = frame[6].toInt() and 0xC0 != 0
        if (name == "Off") return AcState(power = false, mode = Mode.Cool, fan = Fan.Mid, temp = 27, swing = swing)
        val (mode, fan, temp) = name.split('_')
        return AcState(true, Mode.valueOf(mode), Fan.valueOf(fan), temp.toInt(), swing)
    }

    @Test
    fun matchesEveryGoodCapture() {
        val good = captures.filterKeys { it !in BROKEN_CAPTURES }
        assertEquals(301 - BROKEN_CAPTURES.size, good.size)
        for ((name, pattern) in good) {
            val captured = decode(pattern)
            assertEquals(name, TadiranProtocol.hex(captured),
                TadiranProtocol.hex(TadiranProtocol.encode(stateFor(name, captured))))
        }
    }

    @Test
    fun brokenCapturesAreReallyBroken() {
        for (name in BROKEN_CAPTURES) {
            val captured = decode(captures.getValue(name))
            assertNotEquals(name, TadiranProtocol.hex(captured),
                TadiranProtocol.hex(TadiranProtocol.encode(stateFor(name, captured))))
        }
    }

    @Test
    fun timingsRoundTrip() {
        for (mode in Mode.entries) for (fan in Fan.entries) for (temp in MIN_TEMP..MAX_TEMP)
            for (power in listOf(true, false)) for (extra in listOf(false, true)) {
                val frame = TadiranProtocol.encode(AcState(power, mode, fan, temp, swing = extra, turbo = extra))
                val pattern = TadiranProtocol.timings(frame)
                assertArrayEquals(frame, decode(pattern))
                assertTrue(pattern.size % 2 == 0 && pattern.all { it > 0 })
                assertTrue("too long for ConsumerIrManager", pattern.sum() < 2_000_000)
            }
    }

    @Test
    fun checksumIsNibbleSum() {
        val off = TadiranProtocol.encode(AcState(power = false, mode = Mode.Cool, fan = Fan.Mid, temp = 27, swing = true))
        assertEquals("01 21 36 00 00 C0 C0 25", TadiranProtocol.hex(off))
    }

    /** 80 minutes with the AC on, and 160 with it off, are frames that set the timer on a TAC 297 unit. */
    @Test
    fun timerCountsTenMinuteUnits() {
        val cool = AcState(power = true)
        fun frame(state: AcState, minutes: Int?) = TadiranProtocol.hex(TadiranProtocol.encode(state, minutes))
        assertEquals("01 41 30 00 08 23 00 16", frame(cool, 80))
        assertEquals("01 41 30 00 03 23 00 11", frame(cool, 30))
        assertEquals("01 41 30 00 06 23 00 14", frame(cool, 57))
        assertEquals("01 41 30 00 01 23 00 0F", frame(cool, 0))
        assertEquals("01 41 30 00 90 23 00 17", frame(cool, 48 * 60))
        assertEquals("01 41 30 00 10 23 00 0F", frame(cool.copy(power = false), 160))
    }

    /** The AC must be on before an off-timer arrives, and off before an on-timer does. */
    @Test
    fun timerFollowsTheState() {
        val on = AcState(power = true)
        val off = AcState(power = false)
        fun powers(state: AcState, turnOn: Boolean?): List<Int> {
            val timer = turnOn?.let { AcTimer(System.currentTimeMillis() + 3_600_000, it) }
            return TadiranProtocol.frames(state, timer).map { (it[5].toInt() and 0xFF) shr 4 }
        }
        assertEquals(listOf(0x3, 0x2), powers(on, turnOn = false))
        assertEquals(listOf(0xC, 0x2), powers(off, turnOn = true))
        assertEquals(listOf(0x3), powers(on, turnOn = true))
        assertEquals(listOf(0xC), powers(off, turnOn = false))
        assertEquals(listOf(0x3), powers(on, turnOn = null))
    }

    /** Lo and Hi from the Amcor remote (IRremoteESP8266 issue #834), apart from byte 5's low nibble. */
    @Test
    fun turboMatchesAmcorCaptures() {
        fun turbo(mode: Mode) = TadiranProtocol.hex(TadiranProtocol.encode(AcState(power = true, mode = mode, turbo = true)))
        assertEquals("01 41 18 00 00 33 03 18", turbo(Mode.Cool)) // captured: 01 41 18 00 00 30 03 15
        assertEquals("01 42 40 00 00 33 03 14", turbo(Mode.Heat)) // captured: 01 42 40 00 00 30 03 11
    }

    @Test
    fun turboOnlyInCoolAndHeat() {
        val cool = TadiranProtocol.encode(AcState(power = true, mode = Mode.Cool, turbo = true))
        val fan = TadiranProtocol.encode(AcState(power = true, mode = Mode.Fan, fan = Fan.Low, turbo = true))
        assertEquals(0x03, cool[6].toInt() and 0x03)
        assertEquals(0x00, fan[6].toInt() and 0x03)
    }

    companion object {
        /** Bit-shifted captures (bad checksum), and ones that send the wrong temperature. */
        val BROKEN_CAPTURES = setOf(
            "Cool_Auto_17", "Auto_Auto_20", "Fan_Mid_23",
            "Cool_High_17", "Cool_High_18", "Cool_High_28",
        )
    }
}
