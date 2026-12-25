package zone.amit.tadiranremote

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How long to keep listening after the last frame. */
private const val LISTEN_AFTER_MS = 1200L

/** Listens for the console's beeps with the microphone. The sound is not stored. */
open class BeepListener(private val context: Context) {
    open val allowed: Boolean
        get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Runs [send] and returns how many replies followed, or null if the microphone is not available. */
    open suspend fun countReplies(send: suspend () -> Unit): Int? {
        val recorder = withContext(Dispatchers.IO) { startRecorder() }
        if (recorder == null) {
            send()
            return null
        }
        return coroutineScope {
            val chunks = ArrayList<ShortArray>()
            val reader = launch(Dispatchers.IO) { read(recorder, chunks) }
            try {
                send()
                delay(LISTEN_AFTER_MS)
            } finally {
                withContext(NonCancellable) {
                    reader.cancelAndJoin()
                    recorder.release()
                }
            }
            withContext(Dispatchers.Default) {
                BeepDetector.countReplies(chunks.flatMap { it.asIterable() }.toShortArray())
            }
        }
    }

    private fun CoroutineScope.read(recorder: AudioRecord, chunks: MutableList<ShortArray>) {
        while (isActive) {
            val chunk = ShortArray(BeepDetector.SAMPLE_RATE / 20)
            val n = recorder.read(chunk, 0, chunk.size)
            if (n <= 0) break
            chunks += chunk.copyOf(n)
        }
    }

    @SuppressLint("MissingPermission") // Checked with [allowed].
    private fun startRecorder(): AudioRecord? {
        if (!allowed) return null
        val rate = BeepDetector.SAMPLE_RATE
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        // VOICE_RECOGNITION is the source with the least processing that every phone has. Noise
        // suppression might remove the beeps.
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, mono, pcm,
                maxOf(2 * rate, AudioRecord.getMinBufferSize(rate, mono, pcm)), // At least a second.
            )
        } catch (_: IllegalArgumentException) {
            return null
        }
        return try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            recorder
        } catch (_: IllegalStateException) {
            recorder.release()
            null
        }
    }
}
