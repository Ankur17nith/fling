package io.github.ankur17nith.fling

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A square thumbnail. A tap selects it; holding it for [HOLD_MS] sends.
 * Scrolling, moving away or letting go early cancels the hold.
 */
class HoldTile(context: Context) : AppCompatImageView(context) {

    var onHeld: () -> Unit = {}
    var isVideo = false

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val density = resources.displayMetrics.density
    private val ink = ContextCompat.getColor(context, R.color.text)
    private val paper = ContextCompat.getColor(context, R.color.background)
    private val spark = ContextCompat.getColor(context, R.color.spark)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var holding = false
    private var progress = 0f
    private var startedAt = 0L
    private val triangle = Path()
    private val finish = Runnable {
        stopHold()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onHeld()
    }

    init {
        scaleType = ScaleType.CENTER_CROP
        setBackgroundColor(ContextCompat.getColor(context, R.color.tile))
        isClickable = true
        isFocusable = true
    }

    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> startHold(event)
            MotionEvent.ACTION_MOVE ->
                if (holding && hypot(event.x - downX, event.y - downY) > slop) stopHold()
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> stopHold()
            MotionEvent.ACTION_UP -> {
                val tapped = holding && event.eventTime - downAt < ViewConfiguration.getLongPressTimeout()
                stopHold()
                if (tapped) performClick()
            }
        }
        return true
    }

    private fun startHold(event: MotionEvent) {
        stopHold()
        downX = event.x
        downY = event.y
        downAt = event.eventTime
        holding = true
        startedAt = SystemClock.uptimeMillis()
        postDelayed(finish, HOLD_MS)
        invalidate()
    }

    fun showProgress(value: Float) {
        progress = value.coerceIn(0f, 1f)
        invalidate()
    }

    private fun stopHold() {
        holding = false
        removeCallbacks(finish)
        showProgress(0f)
    }

    override fun onDetachedFromWindow() {
        stopHold()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (holding) {
            // Follows the clock, so it works with the phone's animations off.
            progress = ((SystemClock.uptimeMillis() - startedAt) / HOLD_MS.toFloat()).coerceIn(0f, 1f)
            postInvalidateOnAnimation()
        }
        val cx = width / 2f
        val cy = height / 2f
        if (isVideo) {
            fill.color = 0x99000000.toInt()
            val x = 18 * density
            val y = height - 18 * density
            canvas.drawCircle(x, y, 11 * density, fill)
            fill.color = 0xFFFFFFFF.toInt()
            val s = 5 * density
            triangle.rewind()
            triangle.moveTo(x - s * 0.7f, y - s)
            triangle.lineTo(x + s, y)
            triangle.lineTo(x - s * 0.7f, y + s)
            triangle.close()
            canvas.drawPath(triangle, fill)
        }
        if (isSelected) {
            // A paper-coloured frame makes the picked photo look smaller.
            stroke.color = paper
            stroke.strokeWidth = 16 * density
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), stroke)
            val x = width - 20 * density
            val y = 20 * density
            fill.color = paper
            canvas.drawCircle(x, y, 13 * density, fill)
            fill.color = ink
            canvas.drawCircle(x, y, 11 * density, fill)
            stroke.color = paper
            stroke.strokeWidth = 2 * density
            val s = 4 * density
            canvas.drawLine(x - s, y, x - s * 0.2f, y + s * 0.8f, stroke)
            canvas.drawLine(x - s * 0.2f, y + s * 0.8f, x + s, y - s * 0.8f, stroke)
        }
        // Skip the first moments, so taps and scrolls do not flash a ring.
        if (progress > 0.05f) {
            canvas.drawColor(0x73000000)
            val r = minOf(width, height) * 0.28f
            stroke.strokeWidth = 6 * density
            stroke.color = 0x4DFFFFFF
            canvas.drawCircle(cx, cy, r, stroke)
            stroke.color = 0xFFFFFFFF.toInt()
            canvas.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, 360 * progress, false, stroke)
            // The dot from the logo, on its way round.
            val angle = Math.toRadians(360.0 * progress - 90)
            fill.color = spark
            canvas.drawCircle(cx + r * cos(angle).toFloat(), cy + r * sin(angle).toFloat(), 6 * density, fill)
        }
    }

    companion object {
        const val HOLD_MS = 4000L
    }
}
