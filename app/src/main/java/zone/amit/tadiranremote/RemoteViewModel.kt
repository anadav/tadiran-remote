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

class RemoteViewModel(app: Application) : AndroidViewModel(app), RemoteActions {
    private val prefs = app.getSharedPreferences("ac_state", Context.MODE_PRIVATE)
    private val sender = IrSender(app)
    private var pending: Job? = null
    private var expiry: Job? = null

    /** The AC may still have a timer that is no longer wanted; the next send clears it. */
    private var mustClearTimer = false

    var state by mutableStateOf(AcState.load(prefs))
        private set

    /** Always switches [state]: setting the power cancels it. */
    var timer by mutableStateOf(AcTimer.load(prefs)?.takeIf { it.turnOn != state.power })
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
        val left = timer.atMillis - System.currentTimeMillis()
        if (left > 0) {
            expiry = viewModelScope.launch {
                delay(left)
                checkTimer()
            }
        } else {
            update(state.copy(power = timer.turnOn))
            dropTimer()
        }
    }

    private fun changeTimer(next: AcTimer?) {
        timer = next
        AcTimer.save(prefs, next)
        checkTimer()
    }

    /** The AC rounds the time, so even after it has passed its timer may still be running. */
    private fun dropTimer() {
        mustClearTimer = true
        changeTimer(null)
    }

    override fun setMode(mode: Mode) = change { it.copy(mode = mode) }

    override fun setFan(fan: Fan) = change { it.copy(fan = fan) }

    override fun stepTemp(delta: Int) = change { it.copy(temp = (it.temp + delta).coerceIn(MIN_TEMP, MAX_TEMP)) }

    override fun setSwing(on: Boolean) = change { it.copy(swing = on) }

    override fun setTurbo(on: Boolean) = change { it.copy(turbo = on) }

    override fun togglePower() {
        if (timer != null) dropTimer()
        update(state.copy(power = !state.power))
        resend()
    }

    /** Re-sends the current state, for when the AC was changed by its own remote. */
    override fun resend() {
        pending?.cancel()
        pending = viewModelScope.launch { transmitState() }
    }

    override fun setTimer(hour: Int, minute: Int) {
        changeTimer(AcTimer.next(hour, minute, turnOn = !state.power))
        resend()
    }

    override fun cancelTimer() {
        dropTimer()
        resend()
    }

    /** Sends a hand-edited frame from the lab screen. */
    fun sendProbe(frame: ByteArray) {
        pending?.cancel()
        pending = viewModelScope.launch {
            val hex = TadiranProtocol.hex(frame)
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

    /** The current state, and the timer if there is one to set or clear. */
    internal fun frames(): List<ByteArray> = TadiranProtocol.frames(
        state,
        timer?.units() ?: if (mustClearTimer) TadiranProtocol.CLEAR_TIMER else null,
    )

    private suspend fun transmitState() {
        val sentTimer = timer
        val label = listOfNotNull(state.describe(), sentTimer?.describe()).joinToString(" · ")
        // If the timer ran out during the send, it still has to be cleared.
        if (transmit(frames(), label) && timer == sentTimer) mustClearTimer = false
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
