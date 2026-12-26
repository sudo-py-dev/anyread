package com.sudopydev.anyread

import android.animation.ValueAnimator
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

/** Applies scroll, fling, and zoom to the viewport. */
internal class SheetMotion(private val act: MainActivity, private val host: SheetView,
                           private val layout: SheetLayout, private val geometry: SheetGeometry) {
    private val scroller = OverScroller(act)
    private var animator: ValueAnimator? = null
    var zoomGoal = geometry.zoom
        private set
    private val x get() = geometry.x
    private val y get() = geometry.y
    private val zoom get() = geometry.zoom
    private val width get() = geometry.width
    private val height get() = geometry.height
    private val rtl get() = geometry.rtl
    private val headH get() = geometry.headH
    private val headW get() = geometry.headW
    private fun maxX() = geometry.maxX()
    private fun maxY() = geometry.maxY()

    fun moveTo(toX: Double, toY: Double) {
        geometry.x = toX.coerceIn(0.0, maxX()); geometry.y = toY.coerceIn(0.0, maxY())
        host.invalidate()
    }

    fun stop() {
        scroller.forceFinished(true)
        animator?.cancel(); animator = null
        zoomGoal = zoom
    }

    private fun glideTo(toX: Double, toY: Double) {
        stop()
        val fromX = x; val fromY = y
        val endX = toX.coerceIn(0.0, maxX()); val endY = toY.coerceIn(0.0, maxY())
        val far = abs(endY - fromY) > height * 2 || abs(endX - fromX) > width * 3
        if (far || !act.motionEnabled()) { moveTo(endX, endY); return }
        if (endX == fromX && endY == fromY) return
        animate { f -> moveTo(fromX + (endX - fromX) * f, fromY + (endY - fromY) * f) }
    }

    private fun animate(step: (Float) -> Unit) {
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Tokens.Motion.zoomMs
            interpolator = act.enterInterpolator()
            addUpdateListener { step(it.animatedValue as Float) }
            start()
        }
    }

    fun zoomTo(value: Float, px: Float, py: Float) {
        val next = value.coerceIn(SheetView.MIN_ZOOM, SheetView.MAX_ZOOM)
        if (next == zoom) return
        val across = if (rtl) width - headW - px else px - headW
        val ratio = next / zoom
        geometry.zoom = next
        if (animator == null) zoomGoal = next
        moveTo((x + across) * ratio - across, (y + py - headH) * ratio - (py - headH))
        host.onZoom(next)
    }

    /** From the buttons: around the first cell, so nothing runs away. */
    fun setButtonZoom(next: Float) {
        stop()
        zoomGoal = next.coerceIn(SheetView.MIN_ZOOM, SheetView.MAX_ZOOM)
        val from = zoom
        val px = if (rtl) width - headW else headW
        if (width == 0 || !act.motionEnabled()) { zoomTo(next, px, headH); return }
        animate { f -> zoomTo(from + (next - from) * f, px, headH) }
    }

    fun reveal(row: Int, column: Int) {
        fun along(from: Float, size: Float, frozen: Float, room: Float, now: Double): Double {
            val start = from * zoom - frozen
            return when {
                from * zoom < frozen -> now
                start < now -> start.toDouble()
                // A cell larger than the room shows its start.
                from * zoom + size * zoom > now + room ->
                    minOf(start.toDouble(), (from * zoom + size * zoom - room).toDouble())
                else -> now
            }
        }
        val toY = along(layout.y(row), layout.height(row), layout.y(geometry.frozenRows()) * zoom, height - headH, y)
        val centered = if (toY == y) y else layout.y(row) * zoom.toDouble() - height / 3.0
        glideTo(along(layout.x(column), layout.width(column),
            layout.x(geometry.frozenColumns()) * zoom, width - headW, x), centered)
    }

    fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        val moved = scroller.currY.toDouble() != y
        moveTo(scroller.currX.toDouble(), scroller.currY.toDouble())
        if (moved) host.showThumb()
        host.postInvalidateOnAnimation()
    }

    fun fling(across: Float, along: Float) {
        scroller.fling(x.roundToInt(), y.roundToInt(), across.roundToInt(), along.roundToInt(),
            0, maxX().roundToInt(), 0, maxY().roundToInt())
        host.postInvalidateOnAnimation()
    }
}
