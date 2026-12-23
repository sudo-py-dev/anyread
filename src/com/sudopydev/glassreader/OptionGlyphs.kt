package com.sudopydev.glassreader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

// Half-filled circle for the System appearance option (reference icon):
// outline ring with the right half filled, one color.
class HalfCircleView(context: Context, private val color: Int) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.FILL
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.STROKE
    }
    override fun onDraw(canvas: Canvas) {
        val r = minOf(width, height) / 2f
        stroke.strokeWidth = r * 0.14f
        val inset = stroke.strokeWidth / 2f + 1f
        val rect = RectF(width / 2f - r + inset, height / 2f - r + inset,
            width / 2f + r - inset, height / 2f + r - inset)
        canvas.drawArc(rect, -90f, 180f, true, fill) // right half
        canvas.drawOval(rect, stroke)
    }
}

// Plain filled dot for the Black dark-style option (reference icon).
class DotView(context: Context, private val color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.FILL
    }
    override fun onDraw(canvas: Canvas) {
        canvas.drawCircle(width / 2f, height / 2f,
            minOf(width, height) / 2f * 0.92f, paint)
    }
}

// Muted color wheel for the Grey dark-style option (reference icon).
class WheelView(context: Context) : View(context) {
    private val colors = Tokens.wheel
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    override fun onDraw(canvas: Canvas) {
        val r = minOf(width, height) / 2f * 0.92f
        val rect = RectF(width / 2f - r, height / 2f - r, width / 2f + r, height / 2f + r)
        for (i in colors.indices) {
            paint.color = colors[i]
            canvas.drawArc(rect, -90f + i * 60f, 60f, true, paint)
        }
    }
}
