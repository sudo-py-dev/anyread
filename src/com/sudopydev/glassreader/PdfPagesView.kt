package com.sudopydev.glassreader

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.GestureDetector
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.SoundEffectConstants
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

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
    private var x = 0.0
    private var y = 0.0
    var page = start.anchor.page; private set
    /** Set by a jump: "page 5" stays page 5 even when several short
     *  pages share the screen, until the reader scrolls on. */
    private var pinned = true
    private var forward = true
    private var pending: Start? = start
    private var settled = true
    private var waiting = false

    var invert = false
        set(value) {
            field = value
            paper.colorFilter = if (value) INVERT else null
            bitmaps.colorFilter = paper.colorFilter
            note.colorFilter = paper.colorFilter
            invalidate()
        }

    private val paper = Paint().apply { color = Tokens.pageWhite }
    private val bitmaps = Paint(Paint.FILTER_BITMAP_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = act.pal.divider; style = Paint.Style.STROKE
        strokeWidth = act.dpF(Tokens.Space.hairline)
    }
    private val note = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Tokens.pageNote
        textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, Tokens.Type.body,
            resources.displayMetrics)
    }
    private val mark = Paint()
    private val markLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Tokens.markLine; style = Paint.Style.STROKE
        strokeWidth = act.dpF(Tokens.Space.hairline)
    }
    private val box = RectF()
    private val part = RectF()
    private val thumb = ScrollThumb(act, this)
    private val scroller = OverScroller(act)
    private var animator: ValueAnimator? = null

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

    private fun moveTo(newX: Double, newY: Double, byReader: Boolean = true) {
        val oldY = y
        x = layout.clampX(newX, zoom)
        y = layout.clampY(newY, zoom)
        if (y != oldY) forward = y > oldY
        if (byReader && y != oldY) pinned = false
        refresh()
    }

    /** Position or sizes changed: page number, bitmaps, redraw. */
    private fun refresh() {
        if (width == 0 || height == 0) return
        if (!pinned) setPage(layout.currentPage(y, zoom))
        settled = false
        removeCallbacks(settle)
        postDelayed(settle, Tokens.Motion.settleMs)
        ask()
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

    private val settle = Runnable {
        settled = true
        ask()
        onSettled()
    }
    private val sayWaiting = Runnable { onWaiting(true) }

    private fun ask() {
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
        removeCallbacks(sayWaiting)
        if (missing) postDelayed(sayWaiting, Tokens.Motion.spinnerDelayMs)
        else onWaiting(false)
    }

    private fun wish(p: Int): PdfRenderQueue.TileWish? {
        val (rect, scale) = PdfLogic.tileRegion(layout.pointsW(p), layout.pointsH(p),
            layout.width(p).roundToInt(), layout.height(p).roundToInt(),
            width, height, zoom, (layout.left(p, zoom) - x).toFloat(),
            (layout.top(p, zoom) - y).toFloat()) ?: return null
        return PdfRenderQueue.TileWish(p, rect, scale)
    }

    /** New bitmaps arrived. */
    fun rendered() { ask(); invalidate() }

    /** Real page sizes replaced guesses: hold the reader's place. */
    fun measured(sizes: List<Pair<Int, Pair<Int, Int>?>>) {
        val at = anchor()
        var moved = false
        for ((p, size) in sizes)
            if (layout.setSize(p, size?.first ?: 0, size?.second ?: 0)) moved = true
        if (!moved || width == 0) return
        layout.arrange(layout.fit, width, height)
        y = layout.scrollFor(at, zoom)
        x = layout.clampX(x, zoom)
        refresh()
    }

    fun setFit(fit: PdfLogic.Fit) {
        val at = anchor()
        stop()
        layout.arrange(fit, width, height)
        place(Start(at, null, null))
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(w, h, oldW, oldH)
        if (w == 0 || h == 0) return
        val at = pending ?: Start(anchor(), zoom, sideways())
        stop()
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

    // ---- moving ----

    private fun stop() {
        scroller.forceFinished(true)
        animator?.cancel(); animator = null
    }

    /** Go to a page. Near pages glide, far ones are simply there. */
    fun showPage(index: Int) {
        val target = index.coerceIn(0, layout.count - 1)
        stop()
        val near = abs(target - page) <= 1
        pinned = true
        setPage(target)
        val to = layout.scrollFor(PdfLayout.Anchor(target, 0f), zoom)
        if (near) glideTo(to, keepPin = true) else moveTo(x, to, byReader = false)
    }

    private fun glideTo(target: Double, keepPin: Boolean = false) {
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

    private fun zoomTo(value: Float, focusX: Float, focusY: Float) {
        val next = PdfLogic.clampUserScale(value)
        val ratio = next / zoom
        zoom = next
        moveTo((x + focusX) * ratio - focusX, (y + focusY) * ratio - focusY)
    }

    private fun animateZoom(target: Float, focusX: Float, focusY: Float) {
        stop()
        if (!act.motionEnabled()) { zoomTo(target, focusX, focusY); return }
        animator = ValueAnimator.ofFloat(zoom, target).apply {
            duration = Tokens.Motion.zoomMs
            interpolator = act.enterInterpolator()
            addUpdateListener { zoomTo(it.animatedValue as Float, focusX, focusY) }
            start()
        }
    }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        moveTo(scroller.currX.toDouble(), scroller.currY.toDouble())
        thumb.show()
        postInvalidateOnAnimation()
    }

    private fun screenful(direction: Int) = glideTo(y + direction * height * PAGE_STEP)

    // ---- touch ----

    private var pinched = false
    private var straight: Boolean? = null

    private val scaling = ScaleGestureDetector(act,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                pinched = true
                return true
            }
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomTo(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
                return true
            }
        })

    private val gestures = GestureDetector(act,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                pinched = false; straight = null
                stop()
                return true
            }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent,
                                  dx: Float, dy: Float): Boolean {
                // A mostly vertical drag on a zoomed page keeps its column.
                val column = straight ?: (abs(dy) > abs(dx) * STRAIGHT).also { straight = it }
                val lockX = column && e2.pointerCount == 1
                moveTo(x + if (lockX) 0f else dx, y + dy)
                thumb.show()
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent,
                                 vx: Float, vy: Float): Boolean {
                // Fingers leave a pinch unevenly; that is not a fling.
                if (pinched || !act.motionEnabled()) return true
                scroller.fling(x.roundToInt(), y.roundToInt(),
                    if (straight == true) 0 else -vx.roundToInt(), -vy.roundToInt(),
                    if (layout.maxScrollX(zoom) > 0) 0 else x.roundToInt(),
                    if (layout.maxScrollX(zoom) > 0) layout.maxScrollX(zoom).roundToInt() else x.roundToInt(),
                    if (layout.maxScrollY(zoom) > 0) 0 else y.roundToInt(),
                    if (layout.maxScrollY(zoom) > 0) layout.maxScrollY(zoom).roundToInt() else y.roundToInt())
                postInvalidateOnAnimation()
                return true
            }
            override fun onDoubleTapEvent(e: MotionEvent): Boolean {
                // On release: a double tap that drags is a one-finger zoom.
                if (e.actionMasked == MotionEvent.ACTION_UP && !pinched)
                    animateZoom(PdfLogic.doubleTapTarget(zoom), e.x, e.y)
                return true
            }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val p = layout.pageAt(y + e.y, zoom)
                if (queue.hasFailed(p)) { queue.retry(p); refresh() }
                else linkAt(p, e.x, e.y)?.let { playSoundEffect(SoundEffectConstants.CLICK); onLink(it) }
                return true
            }
        })

    /** Pixels per point of a page, as shown now. */
    private fun perPoint(p: Int) = layout.width(p) * zoom / layout.pointsW(p)

    private fun linkAt(p: Int, atX: Float, atY: Float): PdfLink? {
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

    @SuppressLint("ClickableViewAccessibility") // scroll actions below
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (thumb.onTouch(event)) return true
        scaling.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    /** The scroll handle was dragged to [progress] (0..1) of the file. */
    override fun scrollToProgress(progress: Float) {
        stop()
        moveTo(x, progress * layout.maxScrollY(zoom))
    }

    override fun progress(): Float {
        val most = layout.maxScrollY(zoom)
        return if (most <= 0) 0f else (y / most).toFloat().coerceIn(0f, 1f)
    }

    override val view: View get() = this
    override fun isLong(): Boolean = layout.maxScrollY(zoom) > height * LONG_SCREENS
    override fun thumbLabel(): String = PdfLogic.indicator(page, layout.count)

    // ---- keyboard, mouse, assistive tech ----

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val line = height * LINE_STEP
        if (code == KeyEvent.KEYCODE_F && event.isCtrlPressed) { onFind(); return true }
        when (code) {
            KeyEvent.KEYCODE_PAGE_DOWN -> screenful(1)
            KeyEvent.KEYCODE_PAGE_UP -> screenful(-1)
            KeyEvent.KEYCODE_SPACE -> screenful(if (event.isShiftPressed) -1 else 1)
            KeyEvent.KEYCODE_MOVE_HOME -> showPage(0)
            KeyEvent.KEYCODE_MOVE_END -> glideTo(layout.maxScrollY(zoom))
            KeyEvent.KEYCODE_DPAD_DOWN ->
                if (canMove(1)) glideTo(y + line) else return super.onKeyDown(code, event)
            KeyEvent.KEYCODE_DPAD_UP ->
                if (canMove(-1)) glideTo(y - line) else return super.onKeyDown(code, event)
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_ZOOM_IN ->
                animateZoom(zoom * KEY_ZOOM, width / 2f, height / 2f)
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_ZOOM_OUT ->
                animateZoom(PdfLogic.clampUserScale(zoom / KEY_ZOOM), width / 2f, height / 2f)
            else -> return super.onKeyDown(code, event)
        }
        thumb.show()
        return true
    }

    private fun canMove(direction: Int) =
        if (direction > 0) y < layout.maxScrollY(zoom) - 1 else y > 1

    override fun canScrollVertically(direction: Int) = canMove(direction)

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_SCROLL ||
            !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER))
            return super.onGenericMotionEvent(event)
        stop()
        val wheel = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        if (event.metaState and KeyEvent.META_CTRL_ON != 0)
            zoomTo(zoom * (1 + wheel * WHEEL_ZOOM), event.x, event.y)
        else moveTo(x + event.getAxisValue(MotionEvent.AXIS_HSCROLL) * height * LINE_STEP,
            y - wheel * height * LINE_STEP)
        thumb.show()
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.ScrollView"
        info.isScrollable = canMove(1) || canMove(-1)
        if (canMove(1)) info.addAction(
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (canMove(-1)) info.addAction(
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        // Links are drawn, not views: offer them as actions of the page.
        queue.links(page).take(MAX_LINK_ACTIONS).forEachIndexed { i, link ->
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(LINK_ACTION + i,
                link.url?.let { Strings["openLinkTo"].format(it.take(MAX_LINK_CHARS)) }
                    ?: Strings["linkToPage"].format(link.page + 1)))
        }
    }

    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean {
        if (action in LINK_ACTION until LINK_ACTION + MAX_LINK_ACTIONS) {
            onLink(queue.links(page).getOrNull(action - LINK_ACTION) ?: return false)
            return true
        }
        val direction = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1
            else -> return super.performAccessibilityAction(action, args)
        }
        if (!canMove(direction)) return false
        screenful(direction)
        return true
    }

    // ---- drawing ----

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        for (p in layout.visible(y, zoom)) {
            val left = (layout.left(p, zoom) - x).toFloat()
            val top = (layout.top(p, zoom) - y).toFloat()
            box.set(left, top, left + layout.width(p) * zoom, top + layout.height(p) * zoom)
            val base = queue.base(p)
            if (base != null) c.drawBitmap(base, null, box, bitmaps)
            else {
                c.drawRect(box, paper)
                if (queue.hasFailed(p)) drawNote(c)
            }
            queue.tile(p)?.let { drawTile(c, it, p) }
            drawMarks(c, p)
            c.drawRect(box, edge)
        }
        thumb.draw(c)
    }

    private fun drawTile(c: Canvas, tile: PdfRenderQueue.Tile, p: Int) {
        val perX = box.width() / layout.pointsW(p)
        val perY = box.height() / layout.pointsH(p)
        // Its true pixel size, not the rounded point rect, or text shifts.
        part.left = box.left + tile.rect.left * perX
        part.top = box.top + tile.rect.top * perY
        part.right = part.left + tile.bitmap.width / tile.scale * perX
        part.bottom = part.top + tile.bitmap.height / tile.scale * perY
        c.drawBitmap(tile.bitmap, null, part, bitmaps)
    }

    /** Search hits; the current one also has an outline, so it does not
     *  depend on telling two colors apart. */
    private fun drawMarks(c: Canvas, p: Int) {
        val find = queue.find ?: return
        val scale = perPoint(p)
        val now = find.current
        find.onPage(p).forEachIndexed { i, hit ->
            val current = now?.page == p && now.index == i
            mark.color = if (current) Tokens.markCurrent else Tokens.mark
            for (b in hit) {
                part.set(box.left + b.left * scale, box.top + b.top * scale,
                    box.left + b.right * scale, box.top + b.bottom * scale)
                c.drawRect(part, mark)
                if (current) {
                    // Around the word, never over its letters.
                    part.inset(-markLine.strokeWidth, -markLine.strokeWidth)
                    c.drawRect(part, markLine)
                }
            }
        }
    }

    /** "This page can't be shown", on the page itself. */
    private fun drawNote(c: Canvas) {
        val pad = act.dpF(Tokens.Space.section)
        val room = (minOf(box.width(), width.toFloat()) - 2 * pad).toInt()
        if (room <= 0) return
        val text = Strings["pdfRenderFailed"] + "\n" + Strings["tapToRetry"]
        val lines = StaticLayout.Builder.obtain(text, 0, text.length, note, room)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        c.save()
        c.clipRect(box)
        c.translate(maxOf(box.left, 0f) + pad,
            maxOf(box.top + pad, box.centerY() - lines.height / 2f))
        lines.draw(c)
        c.restore()
    }

    fun release() {
        stop()
        thumb.release()
        removeCallbacks(settle); removeCallbacks(sayWaiting)
        queue.close()
    }

    private companion object {
        const val PAGE_STEP = 0.85f
        const val LINE_STEP = 0.12f
        const val LONG_SCREENS = 4
        const val KEY_ZOOM = 1.25f
        const val WHEEL_ZOOM = 0.1f
        const val STRAIGHT = 2.5f
        const val LINK_ACTION = 1 shl 28 // own action ids start above the platform's
        const val MAX_LINK_ACTIONS = 12
        const val MAX_LINK_CHARS = 60
        val INVERT = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f)))
    }
}
