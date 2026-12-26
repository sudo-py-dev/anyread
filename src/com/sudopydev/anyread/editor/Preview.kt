package com.sudopydev.anyread

import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.method.LinkMovementMethod
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

// ---------------- Markdown preview (native, read-only) ----------------

class MdPreview(private val act: MainActivity) {
    val scroll: ScrollView
    private val col: LinearLayout
    private val textViews = ArrayList<TextView>()
    private val matches: MarkdownPreviewFind

    init {
        col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.pageMargin(), act.dp(Tokens.Space.md), act.pageMargin(), act.dp(Tokens.Space.section))
        }
        // Host (previewHost) already pads below segmented + above
        // pill; viewport clip here is just a small gap.
        scroll = act.scrollable(act.readingColumn(col),
            topPad = act.dp(Tokens.Space.md), bottomPad = act.dp(Tokens.Space.md))
        matches = MarkdownPreviewFind(act, scroll, textViews)
    }

    private fun addText(text: CharSequence, size: Float, color: Int, bold: Boolean = false,
                        topPad: Float = 6f, mono: Boolean = false,
                        indentDp: Float = 0f): TextView {
        val v = act.tv("", size, color, bold, mono).apply {
            this.text = text
            // Content paragraph owns its side; list indent is at its start.
            layoutDirection = if (ContentDirection.isRtl(text, Strings.hebrew))
                View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPaddingRelative(act.dp(indentDp), act.dp(topPad), 0, act.dp(Tokens.Space.xxs))
            setLineSpacing(act.dpF(Tokens.Space.fine), 1.12f)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setTextIsSelectable(true)
            highlightColor = act.pal.selection
            movementMethod = LinkMovementMethod.getInstance()
        }
        textViews.add(v)
        col.addView(v, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return v
    }

    /** Blocks are parsed OFF the UI thread by the caller (capped
     *  input); this only builds views, block count capped too. */
    fun renderBlocks(blocks: List<Markdown.Block>, zoom: Float,
                     truncated: Boolean = false) {
        var cutTable = false
        col.removeAllViews(); textViews.clear(); matches.reset()
        val base = act.fontSizeSp
        for (block in blocks.take(PreviewPolicy.MAX_BLOCKS)) {
            when (block) {
                is Markdown.Block.Heading -> {
                    val size = when (block.level) {
                        1 -> 27f; 2 -> 22f; 3 -> 19f; 4 -> 17f; else -> 15.5f
                    }
                    addText(act.runsText(block.runs), size * zoom, act.pal.text, bold = true,
                        topPad = if (block.level <= 2) 22f else 14f)
                }
                is Markdown.Block.Para ->
                    addText(act.runsText(block.runs), (base + 1f) * zoom, act.pal.text, topPad = 8f)
                is Markdown.Block.Quote -> {
                    val row = LinearLayout(act).apply {
                        orientation = LinearLayout.HORIZONTAL
                        // Quote bar on the content-start side, not UI side.
                        layoutDirection = if (ContentDirection.isRtl(
                                block.runs.joinToString("") { it.text }, Strings.hebrew))
                            View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                    }
                    row.addView(View(act).apply { setBackgroundColor(act.pal.text3) },
                        LinearLayout.LayoutParams(act.dp(Tokens.Space.micro), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                            topMargin = act.dp(Tokens.Space.lg); bottomMargin = act.dp(Tokens.Space.xs); marginEnd = act.dp(Tokens.Space.xxl)
                        })
                    val q = act.tv("", (base + 1f) * zoom, act.pal.text2).apply {
                        text = act.runsText(block.runs)
                        setPadding(0, act.dp(Tokens.Space.md), 0, act.dp(Tokens.Space.xxs))
                        setLineSpacing(act.dpF(Tokens.Space.fine), 1.12f)
                        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                        setTextIsSelectable(true)
                        movementMethod = LinkMovementMethod.getInstance()
                    }
                    textViews.add(q)
                    row.addView(q, LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    col.addView(row, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                is Markdown.Block.CodeBlock -> {
                    val code = act.tv("", (base - 1f) * zoom, act.pal.text, mono = true).apply {
                        text = block.text
                        setPadding(act.dp(Tokens.Space.xxxl), act.dp(Tokens.Space.xxl), act.dp(Tokens.Space.xxxl), act.dp(Tokens.Space.xxl))
                        setLineSpacing(act.dpF(Tokens.Space.xs), 1.05f)
                        background = GradientDrawable().apply {
                            cornerRadius = act.dpF(Tokens.Radius.chip); setColor(act.pal.surface)
                        }
                        setTextIsSelectable(true)
                        textDirection = View.TEXT_DIRECTION_LTR
                    }
                    textViews.add(code)
                    val hs = HorizontalScrollView(act).apply {
                        isHorizontalScrollBarEnabled = false
                        overScrollMode = View.OVER_SCROLL_NEVER
                        addView(code)
                    }
                    col.addView(hs, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = act.dp(Tokens.Space.xl); bottomMargin = act.dp(Tokens.Space.sm)
                    })
                }
                is Markdown.Block.ListBlock -> {
                    block.items.forEachIndexed { idx, item ->
                        val marker = when {
                            item.checked == true -> "☑  "
                            item.checked == false -> "☐  "
                            block.ordered -> "${idx + 1}.  "
                            else -> "•  "
                        }
                        val full = SpannableStringBuilder(marker).append(act.runsText(item.runs))
                        addText(full, (base + 1f) * zoom, act.pal.text, topPad = 5f,
                            indentDp = 8f + item.depth * 20f)
                    }
                }
                is Markdown.Block.Table -> {
                    val rows = block.rows.map { row ->
                        row.map { cell -> cell.joinToString("") { it.text } }
                    }
                    val columns = OfficeLogic.columnCount(rows)
                    val shown = minOf(rows.size, OfficeLogic.INLINE_CELLS / maxOf(columns, 1))
                    if (shown < rows.size) cutTable = true
                    val table = act.inlineTable(rows, 0 until shown,
                        act.columnWidths(rows, columns), zoom) { cell, _, _ -> textViews.add(cell) }
                    val grid = TablePiece(act, TableScroll()).apply {
                        layoutDirection = table.layoutDirection
                        addView(table)
                    }
                    col.addView(grid, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = act.dp(Tokens.Space.xl); bottomMargin = act.dp(Tokens.Space.md)
                    })
                }
                Markdown.Block.Hr -> col.addView(
                    View(act).apply { setBackgroundColor(act.pal.divider) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, act.dp(Tokens.Space.hairline)).apply {
                        topMargin = act.dp(Tokens.Space.huge); bottomMargin = act.dp(Tokens.Space.lg)
                    })
            }
        }
        if (col.childCount == 0) {
            addText(Strings["noResults"], 15f * zoom, act.pal.text2,
                topPad = 30f)
        }
        if (truncated || cutTable || blocks.size > PreviewPolicy.MAX_BLOCKS) {
            addText(Strings["previewTruncated"], 13f * zoom, act.pal.text2,
                topPad = 18f)
        }
        // Space above a block sets it off from the one before; the first
        // starts right under the switch, as the plain text does.
        col.getChildAt(0)?.let { it.setPaddingRelative(it.paddingStart,
            minOf(it.paddingTop, act.dp(Tokens.Space.xs)), it.paddingEnd, it.paddingBottom) }
    }

    fun search(query: String, jumpNext: Boolean = false): Int = matches.search(query, jumpNext)

    fun nextHit() = matches.nextHit()

    fun prevHit() = matches.prevHit()
}
