package zone.amit.tadiranremote

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** How long to keep listening after the last frame. */
private const val LISTEN_AFTER_MS = 1200L

/** The console has finished replying this long after a frame. */
private const val REPLY_OVER_MS = 700L

/** A microphone that starts this long after the send may have missed the reply. */
private const val TOO_LATE_MS = 250L

/** Listens for the console's beeps with the microphone. The sound is not stored. */
open class BeepListener(private val context: Context) {
    private var lastSentAt = 0L

    /** A send that was replaced by a newer one still finishes its frame; the newer one waits for it. */
    private val sending = Mutex()

    open val allowed: Boolean
        get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Runs [send] and returns how many replies followed, or null if the microphone didn't work. */
    open suspend fun countReplies(send: suspend () -> Unit): Int? = sending.withLock {
        // Don't take the reply to the previous command for a reply to this one.
        delay(lastSentAt + REPLY_OVER_MS - SystemClock.elapsedRealtime())
        coroutineScope {
            val stop = AtomicBoolean()
            // Starts while sending: the user may not hold the phone up for long.
            val recording = async(Dispatchers.IO) { record { stop.get() || !isActive } }
            val sentAt = SystemClock.elapsedRealtime()
            try {
                send()
            } finally {
                lastSentAt = SystemClock.elapsedRealtime()
            }
            delay(LISTEN_AFTER_MS)
            stop.set(true)
            val sound = recording.await() ?: return@coroutineScope null
            val replies = withContext(Dispatchers.Default) { BeepDetector.countReplies(sound.since(sentAt)) }
            if (replies == 0 && sound.startedAt - sentAt > TOO_LATE_MS) null else replies
        }
    }

    private class Sound(val startedAt: Long, val samples: ShortArray) {
        fun since(time: Long): ShortArray {
            val skip = (time - startedAt).coerceAtLeast(0) * BeepDetector.SAMPLE_RATE / 1000
            return samples.copyOfRange(minOf(skip.toInt(), samples.size), samples.size)
        }
    }

    /** Records until [stopped]; null if the microphone is not available or fails. */
    private fun record(stopped: () -> Boolean): Sound? {
        val recorder = createRecorder() ?: return null
        try {
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) return null
            val startedAt = SystemClock.elapsedRealtime()
            val samples = ArrayList<Short>()
            val chunk = ShortArray(BeepDetector.SAMPLE_RATE / 20)
            while (!stopped()) {
                val n = recorder.read(chunk, 0, chunk.size)
                if (n <= 0) return null
                for (i in 0 until n) samples += chunk[i]
            }
            return Sound(startedAt, samples.toShortArray())
        } catch (_: IllegalStateException) {
            return null
        } finally {
            recorder.release()
        }
    }

    @SuppressLint("MissingPermission") // Checked with [allowed].
    private fun createRecorder(): AudioRecord? {
        if (!allowed) return null
        val rate = BeepDetector.SAMPLE_RATE
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        return try {
            // VOICE_RECOGNITION is the source with the least processing that every phone has.
            // Noise suppression might remove the beeps.
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, mono, pcm,
                maxOf(2 * rate, AudioRecord.getMinBufferSize(rate, mono, pcm)), // At least a second.
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
