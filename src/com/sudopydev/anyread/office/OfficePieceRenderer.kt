package com.sudopydev.anyread

import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/** Creates one document piece and records the views that respond to zoom. */
internal class OfficePieceRenderer(private val act: MainActivity,
                                   private val zoomables: MutableList<(Float) -> Unit>) {
    private val pal = act.pal
    private val tables = HashMap<Office.Table, Pair<IntArray, TableScroll>>()
    var zoom = 1f
    var query = ""

    private fun wide() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun text(source: CharSequence, size: Float, bold: Boolean = false,
                     topPad: Float, items: MutableList<TextView>): TextView =
        act.tv("", size * zoom, pal.text, bold).apply {
            tag = source // unmarked original for search highlighting
            text = act.highlighted(source, query)
            layoutDirection = if (ContentDirection.isRtl(source, Strings.hebrew))
                View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(0, act.dp(topPad), 0, act.dp(Tokens.Space.xxs))
            setLineSpacing(act.dpF(Tokens.Space.xs), 1.08f)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setTextIsSelectable(true)
            highlightColor = pal.selection
            zoomables.add { setTextSize(TypedValue.COMPLEX_UNIT_SP, size * it) }
            items.add(this)
        }

    private fun styled(runs: List<Office.Run>, prefix: String = ""): CharSequence {
        val out = SpannableStringBuilder(prefix)
        for (run in runs) {
            val start = out.length
            out.append(run.text)
            val style = when {
                run.bold && run.italic -> Typeface.BOLD_ITALIC
                run.bold -> Typeface.BOLD
                run.italic -> Typeface.ITALIC
                else -> continue
            }
            out.setSpan(StyleSpan(style), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    fun render(piece: OfficeLogic.Piece, items: MutableList<TextView>): View =
        when (val block = piece.block) {
            is Office.Heading -> text(styled(block.runs), when (block.level) {
                1 -> Tokens.Type.docH1; 2 -> Tokens.Type.docH2
                3 -> Tokens.Type.docH3; else -> Tokens.Type.labelPlus
            }, bold = true, topPad = if (block.level <= 2) Tokens.Space.huge
                else Tokens.Space.xl, items = items).apply { a11yHeading() }
            is Office.Para -> text(styled(block.runs, if (block.bullet) "•  " else ""),
                Tokens.Type.bodyPlus, topPad = Tokens.Space.md, items = items)
            is Office.Slide -> slide(block, items)
            is Office.Table -> table(block, piece, items)
            is Office.Sheet -> View(act) // sheets have their own body
        }

    private fun slide(slide: Office.Slide, items: MutableList<TextView>) =
        LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, act.dp(Tokens.Space.huge), 0, 0)
            addView(act.tv("${Strings["slide"]} ${slide.index}", Tokens.Type.caption, pal.text2, bold = true).apply {
                letterSpacing = 0.08f
                a11yHeading()
            })
            if (slide.title.isNotBlank()) addView(text(slide.title, Tokens.Type.headline,
                bold = true, topPad = Tokens.Space.md, items = items), wide())
            for (line in slide.lines) addView(text(line, Tokens.Type.bodyPlus,
                topPad = Tokens.Space.fine, items = items), wide())
            addView(View(act).apply { setBackgroundColor(pal.divider) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, act.dp(Tokens.Space.hairline)).apply {
                    topMargin = act.dp(Tokens.Space.xxxl)
                })
        }

    private fun table(table: Office.Table, piece: OfficeLogic.Piece,
                      items: MutableList<TextView>): View {
        val columns = OfficeLogic.columnCount(table.rows)
        val (widths, group) = tables.getOrPut(table) {
            act.columnWidths(table.rows, columns) to TableScroll()
        }
        val grid = act.inlineTable(table.rows, piece.from until piece.to,
            widths, zoom) { cell, value, c ->
            cell.tag = value
            if (query.isNotEmpty()) cell.text = act.highlighted(value, query)
            zoomables.add {
                cell.setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.Type.smallPlus * it)
                cell.layoutParams.width = (widths[c] * it).toInt()
                cell.requestLayout()
            }
            items.add(cell)
        }
        if (piece.to == table.rows.size && table.truncated)
            grid.addView(act.officeNote(Strings["tableTruncated"]
                .format(OfficeCaps.MAX_ROWS, OfficeCaps.MAX_COLS), "file"))
        return TablePiece(act, group).apply {
            layoutDirection = grid.layoutDirection
            setPadding(0, if (piece.from == 0) act.dp(Tokens.Space.xl) else 0, 0,
                if (piece.to == table.rows.size) act.dp(Tokens.Space.md) else 0)
            addView(grid)
        }
    }
}
