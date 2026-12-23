package com.sudopydev.glassreader

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

fun MainActivity.dp(v: Float): Int = (v * resources.displayMetrics.density).toInt()

fun MainActivity.dpF(v: Float): Float = v * resources.displayMetrics.density

// Best sizing: margins/widths adapt to screen width (Sizing, unit-tested).
fun MainActivity.screenWidthDp(): Int =
    (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()

fun MainActivity.pageMargin(): Int = dp(Sizing.pageMarginDp(screenWidthDp()).toFloat())

/** Center [content] in a reading column capped at 720dp on wide screens. */
fun MainActivity.readingColumn(content: View): FrameLayout {
    val host = FrameLayout(this)
    val lp = FrameLayout.LayoutParams(
        minOf(dp(Sizing.READING_MAX_DP.toFloat()), ViewGroup.LayoutParams.MATCH_PARENT),
        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL)
    // MATCH_PARENT sentinel above is huge; clamp by width instead:
    lp.width = minOf(dp(Sizing.READING_MAX_DP.toFloat()),
        resources.displayMetrics.widthPixels)
    host.addView(content, lp)
    return host
}

fun MainActivity.matchParent() = FrameLayout.LayoutParams(
    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

fun MainActivity.uiLayoutDirection(): Int =
    if (Strings.hebrew) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

fun MainActivity.uiTextDirection(): Int =
    if (Strings.hebrew) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR

// UI text follows the UI language (v1.5.2): without a forced
// textDirection, Gravity.START resolves by each label's own
// paragraph direction, so "English" stuck left inside Hebrew UI.
// Content views override with TEXT_DIRECTION_FIRST_STRONG after.
fun MainActivity.tv(text: String, size: Float, color: Int, bold: Boolean = false,
       mono: Boolean = false, gravity: Int = Gravity.START): TextView =
    TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color)
        // Labels are never content (v1.7.0 percent-chip leak):
        // no focus, no autofill harvesting, no view-state save/
        // restore, so a label like "0%"/"100%" cannot be inserted
        // into the editor by autofill/IME/state machinery.
        isFocusable = false; isFocusableInTouchMode = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false; freezesText = false
        this.gravity = gravity
        layoutDirection = uiLayoutDirection()
        textDirection = uiTextDirection()
        textAlignment = View.TEXT_ALIGNMENT_GRAVITY
        typeface = cachedTypeface(mono, bold)
        includeFontPadding = false
    }

fun MainActivity.cachedTypeface(mono: Boolean, bold: Boolean): Typeface {
    val key = (if (mono) 2 else 0) + (if (bold) 1 else 0)
    return typefaceCache.getOrPut(key) {
        when {
            mono && bold -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            mono -> Typeface.MONOSPACE
            bold -> Typeface.create("sans-serif-medium", Typeface.BOLD)
            else -> Typeface.create("sans-serif", Typeface.NORMAL)
        }
    }
}

// M3 button semantics for every tappable control: accessibility
// label describes the action, tooltip (long-press/hover) repeats
// it for icon-only buttons, keyboard/switch focusable but never
// touch-focusable (touch focus stole the editor keyboard, v1.2.0).
fun View.m3Button(desc: String) {
    contentDescription = desc
    tooltipText = desc
    isClickable = true
    isFocusable = true
    isFocusableInTouchMode = false
}

// M3 pressed/focused state layer (10% on-surface) as a ripple
// masked to the control shape; quiet grey look unchanged at rest.
fun MainActivity.stateLayerBg(radiusDp: Float): android.graphics.drawable.RippleDrawable {
    val mask = GradientDrawable().apply {
        cornerRadius = dpF(radiusDp); setColor(Tokens.white)
    }
    val states = android.content.res.ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_pressed),
            intArrayOf(android.R.attr.state_focused),
            intArrayOf()),
        intArrayOf(pal.stateLayer, pal.stateLayer, Tokens.transparent))
    return android.graphics.drawable.RippleDrawable(states, null, mask)
}

/** THE circle: one flat sampled fill+stroke for every circular
 *  button (top bar, settings, +, search X, prev/next). */
fun MainActivity.circleBg(): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.OVAL; setColor(pal.surface)
    setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
}

// Tonal icon button (M3): quiet grey circle for separation from
// the background, reference style. Glass only as press sheen.
fun MainActivity.iconButton(icon: String, desc: String, tint: Int = pal.text,
               sizeDp: Float = Sizing.TOP_CIRCLE_DP.toFloat(),
               iconDp: Float = Tokens.Icon.top,
               onClick: () -> Unit): FrameLayout {
    val holder = FrameLayout(this)
    // Same flat sampled circle as + / search X: pal.surface fill,
    // pal.searchStroke hairline. No gradient/darker variant.
    holder.background = circleBg()
    holder.m3Button(desc)
    val iv = IconView(this, icon, tint)
    holder.addView(iv, FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER))
    holder.pressSpring()
    holder.setOnClickListener { onClick() }
    return holder
}

// Standard icon button (M3, lowest emphasis): bare icon, no
// container, for inside the bottom toolbar pill / find pill.
fun MainActivity.bareIcon(icon: String, desc: String, tint: Int = pal.text, onClick: () -> Unit): FrameLayout {
    val holder = FrameLayout(this)
    holder.m3Button(desc)
    holder.addView(IconView(this, icon, tint),
        FrameLayout.LayoutParams(dp(Sizing.PILL_ICON_DP.toFloat()),
            dp(Sizing.PILL_ICON_DP.toFloat()), Gravity.CENTER))
    holder.pressSpring()
    holder.setOnClickListener { onClick() }
    return holder
}

// Reference top row: circle left, centered title, circle right. No bar,
// no subtitle. Callers keep file info in the overflow menu.
fun MainActivity.makeTopBar(title: String, subtitle: String?, back: (() -> Unit)?,
               actions: List<View>): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), 0)
    }
    if (back != null) {
        val btn = iconButton("back", Strings["back"]) { back() }
        if (Strings.hebrew) btn.rotationY = 180f
        row.addView(btn, LinearLayout.LayoutParams(dp(Sizing.TOP_CIRCLE_DP.toFloat()), dp(Sizing.TOP_CIRCLE_DP.toFloat())))
    } else {
        row.addView(space(dp(Sizing.TOP_CIRCLE_DP.toFloat()), 1))
    }
    row.addView(tv(bidi(title), Tokens.Type.title, pal.text, bold = true, gravity = Gravity.CENTER).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE
        // Title lives BETWEEN the circles: gap both sides, never
        // running under them (long Hebrew DOCX name screenshot).
        setPadding(dp(Tokens.Space.xl), 0, dp(Tokens.Space.xl), 0)
    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    if (actions.isEmpty()) {
        row.addView(space(dp(Sizing.TOP_CIRCLE_DP.toFloat()), 1))
    } else {
        for (a in actions) row.addView(a, LinearLayout.LayoutParams(dp(Sizing.TOP_CIRCLE_DP.toFloat()), dp(Sizing.TOP_CIRCLE_DP.toFloat())))
    }
    return row
}

// Top row variant with a custom left circle (home: new text).
fun MainActivity.makeTopBarCustom(title: String, left: View?, right: View?): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), 0)
    }
    if (left != null) row.addView(left, LinearLayout.LayoutParams(dp(Sizing.TOP_CIRCLE_DP.toFloat()), dp(Sizing.TOP_CIRCLE_DP.toFloat())))
    else row.addView(space(dp(Sizing.TOP_CIRCLE_DP.toFloat()), 1))
    row.addView(tv(bidi(title), Tokens.Type.title, pal.text, bold = true, gravity = Gravity.CENTER).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE
        // Title lives BETWEEN the circles: gap both sides, never
        // running under them (long Hebrew DOCX name screenshot).
        setPadding(dp(Tokens.Space.xl), 0, dp(Tokens.Space.xl), 0)
    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    if (right != null) row.addView(right, LinearLayout.LayoutParams(dp(Sizing.TOP_CIRCLE_DP.toFloat()), dp(Sizing.TOP_CIRCLE_DP.toFloat())))
    else row.addView(space(dp(Sizing.TOP_CIRCLE_DP.toFloat()), 1))
    return row
}

// Settings subpage header (v1.4.1, user reference): back chevron in
// a grey circle at the start, title start-aligned next to it.
// LinearLayout + layoutDirection mirrors it in Hebrew RTL: circle
// and title move to the right, chevron flips to point right.
fun MainActivity.makeSubpageTopBar(title: String, back: () -> Unit): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), 0)
    }
    val btn = iconButton("chevL", Strings["back"], iconDp = Tokens.Icon.chevron) { back() }
    if (Strings.hebrew) btn.rotationY = 180f
    row.addView(btn, LinearLayout.LayoutParams(
        dp(Sizing.TOP_CIRCLE_DP.toFloat()), dp(Sizing.TOP_CIRCLE_DP.toFloat())))
    row.addView(space(dp(Tokens.Space.xxxl), 1))
    row.addView(tv(title, Tokens.Type.headline, pal.text, bold = false).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        setPadding(0, 0, dp(Tokens.Space.xl), 0)
    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    return row
}

/**
 * Clean search like the user reference: long grey pill input
 * (sampled surface + stroke, search icon inside start, grey
 * placeholder) and X as a SEPARATE grey circle outside the input.
 */
fun MainActivity.searchPillRow(input: android.widget.EditText, onClose: () -> Unit): LinearLayout {
    input.setTextColor(pal.text); input.setHintTextColor(pal.placeholder)
    input.setBackgroundColor(Tokens.transparent)
    // Placeholder/cursor/typed text start at the UI start side in
    // both directions; X circle sits at the end (row mirrors).
    input.layoutDirection = uiLayoutDirection()
    input.textDirection = uiTextDirection()
    input.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
    input.gravity = Gravity.START or Gravity.CENTER_VERTICAL
    val pill = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), 0)
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.pill); setColor(pal.surface)
            setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
        }
    }
    pill.addView(IconView(this, "search", pal.text),
        LinearLayout.LayoutParams(dp(Tokens.Icon.pill), dp(Tokens.Icon.pill))
            .apply { marginEnd = dp(Tokens.Space.xl) })
    (input.parent as? ViewGroup)?.removeView(input)
    pill.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
    }
    row.addView(pill, LinearLayout.LayoutParams(0, dp(Sizing.PILL_HEIGHT_DP.toFloat()), 1f))
    row.addView(space(dp(Tokens.Space.xl), 1))
    val xCircle = FrameLayout(this).apply {
        background = circleBg()
        m3Button(Strings["cancel"])
        addView(IconView(this@searchPillRow, "close", pal.text),
            FrameLayout.LayoutParams(dp(Tokens.Icon.pill), dp(Tokens.Icon.pill), Gravity.CENTER))
        pressSpring()
        setOnClickListener { onClose() }
    }
    row.addView(xCircle, LinearLayout.LayoutParams(
        dp(Sizing.PILL_HEIGHT_DP.toFloat()), dp(Sizing.PILL_HEIGHT_DP.toFloat())))
    return row
}

/**
 * Search mode replaces the bottom pill (v1.5.2, user screenshot:
 * three stacked rows over text). ONE line: X circle + search pill
 * (search icon inside start, count inside end) + prev/next compact
 * circles. Narrow screens (<360dp) get a second slim row with
 * prev/next at the end. Row mirrors in RTL.
 */
fun MainActivity.searchModeBar(input: android.widget.EditText, count: TextView,
                  prev: () -> Unit, next: () -> Unit,
                  onClose: () -> Unit): LinearLayout {
    input.setTextColor(pal.text); input.setHintTextColor(pal.placeholder)
    input.setBackgroundColor(Tokens.transparent)
    input.layoutDirection = uiLayoutDirection()
    input.textDirection = uiTextDirection()
    input.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
    input.gravity = Gravity.START or Gravity.CENTER_VERTICAL
    fun circle(icon: String, desc: String, action: () -> Unit): FrameLayout =
        FrameLayout(this).apply {
            background = circleBg()
            m3Button(desc)
            addView(IconView(this@searchModeBar, icon, pal.text),
                FrameLayout.LayoutParams(dp(Tokens.Icon.pill), dp(Tokens.Icon.pill), Gravity.CENTER))
            pressSpring()
            setOnClickListener { action() }
        }
    val pill = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), 0)
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.pill); setColor(pal.surface)
            setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
        }
    }
    pill.addView(IconView(this, "search", pal.text),
        LinearLayout.LayoutParams(dp(Tokens.Icon.pill), dp(Tokens.Icon.pill))
            .apply { marginEnd = dp(Tokens.Space.xl) })
    (input.parent as? ViewGroup)?.removeView(input)
    pill.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    (count.parent as? ViewGroup)?.removeView(count)
    pill.addView(count, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { marginStart = dp(Tokens.Space.md) })
    val circleSize = dp(Tokens.Size.touchMin.toFloat())
    val row1 = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
    }
    row1.addView(circle("close", Strings["cancel"], onClose),
        LinearLayout.LayoutParams(circleSize, circleSize))
    row1.addView(space(dp(Tokens.Space.md), 1))
    row1.addView(pill, LinearLayout.LayoutParams(0, dp(Sizing.PILL_HEIGHT_DP.toFloat()), 1f))
    val host = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = uiLayoutDirection()
    }
    if (SearchLayout.rows(screenWidthDp()) == 1) {
        row1.addView(space(dp(Tokens.Space.md), 1))
        row1.addView(circle("up", Strings["previous"], prev),
            LinearLayout.LayoutParams(circleSize, circleSize))
        row1.addView(space(dp(Tokens.Space.md), 1))
        row1.addView(circle("down", Strings["next"], next),
            LinearLayout.LayoutParams(circleSize, circleSize))
        host.addView(row1, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    } else {
        host.addView(row1, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutDirection = uiLayoutDirection()
        }
        row2.addView(space(1, 1), LinearLayout.LayoutParams(0, 1, 1f))
        row2.addView(circle("up", Strings["previous"], prev),
            LinearLayout.LayoutParams(circleSize, circleSize))
        row2.addView(space(dp(Tokens.Space.md), 1))
        row2.addView(circle("down", Strings["next"], next),
            LinearLayout.LayoutParams(circleSize, circleSize))
        host.addView(row2, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(Tokens.Space.md) })
    }
    return host
}

fun MainActivity.makeBottomBar(items: List<View>): GlassBar {
    // Floating toolbar (M3 docked/floating toolbar replaces the
    // bottom app bar): 56dp pill, 48dp items (M3 minimum target,
    // save circle fills its item), 24dp icons, even 4dp gaps.
    val bar = GlassBar(this, pal, Sizing.PILL_HEIGHT_DP / 2f)
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.md), dp(Tokens.Space.xs), dp(Tokens.Space.md), dp(Tokens.Space.xs))
    }
    items.forEachIndexed { i, v ->
        if (i > 0) row.addView(space(dp(Tokens.Space.xs), 1))
        if (v is TextView) {
            v.gravity = Gravity.CENTER
            v.minWidth = dp(Sizing.PILL_ITEM_DP.toFloat())
            row.addView(v, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(Sizing.PILL_ITEM_DP.toFloat())))
        } else {
            row.addView(v, LinearLayout.LayoutParams(
                dp(Sizing.PILL_ITEM_DP.toFloat()), dp(Sizing.PILL_ITEM_DP.toFloat())))
        }
    }
    bar.addView(row, FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    return bar
}

fun MainActivity.space(w: Int, h: Int): View = View(this).apply {
    layoutParams = LinearLayout.LayoutParams(w, h)
}

fun MainActivity.scrollable(content: View, topPad: Int = topInset(), bottomPad: Int = bottomInset()): ScrollView {
    val sv = ScrollView(this).apply {
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        // Viewport ends below top circles / above bottom pill and
        // CLIPS there: scrolling text never runs behind buttons
        // (DOCX screenshot), scroll end still reachable.
        setPadding(0, topPad, 0, bottomPad)
        clipToPadding = true
    }
    val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    wrap.addView(content, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    sv.addView(wrap, ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    return sv
}

/** Bidi isolate: filename/label keeps its own reading order
 *  (name.ext, English, עברית) while placement follows UI start. */
fun MainActivity.bidi(text: String): String = UiDirection.isolate(text)

fun MainActivity.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun MainActivity.loadingView(label: String): View {
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
    }
    val spinner = android.widget.ProgressBar(this).apply {
        indeterminateTintList = android.content.res.ColorStateList.valueOf(pal.text2)
    }
    col.addView(spinner, LinearLayout.LayoutParams(dp(Tokens.Size.spinner), dp(Tokens.Size.spinner)))
    col.addView(tv(bidi(label), Tokens.Type.body, pal.text2).apply { setPadding(0, dp(Tokens.Space.xxxl), 0, 0); gravity = Gravity.CENTER; maxLines = 1 })
    val bar = android.widget.ProgressBar(this, null,
        android.R.attr.progressBarStyleHorizontal).apply {
        max = 100; progress = 0; visibility = View.GONE
        progressTintList = android.content.res.ColorStateList.valueOf(pal.text)
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(pal.surfaceHi)
    }
    loadingBar = bar
    col.addView(bar, LinearLayout.LayoutParams(dp(Tokens.Size.dialogMaxWidth) / 2,
        ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(Tokens.Space.xxl) })
    val pct = tv("", Tokens.Type.small, pal.text2, mono = true, gravity = Gravity.CENTER)
        .apply { setPadding(0, dp(Tokens.Space.lg), 0, 0); visibility = View.GONE }
    loadingPct = pct
    col.addView(pct)
    return FrameLayout(this).apply {
        addView(col, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }
}
