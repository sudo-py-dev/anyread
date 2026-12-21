package com.sudopydev.glassreader

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

fun MainActivity.showOffice(uri: Uri, name: String, result: Detect.Result, bytes: ByteArray) {
    val gen = openGeneration
    setScreen("loading", loadingView(name),
        makeTopBar(name, "${result.kind.label} · ${Strings["readOnly"]}", { showHome() }, emptyList()),
        null)
    onBackAction = { showHome(); true }
    io.execute {
        try {
            val doc = Office.parse(bytes, result.kind) { gen != openGeneration }
            ui.post {
                if (gen == openGeneration) {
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

fun MainActivity.buildOfficeScreen(
    uri: Uri, name: String, result: Detect.Result, doc: Office.Doc
) {
    var zoom = 1f
    var sheetIndex = 0
    val sheets = doc.blocks.filterIsInstance<Office.Sheet>()
    val textViews = ArrayList<TextView>()

    val contentCol = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pageMargin(), dp(Tokens.Space.md), pageMargin(), dp(Tokens.Space.section))
    }

    fun runsText(runs: List<Office.Run>): CharSequence {
        val sb = SpannableStringBuilder()
        for (run in runs) {
            val start = sb.length
            sb.append(run.text)
            val style = when {
                run.bold && run.italic -> Typeface.BOLD_ITALIC
                run.bold -> Typeface.BOLD
                run.italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            if (style != Typeface.NORMAL) {
                sb.setSpan(StyleSpan(style), start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return sb
    }

    fun addText(text: CharSequence, size: Float, color: Int, bold: Boolean = false,
                topPad: Float = 6f, mono: Boolean = false): TextView {
        val v = tv("", size * zoom, color, bold, mono).apply {
            this.text = text
            layoutDirection = if (ContentDirection.isRtl(text, Strings.hebrew))
                View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(0, dp(topPad), 0, dp(Tokens.Space.xxs))
            setLineSpacing(dpF(Tokens.Space.xs), 1.08f)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setTextIsSelectable(true)
            highlightColor = pal.selection
        }
        textViews.add(v)
        contentCol.addView(v, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return v
    }

    var renderGeneration = 0
    fun renderBlock(block: Office.Block) {
            when (block) {
                is Office.Heading -> {
                    val size = when (block.level) {
                        1 -> Tokens.Type.docH1; 2 -> Tokens.Type.docH2
                        3 -> Tokens.Type.docH3; else -> Tokens.Type.labelPlus
                    }
                    addText(runsText(block.runs), size, pal.text, bold = true,
                        topPad = if (block.level <= 2) Tokens.Space.huge else Tokens.Space.xl)
                }
                is Office.Para -> {
                    val prefix = if (block.bullet) "•  " else ""
                    val body = runsText(block.runs)
                    val full = if (prefix.isEmpty()) body
                    else SpannableStringBuilder(prefix).append(body)
                    addText(full, Tokens.Type.bodyPlus, pal.text, topPad = Tokens.Space.md)
                }
                is Office.Table -> {
                    val genAtRender = renderGeneration
                    val grid = tableGrid(block.rows, zoom, textViews) {
                        genAtRender != renderGeneration
                    }
                    contentCol.addView(grid, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(Tokens.Space.xl); bottomMargin = dp(Tokens.Space.md)
                    })
                }
                is Office.Slide -> {
                    val slideCol = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, dp(Tokens.Space.huge), 0, dp(Tokens.Space.sm))
                    }
                    slideCol.addView(tv("${Strings["page"]} ${block.index}", Tokens.Type.caption, pal.text3, bold = true).apply {
                        letterSpacing = 0.08f
                    })
                    if (block.title.isNotBlank()) {
                        slideCol.addView(tv(block.title, Tokens.Type.headline * zoom, pal.text, bold = true).apply {
                            setPadding(0, dp(Tokens.Space.md), 0, dp(Tokens.Space.xs)); setLineSpacing(dpF(Tokens.Space.xs), 1f)
                            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                            setTextIsSelectable(true)
                        }.also { textViews.add(it) })
                    }
                    for (line in block.lines) {
                        slideCol.addView(tv(line, Tokens.Type.bodyPlus * zoom, pal.text).apply {
                            setPadding(0, dp(Tokens.Space.fine), 0, dp(Tokens.Space.xxs)); setLineSpacing(dpF(Tokens.Space.xs), 1f)
                            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                            setTextIsSelectable(true)
                        }.also { textViews.add(it) })
                    }
                    contentCol.addView(slideCol, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    contentCol.addView(View(this).apply { setBackgroundColor(pal.divider) },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Tokens.Space.hairline)).apply {
                            topMargin = dp(Tokens.Space.xxxl)
                        })
                }
                is Office.Sheet -> { /* handled above */ }
            }
    }



    fun renderBlocksBatched(blocks: List<Office.Block>) {
        val gen = ++renderGeneration
        var index = 0
        fun batch() {
            if (gen != renderGeneration) return
            val end = minOf(index + LoadPolicy.OFFICE_BATCH, blocks.size)
            while (index < end) {
                val block = blocks[index++]
                renderBlock(block)
            }
            if (index < blocks.size) contentCol.postDelayed({ batch() }, 16)
        }
        batch()
    }

    fun render() {
        renderGeneration++
        contentCol.removeAllViews()
        textViews.clear()

        if (doc.note != null) {
            val note = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(Tokens.Space.sm), 0, dp(Tokens.Space.lg))
            }
            note.addView(IconView(this, "lock", pal.text3),
                LinearLayout.LayoutParams(dp(Tokens.Space.huge), dp(Tokens.Space.huge)).apply { marginEnd = dp(Tokens.Space.lg) })
            note.addView(tv(doc.note, Tokens.Type.smallPlus, pal.text2).apply { setLineSpacing(dpF(Tokens.Space.xs), 1f) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            contentCol.addView(note, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        if (sheets.isNotEmpty()) {
            // Sheet tabs
            if (sheets.size > 1) {
                val tabs = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(Tokens.Space.fine), dp(Tokens.Space.fine), dp(Tokens.Space.fine), dp(Tokens.Space.fine))
                    background = GradientDrawable().apply {
                        cornerRadius = dpF(Tokens.Radius.panel); setColor(pal.surface)
                    }
                }
                sheets.forEachIndexed { i, sheet ->
                    val selected = i == sheetIndex
                    tabs.addView(tv(sheet.name, Tokens.Type.smallPlus,
                        if (selected) pal.text else pal.text2, bold = selected,
                        gravity = Gravity.CENTER).apply {
                        setPadding(dp(Tokens.Space.xxxl), dp(Tokens.Space.xl), dp(Tokens.Space.xxxl), dp(Tokens.Space.xl))
                        minimumHeight = dp(Tokens.Size.touchMin.toFloat())
                        maxLines = 1
                        m3Button(sheet.name); tooltipText = null
                        isSelected = selected
                        if (selected) background = GradientDrawable().apply {
                            cornerRadius = dpF(Tokens.Radius.tab); setColor(pal.selectedFill)
                        }
                        setOnClickListener { sheetIndex = i; render() }
                    })
                }
                val tabScroll = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    addView(tabs)
                }
                contentCol.addView(tabScroll, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(Tokens.Space.xxl)
                })
            }
            val sheet = sheets[sheetIndex.coerceIn(0, sheets.size - 1)]
            val genAtRender = renderGeneration
            contentCol.addView(sheetGrid(sheet, zoom, textViews) {
                genAtRender != renderGeneration
            })
            return
        }

        renderBlocksBatched(doc.blocks)
    }

    // Search
    lateinit var findBar: LinearLayout
    lateinit var officeContainer: FrameLayout
    val findInput = EditText(this).apply {
        hint = Strings["searchDoc"]; textSize = Tokens.Type.body
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false; freezesText = false
        setTextColor(pal.text); setHintTextColor(pal.text3)
        setBackgroundColor(Tokens.transparent)
        inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        maxLines = 1
    }
    val findCount = tv("", Tokens.Type.small, pal.text2, mono = true)
    fun openFind() {
        findBar.visibility = View.VISIBLE
        bottomBar?.visibility = View.GONE // search replaces the pill
        if (SearchLayout.rows(screenWidthDp()) == 2)
            officeContainer.setPadding(0, 0, 0,
                dp(Tokens.Size.touchMin.toFloat()) + dp(Tokens.Space.md))
        showKeyboard(findInput)
    }
    fun closeFind() {
        findBar.visibility = View.GONE
        bottomBar?.visibility = View.VISIBLE
        officeContainer.setPadding(0, 0, 0, 0)
        findInput.setText(""); hideKeyboard()
    }
    var hitViews: List<TextView> = emptyList()
    var hitIndex = -1
    lateinit var scrollView: ScrollView
    fun runSearch() {
        val q = findInput.text.toString()
        for (v in textViews) {
            val s = v.text
            if (s is Spannable) {
                s.getSpans(0, s.length, BackgroundColorSpan::class.java)
                    .forEach { s.removeSpan(it) }
            }
        }
        if (q.isEmpty()) { findCount.text = ""; hitViews = emptyList(); return }
        var total = 0
        val hits = ArrayList<TextView>()
        for (v in textViews) {
            if (total >= LoadPolicy.FIND_MAX_MATCHES) break
            val original = v.text
            val hay = original.toString()
            var from = 0; var foundHere = false
            val spannable = if (original is Spannable) original
            else SpannableStringBuilder(original).also { v.text = it }
            while (total < LoadPolicy.FIND_MAX_MATCHES) {
                val idx = hay.indexOf(q, from, ignoreCase = true)
                if (idx < 0) break
                spannable.setSpan(BackgroundColorSpan(withAlpha(pal.selection, 170)),
                    idx, idx + q.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                total++; foundHere = true
                from = idx + maxOf(q.length, 1)
            }
            if (foundHere) hits.add(v)
        }
        hitViews = hits
        hitIndex = if (hits.isEmpty()) -1 else 0
        findCount.text = if (total == 0) "0" else "$total"
        if (hits.isNotEmpty()) scrollToView(scrollView, hits[0])
    }
    var searchDebounce: Runnable? = null
    findInput.addTextChangedListener(simpleWatcher {
        searchDebounce?.let { ui.removeCallbacks(it) }
        searchDebounce = Runnable { runSearch() }
        ui.postDelayed(searchDebounce!!, 200)
    })
    fun jumpHit(delta: Int) {
        if (hitViews.isNotEmpty()) {
            hitIndex = (hitIndex + delta + hitViews.size) % hitViews.size
            scrollToView(scrollView, hitViews[hitIndex])
        }
    }
    findInput.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH or
        android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN
    findInput.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
            jumpHit(1); true
        } else false
    }
    findBar = searchModeBar(findInput, findCount, { jumpHit(-1) }, { jumpHit(1) }) { closeFind() }
    findBar.visibility = View.GONE

    render()
    scrollView = scrollable(readingColumn(contentCol))
    val container = FrameLayout(this)
    officeContainer = container
    container.addView(scrollView, matchParent())
    val findLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
    findLp.setMargins(dp(Tokens.Space.page), 0, dp(Tokens.Space.page),
        navBarHeight() + dp(Sizing.PILL_BOTTOM_MARGIN_DP.toFloat()))
    container.addView(findBar, findLp)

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
    val zoomLabel = tv("100%", Tokens.Type.smallPlus, pal.text2, mono = true, gravity = Gravity.CENTER)
    val bottom = makeBottomBar(listOf(
        bareIcon("search", Strings["find"]) { openFind() },
        bareIcon("minus", Strings["zoomOut"]) {
            zoom = (zoom - 0.15f).coerceAtLeast(0.7f)
            zoomLabel.text = "${(zoom * 100).toInt()}%"
            render()
        },
        zoomLabel,
        bareIcon("plus", Strings["zoomIn"]) {
            zoom = (zoom + 0.15f).coerceAtMost(2.2f)
            zoomLabel.text = "${(zoom * 100).toInt()}%"
            render()
        }
    ))
    onBackAction = {
        if (findBar.visibility == View.VISIBLE) { closeFind(); true }
        else { showHome(); true }
    }
    setScreen("office", container, top, bottom)
    screenTeardown = { renderGeneration++ } // batch render cancels
    stateProvider = {
        android.os.Bundle().apply {
            putString("screen", "office")
            putString("uri", uri.toString())
            putString("name", name)
        }
    }
}

private fun scrollToView(scroll: ScrollView, target: View) {
    scroll.post {
        var y = 0
        var v: View? = target
        while (v != null && v != scroll) {
            y += v.top
            v = v.parent as? View
        }
        scroll.smoothScrollTo(0, maxOf(0, y - 160))
    }
}

fun MainActivity.tableGrid(rows: List<List<String>>, zoom: Float,
                           textViews: MutableList<TextView>,
                           cancelled: () -> Boolean = { false }): View {
    val table = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val maxCols = minOf(rows.maxOfOrNull { it.size } ?: 0, OfficeCaps.MAX_COLS)
    var rendered = 0
    fun addRows() {
        if (cancelled()) return // screen left: batch stops
        val end = minOf(rendered + LoadPolicy.TABLE_BATCH, rows.size)
        while (rendered < end) {
            val r = rendered
            val row = rows[r]
            rendered++
        val rowView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = if (ContentDirection.isRtl(
                    row.joinToString(" "), Strings.hebrew))
                View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        for (c in 0 until maxCols) {
            val cell = tv(row.getOrNull(c) ?: "", Tokens.Type.smallPlus * zoom,
                if (r == 0) pal.text else pal.text, bold = r == 0).apply {
                setPadding(dp(Tokens.Space.lg), dp(Tokens.Space.md), dp(Tokens.Space.lg), dp(Tokens.Space.md))
                minWidth = dp(Tokens.Size.sheetTabMinWidth)
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                setTextIsSelectable(true)
            }
            textViews.add(cell)
            rowView.addView(cell, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        table.addView(rowView)
        table.addView(View(this).apply { setBackgroundColor(pal.divider) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Tokens.Space.hairline)))
        }
        if (rendered < rows.size) table.postDelayed({ addRows() }, 16)
    }
    addRows()
    return HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(table)
    }
}

fun MainActivity.sheetGrid(sheet: Office.Sheet, zoom: Float,
                           textViews: MutableList<TextView>,
                           cancelled: () -> Boolean = { false }): View {
    if (sheet.rows.isEmpty()) {
        return tv(Strings["noResults"], Tokens.Type.body, pal.text2, gravity = Gravity.CENTER).apply {
            setPadding(0, dp(Tokens.Size.dialogPadTop), 0, dp(Tokens.Size.dialogPadTop))
        }
    }
    return tableGrid(sheet.rows, zoom, textViews, cancelled)
}

