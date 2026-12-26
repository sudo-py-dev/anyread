package com.sudopydev.anyread

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Rounded grey search input (sampled surface + stroke): icon at the
 *  start, [input], optional [count] at the end. Mirrors in RTL. */
private fun MainActivity.searchPill(input: android.widget.EditText,
                                    count: TextView? = null): LinearLayout {
    input.setTextColor(pal.text); input.setHintTextColor(pal.placeholder)
    input.setBackgroundColor(Tokens.transparent)
    // Placeholder/cursor/typed text start at the UI start side in
    // both directions; X circle sits at the end (row mirrors).
    input.layoutDirection = uiLayoutDirection()
    input.textDirection = uiTextDirection()
    input.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
    input.gravity = Gravity.START or Gravity.CENTER_VERTICAL
    // Whole pill height is the touch target.
    input.minimumHeight = dp(Tokens.Size.touchMin.toFloat())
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
    pill.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    if (count != null) {
        count.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        pill.addView(count, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = dp(Tokens.Space.md) })
    }
    return pill
}

/** Search on a list: pill plus X as a SEPARATE circle outside it. */
fun MainActivity.searchPillRow(input: android.widget.EditText, onClose: () -> Unit): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
    }
    row.addView(searchPill(input), LinearLayout.LayoutParams(0, dp(Sizing.PILL_HEIGHT_DP.toFloat()), 1f))
    row.addView(space(dp(Tokens.Space.xl), 1))
    row.addView(iconButton("close", Strings["clear"], iconDp = Tokens.Icon.pill,
        onClick = onClose), LinearLayout.LayoutParams(
        dp(Sizing.PILL_HEIGHT_DP.toFloat()), dp(Sizing.PILL_HEIGHT_DP.toFloat())))
    return row
}

/**
 * Search mode replaces the bottom pill (user screenshot:
 * three stacked rows over text). ONE line: X circle + search pill
 * (search icon inside start, count inside end) + prev/next compact
 * circles. Narrow screens (<360dp) get a second slim row with
 * prev/next at the end. Row mirrors in RTL.
 */
fun MainActivity.searchModeBar(input: android.widget.EditText, count: TextView,
                  prev: () -> Unit, next: () -> Unit,
                  onClose: () -> Unit): LinearLayout {
    fun circle(icon: String, desc: String, action: () -> Unit): FrameLayout =
        iconButton(icon, desc, iconDp = Tokens.Icon.pill, onClick = action)
    val pill = searchPill(input, count)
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
