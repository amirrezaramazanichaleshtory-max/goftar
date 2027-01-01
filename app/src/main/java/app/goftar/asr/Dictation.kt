package app.goftar.asr

import android.content.Context
import android.os.SystemClock
import android.util.Log
import app.goftar.data.AppSettings
import app.goftar.data.GoftarDatabase
import app.goftar.data.HistoryEntry
import app.goftar.data.SettingsRepository
import app.goftar.data.splitForms
import app.goftar.diag.Diag
import app.goftar.post.AiCleanup
import app.goftar.post.DualPassMerger
import app.goftar.post.Lexicon
import app.goftar.post.LexiconEntry
import app.goftar.post.PersianText
import app.goftar.post.PostOptions
import app.goftar.post.PostProcessor
import app.goftar.post.Snippet
import app.goftar.post.WritingStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface DictationState {
    data object Idle : DictationState
    data class Recording(val live: String, val level: Float, val startedAt: Long) : DictationState
    data object Processing : DictationState
    data class Done(val text: String) : DictationState
    data class Failed(val message: String) : DictationState
}

/**
 * One dictation from start to text: microphone -> tinyasr session (layers 1-2) -> dual pass (layer 4, optional) ->
 * local post-processing (layer 3 and the rest) -> AI cleanup (layer 5, optional). Used by the bubble and the app.
 */
class Dictation(private val context: Context, private val engine: AsrEngine, private val settingsRepo: SettingsRepository) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db by lazy { GoftarDatabase.get(context) }

    private val _state = MutableStateFlow<DictationState>(DictationState.Idle)
    val state: StateFlow<DictationState> = _state

    private val baseLexicon: Lexicon by lazy {
        Lexicon.fromJson(context.assets.open("lexicon_en_fa.json").bufferedReader().use { it.readText() })
    }
    @Volatile private var lexicon: Lexicon? = null

    // Per-session state (guarded by `this`).
    private var recorder: AudioRecorder? = null
    private val committed = ArrayList<AsrWord>()
    private var partial: List<AsrWord> = emptyList()
    private var audio: FloatArrayBuilder? = null
    private var startedAt = 0L
    private var level = 0f
    private var settings = AppSettings()
    private var appPackage = ""
    private var style = WritingStyle.DEFAULT
    private var dictTerms: List<String> = emptyList()
    private var snippets: List<Snippet> = emptyList()
    private var onResult: ((String) -> Unit)? = null
    private var cancelled = false
    private var sessionSerial = 0
    /** Stop pressed (or push-to-talk released) before the microphone was running: stop as soon as it starts. */
    private var stopRequested = false
    @Volatile private var lastLivePublish = 0L

    val isActive: Boolean get() = _state.value is DictationState.Recording || _state.value is DictationState.Processing

    /** Lexicon with the user's edits and dictionary spellings; rebuilt at each start so edits apply at once. */
    suspend fun loadLexicon(): Lexicon {
        val overrides = db.lexicon().all()
        val dict = db.dictionary().enabled()
        val entries = overrides.filter { !it.neverConvert }.map { LexiconEntry(it.english, splitForms(it.persianForms), "user", it.enabled) } +
            dict.filter { it.spokenForms.isNotBlank() }.map { LexiconEntry(it.term, splitForms(it.spokenForms), "dictionary") }
        val never = overrides.filter { it.neverConvert }.flatMap { splitForms(it.persianForms) }
        return baseLexicon.withOverrides(entries, never).also { lexicon = it }
    }

    fun preload() {
        scope.launch {
            val s = settingsRepo.current()
            engine.preload(ModelManager.Model.from(s.model))
        }
    }

    fun releaseLater() {
        scope.launch { engine.scheduleRelease(settingsRepo.current().idleReleaseSec) }
    }

    /**
     * Starts recording for the app [pkg]. [onResult] receives the final text (never called on cancel or empty).
     * Caller must hold RECORD_AUDIO.
     */
    fun start(pkg: String, onResult: (String) -> Unit) {
        if (isActive) { Diag.log("dict", "start ignored: state=${_state.value.javaClass.simpleName}"); return }
        val mySerial = synchronized(this) { stopRequested = false; cancelled = false; ++sessionSerial }
        _state.value = DictationState.Recording("", 0f, SystemClock.elapsedRealtime())
        Diag.log("dict", "start pkg=$pkg")
        scope.launch {
            val s = settingsRepo.current()
            val lx = loadLexicon()
            val dict = db.dictionary().enabled()
            val sn = db.snippets().all().map { Snippet(it.trigger, it.expansion) }
            val st = WritingStyle.from(db.styles().get(pkg)?.style)
            val serial: Int
            synchronized(this@Dictation) {
                if (mySerial != sessionSerial || cancelled) { Diag.log("dict", "start abandoned (cancelled during setup)"); return@launch }
                settings = s; appPackage = pkg; style = st
                dictTerms = dict.map { it.term }; snippets = sn
                this@Dictation.onResult = onResult
                committed.clear(); partial = emptyList()
                audio = if (s.dualPass && s.language == "fa") FloatArrayBuilder() else null
                startedAt = SystemClock.elapsedRealtime()
                serial = mySerial
            }
            val model = ModelManager.Model.from(s.model)
            val title = if (s.contextBiasing) dictTerms.joinToString(", ").ifBlank { null } else null
            // Layer 2: personal dictionary as the highest-priority context, user-added lexicon words as description.
            val desc = if (s.contextBiasing) lx.entries.filter { it.category == "user" || it.category == "dictionary" }
                .joinToString(", ") { it.english }.ifBlank { null } else null
            engine.startSession(
                AsrEngine.SessionConfig(model, s.language, s.beam, s.lowCpu, title, desc, s.biasScore),
                object : AsrEngine.Listener {
                    override fun onEvents(events: List<AsrEvent>) = handleEvents(serial, events)
                    override fun onError(message: String) = fail(message)
                },
            )
            val rec = AudioRecorder(
                onChunk = { pcm, n ->
                    synchronized(this@Dictation) { audio?.append(pcm, n) }
                    engine.push(pcm, n)
                },
                onLevel = { rms -> level = rms; publishLive() },
                onError = { fail(it) },
            )
            if (_state.value !is DictationState.Recording) return@launch // the engine already failed or it was cancelled
            val stopNow = synchronized(this@Dictation) {
                if (serial != sessionSerial || cancelled) { if (sessionSerial == serial + 1) engine.cancel(); return@launch } // no newer dictation: close our session
                recorder = rec
                stopRequested
            }
            if (!rec.start()) { fail("microphone unavailable"); return@launch }
            Diag.log("dict", "recording (setup ${SystemClock.elapsedRealtime() - startedAt}ms)")
            if (stopNow) { Diag.log("dict", "stop was pressed during setup"); stop() }
        }
    }

    private fun handleEvents(serial: Int, events: List<AsrEvent>) {
        var autoStop = false
        synchronized(this) {
            if (serial != sessionSerial) return
            for (e in events) when (e) {
                is AsrEvent.Commit -> { committed += e.words; partial = emptyList() }
                is AsrEvent.Replace -> { committed.clear(); committed += e.words; partial = emptyList() }
                is AsrEvent.Partial -> partial = e.open + e.tail
                is AsrEvent.EndOfUtterance -> if (e.p > 0.5 && settings.autoStopOnPause && committed.isNotEmpty()) autoStop = true
            }
        }
        publishLive()
        if (autoStop) stop()
    }

    private fun publishLive() {
        val cur = _state.value
        if (cur !is DictationState.Recording) return
        // At most ~12 updates a second: each one redraws the bubble on the main thread.
        val now = SystemClock.elapsedRealtime()
        if (now - lastLivePublish < 80) return
        lastLivePublish = now
        val raw = synchronized(this) { AsrJson.join(committed + partial) }
        val lx = lexicon
        val live = if (lx != null && settings.lexiconRestore) PostProcessor(lx).preview(raw, true) else raw
        _state.value = cur.copy(live = live, level = level)
    }

    /** Stops recording and produces the final text. */
    fun stop() {
        val rec = synchronized(this) {
            val r = recorder
            if (r == null && _state.value is DictationState.Recording) { stopRequested = true }
            recorder = null
            r
        }
        if (rec == null) { Diag.log("dict", "stop before mic was ready: deferred"); return }
        if (_state.value !is DictationState.Recording) return
        Diag.log("dict", "stop after ${SystemClock.elapsedRealtime() - startedAt}ms")
        _state.value = DictationState.Processing
        scope.launch {
            rec.stop()
            val speakingMs = SystemClock.elapsedRealtime() - startedAt
            engine.finish {
                scope.launch { finalizeText(speakingMs) }
            }
        }
    }

    fun cancel() {
        Diag.log("dict", "cancel")
        val rec = synchronized(this) { cancelled = true; stopRequested = false; sessionSerial++; recorder.also { recorder = null } }
        scope.launch { rec?.stop() }
        engine.cancel()
        synchronized(this) { audio = null; committed.clear(); partial = emptyList() }
        _state.value = DictationState.Idle
    }

    private fun fail(message: String) {
        Log.w("GoftarDictation", message)
        Diag.log("dict", "failed: $message")
        val rec = synchronized(this) { recorder.also { recorder = null } }
        scope.launch { rec?.stop() }
        engine.cancel()
        _state.value = DictationState.Failed(message)
    }

    private suspend fun finalizeText(speakingMs: Long) {
        val (words, pcm, s, pkg, st, sn, terms, cb) = synchronized(this) {
            if (cancelled) return
            Snap(ArrayList(committed + partial), audio?.build(), settings, appPackage, style, snippets, dictTerms, onResult)
        }
        synchronized(this) { audio = null }
        val lx = lexicon ?: loadLexicon()
        var finalWords: List<AsrWord> = words
        // Layer 4 (experimental): decode the same audio with lang="en" and swap only known, similar-sounding words.
        if (s.dualPass && pcm != null && pcm.isNotEmpty()) {
            val en = withContext(Dispatchers.IO) { engine.decodeBlocking(ModelManager.Model.from(s.model), "en", pcm, beam = 1) }
            en.onSuccess { enWords ->
                val known = lx.englishWords + terms.map { it.lowercase() }
                finalWords = DualPassMerger(known).withCanonical(lx.entries.map { it.english } + terms).merge(words, enWords)
            }
        }
        val raw = AsrJson.join(finalWords)
        val local = PostProcessor(lx).process(
            raw,
            PostOptions(s.removeFillers, s.autoPunctuation, s.spokenPunctuation, s.lexiconRestore && s.language == "fa", st, sn),
        )
        var text = local
        var usedAi = false
        if (s.aiEnabled && s.aiBaseUrl.isNotBlank() && local.isNotBlank()) {
            val r = withContext(Dispatchers.IO) { AiCleanup(s.aiBaseUrl, s.aiKey, s.aiModel, s.aiTimeoutMs).clean(local, st, terms) }
            text = r.text
            usedAi = r.usedAi
            if (r.error != null) Log.w("GoftarDictation", "AI cleanup skipped: ${r.error}")
        }
        Diag.log("dict", "final: ${raw.length} chars raw, ${text.length} chars out, ai=$usedAi")
        if (text.isBlank()) { _state.value = DictationState.Idle; return }
        val wordCount = text.split(Regex("\\s+")).count { it.any(Char::isLetterOrDigit) }
        settingsRepo.update { it.copy(statWords = it.statWords + wordCount, statSpeakingMs = it.statSpeakingMs + speakingMs, statSessions = it.statSessions + 1) }
        if (s.historyEnabled) {
            db.history().insert(HistoryEntry(text = text, rawText = raw, appPackage = pkg, createdAt = System.currentTimeMillis(), words = wordCount, speakingMs = speakingMs, usedAi = usedAi))
        }
        _state.value = DictationState.Done(text)
        withContext(Dispatchers.Main) { cb?.invoke(text) }
    }

    fun acknowledge() {
        if (_state.value is DictationState.Done || _state.value is DictationState.Failed) _state.value = DictationState.Idle
    }

    private data class Snap(
        val words: List<AsrWord>, val pcm: FloatArray?, val s: AppSettings, val pkg: String, val style: WritingStyle,
        val snippets: List<Snippet>, val terms: List<String>, val cb: ((String) -> Unit)?,
    )
}

/** Growable float buffer for the in-memory copy of one dictation's audio (dual pass only). */
class FloatArrayBuilder {
    private var data = FloatArray(16000 * 30)
    private var size = 0
    fun append(src: FloatArray, n: Int) {
        if (size + n > MAX) return // cap at 5 minutes
        if (size + n > data.size) data = data.copyOf(maxOf(data.size * 2, size + n))
        System.arraycopy(src, 0, data, size, n)
        size += n
    }
    fun build(): FloatArray = data.copyOf(size)
    companion object { const val MAX = 16000 * 300 }
}

/** Joins text of words in Persian order; exposed for the self-test. */
fun List<AsrWord>.joinedText(): String = AsrJson.join(this)

internal fun String.persianRatio(): Double {
    val fa = count { PersianText.isPersianLetter(it) }
    val la = count { PersianText.isLatinLetter(it) }
    return if (fa + la == 0) 0.0 else fa.toDouble() / (fa + la)
}
