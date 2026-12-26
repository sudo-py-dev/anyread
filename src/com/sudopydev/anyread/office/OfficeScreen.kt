package com.sudopydev.anyread

import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout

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
        val next = Runnable { runSearch() }
        searchDebounce = next
        ui.postDelayed(next, Tokens.Motion.officeSearchDelayMs)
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
    val moreBtn = iconButton("more", Strings["more"]) {}
    moreBtn.setOnClickListener {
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
