package zone.amit.tadiranremote

import android.content.SharedPreferences
import java.text.DateFormat
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Date
import kotlin.math.roundToInt

/**
 * The AC's own timer: around [atMillis], the time the user picked, it switches itself on or off,
 * whichever it is not now. The app remembers it to show it, and to repeat it with every change
 * it sends. Because the AC rounds, it really switches at [switchesAtMillis].
 */
data class AcTimer(val atMillis: Long, val turnOn: Boolean, val switchesAtMillis: Long = atMillis) {
    fun describe(): String {
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(atMillis))
        return "${if (turnOn) "On" else "Off"} at $time"
    }

    /** The time left as the AC counts it: to the nearest 10 minutes, but at least 10. */
    fun units(): Int =
        ((atMillis - System.currentTimeMillis()).toDouble() / UNIT_MS).roundToInt().coerceIn(1, TadiranProtocol.MAX_TIMER)

    /** This timer once the AC is told to count [units]. If it was too close for the AC, it moves. */
    fun sent(units: Int): AcTimer {
        val switchesAt = System.currentTimeMillis() + units * UNIT_MS
        return copy(
            atMillis = if (switchesAt - atMillis > UNIT_MS / 2 + 60_000) switchesAt else atMillis,
            switchesAtMillis = switchesAt,
        )
    }

    companion object {
        const val UNIT_MS = 10 * 60_000L

        // Version 1.1 used "timer_at" and "timer_on" for a timer that the AC knew nothing about.
        private const val KEY_AT = "ac_timer_at"
        private const val KEY_ON = "ac_timer_on"
        private const val KEY_SWITCHES_AT = "ac_timer_switches_at"

        /** The next time the clock shows [hour]:[minute]: later today, or tomorrow. */
        fun next(hour: Int, minute: Int, turnOn: Boolean, now: ZonedDateTime = ZonedDateTime.now()): AcTimer {
            val today = now.with(LocalTime.of(hour, minute))
            val at = if (today.isAfter(now)) today else today.plusDays(1)
            return AcTimer(at.toInstant().toEpochMilli(), turnOn)
        }

        fun load(prefs: SharedPreferences): AcTimer? {
            val at = prefs.getLong(KEY_AT, 0)
            return if (at > 0) AcTimer(at, prefs.getBoolean(KEY_ON, false), prefs.getLong(KEY_SWITCHES_AT, at)) else null
        }

        fun save(prefs: SharedPreferences, timer: AcTimer?) {
            prefs.edit()
                .putLong(KEY_AT, timer?.atMillis ?: 0)
                .putBoolean(KEY_ON, timer?.turnOn ?: false)
                .putLong(KEY_SWITCHES_AT, timer?.switchesAtMillis ?: 0)
                .apply()
        }
    }
}
