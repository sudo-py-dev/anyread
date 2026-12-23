package com.sudopydev.glassreader

import android.content.Context
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.text.SpannableString
import android.text.Spannable
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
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
 *  inside flowing text; whole sheets use the recycled [SheetGrid].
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

/** A sheet as a recycled list: only rows on screen have views, so a
 *  2,000 x 64 sheet opens as fast as a small one. */
class SheetGrid(private val act: MainActivity, private val sheet: Office.Sheet,
                private var zoom: Float) : BaseAdapter() {
    private val columns = OfficeLogic.columnCount(sheet.rows)
    private val baseWidths = act.columnWidths(sheet.rows, columns)
    private val direction = tableDirection(sheet.rows)
    private var query = ""
    private val scroll = HorizontalScrollView(act).apply {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_NEVER
        layoutDirection = direction
    }
    val list = ListView(act).apply {
        divider = ColorDrawable(act.pal.divider)
        dividerHeight = act.dp(Tokens.Space.hairline)
        selector = ColorDrawable(Tokens.transparent)
        cacheColorHint = Tokens.transparent
        overScrollMode = View.OVER_SCROLL_NEVER
        isFastScrollEnabled = sheet.rows.size > LoadPolicy.TABLE_BATCH
        layoutDirection = direction
    }
    val view: View get() = scroll

    init {
        list.adapter = this
        scroll.addView(list, ViewGroup.LayoutParams(totalWidth(),
            ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun width(column: Int) = (baseWidths[column] * zoom).toInt()
    private fun totalWidth() = (0 until columns).sumOf { width(it) }

    override fun getCount() = sheet.rows.size
    override fun getItem(position: Int) = sheet.rows[position]
    override fun getItemId(position: Int) = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row = convertView as? LinearLayout ?: LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            layoutDirection = direction
            repeat(columns) { c ->
                addView(act.tableCell(zoom).apply {
                    maxLines = MAX_CELL_LINES; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(width(c),
                    ViewGroup.LayoutParams.MATCH_PARENT))
            }
        }
        val data = sheet.rows[position]
        for (c in 0 until columns) {
            val cell = row.getChildAt(c) as TextView
            val value = data.getOrElse(c) { "" }
            cell.text = act.highlighted(value, query)
            cell.typeface = act.cachedTypeface(mono = false, bold = position == 0)
            cell.setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.Type.smallPlus * zoom)
            if (cell.layoutParams.width != width(c)) {
                cell.layoutParams.width = width(c); cell.requestLayout()
            }
            if (value.isBlank()) {
                cell.setOnClickListener(null); cell.isClickable = false
            } else cell.setOnClickListener { act.showCell(value) }
        }
        return row
    }

    fun setZoom(next: Float) {
        zoom = next
        list.layoutParams = list.layoutParams.apply { width = totalWidth() }
        notifyDataSetChanged() // keeps the first visible row
    }

    fun setQuery(next: String) { query = next; notifyDataSetChanged() }

    fun showCell(row: Int, column: Int) {
        list.setSelectionFromTop(row, list.height / 3)
        val before = (0 until column).sumOf { width(it) }
        val left = if (direction == View.LAYOUT_DIRECTION_RTL)
            list.layoutParams.width - before - width(column) else before
        scroll.scrollTo(maxOf(0, left - scroll.width / 3), 0)
    }

    private companion object { const val MAX_CELL_LINES = 6 }
}

/** Full value of a cell, with Copy (recycled rows can't be selected). */
private fun MainActivity.showCell(value: String) =
    showDialog(Strings["cell"], value, Strings["copy"], {
        val clipboard = getSystemService(android.content.ClipboardManager::class.java)
        try {
            clipboard?.setPrimaryClip(
                android.content.ClipData.newPlainText(Strings["cell"], value))
            // Android 13+ shows its own confirmation.
            if (android.os.Build.VERSION.SDK_INT < 33) toast(Strings["copied"])
        } catch (e: Exception) { toast(Strings["tooLarge"]) }
    })
