package com.sudopydev.anyread

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.RectF
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeProvider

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
    val rtl = sheet.look.rtl ?: (tableDirection(sheet.rows) == LAYOUT_DIRECTION_RTL)
    private val geometry = SheetGeometry(act, this, layout, sheet.look, rtl, startZoom)
    private val thumb = ScrollThumb(act, this)
    private val motion = SheetMotion(act, this, layout, geometry)
    private val painter = SheetPainter(act, this, sheet, layout, texts, geometry)
    private val input = SheetInput(act, this, layout, geometry, motion)
    val zoom get() = geometry.zoom
    val zoomGoal get() = motion.zoomGoal
    private val x get() = geometry.x
    private val y get() = geometry.y
    var onZoom: (Float) -> Unit = {}
    var onOpen: (row: Int, column: Int) -> Unit = { _, _ -> }
    var selected: Pair<Int, Int>? = null
        private set
    private var pending: Pair<Int, Int>? = null

    init {
        isFocusable = true
        defaultFocusHighlightEnabled = false
        contentDescription = sheet.name
    }

    fun firstRow(): Int = pending?.first ?: geometry.shownRows().first
    fun firstColumn(): Int = pending?.second ?: geometry.shownColumns().first

    /** Before the first layout this is kept until sizes are known. */
    fun startAt(row: Int, column: Int) {
        if (width == 0) { pending = row to column; return }
        val r = row.coerceIn(0, layout.rows - 1); val c = column.coerceIn(0, layout.columns - 1)
        motion.moveTo(((layout.x(c) - layout.x(geometry.frozenColumns())) * zoom).toDouble(),
            ((layout.y(r) - layout.y(geometry.frozenRows())) * zoom).toDouble())
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(w, h, oldW, oldH)
        val at = pending
        pending = null
        if (at != null) startAt(at.first, at.second) else motion.moveTo(x, y)
        // The keyboard came up: keep the match in view.
        if (h < oldH) selected?.let { motion.reveal(it.first, it.second) }
    }

    fun setZoom(next: Float) = motion.setButtonZoom(next)

    /** Mark a cell and bring it into view, between frozen panes and edge. */
    fun show(row: Int, column: Int) {
        selected = row to column
        if (width == 0) pending = row to column else motion.reveal(row, column)
        invalidate()
    }

    fun setQuery(next: String) {
        if (next == painter.query) return
        if (next.isEmpty()) selected = null
        painter.setHighlight(next)
        invalidate()
    }

    internal fun select(cell: Pair<Int, Int>?) { selected = cell; invalidate() }
    internal fun value(row: Int, column: Int) = sheet.rows.getOrNull(row)?.getOrNull(column) ?: ""
    internal fun open(cell: Pair<Int, Int>) {
        select(cell)
        onOpen(cell.first, cell.second)
    }
    internal fun showThumb() { thumb.show() }
    fun release() { motion.stop(); thumb.release() }

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        painter.draw(c)
        thumb.draw(c)
    }

    override fun computeScroll() = motion.computeScroll()

    @SuppressLint("ClickableViewAccessibility") // cells are nodes below
    override fun onTouchEvent(event: MotionEvent) = thumb.onTouch(event) || input.touch(event)

    override fun onGenericMotionEvent(e: MotionEvent) =
        input.onGenericMotionEvent(e) || super.onGenericMotionEvent(e)

    override fun onKeyDown(code: Int, event: KeyEvent) =
        input.onKeyDown(code, event) || super.onKeyDown(code, event)

    override val view: View get() = this
    override fun isLong() = geometry.maxY() > height * LONG_SCREENS
    override fun progress() = geometry.maxY().let { if (it <= 0) 0f else (y / it).toFloat() }
    override fun scrollToProgress(progress: Float) { motion.stop(); motion.moveTo(x, progress * geometry.maxY()) }
    override fun thumbLabel() = (geometry.shownRows().first + 1).toString()

    // ---- assistive tech: every filled cell on screen is a node ----

    private val nodes = SheetNodes(this, object : SheetNodes.Cells {
        override val rows get() = layout.rows
        override val columns get() = layout.columns
        override fun shown(): List<Pair<Int, Int>> {
            val columns = (0 until geometry.frozenColumns()) + geometry.shownColumns()
            return ((0 until geometry.frozenRows()) + geometry.shownRows()).flatMap { r -> columns.map { r to it } }
                .filter { (r, c) -> value(r, c).isNotBlank() }
        }
        override fun label(row: Int, column: Int) =
            SheetLook.letters(column) + (row + 1) + ", " + value(row, column)
        override fun bounds(row: Int, column: Int, out: RectF) = geometry.cellBox(row, column, out)
        override fun at(x: Float, y: Float) = geometry.cellAt(x, y)
            ?.takeIf { value(it.first, it.second).isNotBlank() }
        override fun open(row: Int, column: Int) = this@SheetView.open(row to column)
        override fun reveal(row: Int, column: Int) = motion.reveal(row, column)
        override fun canScroll(direction: Int) = if (direction > 0) y < geometry.maxY() - 1 else y > 1
        override fun scroll(direction: Int) {
            motion.stop(); motion.moveTo(x, y + direction * (height - geometry.headH) * PAGE_STEP)
        }
    })

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = nodes
    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        nodes.onHover(event) || super.dispatchHoverEvent(event)
    override fun canScrollVertically(direction: Int) = if (direction > 0) y < geometry.maxY() - 1 else y > 1
    override fun canScrollHorizontally(direction: Int): Boolean {
        val forward = (direction > 0) != rtl
        return if (forward) x < geometry.maxX() - 1 else x > 1
    }

    companion object {
        const val MIN_ZOOM = 0.5f
        const val MAX_ZOOM = 3f
        private const val LONG_SCREENS = 3
        private const val PAGE_STEP = 0.85f
    }
}
