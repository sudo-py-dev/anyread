package com.sudopydev.anyread

import android.animation.ValueAnimator
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

/** Scroll, zoom, fling, and document links for the page viewport. */
internal class PdfPageMotion(private val act: MainActivity, private val host: PdfPagesView,
                             private val layout: PdfLayout) {
    private val scroller = OverScroller(act)
    private var animator: ValueAnimator? = null
    private val x get() = host.x
    private val y get() = host.y
    private val zoom get() = host.zoom
    private val page get() = host.page
    private val width get() = host.width
    private val height get() = host.height
    private val queue get() = host.queue

    private fun moveTo(x: Double, y: Double, byReader: Boolean = true) = host.moveTo(x, y, byReader)

    fun stop() {
        scroller.forceFinished(true)
        animator?.cancel(); animator = null
    }

    /** Go to a page. Near pages glide, far ones are simply there. */
    fun showPage(index: Int) {
        val target = index.coerceIn(0, layout.count - 1)
        stop()
        val near = abs(target - page) <= 1
        host.pinPage(target)
        val to = layout.scrollFor(PdfLayout.Anchor(target, 0f), zoom)
        if (near) glideTo(to, keepPin = true) else moveTo(x, to, byReader = false)
    }

    fun glideTo(target: Double, keepPin: Boolean = false) {
        stop()
        val from = y
        val to = layout.clampY(target, zoom)
        if (!act.motionEnabled() || from == to) { moveTo(x, to, !keepPin); return }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Tokens.Motion.screenMs
            interpolator = act.enterInterpolator()
            addUpdateListener { moveTo(x, from + (to - from) * it.animatedValue as Float, !keepPin) }
            start()
        }
    }

    fun zoomTo(value: Float, focusX: Float, focusY: Float) {
        val next = PdfLogic.clampUserScale(value)
        val ratio = next / zoom
        host.updateZoom(next)
        moveTo((x + focusX) * ratio - focusX, (y + focusY) * ratio - focusY)
    }

    fun animateZoom(target: Float, focusX: Float, focusY: Float) {
        stop()
        if (!act.motionEnabled()) { zoomTo(target, focusX, focusY); return }
        animator = ValueAnimator.ofFloat(zoom, target).apply {
            duration = Tokens.Motion.zoomMs
            interpolator = act.enterInterpolator()
            addUpdateListener { zoomTo(it.animatedValue as Float, focusX, focusY) }
            start()
        }
    }

    fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        moveTo(scroller.currX.toDouble(), scroller.currY.toDouble())
        host.showThumb()
        host.postInvalidateOnAnimation()
    }

    fun screenful(direction: Int) = glideTo(y + direction * height * PAGE_STEP)

    /** Pixels per point of a page, as shown now. */
    private fun perPoint(p: Int) = layout.width(p) * zoom / layout.pointsW(p)

    fun linkAt(p: Int, atX: Float, atY: Float): PdfLink? {
        val scale = perPoint(p)
        return PdfLink.at(queue.links(p),
            ((atX + x - layout.left(p, zoom)) / scale).toFloat(),
            ((atY + y - layout.top(p, zoom)) / scale).toFloat(),
            act.dpF(Tokens.Space.xl) / scale)
    }

    /** Bring part of a page into view, a third down the screen. Stays
     *  put when it can already be read. */
    fun reveal(p: Int, at: PdfBox) {
        val scale = perPoint(p)
        val top = layout.top(p, zoom) + at.top * scale
        val left = layout.left(p, zoom) + at.left * scale
        val right = layout.left(p, zoom) + at.right * scale
        val margin = act.dpF(Tokens.Space.section)
        val sideways = if (left - margin >= x && right + margin <= x + width) x
            else layout.clampX((left + right - width) / 2, zoom)
        val inView = top - margin >= y && top + (at.bottom - at.top) * scale + margin <= y + height
        if (inView) { moveTo(sideways, y); return }
        stop()
        val to = layout.clampY(top - height / 3.0, zoom)
        if (abs(to - y) > height * 2) moveTo(sideways, to)
        else { moveTo(sideways, y); glideTo(to) }
    }

    /** Follow a link inside the document. */
    fun showLink(link: PdfLink) {
        val p = link.page.coerceIn(0, layout.count - 1)
        val fraction = (link.y / layout.pointsH(p)).let { if (it.isFinite()) it.coerceIn(0f, 0.99f) else 0f }
        if (fraction == 0f) { showPage(p); return }
        stop()
        moveTo(x, layout.scrollFor(PdfLayout.Anchor(p, fraction), zoom) - act.dpF(Tokens.Space.section))
    }

    fun returnTo(at: PdfLayout.Anchor) {
        stop()
        moveTo(x, layout.scrollFor(at, zoom))
    }

    fun fling(vx: Int, vy: Int) {
        scroller.fling(x.roundToInt(), y.roundToInt(), vx, vy,
            if (layout.maxScrollX(zoom) > 0) 0 else x.roundToInt(),
            if (layout.maxScrollX(zoom) > 0) layout.maxScrollX(zoom).roundToInt() else x.roundToInt(),
            if (layout.maxScrollY(zoom) > 0) 0 else y.roundToInt(),
            if (layout.maxScrollY(zoom) > 0) layout.maxScrollY(zoom).roundToInt() else y.roundToInt())
        host.postInvalidateOnAnimation()
    }

    private companion object { const val PAGE_STEP = 0.85f }
}
