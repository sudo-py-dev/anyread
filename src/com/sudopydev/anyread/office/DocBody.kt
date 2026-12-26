package com.sudopydev.anyread

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.TextView

/** Word, presentation, RTF and legacy text: one scrolling column whose
 *  pieces are created as the reader gets near them. */
internal class DocBody(private val act: MainActivity, private val doc: Office.Doc,
                      private var zoom: Float, startPiece: Int) : OfficeBody {
    private val pieces = OfficeLogic.pieces(doc.blocks)
    private val pieceViews = ArrayList<View>()
    private val itemViews = ArrayList<List<TextView>>()
    private val zoomables = ArrayList<(Float) -> Unit>()
    private val renderer = OfficePieceRenderer(act, zoomables)
    private var query = ""
    private var renderGeneration = 0
    private val column = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(act.pageMargin(), act.dp(Tokens.Space.md), act.pageMargin(), act.dp(Tokens.Space.section))
    }
    private val scroll = act.scrollable(act.readingColumn(column))
    override val view: View get() = scroll

    init {
        doc.note?.let { column.addView(act.officeNote(it), wide()) }
        appendBatch()
        // Every added batch lays out, which asks again until the content
        // reaches a couple of screens past the viewport.
        column.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> column.post { fillAhead() } }
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> fillAhead() }
        if (startPiece > 0) reach(startPiece) { scroll.scrollTo(0, topOf(pieceViews[it])) }
    }

    private fun wide() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun fillAhead() {
        if (pieceViews.size < pieces.size && scroll.height > 0 &&
            column.height < scroll.scrollY + 3 * scroll.height) appendBatch()
    }

    private fun appendBatch() {
        val end = minOf(pieceViews.size + LoadPolicy.OFFICE_BATCH, pieces.size)
        while (pieceViews.size < end) {
            val items = ArrayList<TextView>()
            renderer.zoom = zoom
            renderer.query = query
            val view = renderer.render(pieces[pieceViews.size], items)
            itemViews.add(items); pieceViews.add(view)
            column.addView(view, wide())
        }
        if (end == pieces.size && doc.truncated &&
            column.findViewWithTag<View>(TRUNCATED) == null)
            column.addView(act.officeNote(Strings["docTruncated"], "file")
                .apply { tag = TRUNCATED }, wide())
    }

    /** Runs [then] once piece [index] exists and is laid out. Adds one
     *  batch per frame, so a far jump never freezes the screen. */
    private fun reach(index: Int, then: (Int) -> Unit) {
        val gen = ++renderGeneration
        val target = index.coerceIn(0, maxOf(pieces.size - 1, 0))
        fun step() {
            if (gen != renderGeneration || pieces.isEmpty()) return
            if (pieceViews.size > target) { afterLayout { then(target) }; return }
            appendBatch()
            scroll.postOnAnimation { step() }
        }
        step()
    }

    private fun afterLayout(action: () -> Unit) {
        if (!column.isLayoutRequested && column.height > 0) { action(); return }
        val observer = column.viewTreeObserver
        observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                column.viewTreeObserver.removeOnPreDrawListener(this)
                action()
                return true
            }
        })
        column.invalidate()
    }

    private fun topOf(target: View): Int = target.topInside(scroll.getChildAt(0))

    private fun firstVisible(): Int = pieceViews.indexOfFirst {
        topOf(it) + it.height > scroll.scrollY }.coerceAtLeast(0)

    /** Resize in place and keep the line being read where it was. */
    override fun setZoom(zoom: Float) {
        val anchor = firstVisible()
        val view = pieceViews.getOrNull(anchor)
        val into = if (view == null || view.height == 0) 0f
            else (scroll.scrollY - topOf(view)).toFloat() / view.height
        this.zoom = zoom
        zoomables.forEach { it(zoom) }
        if (view != null) afterLayout {
            scroll.scrollTo(0, maxOf(0, topOf(view) + (into * view.height).toInt()))
        }
    }

    override fun texts() = pieces.asSequence().map { OfficeLogic.texts(it) }

    override fun mark(query: String) {
        this.query = query
        for (items in itemViews) for (item in items) {
            val next = act.highlighted(item.tag as CharSequence, query)
            // Untouched views keep the reader's text selection.
            if (next !== item.tag || item.text.toString() != next.toString() ||
                hasMark(item)) item.text = next
        }
    }

    private fun hasMark(view: TextView): Boolean = (view.text as? android.text.Spanned)
        ?.getSpans(0, view.length(), android.text.style.BackgroundColorSpan::class.java)
        ?.isNotEmpty() == true

    override fun showHit(hit: OfficeLogic.Hit) = reach(hit.piece) {
        val target = itemViews[it].getOrNull(hit.item) ?: pieceViews[it]
        val y = maxOf(0, topOf(target) - scroll.height / 4)
        // Far jumps are instant: animating past pages of text is a blur.
        if (kotlin.math.abs(y - scroll.scrollY) > 2 * scroll.height) scroll.scrollTo(0, y)
        else scroll.smoothScrollTo(0, y)
        // Sideways too, when the hit is a table cell off screen.
        (pieceViews[it] as? TablePiece)?.let { table ->
            table.scrollTo(maxOf(0, target.left - table.width / 3), 0)
        }
    }

    override fun save(state: Bundle) { state.putInt("pos", firstVisible()) }
    override fun stop() { renderGeneration++ }

    private companion object { const val TRUNCATED = "truncated" }
}
