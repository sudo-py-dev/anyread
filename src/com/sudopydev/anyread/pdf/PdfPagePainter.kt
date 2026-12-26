package com.sudopydev.anyread

import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/** Draws cached page bitmaps, detail tiles, search markers, and failure messages. */
internal class PdfPagePainter(private val act: MainActivity, private val host: PdfPagesView,
                              private val layout: PdfLayout) {
    private val queue get() = host.queue
    private val x get() = host.x
    private val y get() = host.y
    private val zoom get() = host.zoom
    private val width get() = host.width

    fun setInverted(value: Boolean) {
        paper.colorFilter = if (value) INVERT else null
        bitmaps.colorFilter = paper.colorFilter
        note.colorFilter = paper.colorFilter
    }

    private fun perPoint(p: Int) = layout.width(p) * zoom / layout.pointsW(p)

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
            act.resources.displayMetrics)
    }
    private val mark = Paint()
    private val markLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Tokens.markLine; style = Paint.Style.STROKE
        strokeWidth = act.dpF(Tokens.Space.hairline)
    }
    private val box = RectF()
    private val part = RectF()

    fun draw(c: Canvas) {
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

    private companion object {
        val INVERT = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f)))
    }
}
