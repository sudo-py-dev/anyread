package com.sudopydev.glassreader

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

data class MenuItem(val label: String, val icon: String?, val danger: Boolean = false,
                    val header: Boolean = false,
                    val action: () -> Unit)

// Clean anchored menu: solid quiet panel, plain rows, hairlines.
fun MainActivity.showMenu(anchor: View, items: List<MenuItem>) {
    if (activeOverlayDismiss != null) return // double-tap: one overlay
    val menuGeneration = screenGeneration
    val keyboardTarget = captureKeyboardTarget()
    hideKeyboard()
    val overlay = FrameLayout(this)
    // Physical coordinates (v1.5.2 root cause): overlay must NOT
    // inherit RTL, or FrameLayout mirrors the left margin and the
    // menu pins to the wrong edge, disconnected from its button.
    overlay.layoutDirection = View.LAYOUT_DIRECTION_LTR
    overlay.setBackgroundColor(pal.scrimMenu)
    val panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.md), dp(Tokens.Space.md), dp(Tokens.Space.md), dp(Tokens.Space.md))
        background = GradientDrawable().apply {
            // User menu example: large rounded grey card #2C2C2E,
            // hairline stroke #4B4B4D, no dividers.
            cornerRadius = dpF(Tokens.Radius.menu); setColor(pal.surface)
            setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
        }
        elevation = dpF(Tokens.Elevation.menu)
    }
    var closing = false
    fun dismiss(after: (() -> Unit)? = null, restore: Boolean = true) {
        if (closing) return; closing = true
        activeOverlayDismiss = null
        val done = { hideKeyboard(); after?.invoke(); if (restore) restoreKeyboard(keyboardTarget) }
        if (!motionEnabled()) { contentHost.removeView(overlay); done(); return }
        overlay.animate().alpha(0f).setDuration(Tokens.Motion.exitMs)
            .setInterpolator(exitInterpolator()).start()
        panel.animate().translationY(dpF(Tokens.Motion.menuSlideDp))
            .scaleX(Tokens.Motion.menuScale).scaleY(Tokens.Motion.menuScale).alpha(0f)
            .setDuration(Tokens.Motion.exitMs).setInterpolator(exitInterpolator())
            .withEndAction { contentHost.removeView(overlay); done() }
            .start()
    }
    activeOverlayDismiss = { dismiss() }
    items.forEach { item ->
        // Checkmark / dirty dot are END elements, not label text.
        val checked = item.label.endsWith("  ✓")
        val dirty = item.label.endsWith("  ●")
        val cleanLabel = item.label.removeSuffix("  ✓").removeSuffix("  ●")
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutDirection = uiLayoutDirection()
            setPadding(dp(Tokens.Space.page), dp(Tokens.Space.xxl), dp(Tokens.Space.page), dp(Tokens.Space.xxl))
            minimumHeight = dp(Tokens.Size.menuRow.toFloat())
            if (!item.header) {
                background = stateLayerBg(Tokens.Radius.chip)
                m3Button(cleanLabel)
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
        row.addView(tv(bidi(cleanLabel),
            if (item.header) Tokens.Type.label else Tokens.Type.bodyPlus, fg).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (checked) {
            row.addView(IconView(this, "check", pal.text),
                LinearLayout.LayoutParams(dp(Tokens.Icon.menu), dp(Tokens.Icon.menu)).apply {
                    marginStart = dp(Tokens.Space.xl) })
        } else if (dirty) {
            row.addView(tv("●", Tokens.Type.caption, pal.text).apply {
                setPadding(dp(Tokens.Space.xl), 0, 0, 0)
            })
        }
        if (!item.header) row.setOnClickListener {
            // Action dies if the screen changed since the menu
            // opened (back navigation raced the tap).
            dismiss({
                if (menuGeneration == screenGeneration) item.action()
            }, restore = false) }
        panel.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    val loc = IntArray(2); anchor.getLocationOnScreen(loc)
    val rootLoc = IntArray(2); contentHost.getLocationOnScreen(rootLoc)
    // Content width: measure rows, floor 200dp, cap 280dp.
    val margin = dp(Tokens.Space.xxxl)
    val maxW = minOf(dp(Tokens.Size.menuMaxWidth.toFloat()),
        maxOf(dp(Tokens.Size.menuMinWidth.toFloat()), contentHost.width - 2 * margin))
    panel.measure(View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
    val width = MenuAnchor.width(panel.measuredWidth,
        dp(Tokens.Size.menuMinWidth.toFloat()), dp(Tokens.Size.menuMaxWidth.toFloat()),
        contentHost.width, margin)
    val rtl = Strings.hebrew // app language, not system locale
    val x = MenuAnchor.x(loc[0] - rootLoc[0], anchor.width, width,
        contentHost.width, margin, rtl)
    val anchorY = loc[1] - rootLoc[1]
    val estHeight = dp(Tokens.Size.pillHeight.toFloat()) * items.size + dp(Tokens.Space.xl)
    val below = anchorY + anchor.height + dp(Tokens.Space.md)
    val y = if (below + estHeight > contentHost.height - dp(Tokens.Space.xxxl))
        maxOf(dp(Tokens.Space.xxxl), anchorY - estHeight - dp(Tokens.Space.md)) else below
    val lp = FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT,
        Gravity.TOP or Gravity.LEFT) // physical, never START
    lp.setMargins(x, y, 0, 0)
    overlay.addView(panel, lp)
    overlay.setOnClickListener { dismiss() }
    contentHost.addView(overlay, matchParent())
    panel.pivotX = if (rtl) 0f else width.toFloat() // grow from anchor side
    panel.pivotY = if (y < anchorY) estHeight.toFloat() else 0f
    if (motionEnabled()) {
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(Tokens.Motion.menuMs)
            .setInterpolator(enterInterpolator()).start()
        panel.scaleX = Tokens.Motion.menuScale; panel.scaleY = Tokens.Motion.menuScale
        panel.alpha = 0f; panel.translationY = dpF(Tokens.Motion.menuSlideDp)
        panel.animate().scaleX(1f).scaleY(1f).alpha(1f).translationY(0f)
            .setDuration(Tokens.Motion.menuMs)
            .setInterpolator(enterInterpolator()).start()
    }
}

// Dialog standard (v1.5.2, user clear-recents screenshot): short
// title at UI start, description under it (or title-only), TWO
// equal-width action buttons IN A ROW: cancel grey + confirm
// (destructive = red). RTL mirrors the row order. Single-action
// dialogs (errors/info) get one full-width button in the same row.
// No stacked centered pill + text button anywhere.
fun MainActivity.showDialog(title: String, body: String, primaryLabel: String,
               primary: () -> Unit, secondaryLabel: String? = Strings["cancel"],
               danger: Boolean = false,
               secondaryAction: (() -> Unit)? = null) {
    if (activeOverlayDismiss != null) return // double-tap: one overlay
    val dialogGeneration = screenGeneration
    val keyboardTarget = captureKeyboardTarget()
    hideKeyboard()
    val overlay = FrameLayout(this)
    overlay.layoutDirection = View.LAYOUT_DIRECTION_LTR // physical
    overlay.setBackgroundColor(pal.scrimDialog)
    val panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.block), dp(Tokens.Size.dialogPadTop), dp(Tokens.Space.block), dp(Tokens.Space.block))
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.dialog); setColor(pal.surface)
            setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
        }
        elevation = dpF(Tokens.Elevation.dialog)
    }
    panel.addView(tv(bidi(title), Tokens.Type.dialogTitle, pal.text, bold = true))
    if (body.isNotBlank()) {
        panel.addView(tv(body, Tokens.Type.body, pal.text2).apply {
            setPadding(0, dp(Tokens.Space.lg), 0, 0); setLineSpacing(dpF(Tokens.Space.xs), 1f)
        })
    }
    var closing = false
    fun dismiss(after: (() -> Unit)? = null, restore: Boolean = true) {
        if (closing) return; closing = true
        activeOverlayDismiss = null
        val done = { hideKeyboard(); after?.invoke(); if (restore) restoreKeyboard(keyboardTarget) }
        if (!motionEnabled()) { contentHost.removeView(overlay); done(); return }
        overlay.animate().alpha(0f).setDuration(Tokens.Motion.exitMs)
            .setInterpolator(exitInterpolator()).start()
        panel.animate().translationY(dpF(Tokens.Motion.dialogSlideDp))
            .scaleX(Tokens.Motion.dialogScale).scaleY(Tokens.Motion.dialogScale).alpha(0f)
            .setDuration(Tokens.Motion.exitMs).setInterpolator(exitInterpolator())
            .withEndAction { contentHost.removeView(overlay); done() }
            .start()
    }
    activeOverlayDismiss = { dismiss() }
    fun dialogButton(label: String, fill: Int, fg: Int, action: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            layoutDirection = uiLayoutDirection()
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.pill); setColor(fill)
            }
            addView(tv(bidi(label), Tokens.Type.label, fg, bold = true,
                gravity = Gravity.CENTER).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(Tokens.Space.md), dp(Tokens.Space.xl),
                    dp(Tokens.Space.md), dp(Tokens.Space.xl))
            })
            m3Button(label); tooltipText = null
            pressSpring()
            setOnClickListener { action() }
        }
    val buttonRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection() // RTL: cancel right, confirm left
    }
    if (secondaryLabel != null) {
        buttonRow.addView(
            dialogButton(secondaryLabel, pal.surfaceHi, pal.text) {
                val act = secondaryAction
                if (act != null) dismiss({
                    if (dialogGeneration == screenGeneration) act()
                }, restore = false) else dismiss()
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        buttonRow.addView(space(dp(Tokens.Space.xl), 1))
    }
    buttonRow.addView(
        dialogButton(primaryLabel,
            if (danger) pal.danger else pal.accent,
            if (danger) pal.onDanger else pal.onAccent) {
            dismiss({
                if (dialogGeneration == screenGeneration) primary()
            }, restore = false) },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    panel.addView(buttonRow, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(Tokens.Space.section)
    })
    val lp = FrameLayout.LayoutParams(
        minOf(dp(Tokens.Size.dialogMaxWidth), contentHost.width - dp(Tokens.Size.touchMin.toFloat())), ViewGroup.LayoutParams.WRAP_CONTENT,
        Gravity.CENTER)
    overlay.addView(panel, lp)
    overlay.setOnClickListener { dismiss() }
    panel.setOnClickListener { }
    contentHost.addView(overlay, matchParent())
    if (motionEnabled()) {
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(Tokens.Motion.dialogMs)
            .setInterpolator(enterInterpolator()).start()
        panel.scaleX = Tokens.Motion.dialogScale; panel.scaleY = Tokens.Motion.dialogScale
        panel.alpha = 0f; panel.translationY = dpF(Tokens.Motion.dialogSlideDp)
        panel.animate().scaleX(1f).scaleY(1f).alpha(1f).translationY(0f)
            .setDuration(Tokens.Motion.dialogMs)
            .setInterpolator(enterInterpolator()).start()
    }
}
