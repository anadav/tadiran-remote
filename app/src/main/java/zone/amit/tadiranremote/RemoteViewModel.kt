package zone.amit.tadiranremote

import android.app.Application
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Rapid taps (e.g. + + +) only send the state they end on. */
private const val DEBOUNCE_MS = 350L

class RemoteViewModel(app: Application) : AndroidViewModel(app), RemoteActions {
    private val prefs = AcTimer.prefs(app)
    private val sender = IrSender(app)
    private var pending: Job? = null

    init {
        AcTimer.restore(app)
    }

    var state by mutableStateOf(AcState.load(prefs))
        private set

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

    // The timer fires in TimerReceiver, possibly while the app is open: pick up its changes.
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
        state = AcState.load(p)
        timer = AcTimer.load(p)
        if (key == AcTimer.KEY_LAST_EVENT) showTimerEvent()
    }

    init {
        showTimerEvent()
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onCleared() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
    }

    /** Shows what the timer did, once: it may have fired while the app was not running. */
    private fun showTimerEvent() {
        val event = prefs.getString(AcTimer.KEY_LAST_EVENT, null) ?: return
        status = event
        prefs.edit().remove(AcTimer.KEY_LAST_EVENT).apply()
    }

    override fun setMode(mode: Mode) = change { it.copy(mode = mode) }

    override fun setFan(fan: Fan) = change { it.copy(fan = fan) }

    override fun stepTemp(delta: Int) = change { it.copy(temp = (it.temp + delta).coerceIn(MIN_TEMP, MAX_TEMP)) }

    override fun setSwing(on: Boolean) = change { it.copy(swing = on) }

    override fun setTurbo(on: Boolean) = change { it.copy(turbo = on) }

    override fun togglePower() {
        update(state.copy(power = !state.power))
        resend()
    }

    /** Re-sends the current state, for when the AC was changed by its own remote. */
    override fun resend() {
        pending?.cancel()
        pending = viewModelScope.launch { transmitState() }
    }

    override fun setTimer(minutes: Int, turnOn: Boolean) {
        val timer = AcTimer(System.currentTimeMillis() + minutes * 60_000L, turnOn)
        AcTimer.schedule(getApplication(), timer)
        status = "Timer set: ${timer.describe()}"
        if (state.power) resend() // Tell the AC.
    }

    override fun cancelTimer() {
        AcTimer.cancel(getApplication())
        status = "Timer cancelled"
        if (state.power) resend() // A frame without a timer.
    }

    /** Sends a hand-edited frame from the lab screen. */
    fun sendProbe(frame: ByteArray) {
        pending?.cancel()
        pending = viewModelScope.launch {
            val hex = TadiranProtocol.hex(frame)
            if (transmit(frame, hex)) probesSent.add(0, hex)
        }
    }

    private fun change(transform: (AcState) -> AcState) {
        val next = transform(state)
        if (next == state) return
        update(next)
        if (!state.power) return
        pending?.cancel()
        pending = viewModelScope.launch {
            delay(DEBOUNCE_MS)
            // The timer may have turned the AC off meanwhile; don't turn it back on.
            if (state.power) transmitState()
        }
    }

    private fun update(next: AcState) {
        state = next
        state.save(prefs)
    }

    private suspend fun transmitState(): Boolean {
        val offTimer = timer?.takeIf { state.power && !it.turnOn }
        return transmit(
            TadiranProtocol.encode(state, offTimer?.offInMinutes()),
            listOfNotNull(state.describe(), offTimer?.describe()).joinToString(" · "),
        )
    }

    /** Sends [frame] and reports it as [label]; returns whether it was sent. */
    private suspend fun transmit(frame: ByteArray, label: String): Boolean {
        if (!sender.available) {
            status = "This phone has no IR emitter"
            return false
        }
        return try {
            withContext(Dispatchers.IO) { sender.send(frame) }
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
