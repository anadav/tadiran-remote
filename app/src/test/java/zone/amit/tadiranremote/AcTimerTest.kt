package zone.amit.tadiranremote

import android.app.Application
import android.content.Context
import android.os.Looper
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AcTimerTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("ac_state", Context.MODE_PRIVATE)

    /** The power nibble and timer byte of each frame sent since the last [sends]. */
    private val sent = mutableListOf<String>()

    private var sendFails = false

    private val sender = object : IrSender(app) {
        override val available = true
        override suspend fun send(frames: List<ByteArray>) {
            check(!sendFails) { "broken" }
            frames.mapTo(sent) { "%X %d".format((it[5].toInt() and 0xFF) shr 4, it[4]) }
        }
    }

    private fun sends(): List<String> {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)) // Past the debounce.
        return sent.toList().also { sent.clear() }
    }

    private fun timerIn(minutes: Int, turnOn: Boolean) =
        AcTimer(System.currentTimeMillis() + minutes * 60_000L, turnOn)

    private fun viewModel(power: Boolean, timer: AcTimer? = null): RemoteViewModel {
        AcState(power = power).save(prefs)
        AcTimer.save(prefs, timer)
        return RemoteViewModel(app, sender)
    }

    @Test
    fun nextPicksTodayOrTomorrow() {
        val now = ZonedDateTime.of(2026, 12, 25, 23, 0, 30, 0, ZoneId.of("Asia/Jerusalem"))
        fun minutesUntil(hour: Int, minute: Int) =
            Duration.between(now.toInstant(), Instant.ofEpochMilli(AcTimer.next(hour, minute, false, now).atMillis)).toMinutes()
        assertEquals(29, minutesUntil(23, 30))
        assertEquals(7 * 60 + 59, minutesUntil(7, 0))
        assertEquals(24 * 60 - 1, minutesUntil(23, 0))
    }

    @Test
    fun unitsAreTenMinutes() {
        for ((minutes, units) in listOf(1 to 1, 14 to 1, 16 to 2, 30 to 3, 57 to 6, 24 * 60 to 144)) {
            assertEquals("$minutes minutes", units, timerIn(minutes, turnOn = false).units())
        }
    }

    @Test
    fun everyChangeRepeatsTheTimer() {
        for (power in listOf(true, false)) {
            val vm = viewModel(power)
            vm.startTimer(timerIn(60, turnOn = !power))
            val expected = listOf(if (power) "3 0" else "C 0", "2 6")
            assertEquals(expected, sends())
            vm.stepTemp(+1)
            assertEquals(expected, sends())
        }
    }

    /** The AC may have missed the first try, so clear again on every send, even after a restart. */
    @Test
    fun cancellingKeepsClearingTheAcTimer() {
        val vm = viewModel(power = false)
        vm.startTimer(timerIn(60, turnOn = true))
        sends()
        vm.cancelTimer()
        assertEquals(listOf("2 0", "C 0"), sends())
        assertNull(AcTimer.load(prefs))
        RemoteViewModel(app, sender).resend()
        assertEquals(listOf("2 0", "C 0"), sends())
    }

    /** Otherwise the leftover off-timer would turn the AC back on. */
    @Test
    fun switchingByHandCancelsTheTimer() {
        val vm = viewModel(power = true, timerIn(60, turnOn = false))
        vm.togglePower()
        assertNull(vm.timer)
        assertEquals(listOf("2 0", "C 0"), sends())
    }

    /** 64 minutes are sent as 60, so the AC switches 4 minutes before the time that was picked. */
    @Test
    fun theAcSwitchesAtTheRoundedTime() {
        val vm = viewModel(power = true)
        val picked = timerIn(64, turnOn = false)
        vm.startTimer(picked)
        sends()
        val early = picked.atMillis - vm.timer!!.switchesAtMillis
        assertTrue("$early ms", early in 3 * 60_000L..4 * 60_000L)
        assertEquals(picked.atMillis, vm.timer!!.atMillis)
    }

    /** Within the last minutes a change restarts the AC's countdown at its minimum; show that time. */
    @Test
    fun aTimerTooCloseForTheAcMoves() {
        val vm = viewModel(power = true, timerIn(4, turnOn = false))
        vm.stepTemp(+1)
        assertEquals(listOf("3 0", "2 1"), sends())
        assertEquals(vm.timer!!.switchesAtMillis, vm.timer!!.atMillis)
        assertTrue(vm.timer!!.atMillis > System.currentTimeMillis() + 9 * 60_000L)
    }

    @Test
    fun aTimerThatWasNotSentIsDropped() {
        sendFails = true
        val vm = viewModel(power = true)
        vm.startTimer(timerIn(60, turnOn = false))
        sends()
        assertNull(vm.timer)
        assertNull(AcTimer.load(prefs))

        sendFails = false
        vm.startTimer(timerIn(60, turnOn = false))
        sends()
        val running = vm.timer
        sendFails = true
        vm.startTimer(timerIn(120, turnOn = false))
        sends()
        assertEquals(running, vm.timer)
    }

    @Test
    fun passedTimerSwitchesTheShownState() {
        val vm = viewModel(power = true, timerIn(-1, turnOn = false))
        assertFalse(vm.state.power)
        assertFalse(AcState.load(prefs).power)
        assertNull(vm.timer)
        assertTrue(viewModel(power = false, timerIn(-1, turnOn = true)).state.power)
    }

    @Test
    fun normalSendClearsATimerSetByAProbe() {
        val vm = viewModel(power = false)
        vm.resend()
        assertEquals(listOf("C 0"), sends())
        vm.sendProbe(TadiranProtocol.encode(vm.state, 8))
        assertEquals(listOf("2 8"), sends())
        vm.resend()
        assertEquals(listOf("2 0", "C 0"), sends())
    }
}
