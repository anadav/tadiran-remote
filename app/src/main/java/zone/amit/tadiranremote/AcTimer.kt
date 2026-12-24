package zone.amit.tadiranremote

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import java.text.DateFormat
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking

const val PREFS = "ac_state"

/** A timer the phone could not fire on time is still sent if it is at most this late. */
private const val MAX_LATE_MS = 15 * 60_000L

/**
 * A pending "turn the AC on/off at [atMillis]". It is set on the AC (see
 * [TadiranProtocol.frames]), and the phone also sends the code at that time as a backup.
 */
data class AcTimer(val atMillis: Long, val turnOn: Boolean) {
    fun describe(): String {
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(atMillis))
        return "${if (turnOn) "On" else "Off"} at $time"
    }

    /** The AC can only time a change: turning off when it is on, and on when it is off. */
    fun changes(state: AcState): Boolean = turnOn != state.power

    /** What to set the AC's timer to while it is in [state]; it must not switch a [state] that is already right. */
    fun unitsFor(state: AcState): Int =
        if (changes(state)) ((minutesLeft() + 5) / 10).coerceIn(1, TadiranProtocol.MAX_TIMER)
        else TadiranProtocol.CLEAR_TIMER

    fun minutesLeft(): Int = ((atMillis - System.currentTimeMillis()) / 60_000.0).roundToInt()

    companion object {
        private const val KEY_AT = "timer_at"
        private const val KEY_ON = "timer_on"

        /** The next time the clock shows [hour]:[minute]: later today, or tomorrow. */
        fun next(hour: Int, minute: Int, turnOn: Boolean, now: ZonedDateTime = ZonedDateTime.now()): AcTimer {
            val today = now.with(LocalTime.of(hour, minute))
            val at = if (today.isAfter(now)) today else today.plusDays(1)
            return AcTimer(at.toInstant().toEpochMilli(), turnOn)
        }

        /** What the timer did, until [RemoteViewModel] shows it. */
        const val KEY_LAST_EVENT = "timer_last_event"

        fun load(prefs: SharedPreferences): AcTimer? {
            val at = prefs.getLong(KEY_AT, 0)
            return if (at > 0) AcTimer(at, prefs.getBoolean(KEY_ON, false)) else null
        }

        fun schedule(context: Context, timer: AcTimer) {
            prefs(context).edit().putLong(KEY_AT, timer.atMillis).putBoolean(KEY_ON, timer.turnOn).apply()
            arm(context, timer.atMillis)
        }

        fun cancel(context: Context) {
            prefs(context).edit().remove(KEY_AT).remove(KEY_ON).apply()
            context.getSystemService(AlarmManager::class.java).cancel(firePending(context))
        }

        /**
         * Re-arms the saved timer, because Android drops alarms on reboot and on force-stop.
         * Arming twice is harmless, and a time that has just passed fires at once.
         */
        fun restore(context: Context) {
            val prefs = prefs(context)
            val timer = load(prefs) ?: return
            if (System.currentTimeMillis() - timer.atMillis <= MAX_LATE_MS) {
                arm(context, timer.atMillis)
            } else {
                cancel(context)
                prefs.edit().putString(KEY_LAST_EVENT, "Timer missed: ${timer.describe()}").apply()
            }
        }

        /**
         * setAlarmClock is the alarm type least affected by Doze and vendor battery savers;
         * it also shows the alarm icon in the status bar while the timer is set.
         */
        private fun arm(context: Context, atMillis: Long) {
            val alarms = context.getSystemService(AlarmManager::class.java)
            val show = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setAlarmClock(AlarmManager.AlarmClockInfo(atMillis, show), firePending(context))
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, firePending(context))
            }
        }

        private fun firePending(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 0, Intent(context, TimerReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
        )

        internal fun prefs(context: Context): SharedPreferences =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
}

/**
 * Fires the timer: sends the AC state with power switched, and records the result. It also clears
 * the AC's own timer, which may be a few minutes late and would switch the AC back.
 */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = AcTimer.prefs(context)
        val timer = AcTimer.load(prefs) ?: return
        AcTimer.cancel(context)
        val state = AcState.load(prefs).copy(power = timer.turnOn)
        val result = try {
            runBlocking { IrSender(context).send(TadiranProtocol.frames(state, TadiranProtocol.CLEAR_TIMER)) }
            state.save(prefs)
            "Timer (${timer.describe()}): sent"
        } catch (e: Exception) {
            "Timer (${timer.describe()}) failed: ${e.message}"
        }
        prefs.edit().putString(AcTimer.KEY_LAST_EVENT, result).apply()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) AcTimer.restore(context)
    }
}
