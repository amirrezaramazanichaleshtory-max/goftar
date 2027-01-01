package app.goftar.service

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import app.goftar.post.PostProcessor

/**
 * Inserts dictated text at the cursor of the focused field, in this order:
 *  1. Android 13+: the accessibility service's own InputMethod (commitText on the current input connection);
 *  2. ACTION_SET_TEXT, rebuilding the field's text around the selection and restoring the cursor after the insert;
 *  3. last resort: put the text on the clipboard, ACTION_PASTE, then restore the previous clip.
 */
class TextInserter(private val service: AccessibilityService) {

    enum class Method { INPUT_METHOD, SET_TEXT, PASTE, FAILED }

    fun insert(node: AccessibilityNodeInfo?, rawText: String): Method {
        if (rawText.isEmpty()) return Method.FAILED
        val target = node?.let { refreshed(it) }
        val before = target?.let { textBeforeCursor(it) }
        val text = PostProcessor.spacingBefore(before, rawText)

        if (Build.VERSION.SDK_INT >= 33 && tryInputMethod(text)) return Method.INPUT_METHOD
        if (target != null && trySetText(target, text)) return Method.SET_TEXT
        if (target != null && tryPaste(target, text)) return Method.PASTE
        return Method.FAILED
    }

    private fun refreshed(n: AccessibilityNodeInfo): AccessibilityNodeInfo = try { n.refresh(); n } catch (_: Throwable) { n }

    private fun realText(n: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= 26 && n.isShowingHintText) return ""
        return n.text?.toString() ?: ""
    }

    private fun textBeforeCursor(n: AccessibilityNodeInfo): CharSequence? {
        val t = realText(n)
        val start = n.textSelectionStart
        return if (start in 0..t.length) t.substring(0, start) else t
    }

    private fun tryInputMethod(text: String): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        return try {
            val ic = service.inputMethod?.currentInputConnection ?: return false
            ic.commitText(text, 1, null)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "InputMethod commitText failed: $t")
            false
        }
    }

    private fun trySetText(n: AccessibilityNodeInfo, text: String): Boolean {
        if (!n.isEditable) return false
        val old = realText(n)
        var s = n.textSelectionStart
        var e = n.textSelectionEnd
        if (s < 0 || e < 0 || s > old.length || e > old.length) { s = old.length; e = old.length }
        if (s > e) { val x = s; s = e; e = x }
        val updated = old.substring(0, s) + text + old.substring(e)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated) }
        if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        val cursor = s + text.length
        val sel = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        }
        n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
        return true
    }

    private fun tryPaste(n: AccessibilityNodeInfo, text: String): Boolean {
        val cm = service.getSystemService(ClipboardManager::class.java) ?: return false
        // Reading the clipboard may be refused in the background (Android 10+); then we clear our clip afterwards.
        val previous: ClipData? = try { cm.primaryClip } catch (_: Throwable) { null }
        cm.setPrimaryClip(ClipData.newPlainText("Goftar", text))
        val ok = n.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                if (previous != null) cm.setPrimaryClip(previous)
                else if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip()
            } catch (_: Throwable) {}
        }, 600)
        return ok
    }

    companion object { private const val TAG = "GoftarInsert" }
}
