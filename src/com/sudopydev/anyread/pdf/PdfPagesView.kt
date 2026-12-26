package com.sudopydev.anyread

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo

/**
 * The scrolling, zooming stack of pages. Holds the position ([scrollX],
 * [scrollY] in [PdfLayout] terms) and asks [PdfRenderQueue] for what it
 * shows. The screen around it is in PdfView.kt.
 */
@SuppressLint("ViewConstructor")
class PdfPagesView(private val act: MainActivity, private val name: String,
                   private val layout: PdfLayout, start: Start) : View(act), ScrollThumb.Host {
    /** Where to open: saved position, zoom and sideways offset. */
    class Start(val anchor: PdfLayout.Anchor, val zoom: Float?, val sideways: Float?)

    lateinit var queue: PdfRenderQueue
    var onPageChanged: (Int) -> Unit = {}
    /** The page on screen is taking a while (true) or has arrived. */
    var onWaiting: (Boolean) -> Unit = {}
    /** Movement stopped: a good moment to remember the position. */
    var onSettled: () -> Unit = {}
    var onLink: (PdfLink) -> Unit = {}
    var onFind: () -> Unit = {}

    var zoom = 1f; private set
    internal var x = 0.0; private set
    internal var y = 0.0; private set
    var page = start.anchor.page; private set
    /** Set by a jump: "page 5" stays page 5 even when several short
     *  pages share the screen, until the reader scrolls on. */
    private var pinned = true
    private var forward = true
    private var pending: Start? = start

    var invert = false
        set(value) {
            field = value
            painter.setInverted(value)
            invalidate()
        }

    private val thumb = ScrollThumb(act, this)
    private val motion = PdfPageMotion(act, this, layout)
    private val requests = PdfPageRequests(this, layout)
    private val painter = PdfPagePainter(act, this, layout)
    private val input = PdfPageInput(act, this, layout, motion)

    init {
        isFocusable = true
        isFocusableInTouchMode = false
        defaultFocusHighlightEnabled = false
        describe()
    }

    // ---- position ----

    fun anchor(): PdfLayout.Anchor =
        if (pinned) PdfLayout.Anchor(page, 0f) else layout.anchor(y, zoom)

    /** 0..1 across the part that can be panned sideways. */
    fun sideways(): Float {
        val most = layout.maxScrollX(zoom)
        return if (most <= 0) 0.5f else (x / most).toFloat()
    }

    internal fun moveTo(newX: Double, newY: Double, byReader: Boolean = true) {
        val oldY = y
        x = layout.clampX(newX, zoom)
        y = layout.clampY(newY, zoom)
        if (y != oldY) forward = y > oldY
        if (byReader && y != oldY) pinned = false
        refresh()
    }

    /** Position or sizes changed: page number, bitmaps, redraw. */
    internal fun refresh() {
        if (width == 0 || height == 0) return
        if (!pinned) setPage(layout.currentPage(y, zoom))
        requests.moved(forward)
        invalidate()
    }

    private fun setPage(now: Int) {
        if (now == page) return
        page = now
        describe()
        onPageChanged(now)
    }

    private fun describe() {
        contentDescription = name + ", " +
            Strings["pageOf"].format(page + 1, layout.count)
    }

    /** New bitmaps arrived. */
    fun rendered() { requests.ask(); invalidate() }

    /** Real page sizes replaced guesses: hold the reader's place. */
    fun measured(sizes: List<Pair<Int, Pair<Int, Int>?>>) {
        val at = anchor()
        val moved = sizes.count { (p, size) ->
            layout.setSize(p, size?.first ?: 0, size?.second ?: 0) } > 0
        if (!moved || width == 0) return
        layout.arrange(layout.fit, width, height)
        y = layout.scrollFor(at, zoom)
        x = layout.clampX(x, zoom)
        refresh()
    }

    fun setFit(fit: PdfLogic.Fit) {
        val at = anchor()
        motion.stop()
        layout.arrange(fit, width, height)
        place(Start(at, null, null))
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(w, h, oldW, oldH)
        if (w == 0 || h == 0) return
        val at = pending ?: Start(anchor(), zoom, sideways())
        motion.stop()
        layout.arrange(layout.fit, w, h)
        place(at)
        pending = null
    }

    private fun place(at: Start) {
        val p = at.anchor.page
        zoom = PdfLogic.clampUserScale(at.zoom ?: PdfLogic.initialUserScale(
            layout.fit, layout.pointsW(p), layout.pointsH(p), width, height))
        // Reading starts at the start side of a page wider than the screen.
        val side = at.sideways ?: if (layout.fit == PdfLogic.Fit.HEIGHT || zoom > 1f)
            (if (Strings.hebrew) 1f else 0f) else 0.5f
        x = layout.clampX(side * layout.maxScrollX(zoom), zoom)
        y = layout.scrollFor(at.anchor, zoom)
        if (at.anchor.fraction > 0f) pinned = false
        refresh()
    }

    internal fun pinPage(target: Int) { pinned = true; setPage(target) }
    internal fun updateZoom(next: Float) { zoom = next }
    internal fun showThumb() { thumb.show() }
    fun showPage(index: Int) = motion.showPage(index)
    fun reveal(p: Int, at: PdfBox) = motion.reveal(p, at)
    fun showLink(link: PdfLink) = motion.showLink(link)
    fun returnTo(at: PdfLayout.Anchor) = motion.returnTo(at)
    override fun computeScroll() = motion.computeScroll()

    @SuppressLint("ClickableViewAccessibility") // scroll actions below
    override fun onTouchEvent(event: MotionEvent) = thumb.onTouch(event) || input.touch(event)
    override fun onKeyDown(code: Int, event: KeyEvent) =
        input.onKeyDown(code, event) || super.onKeyDown(code, event)
    override fun canScrollVertically(direction: Int) = input.canMove(direction)
    override fun onGenericMotionEvent(event: MotionEvent) =
        input.onGenericMotionEvent(event) || super.onGenericMotionEvent(event)
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        input.describeAccessibility(info)
    }
    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean =
        input.accessibilityAction(action) ?: super.performAccessibilityAction(action, args)

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        painter.draw(c)
        thumb.draw(c)
    }

    /** The scroll handle was dragged to [progress] (0..1) of the file. */
    override fun scrollToProgress(progress: Float) {
        motion.stop()
        moveTo(x, progress * layout.maxScrollY(zoom))
    }

    override fun progress(): Float {
        val most = layout.maxScrollY(zoom)
        return if (most <= 0) 0f else (y / most).toFloat().coerceIn(0f, 1f)
    }

    override val view: View get() = this
    override fun isLong(): Boolean = layout.maxScrollY(zoom) > height * LONG_SCREENS
    override fun thumbLabel(): String = PdfLogic.indicator(page, layout.count)

    fun release() {
        motion.stop()
        thumb.release()
        requests.release()
        queue.close()
    }

    private companion object { const val LONG_SCREENS = 4 }
}
