package zone.amit.tadiranremote

import android.app.Application
import android.os.Looper
import java.time.Duration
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
class ListeningTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private var sends = 0

    private val sender = object : IrSender(app) {
        override val available = true
        override suspend fun send(frames: List<ByteArray>) {
            sends++
        }
    }

    /** Resends with a console that answers each attempt with the next of [replies]. */
    private fun resend(vararg replies: Int?, timer: Boolean = false): RemoteViewModel {
        val answers = replies.iterator()
        val listener = object : BeepListener(app) {
            override val allowed = true
            override suspend fun countReplies(send: suspend () -> Unit): Int? {
                send()
                return answers.next()
            }
        }
        val vm = RemoteViewModel(app, sender, listener)
        vm.listen(true)
        if (timer) vm.startTimer(AcTimer(System.currentTimeMillis() + 3_600_000, turnOn = true)) else vm.resend()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        return vm
    }

    @Test
    fun aReplyConfirms() {
        assertEquals("The AC got it: Off", resend(1).status)
        assertEquals(1, sends)
    }

    @Test
    fun silenceSendsOnceMore() {
        assertEquals("The AC got it: Off", resend(0, 1).status)
        assertEquals(2, sends)
        val vm = resend(0, 0)
        assertTrue(vm.missed!!.contains("didn't hear"))
        assertEquals(0, vm.sentCount)
        assertEquals(4, sends)
    }

    @Test
    fun aTimerNeedsTwoReplies() {
        assertTrue(resend(1, 1, timer = true).missed!!.contains("only once"))
        assertNull(resend(2, timer = true).missed)
        assertNull(resend(1, 2, timer = true).missed)
    }

    @Test
    fun switchingOffStopsAsking() {
        val vm = resend(0, 0)
        vm.listen(false)
        assertNull(vm.missed)
        vm.resend()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Sent: Off", vm.status)
    }

    @Test
    fun noMicrophoneStillSends() {
        assertTrue(resend(null).status.startsWith("Sent"))
        assertEquals(1, sends)
        val vm = RemoteViewModel(app, sender) // Robolectric grants no permission.
        vm.listen(true)
        assertFalse(vm.listening)
    }
}
