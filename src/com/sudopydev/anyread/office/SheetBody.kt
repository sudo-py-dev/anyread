package com.sudopydev.anyread

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Spreadsheets: the sheets to choose from on top, one grid below. */
internal class SheetBody(private val act: MainActivity, private val doc: Office.Doc,
                        private val sheets: List<Office.Sheet>, private var zoom: Float,
                        saved: Bundle?, private val onZoom: (Float) -> Unit,
                        private val onSheetChanged: () -> Unit) : OfficeBody {
    private var index = (saved?.getInt("sheet") ?: 0).coerceIn(0, sheets.size - 1)
    private var grid: SheetView? = null
    private var query = ""
    private val cellTexts = SheetText(act)
    private val layouts = arrayOfNulls<SheetLayout>(sheets.size)
    /** Where each sheet was left: going back to one returns there. */
    private val places = HashMap<Int, Pair<Int, Int>>()
    private var generation = 0
    private val host = FrameLayout(act)
    override val view = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, act.topInset(), 0, act.bottomInset())
    }

    init {
        saved?.let { places[index] = it.getInt("pos") to it.getInt("column") }
        if (sheets.size > 1) view.addView(act.segmentedStrip(
            Segmented(act, sheets.map { it.name }, index) { pick ->
                leave(); index = pick; show(); onSheetChanged()
            }), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = act.dp(Tokens.Space.md)
        })
        doc.note?.let { view.addView(margined(act.officeNote(it))) }
        view.addView(host, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        show()
    }

    private fun margined(note: View) = note.apply {
        setPadding(act.pageMargin(), paddingTop, act.pageMargin(), paddingBottom)
    }

    private fun leave() { grid?.let { places[index] = it.firstRow() to it.firstColumn() } }

    private fun show() {
        val gen = ++generation
        val at = index
        val sheet = sheets[at]
        if (OfficeLogic.columnCount(sheet.rows) == 0) {
            place(null, act.tv(Strings["emptySheet"], Tokens.Type.body, act.pal.text2,
                gravity = Gravity.CENTER))
            return
        }
        layouts[at]?.let { build(sheet, it); return }
        // Until it is measured the sheet before stays on screen.
        act.io.execute {
            val layout = cellTexts.measure(sheet)
            act.ui.post {
                if (gen != generation) return@post
                layouts[at] = layout
                build(sheet, layout)
            }
        }
    }

    private fun build(sheet: Office.Sheet, layout: SheetLayout) {
        val next = SheetView(act, sheet, layout, cellTexts, zoom)
        next.onZoom = { zoom = it; onZoom(it) }
        next.onOpen = { row, column ->
            act.showCell(SheetLook.letters(column) + (row + 1), sheet.rows[row][column])
        }
        places[index]?.let { (row, column) -> next.startAt(row, column) }
        next.setQuery(query)
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        if (sheet.truncated) col.addView(margined(act.officeNote(Strings["tableTruncated"]
            .format(OfficeCaps.MAX_ROWS, OfficeCaps.MAX_COLS), "file")))
        col.addView(next, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        place(next, col)
        waitingHit?.let { waitingHit = null; next.show(it.piece, it.item) }
    }

    private fun place(next: SheetView?, content: View) {
        val first = host.childCount == 0
        grid?.release()
        grid = next
        host.removeAllViews()
        host.addView(content, act.matchParent())
        if (!first) act.fadeIn(content)
    }

    /** A match found before its sheet was on screen. */
    private var waitingHit: OfficeLogic.Hit? = null

    override fun setZoom(zoom: Float) { this.zoom = zoom; grid?.setZoom(zoom) ?: onZoom(zoom) }
    override val zoomGoal: Float? get() = grid?.zoomGoal
    override fun texts(): Sequence<List<String>> = sheets[index].rows.asSequence()
    override fun mark(query: String) {
        this.query = query; waitingHit = null
        grid?.setQuery(query)
    }
    override fun showHit(hit: OfficeLogic.Hit) {
        if (layouts[index] == null) waitingHit = hit else grid?.show(hit.piece, hit.item)
    }
    override fun save(state: Bundle) {
        leave()
        state.putInt("sheet", index)
        state.putInt("pos", places[index]?.first ?: 0)
        state.putInt("column", places[index]?.second ?: 0)
    }
    override fun stop() { generation++; grid?.release() }
}
