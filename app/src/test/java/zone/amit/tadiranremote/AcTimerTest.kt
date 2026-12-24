package zone.amit.tadiranremote

import android.app.Application
import android.content.Context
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
import org.robolectric.annotation.Config

/** Robolectric has no IR emitter, so nothing is sent: a frame stays due in [RemoteViewModel.frames]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AcTimerTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("ac_state", Context.MODE_PRIVATE)

    private fun timerIn(minutes: Int, turnOn: Boolean) =
        AcTimer(System.currentTimeMillis() + minutes * 60_000L, turnOn)

    private fun viewModel(power: Boolean, timer: AcTimer?): RemoteViewModel {
        AcState(power = power).save(prefs)
        AcTimer.save(prefs, timer)
        return RemoteViewModel(app)
    }

    /** The power nibble and timer byte of each frame the app would send. */
    private fun RemoteViewModel.sends() = frames().map { "%X %d".format((it[5].toInt() and 0xFF) shr 4, it[4]) }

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
        val on = viewModel(power = true, timerIn(60, turnOn = false))
        on.stepTemp(+1)
        assertEquals(listOf("3 0", "2 6"), on.sends())
        val off = viewModel(power = false, timerIn(30, turnOn = true))
        off.stepTemp(+1)
        assertEquals(listOf("C 0", "2 3"), off.sends())
    }

    @Test
    fun cancellingClearsTheAcTimer() {
        val vm = viewModel(power = false, timerIn(60, turnOn = true))
        vm.cancelTimer()
        assertEquals(listOf("C 0", "2 0"), vm.sends())
        assertNull(AcTimer.load(prefs))
    }

    /** Otherwise the leftover off-timer would turn the AC back on. */
    @Test
    fun switchingByHandCancelsTheTimer() {
        val vm = viewModel(power = true, timerIn(60, turnOn = false))
        vm.togglePower()
        assertNull(vm.timer)
        assertEquals(listOf("C 0", "2 0"), vm.sends())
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
    fun noTimerSendsOnlyTheState() {
        assertEquals(listOf("3 0"), viewModel(power = true, timer = null).sends())
    }
}
