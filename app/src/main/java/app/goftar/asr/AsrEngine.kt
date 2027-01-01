package app.goftar.asr

import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Owns the tinyasr models and runs EVERY engine call on one dedicated thread ("goftar-asr"), as tinyasr objects are
 * not thread-safe. On first load that thread is pinned to the big cores and tinyasr_set_threads gets their count.
 *
 * Lifecycle: [preload] when the bubble appears, sessions while dictating, [scheduleRelease] after the bubble goes away;
 * the models are freed after the idle time unless something uses them again.
 */
class AsrEngine(private val models: ModelManager) {

    interface Listener {
        fun onEvents(events: List<AsrEvent>)
        fun onError(message: String)
    }

    private val thread = HandlerThread("goftar-asr", Process.THREAD_PRIORITY_URGENT_AUDIO).apply { start() }
    private val handler = Handler(thread.looper)

    // Engine-thread state.
    private var handle = 0L
    private var loadedModel: ModelManager.Model? = null
    private var threadsPinned = false
    private var session = 0L
    private var listener: Listener? = null
    private val releaseRunnable = Runnable { freeModels() }

    @Volatile var threads: Int = 0; private set
    @Volatile var lastLoadMs: Long = 0; private set
    @Volatile var languages: List<String> = emptyList(); private set

    val isNativeAvailable: Boolean get() = TinyAsrNative.loaded
    val nativeError: String? get() = TinyAsrNative.loadError

    fun post(block: () -> Unit) = handler.post(block)

    /** Loads the models on the engine thread if needed (no-op if already loaded). Cancels a pending release. */
    fun preload(model: ModelManager.Model, onDone: ((String?) -> Unit)? = null) {
        handler.removeCallbacks(releaseRunnable)
        handler.post {
            val err = ensureLoaded(model)
            onDone?.invoke(err)
        }
    }

    fun scheduleRelease(idleSec: Int) {
        handler.removeCallbacks(releaseRunnable)
        handler.postDelayed(releaseRunnable, idleSec.coerceAtLeast(5) * 1000L)
    }

    /** Engine thread only. Returns null on success or the reason. */
    private fun ensureLoaded(model: ModelManager.Model): String? {
        if (!TinyAsrNative.loaded) return "native library: ${TinyAsrNative.loadError}"
        if (handle != 0L && loadedModel == model) return null
        freeModels()
        return try {
            val t0 = SystemClock.elapsedRealtime()
            models.ensureInstalled(model)
            val err = arrayOfNulls<String>(1)
            val h = TinyAsrNative.load(models.fileFor(model).absolutePath, models.vadFile.absolutePath, err)
            if (h == 0L) return err[0] ?: "load failed"
            if (models.parFile.exists()) {
                val perr = arrayOfNulls<String>(1)
                if (!TinyAsrNative.setPara(h, models.parFile.absolutePath, perr)) Log.w(TAG, "tinypar: ${perr[0]}")
            }
            // tinyasr_set_threads must be set while no session runs; pin this (engine) thread once.
            threads = TinyAsrNative.pinAndSetThreads(h, 4)
            threadsPinned = true
            handle = h
            loadedModel = model
            languages = TinyAsrNative.langs(h).toList()
            lastLoadMs = SystemClock.elapsedRealtime() - t0
            Log.i(TAG, "loaded ${model.id} in ${lastLoadMs}ms, threads=$threads, langs=$languages, v=${TinyAsrNative.version()}")
            null
        } catch (t: Throwable) {
            Log.e(TAG, "load", t)
            t.message ?: t.javaClass.simpleName
        }
    }

    private fun freeModels() {
        if (session != 0L) return // never free under a running session; release will be rescheduled
        if (handle != 0L) {
            TinyAsrNative.free(handle)
            Log.i(TAG, "models released")
        }
        handle = 0L
        loadedModel = null
    }

    data class SessionConfig(
        val model: ModelManager.Model,
        val lang: String,
        val beam: Int = 0,
        val lowCpu: Boolean = false,
        val contextTitle: String? = null,
        val contextDescription: String? = null,
        val biasScore: Float = 0f,
    )

    fun startSession(cfg: SessionConfig, l: Listener) {
        handler.removeCallbacks(releaseRunnable)
        handler.post {
            closeSessionInternal()
            val err = ensureLoaded(cfg.model)
            if (err != null) { l.onError(err); return@post }
            val e = arrayOfNulls<String>(1)
            val s = TinyAsrNative.sessionNew(handle, cfg.lang, cfg.beam, cfg.lowCpu, e)
            if (s == 0L) { l.onError(e[0] ?: "session failed"); return@post }
            if (!cfg.contextTitle.isNullOrBlank() || !cfg.contextDescription.isNullOrBlank()) {
                TinyAsrNative.sessionSetContext(s, cfg.contextTitle, cfg.contextDescription, null, cfg.biasScore)
            }
            session = s
            listener = l
        }
    }

    /** Audio thread -> engine thread. The array is owned by the engine after this call. */
    fun push(pcm: FloatArray, n: Int) {
        handler.post {
            val s = session
            if (s == 0L) return@post
            val json = TinyAsrNative.utf8(TinyAsrNative.sessionPush(s, pcm, n))
            dispatch(json)
        }
    }

    /** Finishes the session: the final events are delivered, then [onFinished] runs (engine thread). */
    fun finish(onFinished: () -> Unit) {
        handler.post {
            val s = session
            if (s != 0L) {
                val json = TinyAsrNative.utf8(TinyAsrNative.sessionFinish(s))
                dispatch(json)
            }
            closeSessionInternal()
            onFinished()
        }
    }

    fun cancel() {
        handler.post { closeSessionInternal() }
    }

    private fun closeSessionInternal() {
        if (session != 0L) TinyAsrNative.sessionFree(session)
        session = 0L
        listener = null
    }

    private fun dispatch(json: String?) {
        if (json.isNullOrEmpty() || json == "[]") return
        val events = try { AsrJson.parseEvents(json) } catch (t: Throwable) { Log.e(TAG, "bad json $json", t); return }
        listener?.onEvents(events)
    }

    /**
     * Decodes a whole recording with the file API (full-context pass) and returns its words. Blocks the caller
     * (never the engine thread) until done or [timeoutMs].
     */
    fun decodeBlocking(model: ModelManager.Model, lang: String, pcm: FloatArray, context: String? = null, beam: Int = 4, timeoutMs: Long = 60_000): Result<List<AsrWord>> {
        check(Thread.currentThread() != thread) { "decodeBlocking on the engine thread" }
        val result = AtomicReference<Result<List<AsrWord>>>(Result.failure(IllegalStateException("timeout")))
        val latch = CountDownLatch(1)
        handler.removeCallbacks(releaseRunnable)
        handler.post {
            try {
                val err = ensureLoaded(model)
                if (err != null) { result.set(Result.failure(IllegalStateException(err))); return@post }
                val e = arrayOfNulls<String>(1)
                val f = TinyAsrNative.fileNew(handle, lang, beam, e)
                if (f == 0L) { result.set(Result.failure(IllegalStateException(e[0] ?: "file failed"))); return@post }
                try {
                    if (!context.isNullOrBlank()) TinyAsrNative.fileSetContext(f, context, null, null, 0f)
                    val words = ArrayList<AsrWord>()
                    val chunk = 16000
                    var off = 0
                    while (off < pcm.size) {
                        val n = minOf(chunk, pcm.size - off)
                        TinyAsrNative.filePush(f, pcm.copyOfRange(off, off + n), n)
                        drain(f, words)
                        off += n
                    }
                    TinyAsrNative.fileFinish(f)
                    drain(f, words)
                    result.set(Result.success(words))
                } finally {
                    TinyAsrNative.fileFree(f)
                }
            } catch (t: Throwable) {
                result.set(Result.failure(t))
            } finally {
                latch.countDown()
            }
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return result.get()
    }

    private fun drain(f: Long, into: MutableList<AsrWord>) {
        while (true) {
            val json = TinyAsrNative.utf8(TinyAsrNative.fileNext(f)) ?: break
            into += AsrJson.parseWords(json)
        }
    }

    companion object { private const val TAG = "GoftarAsr" }
}
