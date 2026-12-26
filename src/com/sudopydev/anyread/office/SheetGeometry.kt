package com.sudopydev.anyread

import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.util.TypedValue
import android.view.View

/** Viewport coordinates shared by drawing, hit-testing, and motion. */
internal class SheetGeometry(act: MainActivity, private val host: View, private val layout: SheetLayout,
                             private val look: SheetLook, val rtl: Boolean, startZoom: Float) {
    var x = 0.0
    var y = 0.0
    var zoom = startZoom
    val width get() = host.width
    val height get() = host.height

    val headH = act.dpF(Tokens.Size.sheetHeadHeight)
    val headText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = act.pal.text2; textAlign = Paint.Align.CENTER
        typeface = act.cachedTypeface(mono = false, bold = false)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
            Tokens.Type.caption, act.resources.displayMetrics)
            .coerceAtMost(headH * HEAD_TEXT_MOST)
    }
    val headW = headText.measureText("0".repeat(layout.rows.toString().length)) +
        2 * act.dpF(Tokens.Space.md)

    /** Panes that would leave little room to scroll in are let go. */
    fun frozenColumns(): Int = look.frozenColumns.coerceAtMost(layout.columns - 1)
        .takeIf { it > 0 && layout.x(it) * zoom < (width - headW) * FROZEN_MOST } ?: 0
    fun frozenRows(): Int = look.frozenRows.coerceAtMost(layout.rows - 1)
        .takeIf { it > 0 && layout.y(it) * zoom < (height - headH) * FROZEN_MOST } ?: 0

    fun maxX() = maxOf(0.0, layout.totalWidth.toDouble() * zoom - (width - headW))
    fun maxY() = maxOf(0.0, layout.totalHeight.toDouble() * zoom - (height - headH))

    /** Left edge on screen of something at [at] (scaled), [w] wide. */
    fun side(at: Float, w: Float) = if (rtl) width - headW - at - w else headW + at

    fun cellBox(row: Int, column: Int, out: RectF): RectF {
        val m = layout.merge(row, column)
        return areaBox(m?.top ?: row, m?.left ?: column, m?.bottom ?: row, m?.right ?: column, out)
    }

    fun areaBox(top: Int, left: Int, bottom: Int, right: Int, out: RectF): RectF {
        val w = layout.width(left, right) * zoom
        val sx = if (left < frozenColumns()) 0.0 else x
        val sy = if (top < frozenRows()) 0.0 else y
        val l = side((layout.x(left) * zoom - sx).toFloat(), w)
        val t = headH + (layout.y(top) * zoom - sy).toFloat()
        out.set(l, t, l + w, t + layout.height(top, bottom) * zoom)
        return out
    }

    fun cellAt(px: Float, py: Float): Pair<Int, Int>? {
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

    /** Columns and rows of the part that scrolls, as far as on screen. */
    fun shownColumns(): IntRange {
        val from = frozenColumns()
        val first = layout.columnAt(((x + layout.x(from) * zoom) / zoom).toFloat())
        return maxOf(from, first)..layout.columnAt(((x + width - headW) / zoom).toFloat())
    }
    fun shownRows(): IntRange {
        val from = frozenRows()
        val first = layout.rowAt(((y + layout.y(from) * zoom) / zoom).toFloat())
        return maxOf(from, first)..layout.rowAt(((y + height - headH) / zoom).toFloat())
    }

    private companion object {
        const val FROZEN_MOST = 0.6f
        const val HEAD_TEXT_MOST = 0.62f
    }
}
