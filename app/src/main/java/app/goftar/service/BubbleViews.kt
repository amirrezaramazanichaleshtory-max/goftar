package app.goftar.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import app.goftar.R
import kotlin.math.max
import kotlin.math.min

internal fun Context.dp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

/** The round mic button. Shows a level ring while recording and a spinner arc while processing. */
class MicBubbleView(context: Context) : View(context) {
    enum class Mode { IDLE, LOADING, RECORDING, PROCESSING, ERROR }

    var mode: Mode = Mode.IDLE
        set(v) { field = v; if (v == Mode.PROCESSING || v == Mode.LOADING) spin.start() else spin.cancel(); invalidate() }
    var level: Float = 0f
        set(v) { field = v; invalidate() }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val icon = ContextCompat.getDrawable(context, R.drawable.ic_mic)!!.mutate()
    private val stopIcon = ContextCompat.getDrawable(context, R.drawable.ic_stop)!!.mutate()
    private var angle = 0f
    private val spin = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 900; repeatCount = ValueAnimator.INFINITE
        addUpdateListener { angle = it.animatedValue as Float; invalidate() }
    }

    init { elevation = context.dp(6f); contentDescription = context.getString(R.string.bubble_desc) }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val r = min(w, h) / 2f
        val cx = w / 2f; val cy = h / 2f
        val inner = r * 0.78f
        fill.color = when (mode) {
            Mode.RECORDING -> Color.parseColor("#E5484D")
            Mode.ERROR -> Color.parseColor("#8E4B10")
            else -> Color.parseColor("#1F6F5C")
        }
        if (mode == Mode.RECORDING) {
            val pulse = inner + (r - inner) * min(1f, level * 12f)
            fill.alpha = 70
            canvas.drawCircle(cx, cy, pulse, fill)
            fill.alpha = 255
        }
        canvas.drawCircle(cx, cy, inner, fill)
        if (mode == Mode.PROCESSING || mode == Mode.LOADING) {
            ring.color = Color.WHITE; ring.strokeWidth = r * 0.12f
            val o = RectF(cx - inner * 0.8f, cy - inner * 0.8f, cx + inner * 0.8f, cy + inner * 0.8f)
            canvas.drawArc(o, angle, 100f, false, ring)
            return
        }
        val d = if (mode == Mode.RECORDING) stopIcon else icon
        val s = (inner * 0.95f).toInt()
        d.setTint(Color.WHITE)
        d.setBounds((cx - s / 2).toInt(), (cy - s / 2).toInt(), (cx + s / 2).toInt(), (cy + s / 2).toInt())
        d.draw(canvas)
    }

    override fun onDetachedFromWindow() { spin.cancel(); super.onDetachedFromWindow() }
}

/** A scrolling waveform of recent input levels. */
class WaveformView(context: Context) : View(context) {
    private val levels = FloatArray(48)
    private var head = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeCap = Paint.Cap.ROUND }

    fun push(level: Float) {
        levels[head] = level
        head = (head + 1) % levels.size
        invalidate()
    }

    fun reset() { levels.fill(0f); invalidate() }

    override fun onDraw(canvas: Canvas) {
        val n = levels.size
        val step = width.toFloat() / n
        paint.strokeWidth = max(2f, step * 0.55f)
        val mid = height / 2f
        for (i in 0 until n) {
            val v = levels[(head + i) % n]
            val amp = max(paint.strokeWidth / 2, min(1f, v * 10f) * (height / 2f - 2))
            val x = i * step + step / 2
            canvas.drawLine(x, mid - amp, x, mid + amp, paint)
        }
    }
}

/** The drop target shown while dragging: release the bubble over it to snooze. */
class SnoozeTargetView(context: Context) : View(context) {
    var active = false
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val x = ContextCompat.getDrawable(context, R.drawable.ic_close)!!.mutate()
    override fun onDraw(canvas: Canvas) {
        val r = min(width, height) / 2f
        paint.color = if (active) Color.parseColor("#E5484D") else Color.parseColor("#99000000")
        canvas.drawCircle(width / 2f, height / 2f, r * (if (active) 1f else 0.85f), paint)
        val s = (r * 0.8f).toInt()
        x.setTint(Color.WHITE)
        x.setBounds(width / 2 - s / 2, height / 2 - s / 2, width / 2 + s / 2, height / 2 + s / 2)
        x.draw(canvas)
    }
}

internal fun roundedBackground(context: Context, color: Int, radiusDp: Float) = GradientDrawable().apply {
    setColor(color); cornerRadius = context.dp(radiusDp)
}
