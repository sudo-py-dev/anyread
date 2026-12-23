package com.sudopydev.glassreader

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.widget.TextView

/**
 * The marker under the cursor, and the two at the ends of a selection.
 * Each is a small tag whose point touches the exact place in the text.
 * Android expects that place at the middle of the cursor's drawable, at
 * three quarters of the start one and one quarter of the end one, so the
 * drawable is twice as wide as the tag, with the tag in its middle.
 */
private class TextMarker(private val side: Side, private val tagWidth: Int,
                         private val tagHeight: Int, corner: Float, color: Int) : Drawable() {
    enum class Side { CURSOR, START, END }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; pathEffect = CornerPathEffect(corner)
    }
    private val tag = Path()

    override fun getIntrinsicWidth() = tagWidth * 2
    override fun getIntrinsicHeight() = tagHeight

    override fun onBoundsChange(bounds: Rect) {
        val left = bounds.left + bounds.width() / 4f
        val right = bounds.right - bounds.width() / 4f
        val top = bounds.top.toFloat(); val bottom = bounds.bottom.toFloat()
        val shoulder = top + bounds.height() * SHOULDER
        val tip = when (side) {
            Side.CURSOR -> (left + right) / 2
            Side.START -> right
            Side.END -> left
        }
        tag.reset()
        tag.moveTo(tip, top)
        if (side != Side.START) tag.lineTo(right, shoulder)
        tag.lineTo(right, bottom)
        tag.lineTo(left, bottom)
        if (side != Side.END) tag.lineTo(left, shoulder)
        tag.close()
    }

    override fun draw(canvas: Canvas) = canvas.drawPath(tag, paint)
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun getAlpha() = paint.alpha
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        /** Where the point ends and the straight sides begin. */
        const val SHOULDER = 0.45f
    }
}

/** Our cursor and markers. Android 8 and 9 cannot change them. */
fun MainActivity.styleTextMarkers(view: TextView) {
    if (android.os.Build.VERSION.SDK_INT < 29) return
    fun marker(side: TextMarker.Side) = TextMarker(side, dp(Tokens.Size.markerWidth),
        dp(Tokens.Size.markerHeight), dpF(Tokens.Space.xxs), pal.text)
    view.textCursorDrawable = GradientDrawable().apply {
        setSize(dp(Tokens.Space.xxs), dp(Tokens.Space.page)); setColor(pal.text)
    }
    view.setTextSelectHandle(marker(TextMarker.Side.CURSOR))
    view.setTextSelectHandleLeft(marker(TextMarker.Side.START))
    view.setTextSelectHandleRight(marker(TextMarker.Side.END))
}
