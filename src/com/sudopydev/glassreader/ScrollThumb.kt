package com.sudopydev.glassreader

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.animation.AnimationUtils

/**
 * The handle at the end side of a long PDF or sheet: appears while
 * scrolling, drags through the whole file, and names the place.
 */
class ScrollThumb(private val act: MainActivity, private val host: Host) {
    interface Host {
        val view: View
        /** Short files need no handle: a flick or two gets anywhere. */
        fun isLong(): Boolean
        fun progress(): Float
        fun scrollToProgress(progress: Float)
        fun thumbLabel(): String
    }

    private val view: View get() = host.view
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = act.pal.surface }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = act.pal.searchStroke; style = Paint.Style.STROKE
        strokeWidth = act.dpF(Tokens.Space.hairline)
    }
    private val grip = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = act.pal.text2; strokeWidth = act.dpF(Tokens.Space.xxs)
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = act.pal.text; textAlign = Paint.Align.CENTER
        textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, Tokens.Type.label,
            act.resources.displayMetrics)
    }
    private val thumbW = act.dpF(Tokens.Size.scrollThumbWidth)
    private val thumbH = act.dpF(Tokens.Size.scrollThumbHeight)
    private val touch = act.dpF(Tokens.Size.touchMin.toFloat())
    private val box = RectF()
    private var shownUntil = 0L
    private var dragging = false
    private var grabbedAt = 0f
    private var keptTop = -1
    private val redraw = Runnable { view.invalidate() }

    fun show() {
        if (!host.isLong()) return
        shownUntil = AnimationUtils.currentAnimationTimeMillis() + Tokens.Motion.thumbLingerMs
        view.removeCallbacks(redraw)
        view.postDelayed(redraw, Tokens.Motion.thumbLingerMs)
        view.invalidate()
    }

    /** 1 while in use, then a short fade. */
    private fun alpha(): Float {
        if (dragging) return 1f
        if (!host.isLong()) return 0f
        val late = AnimationUtils.currentAnimationTimeMillis() - shownUntil
        return (1f - late.toFloat() / Tokens.Motion.exitMs).coerceIn(0f, 1f)
    }

    private fun track() = view.height - thumbH

    private fun place() {
        val top = host.progress() * track()
        // Tucked against the edge; Hebrew scrolls on the left.
        if (Strings.hebrew) box.set(-thumbW / 3, top, thumbW, top + thumbH)
        else box.set(view.width - thumbW, top, view.width + thumbW / 3, top + thumbH)
    }

    /** True when the touch belongs to the handle. */
    fun onTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (shownUntil == 0L || alpha() == 0f) return false
                place()
                val near = if (Strings.hebrew) e.x <= touch else e.x >= view.width - touch
                if (!near || e.y < box.top || e.y > box.bottom) return false
                dragging = true
                grabbedAt = e.y - box.top
                view.parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> if (dragging)
                host.scrollToProgress(((e.y - grabbedAt) / track()).coerceIn(0f, 1f))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                show()
                return true
            }
        }
        return dragging
    }

    fun draw(c: Canvas) {
        val a = if (shownUntil == 0L) 0f else alpha()
        place()
        keepFromSystem(if (a == 0f) -1 else box.top.toInt())
        if (a == 0f) return
        for (paint in listOf(fill, line, grip)) paint.alpha = (255 * a).toInt()
        val r = act.dpF(Tokens.Radius.tile)
        c.drawRoundRect(box, r, r, fill)
        c.drawRoundRect(box, r, r, line)
        val cx = if (Strings.hebrew) thumbW / 2 else view.width - thumbW / 2
        val half = act.dpF(Tokens.Space.xs)
        for (dy in intArrayOf(-1, 1))
            c.drawLine(cx - half, box.centerY() + dy * half, cx + half,
                box.centerY() + dy * half, grip)
        if (dragging) drawLabel(c)
        else if (a < 1f) view.postInvalidateOnAnimation()
    }

    /** The system's back swipe starts here too: ask for this strip
     *  while the handle shows at [top], give it back at -1. */
    private fun keepFromSystem(top: Int) {
        if (android.os.Build.VERSION.SDK_INT < 29 || top == keptTop) return
        keptTop = top
        view.systemGestureExclusionRects = if (top < 0) emptyList() else
            listOf(Rect(box.left.toInt(), top, box.right.toInt(), box.bottom.toInt()))
    }

    private fun drawLabel(c: Canvas) {
        val label = host.thumbLabel()
        val pad = act.dpF(Tokens.Space.xxxl)
        val w = text.measureText(label) + 2 * pad
        val gap = act.dpF(Tokens.Space.xl)
        val cy = box.centerY()
        val left = if (Strings.hebrew) thumbW + gap else view.width - thumbW - gap - w
        box.set(left, cy - thumbH / 2, left + w, cy + thumbH / 2)
        c.drawRoundRect(box, thumbH / 2, thumbH / 2, fill)
        c.drawRoundRect(box, thumbH / 2, thumbH / 2, line)
        c.drawText(label, box.centerX(), cy - (text.ascent() + text.descent()) / 2, text)
    }

    fun release() = view.removeCallbacks(redraw)
}
