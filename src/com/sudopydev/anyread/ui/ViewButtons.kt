package com.sudopydev.anyread

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

// M3 button semantics for every tappable control: accessibility
// label describes the action, tooltip (long-press/hover) repeats
// it for icon-only buttons, keyboard/switch focusable but never
// touch-focusable (touch focus stole the editor keyboard).
fun View.m3Button(desc: String) {
    contentDescription = desc
    tooltipText = desc
    a11yRole(A11yRole.BUTTON)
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
// the background, reference style. Surface only as press sheen.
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

private fun MainActivity.topRow(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
    layoutDirection = uiLayoutDirection()
    setPadding(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), 0)
}

private fun MainActivity.topCircleParams() = LinearLayout.LayoutParams(
    dp(Sizing.TOP_CIRCLE_DP.toFloat()), dp(Sizing.TOP_CIRCLE_DP.toFloat()))

// Reference top row: circle left, centered title, circle right. No bar,
// no subtitle. Callers keep file info in the overflow menu.
fun MainActivity.makeTopBar(title: String, subtitle: String?, back: (() -> Unit)?,
               actions: List<View>): LinearLayout {
    val left = back?.let { action ->
        iconButton("back", Strings["back"]) { action() }.apply {
            if (Strings.hebrew) rotationY = 180f
        }
    }
    return makeTopBarCustom(title, left, actions.firstOrNull()).apply {
        for (extra in actions.drop(1)) addView(extra, topCircleParams())
        if (subtitle != null) getChildAt(1).contentDescription = "$title, $subtitle"
    }
}

// Top row variant with custom circles (home: settings on the right).
fun MainActivity.makeTopBarCustom(title: String, left: View?, right: View?): LinearLayout {
    val row = topRow()
    fun side(view: View?) = row.addView(
        view ?: space(1, 1), topCircleParams())
    side(left)
    row.addView(tv(bidi(title), Tokens.Type.title, pal.text, bold = true, gravity = Gravity.CENTER).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE
        a11yHeading()
        // Title lives BETWEEN the circles: gap both sides, never
        // running under them (long Hebrew DOCX name screenshot).
        setPadding(dp(Tokens.Space.xl), 0, dp(Tokens.Space.xl), 0)
    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    side(right)
    return row
}

// Settings subpage header (user reference): back chevron in
// a grey circle at the start, title start-aligned next to it.
// LinearLayout + layoutDirection mirrors it in Hebrew RTL: circle
// and title move to the right, chevron flips to point right.
fun MainActivity.makeSubpageTopBar(title: String, back: () -> Unit): LinearLayout {
    val row = topRow()
    val btn = iconButton("chevL", Strings["back"], iconDp = Tokens.Icon.chevron) { back() }
    if (Strings.hebrew) btn.rotationY = 180f
    row.addView(btn, topCircleParams())
    row.addView(space(dp(Tokens.Space.xxxl), 1))
    row.addView(tv(title, Tokens.Type.headline, pal.text, bold = false).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        a11yHeading()
        setPaddingRelative(0, 0, dp(Tokens.Space.xl), 0)
    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    return row
}
