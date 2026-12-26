package com.sudopydev.anyread

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.SoundEffectConstants
import android.view.View
import android.view.accessibility.AccessibilityNodeProvider
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

/** Text sizes and paints of a sheet at zoom 1; safe off the UI thread. */
class SheetText(act: MainActivity) {
    val plain = paint(act, false)
    val bold = paint(act, true)
    val metrics = SheetLayout.Companion.Metrics(act.dpF(Tokens.Space.lg), act.dpF(Tokens.Space.md),
        plain.fontMetricsInt.let { it.descent - it.ascent }.toFloat(),
        act.dpF(Tokens.Size.cellMinWidth), act.dpF(Tokens.Size.cellMaxWidth), MAX_LINES)

    private fun paint(act: MainActivity, bold: Boolean) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = act.pal.text
        typeface = act.cachedTypeface(mono = false, bold = bold)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
            Tokens.Type.smallPlus, act.resources.displayMetrics)
    }

    fun measure(sheet: Office.Sheet): SheetLayout {
        val a = TextPaint(plain); val b = TextPaint(bold)
        return SheetLayout.measure(sheet.rows, sheet.look, metrics,
            { text, heavy -> (if (heavy) b else a).measureText(text) },
            { text, heavy, width -> layout(text, if (heavy) b else a, width.toInt(),
                SheetLook.NATURAL, MAX_LINES).lineCount })
    }

    fun layout(text: CharSequence, paint: TextPaint, width: Int, align: Int, lines: Int): StaticLayout {
        val direction = TextDirectionHeuristics.FIRSTSTRONG_LTR
        val rtl = direction.isRtl(text, 0, text.length)
        // Layouts only know "start" and "end" of the text's own direction.
        val alignment = when (align) {
            SheetLook.CENTER -> Layout.Alignment.ALIGN_CENTER
            SheetLook.RIGHT -> if (rtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE
            SheetLook.LEFT -> if (rtl) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, maxOf(1, width))
            .setAlignment(alignment).setTextDirection(direction).setIncludePad(false)
            .setMaxLines(maxOf(1, lines)).setEllipsize(TextUtils.TruncateAt.END).build()
    }

    private companion object { const val MAX_LINES = 6 }
}

/**
 * A sheet as in a spreadsheet app: column letters and row numbers stay
 * in view, so do frozen panes; it moves in every direction and zooms
 * with two fingers. Only what is on screen is drawn, straight from the
 * data, so the size of the sheet does not matter.
 */
@SuppressLint("ViewConstructor")
class SheetView(private val act: MainActivity, private val sheet: Office.Sheet,
                private val layout: SheetLayout, private val texts: SheetText,
                startZoom: Float) : View(act), ScrollThumb.Host {
    var zoom = startZoom
        private set
    /** Where a running zoom ends: quick taps add up. */
    var zoomGoal = startZoom
        private set
    var onZoom: (Float) -> Unit = {}
    var onOpen: (row: Int, column: Int) -> Unit = { _, _ -> }

    private val pal = act.pal
    private val look = sheet.look
    val rtl = look.rtl ?: (tableDirection(sheet.rows) == LAYOUT_DIRECTION_RTL)
    private var x = 0.0
    private var y = 0.0
    var selected: Pair<Int, Int>? = null
        private set
    private var query = ""
    private var pending: Pair<Int, Int>? = null

    private val headH = act.dpF(Tokens.Size.sheetHeadHeight)
    private val headText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pal.text2; textAlign = Paint.Align.CENTER
        typeface = act.cachedTypeface(mono = false, bold = false)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
            Tokens.Type.caption, resources.displayMetrics)
            .coerceAtMost(headH * HEAD_TEXT_MOST)
    }
    private val headW = headText.measureText("0".repeat(layout.rows.toString().length)) +
        2 * act.dpF(Tokens.Space.md)
    private val fill = Paint()
    private val line = Paint().apply {
        color = pal.divider; strokeWidth = maxOf(1f, act.dpF(Tokens.Space.hairline) / 2)
    }
    private val edge = Paint().apply {
        color = pal.glyphDim; strokeWidth = act.dpF(Tokens.Space.hairline)
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pal.text; style = Paint.Style.STROKE; strokeWidth = act.dpF(Tokens.Space.xxs)
    }
    private val box = RectF()
    private val cached = LruCache<Int, StaticLayout>(CACHED_CELLS)
    private val scroller = OverScroller(act)
    private var animator: ValueAnimator? = null
    private val thumb = ScrollThumb(act, this)

    init {
        isFocusable = true
        defaultFocusHighlightEnabled = false
        contentDescription = sheet.name
    }

    // ---- geometry ----

    /** Panes that would leave little room to scroll in are let go. */
    private fun frozenColumns(): Int = look.frozenColumns.coerceAtMost(layout.columns - 1)
        .takeIf { it > 0 && layout.x(it) * zoom < (width - headW) * FROZEN_MOST } ?: 0
    private fun frozenRows(): Int = look.frozenRows.coerceAtMost(layout.rows - 1)
        .takeIf { it > 0 && layout.y(it) * zoom < (height - headH) * FROZEN_MOST } ?: 0

    private fun maxX() = maxOf(0.0, layout.totalWidth.toDouble() * zoom - (width - headW))
    private fun maxY() = maxOf(0.0, layout.totalHeight.toDouble() * zoom - (height - headH))

    /** Left edge on screen of something at [at] (scaled), [w] wide. */
    private fun side(at: Float, w: Float) = if (rtl) width - headW - at - w else headW + at

    private fun cellBox(row: Int, column: Int, out: RectF): RectF {
        val m = layout.merge(row, column)
        return areaBox(m?.top ?: row, m?.left ?: column, m?.bottom ?: row, m?.right ?: column, out)
    }

    private fun areaBox(top: Int, left: Int, bottom: Int, right: Int, out: RectF): RectF {
        val w = layout.width(left, right) * zoom
        val sx = if (left < frozenColumns()) 0.0 else x
        val sy = if (top < frozenRows()) 0.0 else y
        val l = side((layout.x(left) * zoom - sx).toFloat(), w)
        val t = headH + (layout.y(top) * zoom - sy).toFloat()
        out.set(l, t, l + w, t + layout.height(top, bottom) * zoom)
        return out
    }

    private fun cellAt(px: Float, py: Float): Pair<Int, Int>? {
        val across = if (rtl) width - headW - px else px - headW
        val down = py - headH
        if (across < 0 || down < 0) return null
        val cx = across + if (across < layout.x(frozenColumns()) * zoom) 0.0 else x
        val cy = down + if (down < layout.y(frozenRows()) * zoom) 0.0 else y
        if (cx >= layout.totalWidth * zoom || cy >= layout.totalHeight * zoom) return null
        val row = layout.rowAt((cy / zoom).toFloat()); val column = layout.columnAt((cx / zoom).toFloat())
        val m = layout.merge(row, column)
        return (m?.top ?: row) to (m?.left ?: column)
    }

    private fun value(row: Int, column: Int) = sheet.rows.getOrNull(row)?.getOrNull(column) ?: ""

    /** Columns and rows of the part that scrolls, as far as on screen. */
    private fun shownColumns(): IntRange {
        val from = frozenColumns()
        val first = layout.columnAt(((x + layout.x(from) * zoom) / zoom).toFloat())
        return maxOf(from, first)..layout.columnAt(((x + width - headW) / zoom).toFloat())
    }
    private fun shownRows(): IntRange {
        val from = frozenRows()
        val first = layout.rowAt(((y + layout.y(from) * zoom) / zoom).toFloat())
        return maxOf(from, first)..layout.rowAt(((y + height - headH) / zoom).toFloat())
    }

    // ---- position ----

    fun firstRow(): Int = pending?.first ?: shownRows().first
    fun firstColumn(): Int = pending?.second ?: shownColumns().first

    /** Before the first layout this is kept until sizes are known. */
    fun startAt(row: Int, column: Int) {
        if (width == 0) { pending = row to column; return }
        val r = row.coerceIn(0, layout.rows - 1); val c = column.coerceIn(0, layout.columns - 1)
        moveTo(((layout.x(c) - layout.x(frozenColumns())) * zoom).toDouble(),
            ((layout.y(r) - layout.y(frozenRows())) * zoom).toDouble())
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(w, h, oldW, oldH)
        val at = pending
        pending = null
        if (at != null) startAt(at.first, at.second) else moveTo(x, y)
        // The keyboard came up: keep the match in view.
        if (h < oldH) selected?.let { reveal(it.first, it.second) }
    }

    private fun moveTo(toX: Double, toY: Double) {
        x = toX.coerceIn(0.0, maxX()); y = toY.coerceIn(0.0, maxY())
        invalidate()
    }

    private fun stop() {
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

    private fun zoomTo(value: Float, px: Float, py: Float) {
        val next = value.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (next == zoom) return
        val across = if (rtl) width - headW - px else px - headW
        val ratio = next / zoom
        zoom = next
        if (animator == null) zoomGoal = next
        moveTo((x + across) * ratio - across, (y + py - headH) * ratio - (py - headH))
        onZoom(next)
    }

    /** From the buttons: around the first cell, so nothing runs away. */
    fun setZoom(next: Float) {
        stop()
        zoomGoal = next.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val from = zoom
        val px = if (rtl) width - headW else headW
        if (width == 0 || !act.motionEnabled()) { zoomTo(next, px, headH); return }
        animate { f -> zoomTo(from + (next - from) * f, px, headH) }
    }

    /** Mark a cell and bring it into view, between frozen panes and edge. */
    fun show(row: Int, column: Int) {
        selected = row to column
        if (width == 0) pending = row to column else reveal(row, column)
        invalidate()
    }

    private fun reveal(row: Int, column: Int) {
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
        val toY = along(layout.y(row), layout.height(row), layout.y(frozenRows()) * zoom, height - headH, y)
        val centered = if (toY == y) y else layout.y(row) * zoom.toDouble() - height / 3.0
        glideTo(along(layout.x(column), layout.width(column),
            layout.x(frozenColumns()) * zoom, width - headW, x), centered)
    }

    fun setQuery(next: String) {
        if (next == query) return
        query = next
        if (next.isEmpty()) selected = null
        cached.evictAll()
        invalidate()
    }

    fun release() { stop(); thumb.release() }

    // ---- drawing ----

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        val fr = frozenRows(); val fc = frozenColumns()
        val rows = shownRows(); val columns = shownColumns()
        val top = headH + layout.y(fr) * zoom
        val start = layout.x(fc) * zoom
        pane(c, start, top, rows, columns)
        if (fr > 0) pane(c, start, headH, 0 until fr, columns, bottom = top)
        if (fc > 0) pane(c, 0f, top, rows, 0 until fc, until = start)
        if (fr > 0 && fc > 0) pane(c, 0f, headH, 0 until fr, 0 until fc, until = start, bottom = top)
        heads(c, rows, columns, fr, fc)
        val right = side(layout.totalWidth * zoom, 0f)
        if (fr > 0) c.drawLine(if (rtl) maxOf(0f, right) else 0f, top,
            if (rtl) width.toFloat() else minOf(width.toFloat(), right), top, edge)
        if (fc > 0) side(start, 0f).let { c.drawLine(it, 0f, it,
            minOf(height.toFloat(), headH + layout.totalHeight * zoom), edge) }
        thumb.draw(c)
    }

    /** One part of the sheet, clipped to its place. Distances across
     *  count from the row numbers. */
    private fun pane(c: Canvas, start: Float, top: Float, rows: IntRange, columns: IntRange,
                     until: Float = width - headW, bottom: Float = height.toFloat()) {
        if (rows.isEmpty() || columns.isEmpty() || until <= start) return
        c.save()
        val w = until - start
        val left = side(start, w)
        c.clipRect(left, top, left + w, bottom)
        val merges = if (layout.merges.isEmpty()) emptyList() else layout.merges.filter { it.top <= rows.last && it.bottom >= rows.first &&
            it.left <= columns.last && it.right >= columns.first }
        for (r in rows) for (col in columns) if (merges.isEmpty() || layout.merge(r, col) == null) {
            areaBox(r, col, r, col, box)
            // Lines run on across the pane unless a merge breaks them.
            if (merges.isNotEmpty()) grid(c, box)
            text(c, r, col, box)
        }
        if (merges.isEmpty()) {
            areaBox(rows.first, columns.first, rows.last, columns.last, box)
            val l = box.left; val t = box.top; val r = box.right; val b = box.bottom
            for (row in rows) areaBox(row, columns.first, row, columns.first, box).let {
                c.drawLine(l, it.bottom, r, it.bottom, line) }
            for (col in columns) areaBox(rows.first, col, rows.first, col, box).let {
                val x = if (rtl) it.left else it.right
                c.drawLine(x, t, x, b, line) }
        }
        for (m in merges) {
            areaBox(m.top, m.left, m.bottom, m.right, box)
            fill.color = pal.bg
            c.drawRect(box, fill)
            grid(c, box)
            text(c, m.top, m.left, box)
        }
        selected?.let { (r, col) ->
            // Its pane draws the ring; the others would draw it shifted.
            if (r in rows && col in columns || merges.any { it.top == r && it.left == col }) {
                cellBox(r, col, box)
                val inset = ring.strokeWidth / 2
                box.inset(inset, inset)
                c.drawRect(box, ring)
            }
        }
        c.restore()
    }

    private fun grid(c: Canvas, b: RectF) {
        c.drawLine(b.left, b.bottom, b.right, b.bottom, line)
        val end = if (rtl) b.left else b.right
        c.drawLine(end, b.top, end, b.bottom, line)
    }

    private fun text(c: Canvas, row: Int, column: Int, b: RectF) {
        val value = value(row, column)
        if (value.isEmpty()) return
        val m = texts.metrics
        val laid = cached.get(row * layout.columns + column) ?: run {
            val area = layout.merge(row, column)
            val w = layout.width(column, area?.right ?: column) - 2 * m.padX
            val h = layout.height(row, area?.bottom ?: row) - 2 * m.padY
            texts.layout(act.highlighted(value, query),
                if (look.isBold(row, column)) texts.bold else texts.plain, w.toInt(),
                look.align(row, column), (h / m.line + 0.1f).toInt())
        }.also { cached.put(row * layout.columns + column, it) }
        c.save()
        c.translate(b.left + m.padX * zoom, b.top + m.padY * zoom)
        c.scale(zoom, zoom)
        laid.draw(c)
        c.restore()
    }

    private fun heads(c: Canvas, rows: IntRange, columns: IntRange, fr: Int, fc: Int) {
        val end = side(0f, 0f)
        val lift = (headText.ascent() + headText.descent()) / 2
        fun strip(l: Float, t: Float, r: Float, b: Float) {
            fill.color = pal.surface; c.drawRect(l, t, r, b, fill)
        }
        strip(0f, 0f, width.toFloat(), headH)
        if (rtl) strip(end, 0f, width.toFloat(), height.toFloat())
        else strip(0f, 0f, end, height.toFloat())
        val chosen = selected?.let { (r, col) ->
            layout.merge(r, col) ?: SheetLook.Area(r, col, r, col) }
        fun mark(on: Boolean) {
            headText.color = if (on) pal.text else pal.text2
            if (on) { fill.color = pal.selectedFill; c.drawRect(box, fill) }
        }
        fun letters(range: IntRange, from: Float, until: Float) {
            c.save()
            val l = side(from, until - from)
            c.clipRect(l, 0f, l + until - from, headH)
            for (col in range) {
                areaBox(0, col, 0, col, box); box.top = 0f; box.bottom = headH
                mark(chosen != null && col in chosen.left..chosen.right)
                c.drawText(SheetLook.letters(col), box.centerX(), headH / 2 - lift, headText)
                val x = if (rtl) box.left else box.right
                c.drawLine(x, 0f, x, headH, line)
            }
            c.restore()
        }
        fun numbers(range: IntRange, from: Float, until: Float) {
            c.save()
            c.clipRect(0f, from, width.toFloat(), until)
            for (r in range) {
                areaBox(r, 0, r, 0, box)
                if (rtl) { box.left = end; box.right = width.toFloat() } else { box.left = 0f; box.right = end }
                mark(chosen != null && r in chosen.top..chosen.bottom)
                c.drawText((r + 1).toString(), box.centerX(), box.centerY() - lift, headText)
                c.drawLine(box.left, box.bottom, box.right, box.bottom, line)
            }
            c.restore()
        }
        val start = layout.x(fc) * zoom; val top = headH + layout.y(fr) * zoom
        letters(columns, start, width - headW)
        if (fc > 0) letters(0 until fc, 0f, start)
        numbers(rows, top, height.toFloat())
        if (fr > 0) numbers(0 until fr, headH, top)
        c.drawLine(0f, headH, width.toFloat(), headH, line)
        c.drawLine(end, 0f, end, height.toFloat(), line)
    }

    // ---- touch ----

    private var pinched = false
    /** A mostly straight drag stays on its row or column. */
    private var straight: Boolean? = null
    private var down = false

    private val scaling = ScaleGestureDetector(act,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { pinched = true; return true }
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomTo(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
                return true
            }
        }).apply { isQuickScaleEnabled = false }

    private val gestures = GestureDetector(act,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                pinched = false; straight = null
                stop()
                return true
            }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (straight == null) {
                    down = abs(dy) > abs(dx)
                    straight = maxOf(abs(dx), abs(dy)) > STRAIGHT * minOf(abs(dx), abs(dy))
                }
                val lock = straight == true && e2.pointerCount == 1
                moveTo(x + if (lock && down) 0f else if (rtl) -dx else dx,
                    y + if (lock && !down) 0f else dy)
                if (!lock || down) thumb.show()
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                // Fingers leave a pinch unevenly; that is not a fling.
                if (pinched || !act.motionEnabled()) return true
                val across = if (straight == true && down) 0f else if (rtl) vx else -vx
                val along = if (straight == true && !down) 0f else -vy
                scroller.fling(x.roundToInt(), y.roundToInt(), across.roundToInt(), along.roundToInt(),
                    0, maxX().roundToInt(), 0, maxY().roundToInt())
                postInvalidateOnAnimation()
                return true
            }
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val cell = cellAt(e.x, e.y)
                if (cell != null && value(cell.first, cell.second).isNotBlank()) {
                    playSoundEffect(SoundEffectConstants.CLICK)
                    open(cell)
                } else { selected = cell; invalidate() }
                return true
            }
        })

    private fun open(cell: Pair<Int, Int>) {
        selected = cell
        invalidate()
        onOpen(cell.first, cell.second)
    }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        val moved = scroller.currY.toDouble() != y
        moveTo(scroller.currX.toDouble(), scroller.currY.toDouble())
        if (moved) thumb.show()
        postInvalidateOnAnimation()
    }

    @SuppressLint("ClickableViewAccessibility") // cells are nodes below
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (thumb.onTouch(event)) return true
        scaling.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_SCROLL) return super.onGenericMotionEvent(e)
        val step = act.dpF(Tokens.Size.touchMin.toFloat())
        val up = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
        val aside = e.getAxisValue(MotionEvent.AXIS_HSCROLL) * if (rtl) -1 else 1
        stop()
        when {
            e.metaState and KeyEvent.META_CTRL_ON != 0 -> zoomTo(zoom * (1 + up * WHEEL_ZOOM), e.x, e.y)
            e.metaState and KeyEvent.META_SHIFT_ON != 0 -> moveTo(x - up * step, y)
            else -> moveTo(x + aside * step, y - up * step)
        }
        return true
    }

    // ---- the drag handle ----

    override val view: View get() = this
    override fun isLong() = maxY() > height * LONG_SCREENS
    override fun progress() = maxY().let { if (it <= 0) 0f else (y / it).toFloat() }
    override fun scrollToProgress(progress: Float) { stop(); moveTo(x, progress * maxY()) }
    override fun thumbLabel() = (shownRows().first + 1).toString()

    // ---- keyboard ----

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val at = selected
        val aside = if (rtl) -1 else 1
        val page = maxOf(1, shownRows().count() - 2)
        fun go(row: Int, column: Int): Boolean {
            val to = if (at == null) shownRows().first to shownColumns().first
                else row.coerceIn(0, layout.rows - 1) to column.coerceIn(0, layout.columns - 1)
            // At the edge the key moves on to the next control.
            if (to == at) return false
            show(to.first, to.second)
            return true
        }
        val row = at?.first ?: 0; val column = at?.second ?: 0
        val m = if (at == null) null else layout.merge(row, column)
        val done = when (code) {
            KeyEvent.KEYCODE_DPAD_DOWN -> go((m?.bottom ?: row) + 1, column)
            KeyEvent.KEYCODE_DPAD_UP -> go(row - 1, column)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT -> {
                val step = if (code == KeyEvent.KEYCODE_DPAD_RIGHT) aside else -aside
                go(row, (if (step > 0) m?.right ?: column else column) + step)
            }
            KeyEvent.KEYCODE_PAGE_DOWN -> { go(row + page, column); true }
            KeyEvent.KEYCODE_PAGE_UP -> { go(row - page, column); true }
            KeyEvent.KEYCODE_MOVE_HOME -> { go(if (event.isCtrlPressed) 0 else row, 0); true }
            KeyEvent.KEYCODE_MOVE_END -> {
                go(if (event.isCtrlPressed) layout.rows - 1 else row, layout.columns - 1); true
            }
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (at == null || value(row, column).isBlank()) false
                else { open(at); true }
            }
            else -> false
        }
        return done || super.onKeyDown(code, event)
    }

    // ---- assistive tech: every filled cell on screen is a node ----

    private val nodes = SheetNodes(this, object : SheetNodes.Cells {
        override val rows get() = layout.rows
        override val columns get() = layout.columns
        override fun shown(): List<Pair<Int, Int>> {
            val columns = (0 until frozenColumns()) + shownColumns()
            return ((0 until frozenRows()) + shownRows()).flatMap { r -> columns.map { r to it } }
                .filter { (r, c) -> value(r, c).isNotBlank() }
        }
        override fun label(row: Int, column: Int) =
            SheetLook.letters(column) + (row + 1) + ", " + value(row, column)
        override fun bounds(row: Int, column: Int, out: RectF) = cellBox(row, column, out)
        override fun at(x: Float, y: Float) = cellAt(x, y)
            ?.takeIf { value(it.first, it.second).isNotBlank() }
        override fun open(row: Int, column: Int) = this@SheetView.open(row to column)
        override fun reveal(row: Int, column: Int) = this@SheetView.reveal(row, column)
        override fun canScroll(direction: Int) = if (direction > 0) y < maxY() - 1 else y > 1
        override fun scroll(direction: Int) {
            stop(); moveTo(x, y + direction * (height - headH) * PAGE_STEP)
        }
    })

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = nodes
    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        nodes.onHover(event) || super.dispatchHoverEvent(event)
    override fun canScrollVertically(direction: Int) = if (direction > 0) y < maxY() - 1 else y > 1
    override fun canScrollHorizontally(direction: Int): Boolean {
        val forward = (direction > 0) != rtl
        return if (forward) x < maxX() - 1 else x > 1
    }

    companion object {
        const val MIN_ZOOM = 0.5f
        const val MAX_ZOOM = 3f
        private const val CACHED_CELLS = 2_000
        private const val FROZEN_MOST = 0.6f
        private const val HEAD_TEXT_MOST = 0.62f
        private const val STRAIGHT = 1.8f
        private const val LONG_SCREENS = 3
        private const val PAGE_STEP = 0.85f
        private const val WHEEL_ZOOM = 0.1f
    }
}
