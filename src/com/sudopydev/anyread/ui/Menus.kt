package com.sudopydev.anyread

import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

private fun MainActivity.menuRow(item: MenuItem): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.page), dp(Tokens.Space.xxl), dp(Tokens.Space.page), dp(Tokens.Space.xxl))
        minimumHeight = dp(Tokens.Size.menuRow.toFloat())
        if (!item.header) {
            background = stateLayerBg(Tokens.Radius.chip)
            m3Button(item.label + if (item.dirty) ", " + Strings["unsaved"] else "")
            item.checked?.let { on -> a11yRole(A11yRole.CHECKBOX) { on } }
        }
        tooltipText = null // visible label needs no tooltip
    }
    val fg = when {
        item.danger -> pal.danger
        item.header -> pal.text2
        else -> pal.text
    }
    if (item.icon != null) {
        row.addView(IconView(this, item.icon, if (item.danger) fg else pal.text2),
            LinearLayout.LayoutParams(dp(Tokens.Icon.menu), dp(Tokens.Icon.menu)).apply { marginEnd = dp(Tokens.Space.xxl) })
    }
    row.addView(tv(bidi(item.label),
        if (item.header) Tokens.Type.label else Tokens.Type.bodyPlus, fg).apply {
        maxLines = 2; ellipsize = TextUtils.TruncateAt.END
    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    // Checkmark / dirty dot are END elements, not label text.
    if (item.checked == true) {
        row.addView(IconView(this, "check", pal.text),
            LinearLayout.LayoutParams(dp(Tokens.Icon.menu), dp(Tokens.Icon.menu)).apply {
                marginStart = dp(Tokens.Space.xl) })
    } else if (item.dirty) {
        row.addView(tv("●", Tokens.Type.caption, pal.text).apply {
            setPaddingRelative(dp(Tokens.Space.xl), 0, 0, 0)
        })
    }
    return row
}

// Clean anchored menu: solid quiet panel, plain rows, no dividers.
// Taller than the screen (landscape, large font) it scrolls.
fun MainActivity.showMenu(anchor: View, items: List<MenuItem>) {
    if (activeOverlayDismiss != null) return // double-tap: one overlay
    val menuGeneration = screenGeneration
    val host = OverlayHost(this, pal.scrimMenu, MENU_MOTION)
    val rows = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.md), dp(Tokens.Space.md), dp(Tokens.Space.md), dp(Tokens.Space.md))
    }
    for (item in items) {
        val row = menuRow(item)
        if (!item.header) row.setOnClickListener {
            // Action dies if the screen changed since the menu
            // opened (back navigation raced the tap).
            host.dismiss({
                if (menuGeneration == screenGeneration) item.action()
            }, restore = false)
        }
        rows.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    val panel = ScrollView(this).apply {
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        background = panelBg(Tokens.Radius.menu)
        clipToOutline = true
        elevation = dpF(Tokens.Elevation.menu)
        addView(rows)
    }

    val margin = dp(Tokens.Space.xxxl)
    // Content width: measure rows, floor 200dp, cap 280dp.
    val maxW = minOf(dp(Tokens.Size.menuMaxWidth.toFloat()),
        maxOf(dp(Tokens.Size.menuMinWidth.toFloat()), host.availableWidth - 2 * margin))
    val anyHeight = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    panel.measure(View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST), anyHeight)
    val width = MenuAnchor.width(panel.measuredWidth,
        dp(Tokens.Size.menuMinWidth.toFloat()), dp(Tokens.Size.menuMaxWidth.toFloat()),
        host.availableWidth, margin)
    panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), anyHeight)
    val height = minOf(panel.measuredHeight, host.availableHeight - 2 * margin)

    val loc = IntArray(2); anchor.getLocationInWindow(loc)
    val rootLoc = IntArray(2); root.getLocationInWindow(rootLoc)
    val rtl = Strings.hebrew // app language, not system locale
    val x = MenuAnchor.x(loc[0] - rootLoc[0] - host.overlay.paddingLeft,
        anchor.width, width, host.availableWidth, margin, rtl)
    val anchorY = loc[1] - rootLoc[1] - host.overlay.paddingTop
    val y = MenuAnchor.y(anchorY, anchor.height, height,
        host.availableHeight, margin, dp(Tokens.Space.md))
    val lp = FrameLayout.LayoutParams(width, height,
        Gravity.TOP or Gravity.LEFT) // physical, never START
    lp.setMargins(x, y, 0, 0)
    panel.pivotX = if (rtl) 0f else width.toFloat() // grow from anchor side
    panel.pivotY = if (y < anchorY) height.toFloat() else 0f
    host.show(panel, lp, Strings["more"])
}
