package zone.amit.tadiranremote

import android.app.AlarmManager
import android.app.Application
import android.content.Intent
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
    private val prefs = AcTimer.prefs(app)
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))

    /** Saves a timer the way a killed app leaves it: in the prefs, with no alarm behind it. */
    private fun saveWithoutAlarm(minutesFromNow: Int) {
        AcTimer.schedule(app, AcTimer(System.currentTimeMillis() + minutesFromNow * 60_000L, turnOn = false))
        alarms.scheduledAlarms.clear()
    }

    private fun lastEvent() = prefs.getString(AcTimer.KEY_LAST_EVENT, null)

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
    fun restoreArmsFutureAndSlightlyLateTimers() {
        for (minutes in listOf(60, -5)) {
            saveWithoutAlarm(minutes)
            AcTimer.restore(app)
            assertEquals(1, alarms.scheduledAlarms.size)
            assertNotNull(AcTimer.load(prefs))
            assertNull(lastEvent())
        }
    }

    @Test
    fun restoreReportsAMissedTimer() {
        saveWithoutAlarm(-60)
        AcTimer.restore(app)
        assertEquals(0, alarms.scheduledAlarms.size)
        assertNull(AcTimer.load(prefs))
        assertTrue(lastEvent()!!.startsWith("Timer missed"))
    }

    /** Robolectric has no IR emitter, so the send fails. */
    @Test
    fun failedTimerKeepsTheOldPowerState() {
        AcState(power = true).save(prefs)
        saveWithoutAlarm(0)
        TimerReceiver().onReceive(app, Intent())
        assertTrue(AcState.load(prefs).power)
        assertNull(AcTimer.load(prefs))
        assertTrue(lastEvent()!!.contains("failed"))
        // Opening the app shows the event once.
        assertTrue(RemoteViewModel(app).status.contains("failed"))
        assertNull(lastEvent())
    }
}
