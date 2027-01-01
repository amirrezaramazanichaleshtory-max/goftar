package app.goftar.service

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import app.goftar.R
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The floating bubble, drawn as a TYPE_ACCESSIBILITY_OVERLAY window (needs no SYSTEM_ALERT_WINDOW permission).
 *
 * Gestures on the mic: tap = start/stop, press and hold = push-to-talk (release to insert), drag = move (snaps to the
 * nearest edge), drag onto the ✕ target = snooze, pinch = resize. While recording, a panel shows the waveform, the
 * live text and cancel / confirm buttons.
 */
class BubbleController(private val service: AccessibilityService, private val callbacks: Callbacks) {

    interface Callbacks {
        fun onTapStart()
        fun onTapStop()
        fun onPushToTalkStart()
        fun onPushToTalkEnd()
        fun onCancel()
        fun onSnooze()
        fun onMoved(x: Int, y: Int)
        fun onResized(sizeDp: Int)
    }

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val font = ResourcesCompat.getFont(service, R.font.vazirmatn) ?: Typeface.DEFAULT

    private var root: LinearLayout? = null
    private var mic: MicBubbleView? = null
    private var panel: LinearLayout? = null
    private var liveText: TextView? = null
    private var wave: WaveformView? = null
    private var params: WindowManager.LayoutParams? = null
    private var target: SnoozeTargetView? = null
    private var sizeDp = 56
    private var anchoredToRight = true
    /** Window y while the panel is closed = where the mic sits on screen. */
    private var micY = 0

    val isShown: Boolean get() = root != null

    fun show(sizeDp: Int, savedX: Int, savedY: Int, imeTop: Int?) {
        this.sizeDp = sizeDp
        if (root != null) { if (imeTop != null && savedY < 0) placeAboveIme(imeTop); return }
        val ctx = service
        val sizePx = ctx.dp(sizeDp.toFloat()).roundToInt()

        val micView = MicBubbleView(ctx)
        val panelView = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBackground(ctx, Color.parseColor("#EE16221F"), 18f)
            val pad = ctx.dp(10f).roundToInt()
            setPadding(pad, pad, pad, pad)
            visibility = View.GONE
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val waveView = WaveformView(ctx)
        panelView.addView(waveView, LinearLayout.LayoutParams(ctx.dp(200f).roundToInt(), ctx.dp(28f).roundToInt()))
        val text = TextView(ctx).apply {
            setTextColor(Color.WHITE); textSize = 15f; typeface = font
            // No maxLines/ellipsize: START ellipsizing does not work on multi-line text, so long dictations ran out of
            // the box and the newest words were cut off. The text now scrolls inside a capped box, pinned to its end.
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL
            hint = ctx.getString(R.string.bubble_listening); setHintTextColor(Color.parseColor("#99FFFFFF"))
        }
        val scroller = MaxHeightScrollView(ctx, ctx.dp(132f).roundToInt()).apply {
            isVerticalScrollBarEnabled = true
            isFillViewport = false
            addView(text, android.widget.FrameLayout.LayoutParams(ctx.dp(220f).roundToInt(), android.widget.FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        panelView.addView(scroller, LinearLayout.LayoutParams(ctx.dp(220f).roundToInt(), LinearLayout.LayoutParams.WRAP_CONTENT))
        // Cancel and confirm sit in the panel's top row, far from the mic (which is bottom-aligned beside the panel),
        // with a wide gap between them: they used to sit right next to the stop button and were easy to mis-tap.
        val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
        fun btn(icon: Int, desc: Int, onClick: () -> Unit) = ImageButton(ctx).apply {
            setImageResource(icon); setColorFilter(Color.WHITE); contentDescription = ctx.getString(desc)
            background = roundedBackground(ctx, Color.parseColor("#33FFFFFF"), 16f)
            setOnClickListener { onClick() }
        }
        val bs = ctx.dp(40f).roundToInt()
        buttons.addView(btn(R.drawable.ic_close, R.string.cancel) { callbacks.onCancel() }, LinearLayout.LayoutParams(bs, bs).apply { marginEnd = ctx.dp(40f).roundToInt() })
        buttons.addView(btn(R.drawable.ic_check, R.string.confirm) { callbacks.onTapStop() }, LinearLayout.LayoutParams(bs, bs))
        panelView.addView(buttons, 0, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ctx.dp(10f).roundToInt() })

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            // BOTTOM, not CENTER_VERTICAL: when the taller panel opened, a centred mic slid down under the finger, so the
            // second tap (stop) missed it (found by the emulator test). The panel now grows upward, away from the
            // keyboard, and [keepMicInPlace] moves the window up by exactly the extra height so the mic never moves.
            gravity = Gravity.BOTTOM
            addView(panelView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = ctx.dp(16f).roundToInt() })
            addView(micView, LinearLayout.LayoutParams(sizePx, sizePx))
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val screen = screenSize()
            x = if (savedX >= 0) savedX else screen.width() - sizePx - ctx.dp(8f).roundToInt()
            y = if (savedY >= 0) savedY else (imeTop ?: (screen.height() * 2 / 3)) - sizePx - ctx.dp(12f).roundToInt()
        }
        anchoredToRight = lp.x > screenSize().width() / 2
        attachTouch(micView, container, lp)
        try { wm.addView(container, lp) } catch (t: Throwable) { app.goftar.diag.Diag.log("bubble", "addView failed: ${t.javaClass.simpleName} ${t.message}"); return }
        app.goftar.diag.Diag.log("bubble", "shown at ${lp.x},${lp.y} size=${sizeDp}dp")
        root = container; mic = micView; panel = panelView; liveText = text; wave = waveView; params = lp
        micY = lp.y
        container.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) main.post { keepMicInPlace() }
        }
        updatePanelSide()
    }

    fun hide() {
        root?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        hideTarget()
        root = null; mic = null; panel = null; liveText = null; wave = null; params = null
    }

    private fun placeAboveIme(imeTop: Int) {
        val lp = params ?: return
        val r = root ?: return
        val h = r.height.takeIf { it > 0 } ?: service.dp(sizeDp.toFloat()).roundToInt()
        lp.y = imeTop - h - service.dp(12f).roundToInt()
        micY = lp.y
        try { wm.updateViewLayout(r, lp) } catch (_: Throwable) {}
    }

    fun setMode(mode: MicBubbleView.Mode) {
        val m = mic ?: return
        // Called for every live-text update: rebuilding the layout each time made the bubble freeze and lag.
        if (m.mode == mode) return
        m.mode = mode
        val showPanel = mode == MicBubbleView.Mode.RECORDING
        val p = panel
        val panelChanged = p != null && (p.visibility == View.VISIBLE) != showPanel
        p?.visibility = if (showPanel) View.VISIBLE else View.GONE
        if (!showPanel) { liveText?.text = ""; wave?.reset() }
        if (panelChanged) updatePanelSide()
    }

    fun setLive(text: String, level: Float) {
        val tv = liveText
        if (tv != null && tv.text.toString() != text) {
            tv.text = text
            (tv.parent as? android.widget.ScrollView)?.let { sv -> sv.post { sv.fullScroll(View.FOCUS_DOWN); keepMicInPlace() } }
        }
        wave?.push(level)
        mic?.level = level
    }

    /**
     * The panel opens toward the middle of the screen. The children are never removed or re-added (doing that from
     * the mic's own touch handler after a drag crashed the app); the row is flipped with its layout direction instead:
     * LTR puts the panel left of the mic, RTL puts it right of the mic. The panel's marginEnd always faces the mic.
     */
    private fun updatePanelSide() {
        val c = root ?: return
        val p = panel ?: return
        val m = mic ?: return
        c.layoutDirection = if (anchoredToRight) View.LAYOUT_DIRECTION_LTR else View.LAYOUT_DIRECTION_RTL
        val lpMic = m.layoutParams
        val lp = params ?: return
        if (anchoredToRight && p.visibility == View.VISIBLE) {
            // Keep the mic where it was: move the window left by the panel's width.
            c.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            lp.x = screenSize().width() - c.measuredWidth - service.dp(8f).roundToInt()
        } else if (anchoredToRight) {
            lp.x = screenSize().width() - lpMic.width - service.dp(8f).roundToInt()
        }
        if (p.visibility == View.VISIBLE) {
            c.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            lp.y = (micY - (c.measuredHeight - lpMic.height)).coerceAtLeast(0)
        } else {
            lp.y = micY
        }
        try { wm.updateViewLayout(c, lp) } catch (_: Throwable) {}
        app.goftar.diag.Diag.log("bubble", "layout: panel=${p.visibility == View.VISIBLE} right=$anchoredToRight window x=${lp.x} y=${lp.y} screen=${screenSize().width()}x${screenSize().height()}")
    }

    /** While the panel is open its height follows the text; shift the window so the mic stays where the finger is. */
    private fun keepMicInPlace() {
        val c = root ?: return
        val p = panel ?: return
        val m = mic ?: return
        val lp = params ?: return
        if (p.visibility != View.VISIBLE || !c.isAttachedToWindow) return
        val y = (micY - (c.height - m.height)).coerceAtLeast(0)
        if (y != lp.y) { lp.y = y; try { wm.updateViewLayout(c, lp) } catch (_: Throwable) {} }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouch(micView: MicBubbleView, container: View, lp: WindowManager.LayoutParams) {
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        val longPress = ViewConfiguration.getLongPressTimeout().toLong()
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var dragging = false; var ptt = false; var scaling = false
        val pttRunnable = Runnable { if (!dragging && !scaling) { ptt = true; callbacks.onPushToTalkStart() } }
        val scaler = ScaleGestureDetector(service, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: ScaleGestureDetector): Boolean { scaling = true; main.removeCallbacks(pttRunnable); return true }
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val newDp = (sizeDp * d.scaleFactor).roundToInt().coerceIn(40, 96)
                if (newDp != sizeDp) {
                    sizeDp = newDp
                    val px = service.dp(newDp.toFloat()).roundToInt()
                    micView.layoutParams = micView.layoutParams.apply { width = px; height = px }
                    if (container.isAttachedToWindow) try { wm.updateViewLayout(container, lp) } catch (_: Throwable) {}
                }
                return true
            }
            override fun onScaleEnd(d: ScaleGestureDetector) { callbacks.onResized(sizeDp) }
        })
        micView.setOnTouchListener { _, e ->
            scaler.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    app.goftar.diag.Diag.log("bubble", "touch down at ${e.rawX.toInt()},${e.rawY.toInt()} window ${lp.x},${lp.y} mode=${micView.mode}")
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y
                    dragging = false; ptt = false; scaling = false
                    main.postDelayed(pttRunnable, longPress)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (scaling || ptt) return@setOnTouchListener true
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!dragging && hypot(dx, dy) > slop) { dragging = true; main.removeCallbacks(pttRunnable); showTarget() }
                    if (dragging) {
                        val scr = screenSize()
                        lp.x = (startX + dx.roundToInt()).coerceIn(0, maxOf(0, scr.width() - container.width))
                        lp.y = (startY + dy.roundToInt()).coerceIn(0, maxOf(0, scr.height() - container.height))
                        if (container.isAttachedToWindow) try { wm.updateViewLayout(container, lp) } catch (_: Throwable) {}
                        target?.active = overTarget(e.rawX, e.rawY)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(pttRunnable)
                    when {
                        scaling -> {}
                        dragging -> {
                            val snooze = overTarget(e.rawX, e.rawY)
                            // Window changes are posted so they never run inside this view's own touch dispatch.
                            main.post {
                                hideTarget()
                                if (snooze) callbacks.onSnooze() else if (root === container) snapToEdge(container, lp)
                            }
                        }
                        ptt -> callbacks.onPushToTalkEnd()
                        e.actionMasked == MotionEvent.ACTION_UP -> {
                            if (micView.mode == MicBubbleView.Mode.RECORDING) callbacks.onTapStop() else callbacks.onTapStart()
                        }
                    }
                    dragging = false; ptt = false
                }
            }
            true
        }
    }

    private fun snapToEdge(container: View, lp: WindowManager.LayoutParams) {
        val screen = screenSize()
        val w = container.width
        anchoredToRight = lp.x + w / 2 > screen.width() / 2
        lp.x = if (anchoredToRight) screen.width() - w - service.dp(8f).roundToInt() else service.dp(8f).roundToInt()
        val minY = service.dp(24f).roundToInt()
        val maxY = maxOf(minY, screen.height() - container.height - service.dp(24f).roundToInt())
        lp.y = lp.y.coerceIn(minY, maxY)
        micY = lp.y + (container.height - (mic?.height ?: container.height))
        if (container.isAttachedToWindow) try { wm.updateViewLayout(container, lp) } catch (_: Throwable) {}
        updatePanelSide()
        callbacks.onMoved(lp.x, lp.y)
    }

    private fun showTarget() {
        if (target != null) return
        val size = service.dp(64f).roundToInt()
        val v = SnoozeTargetView(service)
        val lp = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = service.dp(48f).roundToInt()
        }
        try { wm.addView(v, lp); target = v } catch (_: Throwable) {}
    }

    private fun hideTarget() {
        target?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        target = null
    }

    private fun overTarget(rawX: Float, rawY: Float): Boolean {
        val s = screenSize()
        val cx = s.width() / 2f
        val cy = s.height() - service.dp(48f) - service.dp(32f)
        return abs(rawX - cx) < service.dp(56f) && abs(rawY - cy) < service.dp(56f)
    }

    private fun screenSize(): Rect =
        if (android.os.Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds
        else service.resources.displayMetrics.let { Rect(0, 0, it.widthPixels, it.heightPixels) }
}

/** A ScrollView that grows with its content up to [maxHeightPx], then scrolls. */
private class MaxHeightScrollView(context: Context, private val maxHeightPx: Int) : android.widget.ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(maxHeightPx, View.MeasureSpec.AT_MOST))
    }
}
