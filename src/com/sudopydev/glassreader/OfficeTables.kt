package com.sudopydev.glassreader

import android.content.Context
import android.graphics.Paint
import android.text.SpannableString
import android.text.Spannable
import android.text.style.BackgroundColorSpan
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/** [text] with every occurrence of [query] marked. */
fun MainActivity.highlighted(text: CharSequence, query: String): CharSequence {
    if (query.isEmpty()) return text
    val found = FindEngine.findAll(text.toString(), query)
    if (found.isEmpty()) return text
    return SpannableString(text).apply {
        for (at in found) setSpan(BackgroundColorSpan(withAlpha(pal.selection, 170)),
            at, at + query.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** Column widths in px at zoom 1: fit the longest line, within limits. */
fun MainActivity.columnWidths(rows: List<List<String>>, columns: Int): IntArray {
    val paint = Paint().apply {
        typeface = cachedTypeface(mono = false, bold = true) // header row
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
            Tokens.Type.smallPlus, resources.displayMetrics)
    }
    val pad = 2 * dp(Tokens.Space.lg) + dp(Tokens.Space.xs)
    return OfficeLogic.longestPerColumn(rows, columns).map { line ->
        (paint.measureText(line.take(200)).toInt() + pad).coerceIn(
            dp(Tokens.Size.sheetTabMinWidth), dp(Tokens.Size.cellMaxWidth))
    }.toIntArray()
}

fun MainActivity.tableCell(zoom: Float): TextView =
    tv("", Tokens.Type.smallPlus * zoom, pal.text).apply {
        setPadding(dp(Tokens.Space.lg), dp(Tokens.Space.md), dp(Tokens.Space.lg), dp(Tokens.Space.md))
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
    }

/** One direction for the whole table: flipping single rows would put
 *  their cells under the wrong column. */
fun tableDirection(rows: List<List<String>>): Int =
    if (ContentDirection.isRtl(rows.take(20).joinToString(" ") { it.joinToString(" ") },
            Strings.hebrew)) View.LAYOUT_DIRECTION_RTL
    else View.LAYOUT_DIRECTION_LTR

/** Rows [range] of a table as plain views, columns aligned. For tables
 *  inside flowing text; whole sheets use [SheetView].
 *  [onCell] gets every cell in order, blank ones included. */
fun MainActivity.inlineTable(rows: List<List<String>>, range: IntRange,
                             widths: IntArray, zoom: Float,
                             onCell: (cell: TextView, value: String, column: Int) -> Unit): LinearLayout {
    val direction = tableDirection(rows)
    val grid = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; layoutDirection = direction
    }
    for (r in range) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false; layoutDirection = direction
        }
        for (c in widths.indices) {
            val value = rows[r].getOrElse(c) { "" }
            val cell = tableCell(zoom).apply {
                typeface = cachedTypeface(mono = false, bold = r == 0)
                text = value
                if (value.isNotBlank()) setTextIsSelectable(true)
            }
            row.addView(cell, LinearLayout.LayoutParams((widths[c] * zoom).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT))
            onCell(cell, value, c)
        }
        grid.addView(row)
        grid.addView(View(this).apply { setBackgroundColor(pal.divider) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Tokens.Space.hairline)))
    }
    return grid
}

/** Keeps the pieces of one table at the same sideways position. */
class TableScroll {
    var x: Int? = null
    val pieces = ArrayList<TablePiece>()
}

class TablePiece(context: Context, private val group: TableScroll) :
    HorizontalScrollView(context) {
    private var settled = false
    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        group.pieces.add(this)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (!settled) { settled = true; group.x?.let { scrollTo(it, 0) } }
    }
    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        // Before the first layout is done this is only RTL moving to its
        // own start, not the reader scrolling.
        if (!settled || group.x == l) return
        group.x = l
        for (piece in group.pieces) if (piece !== this) piece.scrollTo(l, 0)
    }
}

/** Full value of a cell, with Copy (drawn text can't be selected). */
fun MainActivity.showCell(name: String, value: String) =
    showDialog(Strings["cell"] + " \u2066$name\u2069", value, Strings["copy"], {
        val clipboard = getSystemService(android.content.ClipboardManager::class.java)
        try {
            clipboard?.setPrimaryClip(
                android.content.ClipData.newPlainText(Strings["cell"], value))
            // Android 13+ shows its own confirmation.
            if (android.os.Build.VERSION.SDK_INT < 33) toast(Strings["copied"])
        } catch (e: Exception) { toast(Strings["tooLarge"]) }
    })
