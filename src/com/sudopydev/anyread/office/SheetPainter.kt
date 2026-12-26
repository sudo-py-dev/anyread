package com.sudopydev.anyread

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.StaticLayout
import android.util.LruCache

/** Draws visible cells, including clipped frozen panes and the selection. */
internal class SheetPainter(private val act: MainActivity, private val host: SheetView,
                            private val sheet: Office.Sheet, private val layout: SheetLayout,
                            private val texts: SheetText, private val geometry: SheetGeometry) {
    private val pal = act.pal
    private val look = sheet.look
    var query = ""
        private set
    fun setHighlight(next: String) { query = next; cached.evictAll() }
    private val width get() = geometry.width
    private val height get() = geometry.height
    private val zoom get() = geometry.zoom
    private val rtl get() = geometry.rtl
    private val headH get() = geometry.headH
    private val headW get() = geometry.headW
    private val headText get() = geometry.headText
    private val selected get() = host.selected
    private fun value(row: Int, column: Int) = host.value(row, column)
    private fun side(start: Float, width: Float) = geometry.side(start, width)
    private fun areaBox(top: Int, left: Int, bottom: Int, right: Int, out: RectF) =
        geometry.areaBox(top, left, bottom, right, out)
    private fun cellBox(row: Int, column: Int, out: RectF) = geometry.cellBox(row, column, out)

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

    fun draw(c: Canvas) {
        if (width == 0) return
        val fr = geometry.frozenRows(); val fc = geometry.frozenColumns()
        val rows = geometry.shownRows(); val columns = geometry.shownColumns()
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

    private companion object { const val CACHED_CELLS = 2_000 }
}
