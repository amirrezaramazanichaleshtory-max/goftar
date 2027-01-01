package app.goftar.asr

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import kotlin.math.sqrt

/**
 * Microphone capture: AudioRecord, VOICE_RECOGNITION source, 16 kHz mono float in [-1, 1], 100 ms chunks.
 * Audio lives only in memory and is never written to disk or sent anywhere.
 */
class AudioRecorder(
    private val onChunk: (pcm: FloatArray, n: Int) -> Unit,
    private val onLevel: (rms: Float) -> Unit,
    private val onError: (String) -> Unit,
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    /** Silence detector: AudioRecord returns zeros when the OS blocks the mic for a background app. */
    @Volatile var allZeroChunks = 0; private set

    @SuppressLint("MissingPermission") // checked by the caller
    fun start(): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        if (minBuf <= 0) { onError("AudioRecord unsupported ($minBuf)"); return false }
        val rec = try {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                .setBufferSizeInBytes(maxOf(minBuf, CHUNK * 4 * 4))
                .build()
        } catch (t: Throwable) { onError("mic: ${t.message}"); return false }
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); onError("mic not initialized"); return false }
        try { rec.startRecording() } catch (t: Throwable) { rec.release(); onError("mic: ${t.message}"); return false }
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) { rec.release(); onError("mic busy"); return false }
        running = true
        allZeroChunks = 0
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            try {
                while (running) {
                    val buf = FloatArray(CHUNK)
                    var got = 0
                    while (running && got < CHUNK) {
                        val r = rec.read(buf, got, CHUNK - got, AudioRecord.READ_BLOCKING)
                        if (r < 0) { onError("read $r"); running = false; break }
                        got += r
                    }
                    if (got == 0) continue
                    var sum = 0.0
                    var nonZero = false
                    for (i in 0 until got) { val v = buf[i]; sum += v * v; if (v != 0f) nonZero = true }
                    allZeroChunks = if (nonZero) 0 else allZeroChunks + 1
                    onLevel(sqrt(sum / got).toFloat())
                    onChunk(buf, got)
                }
            } catch (t: Throwable) {
                Log.e("GoftarAudio", "capture", t)
                onError(t.message ?: "capture failed")
            } finally {
                try { rec.stop() } catch (_: Throwable) {}
                rec.release()
            }
        }, "goftar-audio").apply { start() }
        return true
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    companion object {
        const val RATE = 16000
        const val CHUNK = 1600 // 100 ms
    }
}
