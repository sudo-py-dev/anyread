package com.sudopydev.glassreader

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar

/** The PDF screen: bars, menu and hints around [PdfPagesView]. */
fun MainActivity.buildPdfScreen(uri: Uri, name: String, pages: PdfPages,
                                firstW: Int, firstH: Int, place: PdfPlace,
                                password: String?) {
    val count = pages.count
    val anchor = place.anchor.copy(page = place.anchor.page.coerceIn(0, count - 1))
    val layout = PdfLayout(count, firstW, firstH, dpF(Tokens.Space.xl))
    layout.arrange(PdfLogic.fitFromPref(prefs.getString("pdfFit", null)), 0, 0)
    val view = PdfPagesView(this, name, layout,
        PdfPagesView.Start(anchor, place.zoom, place.sideways))
    lateinit var find: PdfFindBar
    view.queue = PdfRenderQueue(pages, layout, pdfExecutor, ui,
        crumb = { action, detail -> breadcrumb("pdf", action, detail) },
        changed = { view.rendered() }, measured = { view.measured(it) },
        searched = { moved -> find.progress(moved) })
    // White paper unless the reader chose otherwise, in every theme.
    view.invert = PdfLogic.invertDefault(
        if (prefs.contains("pdfInvert")) prefs.getBoolean("pdfInvert", false) else null)

    val loadingPill = loadingPill()
    view.onWaiting = { loadingPill.visibility = if (it) View.VISIBLE else View.GONE }

    val pageLabel = tv("", Tokens.Type.pageLabel, pal.text2, mono = true,
        gravity = Gravity.CENTER).apply {
        // Indicator is always LTR "1 / 5", even in Hebrew UI.
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        textDirection = View.TEXT_DIRECTION_LTR
        // Room for the longest number, so the bar never jumps or wraps.
        maxLines = 1
        minWidth = kotlin.math.ceil(paint.measureText(
            PdfLogic.indicator(count - 1, count))).toInt()
        m3Button(Strings["goToPage"])
        tooltipText = null
        setOnClickListener { goToPageDialog(view, count) }
    }
    val previous = bareIcon("up", Strings["previous"]) { view.showPage(view.page - 1) }
    val next = bareIcon("down", Strings["next"]) { view.showPage(view.page + 1) }
    fun showPageNumber(page: Int) {
        lastAction = "pdf page"
        pageLabel.text = PdfLogic.indicator(page, count)
        // The label is also the go-to-page button: say both.
        pageLabel.contentDescription = Strings["pageOf"]
            .format(page + 1, count) + ", " + Strings["goToPage"]
        for ((button, on) in listOf(previous to (page > 0), next to (page < count - 1))) {
            button.isEnabled = on
            button.alpha = if (on) 1f else Tokens.Alpha.disabled
        }
    }

    val hint = rotateHint()
    val wayBack = PdfWayBack(this, view)
    fun refreshHint() {
        val wide = view.width > 0 && !wayBack.isShown && !prefs.getBoolean("pdfWideHintSeen", false) &&
            PdfLogic.isWideStrip(layout.pointsW(view.page), layout.pointsH(view.page),
                view.width, view.height)
        hint.visibility = if (wide) View.VISIBLE else View.GONE
    }
    view.onPageChanged = { showPageNumber(it); refreshHint() }
    showPageNumber(anchor.page)
    var savedAt: PdfLayout.Anchor? = null
    view.onSettled = {
        refreshHint()
        val at = view.anchor()
        if (at != savedAt) { savedAt = at; rememberPosition(uri, at.position) }
    }

    val container = FrameLayout(this)
    fun clearance(searching: Boolean) = container.setPadding(0,
        topInset() + dp(Tokens.Space.xxs), 0, bottomInset() +
            // The narrow two-row search needs one more row.
            if (searching && SearchLayout.rows(screenWidthDp()) == 2)
                dp(Tokens.Size.touchMin.toFloat()) + dp(Tokens.Space.md) else 0)
    find = PdfFindBar(this, view, count) { clearance(it) }
    view.onFind = { if (PdfPages.isModern) find.open() }
    view.onLink = { link ->
        val url = link.url
        if (url != null) confirmOpenLink(url)
        else { wayBack.offer(); hint.visibility = View.GONE; view.showLink(link) }
    }
    clearance(false)
    container.apply {
        setBackgroundColor(pal.bg)
        addView(view, matchParent())
        addView(loadingPill, wrapped(Gravity.CENTER))
        addView(hint, wrapped(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(Tokens.Space.md) })
        addView(wayBack.pill, wrapped(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(Tokens.Space.md) })
    }
    val screen = FrameLayout(this).apply {
        addView(container, matchParent())
        addView(find.bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(Tokens.Space.page), 0, dp(Tokens.Space.page),
                dp(Sizing.PILL_BOTTOM_MARGIN_DP.toFloat()))
        })
    }
    val length = if (count == 1) Strings["pagesOne"] else Strings["pagesMany"].format(count)
    val facts = "PDF · $length · ${Strings["readOnly"]}"
    lateinit var more: FrameLayout
    more = iconButton("more", Strings["more"]) {
        showMenu(more, pdfMenu(view, layout, count, facts, { find.open() }) {
            shareUri(uri, name, Detect.Kind.PDF)
        })
    }
    val top = makeTopBar(name, facts, { showHome() }, listOf(more)).apply {
        // Over a solid strip: back, title and menu never blend into a page.
        setBackgroundColor(pal.bg)
        elevation = dpF(Tokens.Elevation.segmented)
    }

    onBackAction = { if (find.isOpen) find.close() else showHome(); true }
    val buttons = listOfNotNull(previous, pageLabel, next,
        if (PdfPages.isModern) bareIcon("search", Strings["find"]) { find.open() } else null)
    setScreen("pdf", screen, top, makeBottomBar(buttons))
    screenTeardown = {
        find.stop()
        view.release()
        // Undo any rotate-view lock when leaving the PDF.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    stateProvider = {
        // A theme change reopens the file: do not ask for it again.
        if (snapshotFullText && password != null)
            carriedPdfUnlock = PdfUnlock(uri, password)
        android.os.Bundle().apply {
            putString("screen", "pdf")
            putString("uri", uri.toString())
            putString("name", name)
            val at = view.anchor()
            putInt("page", at.page)
            putInt("pdfFraction", (at.fraction * PDF_STATE_UNIT).toInt())
            putInt("pdfZoom", (view.zoom * PDF_STATE_UNIT).toInt())
            putInt("pdfSideways", (view.sideways() * PDF_STATE_UNIT).toInt())
        }
    }
    view.requestFocus()
}

/** Saved state holds whole numbers only, so fractions are scaled. */
private const val PDF_STATE_UNIT = 10_000f

fun pdfPlaceFrom(state: android.os.Bundle): PdfPlace {
    fun part(key: String): Float? =
        if (state.containsKey(key)) state.getInt(key) / PDF_STATE_UNIT else null
    return PdfPlace(PdfLayout.Anchor(state.getInt("page", 0), part("pdfFraction") ?: 0f),
        part("pdfZoom"), part("pdfSideways"))
}

private fun wrapped(gravity: Int) = FrameLayout.LayoutParams(
    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, gravity)

private fun MainActivity.pdfMenu(view: PdfPagesView, layout: PdfLayout, count: Int,
                                 facts: String, find: () -> Unit,
                                 share: () -> Unit): List<MenuItem> {
    fun fitItem(label: String, icon: String, fit: PdfLogic.Fit) =
        MenuItem(Strings[label], icon, checked = layout.fit == fit) {
            prefs.edit().putString("pdfFit", PdfLogic.fitToPref(fit)).apply()
            view.setFit(fit)
        }
    return listOfNotNull(
        MenuItem(facts, "book", header = true) {},
        // Left out where the phone has no way to read a PDF's text.
        if (PdfPages.isModern) MenuItem(Strings["searchDoc"], "search") { find() } else null,
        MenuItem(Strings["goToPage"], "book") { goToPageDialog(view, count) },
        fitItem("fitWidth", "wrap", PdfLogic.Fit.WIDTH),
        fitItem("fitPage", "fit", PdfLogic.Fit.PAGE),
        fitItem("fitHeight", "slides", PdfLogic.Fit.HEIGHT),
        MenuItem(Strings["rotateView"], "rotate") { rotateView() },
        MenuItem(Strings["invert"], "moon", checked = view.invert) {
            view.invert = !view.invert
            prefs.edit().putBoolean("pdfInvert", view.invert).apply()
        },
        MenuItem(Strings["share"], "share") { share() })
}

private fun MainActivity.rotateView() {
    val landscape = resources.configuration.orientation ==
        Configuration.ORIENTATION_LANDSCAPE
    requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
}

private fun MainActivity.goToPageDialog(view: PdfPagesView, count: Int) {
    val input = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        imeOptions = EditorInfo.IME_ACTION_DONE
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false; freezesText = false
        hint = "1–$count"
        setText((view.page + 1).toString())
        setSelection(text.length)
        gravity = Gravity.CENTER
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        textDirection = View.TEXT_DIRECTION_LTR
        textSize = Tokens.Type.headline
        setBackgroundColor(Tokens.transparent)
        minimumHeight = dp(Tokens.Size.touchMin.toFloat())
        setTextColor(pal.text); setHintTextColor(pal.text3)
    }
    showDialog(Strings["goToPage"], "1–$count", Strings["ok"], {
        val typed = input.text.toString()
        // Too many digits for a number still means "the end".
        if (typed.isNotEmpty()) view.showPage((typed.toIntOrNull() ?: count) - 1)
    }, content = input)
    input.postDelayed({
        if (input.isAttachedToWindow) { input.selectAll(); showKeyboard(input) }
    }, Tokens.Motion.dialogMs)
}

private fun MainActivity.floatingPill(endPad: Float) = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    layoutDirection = uiLayoutDirection()
    setPaddingRelative(dp(Tokens.Space.xl), dp(Tokens.Space.md),
        dp(endPad), dp(Tokens.Space.md))
    background = GradientDrawable().apply {
        cornerRadius = dpF(Tokens.Radius.pill); setColor(pal.surface)
        setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
    }
    visibility = View.GONE
}

private fun MainActivity.loadingPill() = floatingPill(Tokens.Space.xl).apply {
    addView(ProgressBar(context).apply {
        indeterminateTintList = android.content.res.ColorStateList.valueOf(pal.text)
    }, LinearLayout.LayoutParams(dp(Tokens.Icon.pill), dp(Tokens.Icon.pill)))
    addView(space(dp(Tokens.Space.lg), 1))
    addView(tv(Strings["loadingPage"], Tokens.Type.body, pal.text))
}

/** "Wide page": offers to rotate, and stays away once closed. */
private fun MainActivity.rotateHint(): LinearLayout = closablePill("rotate",
    tv(Strings["widePageHint"], Tokens.Type.small, pal.text), { rotateView() }) {
    prefs.edit().putBoolean("pdfWideHintSeen", true).apply()
}.apply { m3Button(Strings["rotateView"]) }

/** After following a link: "Back to page 3". */
private class PdfWayBack(private val act: MainActivity, private val view: PdfPagesView) {
    private val text = act.tv("", Tokens.Type.small, act.pal.text)
    /** Where links were followed from, latest last. */
    private val places = ArrayDeque<Pair<Int, PdfLayout.Anchor>>()
    val pill: LinearLayout = act.closablePill("back", text, { goBack() }) { places.clear() }

    fun offer() {
        places.addLast(view.page to view.anchor())
        if (places.size > MOST) places.removeFirst()
        refresh()
    }

    private fun goBack() {
        view.returnTo((places.removeLastOrNull() ?: return).second)
        refresh()
    }

    private fun refresh() {
        val page = places.lastOrNull()?.first
        pill.visibility = if (page == null) View.GONE else View.VISIBLE
        if (page == null) return
        text.text = Strings["backToPage"].format(page + 1)
        pill.m3Button(text.text.toString())
    }

    val isShown: Boolean get() = pill.visibility == View.VISIBLE

    private companion object { const val MOST = 20 }
}

private fun MainActivity.closablePill(icon: String, label: View, onTap: () -> Unit,
                                      onClose: () -> Unit): LinearLayout {
    val pill = floatingPill(Tokens.Space.md)
    pill.addView(IconView(this, icon, pal.text).apply {
        if (icon == "back" && Strings.hebrew) rotationY = 180f
    }, LinearLayout.LayoutParams(dp(Tokens.Icon.small), dp(Tokens.Icon.small)))
    pill.addView(space(dp(Tokens.Space.md), 1))
    pill.addView(label,
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    val close = FrameLayout(this).apply {
        m3Button(Strings["cancel"])
        addView(IconView(context, "close", pal.text2), FrameLayout.LayoutParams(
            dp(Tokens.Icon.small), dp(Tokens.Icon.small), Gravity.CENTER))
        setOnClickListener {
            onClose()
            pill.visibility = View.GONE
        }
    }
    pill.addView(close, LinearLayout.LayoutParams(
        dp(Tokens.Size.touchMin.toFloat()), dp(Tokens.Size.touchMin.toFloat())))
    pill.isClickable = true
    pill.setOnClickListener { onTap() }
    return pill
}
