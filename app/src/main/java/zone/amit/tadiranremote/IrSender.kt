package zone.amit.tadiranremote

import android.content.Context
import android.hardware.ConsumerIrManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Pause between frames, so that the AC takes them as separate commands. */
private const val FRAME_GAP_MS = 500L

open class IrSender(context: Context) {
    private val ir: ConsumerIrManager? = context.getSystemService(ConsumerIrManager::class.java)

    open val available: Boolean
        get() = ir?.hasIrEmitter() == true

    open suspend fun send(frames: List<ByteArray>) {
        check(available) { "No IR emitter" }
        frames.forEachIndexed { i, frame ->
            if (i > 0) delay(FRAME_GAP_MS)
            // transmit() blocks until the frame is sent.
            withContext(Dispatchers.IO) {
                ir!!.transmit(TadiranProtocol.FREQUENCY, TadiranProtocol.timings(frame))
            }
        }
    }
}
