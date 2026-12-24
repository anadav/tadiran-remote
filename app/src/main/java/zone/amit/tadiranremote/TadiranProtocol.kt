package zone.amit.tadiranremote

/**
 * Tadiran TAC 297 IR protocol: the "Amcor" format in IRremoteESP8266.
 *
 * An 8-byte frame, sent LSB-first, each bit a fixed-length mark/space pair (long mark = 1):
 *
 *   0  0x01
 *   1  fan << 4 | mode          mode: 1 Cool, 2 Heat, 3 Fan, 4 Dry, 5 Auto
 *                               fan:  1 Low, 2 Mid, 3 High, 4 Auto
 *   2  temperature << 1         °C
 *   3  0x00                     unknown
 *   4  timer                    time left, in 10-minute units; 0 without a timer
 *   5  power << 4 | energy      power: 0x3 on, 0xC off, 0x2 timer;
 *                               energy: see [encode]
 *   6  swing (bits 6-7) | turbo (bits 0-1)
 *   7  sum of the nibbles of bytes 0-6
 *
 * Timer ("השהיה"): power 0x2, and the time left in byte 4, in 10-minute units. It switches the
 * AC to the opposite of what it is doing when the frame arrives: one that is on turns off, one
 * that is off stays off and turns on later. Zero time clears the timer; a plain Off does
 * not. Found by probing a TAC 297 unit (2026-12): byte 4
 * = 8, 16 and 32 made it show 1, 2 and 5 hours (1:20, 2:40 and 5:20 without the minutes); with
 * the AC off, power 0x8, 0x4 and 0xD did nothing. The lead came from a comment in
 * github.com/amirlanesman/tadiran-ac-esphome, which also calls byte 3 "shabat mode".
 *
 * Observed on a TAC 297 unit (2026-10): swing and turbo frames are accepted (the AC
 * beeps) but change nothing; flipping single bits in bytes 3-4 changes nothing visible;
 * a frame with byte 6 bits 4 and 5 both set is ignored. Turbo was tested only with the
 * selected temperature, not with the 12°/32° that [encode] sends now.
 *
 * Timings are round values within the range of the SmartIR captures; the AC accepts them.
 */
object TadiranProtocol {
    const val FREQUENCY = 38000
    const val FRAME_BYTES = 8
    const val CLEAR_TIMER = 0
    const val MAX_TIMER = 144 // 24 hours

    private const val HDR_MARK = 8500
    private const val HDR_SPACE = 4500
    private const val LONG = 1700
    private const val SHORT = 650
    private const val FOOTER_MARK = 2000
    private const val GAP = 25000
    private const val FRAMES = 2

    private const val TURBO_COOL_TEMP = 12
    private const val TURBO_HEAT_TEMP = 32

    /**
     * The frames that put the AC in [state] and set its timer to [timerUnits], see [encode]. A
     * new timer goes last, because what it does depends on whether the AC is on. Clearing goes
     * first, so that a timer that ends in between can't undo the state.
     */
    fun frames(state: AcState, timerUnits: Int?): List<ByteArray> = when (timerUnits) {
        null -> listOf(encode(state))
        CLEAR_TIMER -> listOf(encode(state, CLEAR_TIMER), encode(state))
        else -> listOf(encode(state), encode(state, timerUnits))
    }

    /** With [timerUnits], a timer frame: the time left in units of 10 minutes, or [CLEAR_TIMER]. */
    fun encode(state: AcState, timerUnits: Int? = null): ByteArray {
        val power = if (timerUnits != null) 0x20 else if (state.power) 0x30 else 0xC0
        val fixedSpeedCoolHeat =
            (state.mode == Mode.Cool || state.mode == Mode.Heat) && state.fan != Fan.Auto
        val turbo = state.turboOn
        // Remotes that have turbo send it as a temperature past the end of the scale.
        val temp = when {
            !turbo -> state.temp
            state.mode == Mode.Cool -> TURBO_COOL_TEMP
            else -> TURBO_HEAT_TEMP
        }
        val bytes = intArrayOf(
            0x01,
            fanCode(state.effectiveFan) shl 4 or modeCode(state.mode),
            temp shl 1,
            0x00,
            timerUnits ?: 0,
            // Low nibble: on the Tadiran Wind 50 remote it is the energy setting (0 auto, 2 night,
            // 3 none), and clearing either bit shows a moon on a TAC 297 unit's console. Here it
            // copies SmartIR 1345: 0 for Cool/Heat at a fixed fan speed, else 3.
            power or (if (fixedSpeedCoolHeat) 0x0 else 0x3),
            (if (state.swing) 0xC0 else 0) or (if (turbo) 0x03 else 0),
            0,
        )
        return withChecksum(ByteArray(FRAME_BYTES) { bytes[it].toByte() })
    }

    /** The time in a timer frame, in units of 10 minutes; null for any other frame. */
    fun timerUnits(frame: ByteArray): Int? =
        if (frame[5].toInt() and 0xF0 == 0x20) frame[4].toInt() and 0xFF else null

    /** Returns a copy of [frame] with byte 7 set to the checksum of bytes 0-6. */
    fun withChecksum(frame: ByteArray): ByteArray =
        frame.copyOf().also { it[7] = checksum(it).toByte() }

    fun checksum(frame: ByteArray): Int =
        (0 until 7).sumOf { val b = frame[it].toInt() and 0xFF; (b shr 4) + (b and 0xF) } and 0xFF

    /** Mark/space durations in µs for [ConsumerIrManager.transmit]. */
    fun timings(frame: ByteArray): IntArray {
        val out = ArrayList<Int>(FRAMES * (2 + 16 * FRAME_BYTES + 2))
        repeat(FRAMES) {
            out += HDR_MARK
            out += HDR_SPACE
            for (byte in frame) {
                for (bit in 0 until 8) {
                    val one = (byte.toInt() shr bit) and 1 == 1
                    out += if (one) LONG else SHORT
                    out += if (one) SHORT else LONG
                }
            }
            out += FOOTER_MARK
            out += GAP
        }
        return out.toIntArray()
    }

    fun hex(frame: ByteArray): String = frame.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

    private fun modeCode(mode: Mode): Int = when (mode) {
        Mode.Cool -> 1
        Mode.Heat -> 2
        Mode.Fan -> 3
        Mode.Dry -> 4
        Mode.Auto -> 5
    }

    private fun fanCode(fan: Fan): Int = when (fan) {
        Fan.Low -> 1
        Fan.Mid -> 2
        Fan.High -> 3
        Fan.Auto -> 4
    }
}
