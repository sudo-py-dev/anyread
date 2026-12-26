package com.sudopydev.anyread

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar

internal fun MainActivity.pdfMenu(view: PdfPagesView, layout: PdfLayout, count: Int,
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

internal fun MainActivity.goToPageDialog(view: PdfPagesView, count: Int) {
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

internal fun MainActivity.loadingPill() = floatingPill(Tokens.Space.xl).apply {
    addView(ProgressBar(context).apply {
        indeterminateTintList = android.content.res.ColorStateList.valueOf(pal.text)
    }, LinearLayout.LayoutParams(dp(Tokens.Icon.pill), dp(Tokens.Icon.pill)))
    addView(space(dp(Tokens.Space.lg), 1))
    addView(tv(Strings["loadingPage"], Tokens.Type.body, pal.text))
}

/** "Wide page": offers to rotate, and stays away once closed. */
internal fun MainActivity.rotateHint(): LinearLayout = closablePill("rotate",
    tv(Strings["widePageHint"], Tokens.Type.small, pal.text), { rotateView() }) {
    prefs.edit().putBoolean("pdfWideHintSeen", true).apply()
}.apply { m3Button(Strings["rotateView"]) }

/** After following a link: "Back to page 3". */
internal class PdfWayBack(private val act: MainActivity, private val view: PdfPagesView) {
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
