package io.github.ankur17nith.fling

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat

/** A square thumbnail of a photo or video, with a tick while it is chosen. */
class MediaTile(context: Context) : AppCompatImageView(context) {

    var isVideo = false

    private val density = resources.displayMetrics.density
    private val ink = ContextCompat.getColor(context, R.color.text)
    private val paper = ContextCompat.getColor(context, R.color.background)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val triangle = Path()

    init {
        scaleType = ScaleType.CENTER_CROP
        setBackgroundColor(ContextCompat.getColor(context, R.color.tile))
        isClickable = true
        isFocusable = true
    }

    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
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
    }
}
