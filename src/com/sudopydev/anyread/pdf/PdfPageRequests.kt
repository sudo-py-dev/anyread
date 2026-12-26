package com.sudopydev.anyread

import kotlin.math.roundToInt

/** Keeps the bitmap queue and loading indicator in step with the viewport. */
internal class PdfPageRequests(private val host: PdfPagesView, private val layout: PdfLayout) {
    private val queue get() = host.queue
    private val page get() = host.page
    private val x get() = host.x
    private val y get() = host.y
    private val zoom get() = host.zoom
    private val width get() = host.width
    private val height get() = host.height
    private var settled = true
    private var waiting = false
    private var forward = true

    fun moved(forward: Boolean) {
        this.forward = forward
        settled = false
        host.removeCallbacks(settle)
        host.postDelayed(settle, Tokens.Motion.settleMs)
        ask()
    }

    fun release() {
        host.removeCallbacks(settle)
        host.removeCallbacks(sayWaiting)
    }

    private val settle = Runnable {
        settled = true
        ask()
        host.onSettled()
    }
    private val sayWaiting = Runnable { host.onWaiting(true) }

    fun ask() {
        val visible = layout.visible(y, zoom)
        val shown = { p: Int -> p in visible && PdfRenderPlan.needsTile(
            queue.base(p)?.width ?: Int.MAX_VALUE, layout.width(p) * zoom) }
        queue.keepTiles(shown)
        queue.request(visible,
            PdfRenderPlan.order(visible, page, forward, layout.count),
            if (settled) visible.filter(shown).mapNotNull { wish(it) }
            else emptyList())
        val missing = page in visible && queue.base(page) == null &&
            !queue.hasFailed(page)
        if (missing == waiting) return
        waiting = missing
        host.removeCallbacks(sayWaiting)
        if (missing) host.postDelayed(sayWaiting, Tokens.Motion.spinnerDelayMs)
        else host.onWaiting(false)
    }

    private fun wish(p: Int): PdfRenderQueue.TileWish? {
        val (rect, scale) = PdfLogic.tileRegion(layout.pointsW(p), layout.pointsH(p),
            layout.width(p).roundToInt(), layout.height(p).roundToInt(),
            width, height, zoom, (layout.left(p, zoom) - x).toFloat(),
            (layout.top(p, zoom) - y).toFloat()) ?: return null
        return PdfRenderQueue.TileWish(p, rect, scale)
    }

}
