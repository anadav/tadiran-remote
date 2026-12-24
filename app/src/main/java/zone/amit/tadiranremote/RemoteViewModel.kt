package zone.amit.tadiranremote

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Rapid taps (e.g. + + +) only send the state they end on. */
private const val DEBOUNCE_MS = 350L

private const val KEY_CLEAR_UNTIL = "clear_timer_until"

/** How long after its expected time a timer may still be running, if the AC missed a change to it. */
private const val TIMER_MARGIN_MS = 20 * 60_000L

class RemoteViewModel @JvmOverloads constructor(
    app: Application,
    private val sender: IrSender = IrSender(app),
) : AndroidViewModel(app), RemoteActions {
    private val prefs = app.getSharedPreferences("ac_state", Context.MODE_PRIVATE)
    private var pending: Job? = null
    private var expiry: Job? = null

    /**
     * Until this time the AC may still have a timer that was cancelled or replaced. The AC never
     * confirms anything, so every send clears it again until then.
     */
    private var clearTimerUntil = prefs.getLong(KEY_CLEAR_UNTIL, 0)
        set(value) {
            field = value
            prefs.edit().putLong(KEY_CLEAR_UNTIL, value).apply()
        }

    var state by mutableStateOf(AcState.load(prefs))
        private set

    /** Always switches [state]: setting the power cancels it. */
    var timer by mutableStateOf(AcTimer.load(prefs))
        private set

    var status by mutableStateOf(if (sender.available) "" else "This phone has no IR emitter")
        private set

    /** Increments after every successful transmission, so the UI can give haptic feedback. */
    var sentCount by mutableIntStateOf(0)
        private set

    /** The lab's flipped bits per frame byte, and the probes sent so far, newest first. */
    var probeMasks by mutableStateOf(IntArray(TadiranProtocol.FRAME_BYTES))
    val probesSent = mutableStateListOf<String>()

    val hasEmitter: Boolean get() = sender.available

    init {
        checkTimer()
    }

    /** Once the timer's time has come, the AC has switched itself. Call when the app is shown. */
    fun checkTimer() {
        expiry?.cancel()
        val timer = timer ?: return
        val left = timer.switchesAtMillis - System.currentTimeMillis()
        if (left > 0) {
            expiry = viewModelScope.launch {
                delay(left)
                checkTimer()
            }
        } else {
            update(state.copy(power = timer.turnOn))
            changeTimer(null)
        }
    }

    private fun changeTimer(next: AcTimer?) {
        timer?.let { clearTimerUntil = maxOf(clearTimerUntil, it.switchesAtMillis + TIMER_MARGIN_MS) }
        timer = next
        AcTimer.save(prefs, next)
        checkTimer()
    }

    override fun setMode(mode: Mode) = change { it.copy(mode = mode) }

    override fun setFan(fan: Fan) = change { it.copy(fan = fan) }

    override fun stepTemp(delta: Int) = change { it.copy(temp = (it.temp + delta).coerceIn(MIN_TEMP, MAX_TEMP)) }

    override fun setSwing(on: Boolean) = change { it.copy(swing = on) }

    override fun setTurbo(on: Boolean) = change { it.copy(turbo = on) }

    override fun togglePower() {
        if (timer != null) changeTimer(null)
        update(state.copy(power = !state.power))
        resend()
    }

    /** Re-sends the current state, for when the AC was changed by its own remote. */
    override fun resend() {
        pending?.cancel()
        pending = viewModelScope.launch { transmitState() }
    }

    override fun startTimer(timer: AcTimer) {
        val before = this.timer
        changeTimer(timer)
        pending?.cancel()
        pending = viewModelScope.launch {
            if (!transmitState()) changeTimer(before) // The AC never got the new one.
        }
    }

    override fun cancelTimer() {
        changeTimer(null)
        resend()
    }

    /** Sends a hand-edited frame from the lab screen. */
    fun sendProbe(frame: ByteArray) {
        pending?.cancel()
        pending = viewModelScope.launch {
            val hex = TadiranProtocol.hex(frame)
            // If the probe sets a timer, make "Send normal" clear it.
            TadiranProtocol.timerUnits(frame)?.let {
                val end = System.currentTimeMillis() + it * AcTimer.UNIT_MS
                clearTimerUntil = maxOf(clearTimerUntil, end + TIMER_MARGIN_MS)
            }
            if (transmit(listOf(frame), hex)) probesSent.add(0, hex)
        }
    }

    /** While the AC is off, it needs changes only if its timer will turn it on. */
    private val acNeedsChanges: Boolean
        get() = state.power || timer != null

    private fun change(transform: (AcState) -> AcState) {
        val next = transform(state)
        if (next == state) return
        update(next)
        if (!acNeedsChanges) return
        pending?.cancel()
        pending = viewModelScope.launch {
            delay(DEBOUNCE_MS)
            // The timer may have switched the AC meanwhile.
            if (acNeedsChanges) transmitState()
        }
    }

    private fun update(next: AcState) {
        state = next
        state.save(prefs)
    }

    /** Sends the state, and the timer if there is one to set or clear; returns whether it was sent. */
    private suspend fun transmitState(): Boolean {
        val before = timer
        val units = before?.units()
            ?: TadiranProtocol.CLEAR_TIMER.takeIf { System.currentTimeMillis() < clearTimerUntil }
        // Restart the countdown before sending, so that the old one can't run out during the send.
        if (before != null && units != null) changeTimer(before.sent(units))
        val label = listOfNotNull(state.describe(), timer?.describe()).joinToString(" · ")
        val sent = transmit(TadiranProtocol.frames(state, units), label)
        if (!sent && before != null) changeTimer(before)
        return sent
    }

    /** Sends [frames] and reports them as [label]; returns whether they were sent. */
    private suspend fun transmit(frames: List<ByteArray>, label: String): Boolean {
        if (!sender.available) {
            status = "This phone has no IR emitter"
            return false
        }
        return try {
            sender.send(frames)
            sentCount++
            status = "Sent: $label"
            true
        } catch (e: CancellationException) {
            throw e // Replaced by a newer send, which reports its own result.
        } catch (e: Exception) {
            status = "Send failed: ${e.message}"
            false
        }
    }
}
