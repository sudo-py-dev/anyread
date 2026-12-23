package com.sudopydev.glassreader

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

fun MainActivity.showOffice(uri: Uri, name: String, result: Detect.Result, bytes: ByteArray) {
    val gen = openGeneration
    setScreen("loading", loadingView(name),
        makeTopBar(name, "${result.kind.label} · ${Strings["readOnly"]}", { cancelOpen(gen) }, emptyList()),
        null)
    onBackAction = { cancelOpen(gen); true }
    io.execute {
        try {
            val doc = Office.parse(bytes, result.kind) { gen != openGeneration }
            ui.post {
                if (gen == openGeneration && !destroyed) {
                    buildOfficeScreen(uri, name, result, doc)
                    addRecent(uri, name, result.kind)
                    openFallbacks = emptyList()
                }
            }
        } catch (e: InterruptedException) {
            // Superseded open: no UI update.
        } catch (e: OutOfMemoryError) {
            ui.post { failOpen(gen, Strings["tooLarge"], Strings["tooLargeBody"]) }
        } catch (e: StackOverflowError) {
            ui.post { failOpen(gen, Strings["tooLarge"], Strings["tooLargeBody"]) }
        } catch (e: Exception) {
            ui.post {
                failOpen(gen, Strings["unsupported"],
                    Strings["unsupportedBody"] + "\n\n" + (e.message ?: ""))
            }
        }
    }
}

/** What the office screen shows: flowing text or sheets. */
private interface OfficeBody {
    val view: View
    fun setZoom(zoom: Float)
    /** Where a zoom still under way will end. */
    val zoomGoal: Float? get() = null
    /** Texts to search, off the UI thread. */
    fun texts(): Sequence<List<String>>
    fun mark(query: String)
    fun showHit(hit: OfficeLogic.Hit)
    fun save(state: Bundle)
    fun stop() {}
}

/** Note shown above the content (legacy format, left-out rows). */
private fun MainActivity.officeNote(text: String, icon: String = "lock"): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(Tokens.Space.sm), 0, dp(Tokens.Space.lg))
        addView(IconView(context, icon, pal.text2),
            LinearLayout.LayoutParams(dp(Tokens.Space.huge), dp(Tokens.Space.huge)).apply { marginEnd = dp(Tokens.Space.lg) })
        addView(tv(text, Tokens.Type.smallPlus, pal.text2).apply { setLineSpacing(dpF(Tokens.Space.xs), 1f) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

/** Word, presentation, RTF and legacy text: one scrolling column whose
 *  pieces are created as the reader gets near them. */
private class DocBody(private val act: MainActivity, private val doc: Office.Doc,
                      private var zoom: Float, startPiece: Int) : OfficeBody {
    private val pal = act.pal
    private val pieces = OfficeLogic.pieces(doc.blocks)
    private val pieceViews = ArrayList<View>()
    private val itemViews = ArrayList<List<TextView>>()
    private val zoomables = ArrayList<(Float) -> Unit>()
    private val tables = HashMap<Office.Table, Pair<IntArray, TableScroll>>()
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
            val view = render(pieces[pieceViews.size], items)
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

    private fun topOf(target: View): Int {
        var y = 0
        var v: View? = target
        while (v != null && v !== scroll.getChildAt(0)) { y += v.top; v = v.parent as? View }
        return y
    }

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

    private fun render(piece: OfficeLogic.Piece, items: MutableList<TextView>): View =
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

/** Spreadsheets: the sheets to choose from on top, one grid below. */
private class SheetBody(private val act: MainActivity, private val doc: Office.Doc,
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

fun MainActivity.buildOfficeScreen(
    uri: Uri, name: String, result: Detect.Result, doc: Office.Doc
) {
    // Position to return to after a rebuild or process death.
    val saved = pendingOfficeView?.takeIf { it.getString("uri") == uri.toString() }
    pendingOfficeView = null
    val zooms = if (doc.blocks.any { it is Office.Sheet })
        (SheetView.MIN_ZOOM * 100).toInt()..(SheetView.MAX_ZOOM * 100).toInt() else 70..220
    var zoomPct = (saved?.getInt("zoomPct", 100) ?: 100).coerceIn(zooms)
    var searchAgain: () -> Unit = {}
    val sheets = doc.blocks.filterIsInstance<Office.Sheet>()
    val zoomLabel = tv("$zoomPct%", Tokens.Type.smallPlus, pal.text2, mono = true, gravity = Gravity.CENTER)
    zoomLabel.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    fun showZoom(pct: Int) { zoomPct = pct; zoomLabel.text = "$pct%" }
    // Sheets also zoom with two fingers, so the number follows them.
    val body: OfficeBody = if (sheets.isEmpty())
        DocBody(this, doc, zoomPct / 100f, saved?.getInt("pos") ?: 0)
    else SheetBody(this, doc, sheets, zoomPct / 100f, saved,
        { showZoom(Math.round(it * 100)) }) { searchAgain() }

    // Search
    lateinit var findBar: LinearLayout
    val container = FrameLayout(this)
    val findInput = EditText(this).apply {
        hint = Strings["searchDoc"]; textSize = Tokens.Type.body
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false; freezesText = false
        inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN
        maxLines = 1
    }
    val findCount = tv("", Tokens.Type.small, pal.text2, mono = true)
    var hits: List<OfficeLogic.Hit> = emptyList()
    var hitIndex = -1
    var searchGeneration = 0
    fun showHit(index: Int) {
        hitIndex = index
        findCount.text = "${index + 1}/${hits.size}"
        body.showHit(hits[index])
    }
    fun runSearch() {
        val query = findInput.text.toString()
        val gen = ++searchGeneration
        body.mark(query)
        hits = emptyList(); hitIndex = -1
        if (query.isEmpty()) { findCount.text = ""; return }
        val texts = body.texts()
        io.execute {
            val found = OfficeLogic.find(texts, query)
            ui.post {
                if (gen != searchGeneration || currentScreen != "office") return@post
                hits = found
                if (found.isEmpty()) findCount.text = "0" else showHit(0)
            }
        }
    }
    searchAgain = { if (findInput.text.isNotEmpty()) runSearch() }
    var searchDebounce: Runnable? = null
    findInput.addTextChangedListener(simpleWatcher {
        searchDebounce?.let { ui.removeCallbacks(it) }
        searchDebounce = Runnable { runSearch() }
        ui.postDelayed(searchDebounce!!, 200)
    })
    fun jumpHit(delta: Int) {
        if (hits.isNotEmpty()) showHit((hitIndex + delta + hits.size) % hits.size)
    }
    fun openFind() {
        findBar.visibility = View.VISIBLE
        bottomBar?.visibility = View.GONE // search replaces the pill
        if (SearchLayout.rows(screenWidthDp()) == 2)
            container.setPadding(0, 0, 0,
                dp(Tokens.Size.touchMin.toFloat()) + dp(Tokens.Space.md))
        showKeyboard(findInput)
    }
    fun closeFind() {
        findBar.visibility = View.GONE
        bottomBar?.visibility = View.VISIBLE
        container.setPadding(0, 0, 0, 0)
        findInput.setText(""); hideKeyboard()
    }
    findInput.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == EditorInfo.IME_ACTION_SEARCH) { jumpHit(1); true } else false
    }
    findBar = searchModeBar(findInput, findCount, { jumpHit(-1) }, { jumpHit(1) }) { closeFind() }
    findBar.visibility = View.GONE
    container.addView(body.view, matchParent())
    container.addView(findBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
        setMargins(dp(Tokens.Space.page), 0, dp(Tokens.Space.page),
            dp(Sizing.PILL_BOTTOM_MARGIN_DP.toFloat()))
    })

    val subtitle = "${result.kind.label} · ${Strings["readOnly"]}" +
        if (result.via == "magic" || result.via == "zip" || result.via == "ole2")
            " · ${Strings["detected"]}" else ""
    lateinit var moreBtn: FrameLayout
    moreBtn = iconButton("more", Strings["more"]) {
        showMenu(moreBtn, listOf(
            MenuItem(subtitle, "file", header = true) {},
            MenuItem(Strings["searchDoc"], "search") { openFind() },
            MenuItem(Strings["share"], "share") { shareUri(uri, name, result.kind) }
        ))
    }
    val top = makeTopBar(name, subtitle, { showHome() }, listOf(moreBtn))
    fun zoomBy(delta: Int) {
        val now = body.zoomGoal?.let { Math.round(it * 100) } ?: zoomPct
        val next = (now + delta).coerceIn(zooms)
        if (next == now) return
        if (sheets.isEmpty()) showZoom(next)
        body.setZoom(next / 100f)
    }
    val bottom = makeBottomBar(listOf(
        bareIcon("search", Strings["find"]) { openFind() },
        bareIcon("minus", Strings["zoomOut"]) { zoomBy(-15) },
        zoomLabel,
        bareIcon("plus", Strings["zoomIn"]) { zoomBy(15) }
    ))
    onBackAction = {
        if (findBar.visibility == View.VISIBLE) closeFind() else showHome()
        true
    }
    setScreen("office", container, top, bottom)
    screenTeardown = {
        searchGeneration++
        searchDebounce?.let { ui.removeCallbacks(it) }
        body.stop()
    }
    stateProvider = {
        if (snapshotFullText) carriedOffice = result to doc
        Bundle().apply {
            putString("screen", "office")
            putString("uri", uri.toString())
            putString("name", name)
            putInt("zoomPct", zoomPct)
            body.save(this)
        }
    }
}
