package zone.amit.tadiranremote

import android.content.SharedPreferences
import java.text.DateFormat
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Date
import kotlin.math.roundToInt

/**
 * The AC's own timer: at [atMillis] it switches itself on or off, whichever it is not now. The
 * app remembers it to show it, and to repeat it with every change it sends.
 */
data class AcTimer(val atMillis: Long, val turnOn: Boolean) {
    fun describe(): String {
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(atMillis))
        return "${if (turnOn) "On" else "Off"} at $time"
    }

    /** The time left as the AC counts it: to the nearest 10 minutes, but at least 10. */
    fun units(): Int {
        val minutes = ((atMillis - System.currentTimeMillis()) / 60_000.0).roundToInt()
        return ((minutes + 5) / 10).coerceIn(1, TadiranProtocol.MAX_TIMER)
    }

    companion object {
        private const val KEY_AT = "timer_at"
        private const val KEY_ON = "timer_on"

        /** The next time the clock shows [hour]:[minute]: later today, or tomorrow. */
        fun next(hour: Int, minute: Int, turnOn: Boolean, now: ZonedDateTime = ZonedDateTime.now()): AcTimer {
            val today = now.with(LocalTime.of(hour, minute))
            val at = if (today.isAfter(now)) today else today.plusDays(1)
            return AcTimer(at.toInstant().toEpochMilli(), turnOn)
        }

        fun load(prefs: SharedPreferences): AcTimer? {
            val at = prefs.getLong(KEY_AT, 0)
            return if (at > 0) AcTimer(at, prefs.getBoolean(KEY_ON, false)) else null
        }

        fun save(prefs: SharedPreferences, timer: AcTimer?) {
            prefs.edit().putLong(KEY_AT, timer?.atMillis ?: 0).putBoolean(KEY_ON, timer?.turnOn ?: false).apply()
        }
    }
}
