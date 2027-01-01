package app.goftar.service

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import androidx.core.content.ContextCompat
import app.goftar.GoftarApp
import app.goftar.R
import app.goftar.asr.DictationState
import app.goftar.data.AppSettings
import app.goftar.data.BankingPreset
import app.goftar.diag.Diag
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * What it reads: only which view has input focus, whether it is an editable non-password field, its text and cursor
 * (to insert at the cursor), the package name of the app in front (to honour excluded apps and per-app styles), and
 * where the keyboard window is (to show the bubble above it). Nothing is stored or sent anywhere.
 */
class GoftarAccessibilityService : AccessibilityService(), BubbleController.Callbacks {

    private val app get() = application as GoftarApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var bubble: BubbleController
    private lateinit var inserter: TextInserter
    @Volatile private var settings = AppSettings()

    private var focusedNode: AccessibilityNodeInfo? = null
    private var focusedPackage: String = ""
    private var targetNode: AccessibilityNodeInfo? = null
    private var targetPackage: String = ""
    private val evaluate = Runnable { evaluateNow() }
    private var lastStandbyNotice = 0L
    private var evaluatePending = false
    private var lastEvaluate = 0L
    private var lastReason = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Diag.log("a11y", "service connected")
        bubble = BubbleController(this, this)
        inserter = TextInserter(this)
        scope.launch { app.settings.flow.collectLatest { settings = it; scheduleEvaluate() } }
        scope.launch { app.dictation.state.collectLatest { render(it) } }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        when (event?.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                // Some apps (WebViews, Compose, some Samsung fields) report no input focus to findFocus: keep the source.
                event.source?.let { src -> if (src.isEditable) lastEditableSource = src }
                scheduleEvaluate()
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            AccessibilityEvent.TYPE_VIEW_CLICKED -> scheduleEvaluate()
        }
    }

    private var lastEditableSource: AccessibilityNodeInfo? = null

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        scope.cancel()
        if (::bubble.isInitialized) bubble.hide()
        app.dictation.cancel()
        MicService.stop(this)
        super.onDestroy()
    }

    /**
     * Throttled, not debounced: the old debounce was pushed back by every keystroke's selection event, so while typing
     * the bubble often never appeared. Now it runs at most every 150 ms and always within 150 ms of an event.
     */
    private fun scheduleEvaluate() {
        if (evaluatePending) return
        evaluatePending = true
        val wait = (150 - (SystemClock.uptimeMillis() - lastEvaluate)).coerceIn(30, 150)
        main.postDelayed(evaluate, wait)
    }

    /** Decides whether the bubble should be on screen right now. */
    private fun evaluateNow() {
        evaluatePending = false
        lastEvaluate = SystemClock.uptimeMillis()
        Diag.timed("a11y", "evaluate", 30) { evaluateInner() }
    }

    private fun focusedEditable(): AccessibilityNodeInfo? {
        findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { return it }
        // Fallback 1: input focus inside each app window (findFocus only looks at the active window).
        try {
            for (w in windows) {
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                w.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { return it }
            }
        } catch (_: Throwable) {}
        // Fallback 2: the editable view that last reported focus, if it is still focused.
        val last = lastEditableSource ?: return null
        return if (last.refresh() && last.isFocused && last.isEditable) last else null
    }

    private fun evaluateInner() {
        val dictating = app.dictation.isActive
        val node = focusedEditable()
        val pkg = node?.packageName?.toString() ?: rootInActiveWindow?.packageName?.toString() ?: ""
        val ime = imeBounds()
        val editable = node != null && node.isEditable && !isPassword(node)
        val snoozed = System.currentTimeMillis() < settings.snoozeUntil
        val excluded = isExcluded(pkg)
        val allowed = editable && !excluded && !snoozed
        focusedNode = if (editable) node else null
        focusedPackage = pkg
        val reason = when {
            dictating -> "dictating"
            node == null -> "no focused field"
            !node.isEditable -> "focused view not editable"
            isPassword(node) -> "password field"
            excluded -> "excluded app"
            snoozed -> "snoozed"
            ime == null -> "keyboard not detected"
            else -> "show"
        }
        if (reason != lastReason) { lastReason = reason; Diag.log("a11y", "bubble: $reason (pkg=$pkg)") }

        if (dictating) return // keep the bubble while a dictation runs, even if the keyboard closes
        if (allowed && ime != null) {
            val wasShown = bubble.isShown
            bubble.show(settings.bubbleSizeDp, settings.bubbleX, settings.bubbleY, ime.top)
            if (!bubble.isShown) Diag.log("a11y", "bubble: window could not be added")
            if (!wasShown) {
                app.dictation.preload() // load the model as soon as the bubble appears
                if (!MicService.running && hasMic() && System.currentTimeMillis() - lastStandbyNotice > 10 * 60_000) {
                    lastStandbyNotice = System.currentTimeMillis()
                    MicService.notifyNeedsStandby(this)
                }
            }
        } else if (bubble.isShown) {
            bubble.hide()
            app.dictation.releaseLater()
        }
    }

    private fun imeBounds(): Rect? {
        val all = try { windows } catch (t: Throwable) { Diag.log("a11y", "windows unavailable: ${t.message}"); return null }
        for (w in all) {
            if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                val r = Rect(); w.getBoundsInScreen(r)
                if (r.height() > 0) return r
            }
        }
        return null
    }

    private fun isPassword(n: AccessibilityNodeInfo): Boolean {
        if (n.isPassword) return true
        val cls = n.inputType and InputType.TYPE_MASK_CLASS
        val variation = n.inputType and InputType.TYPE_MASK_VARIATION
        return (cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    private fun isExcluded(pkg: String): Boolean {
        if (pkg.isEmpty()) return true
        if (pkg in settings.excludedApps) return true
        if (settings.bankingPreset && isBanking(pkg)) return true
        return pkg == "com.android.systemui"
    }

    private fun hasMic() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // ---- dictation ----

    private fun startDictation() {
        if (!hasMic()) { Toast.makeText(this, R.string.need_mic, Toast.LENGTH_LONG).show(); return }
        if (!MicService.running) MicService.start(this)
        targetNode = focusedNode
        targetPackage = focusedPackage
        app.dictation.start(targetPackage) { text -> insert(text) }
    }

    private fun insert(text: String) {
        val node = targetNode ?: findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val method = inserter.insert(node, text)
        if (method == TextInserter.Method.FAILED) Toast.makeText(this, R.string.insert_failed, Toast.LENGTH_LONG).show()
        targetNode = null
        app.dictation.acknowledge()
        scheduleEvaluate()
    }

    private fun render(state: DictationState) {
        if (!::bubble.isInitialized) return
        when (state) {
            is DictationState.Idle -> { bubble.setMode(MicBubbleView.Mode.IDLE); scheduleEvaluate() }
            is DictationState.Recording -> { bubble.setMode(MicBubbleView.Mode.RECORDING); bubble.setLive(state.live, state.level) }
            is DictationState.Processing -> bubble.setMode(MicBubbleView.Mode.PROCESSING)
            is DictationState.Done -> bubble.setMode(MicBubbleView.Mode.IDLE)
            is DictationState.Failed -> {
                bubble.setMode(MicBubbleView.Mode.ERROR)
                Toast.makeText(this, getString(R.string.dictation_failed, state.message), Toast.LENGTH_LONG).show()
                main.postDelayed({ app.dictation.acknowledge(); bubble.setMode(MicBubbleView.Mode.IDLE) }, 1500)
            }
        }
    }

    override fun onTapStart() = startDictation()
    override fun onTapStop() = app.dictation.stop()
    override fun onPushToTalkStart() = startDictation()
    override fun onPushToTalkEnd() = app.dictation.stop()
    override fun onCancel() { app.dictation.cancel(); scheduleEvaluate() }

    override fun onSnooze() {
        app.dictation.cancel()
        bubble.hide()
        scope.launch { app.settings.update { it.copy(snoozeUntil = System.currentTimeMillis() + SNOOZE_MS) } }
        Toast.makeText(this, R.string.snoozed, Toast.LENGTH_SHORT).show()
        main.postDelayed({ scheduleEvaluate() }, SNOOZE_MS + 1000)
    }

    override fun onMoved(x: Int, y: Int) { scope.launch { app.settings.update { it.copy(bubbleX = x, bubbleY = y) } } }
    override fun onResized(sizeDp: Int) { scope.launch { app.settings.update { it.copy(bubbleSizeDp = sizeDp) } } }

    companion object {
        const val SNOOZE_MS = 60 * 60 * 1000L
        @Volatile var instance: GoftarAccessibilityService? = null
            private set

        private val bankingWords = listOf("bank", "banking", "wallet", "authenticator", "pay.", ".pay", "crypto", "password", "vault")
        fun isBanking(pkg: String): Boolean = pkg in BankingPreset.packages || bankingWords.any { pkg.lowercase().contains(it) }
    }
}
