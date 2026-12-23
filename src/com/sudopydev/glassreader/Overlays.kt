package com.sudopydev.glassreader

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** One menu row. [checked] makes it a checkable option (announced with
 *  its state), [dirty] shows the unsaved dot. */
data class MenuItem(val label: String, val icon: String?, val danger: Boolean = false,
                    val header: Boolean = false,
                    val checked: Boolean? = null,
                    val dirty: Boolean = false,
                    val action: () -> Unit)

/** Start scale and slide distance of an overlay panel. */
private class OverlayMotion(val scale: Float, val slideDp: Float, val enterMs: Long)

private val MENU_MOTION = OverlayMotion(Tokens.Motion.menuScale,
    Tokens.Motion.menuSlideDp, Tokens.Motion.menuMs)
private val DIALOG_MOTION = OverlayMotion(Tokens.Motion.dialogScale,
    Tokens.Motion.dialogSlideDp, Tokens.Motion.dialogMs)

/**
 * The scrim layer shared by menus and dialogs: one at a time, above
 * everything, screen behind it hidden from assistive tech and keyboard
 * focus, padded like the content so panels avoid bars and keyboard.
 */
private class OverlayHost(val act: MainActivity, scrim: Int, val motion: OverlayMotion) {
    val overlay = FrameLayout(act)
    val keyboardTarget = act.captureKeyboardTarget()
    private lateinit var panel: View
    private var closing = false

    init {
        act.hideKeyboard()
        // Physical coordinates (v1.5.2 root cause): overlay must NOT
        // inherit RTL, or FrameLayout mirrors the left margin and the
        // menu pins to the wrong edge, disconnected from its button.
        overlay.layoutDirection = View.LAYOUT_DIRECTION_LTR
        overlay.setBackgroundColor(scrim)
        val host = act.contentHost
        overlay.setPadding(host.paddingLeft, host.paddingTop,
            host.paddingRight, host.paddingBottom)
        overlay.setOnClickListener { dismiss() }
        overlay.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    val availableWidth: Int
        get() = act.root.width - overlay.paddingLeft - overlay.paddingRight
    val availableHeight: Int
        get() = act.root.height - overlay.paddingTop - overlay.paddingBottom

    fun show(content: View, lp: FrameLayout.LayoutParams, title: String) {
        panel = content
        if (android.os.Build.VERSION.SDK_INT >= 28)
            panel.accessibilityPaneTitle = title
        overlay.addView(panel, lp)
        act.overlayView = overlay
        act.activeOverlayDismiss = { dismiss() }
        act.contentHost.importantForAccessibility =
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        act.contentHost.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        act.root.addView(overlay, act.matchParent())
        if (!act.motionEnabled()) return
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(motion.enterMs)
            .setInterpolator(act.enterInterpolator()).start()
        panel.scaleX = motion.scale; panel.scaleY = motion.scale
        panel.alpha = 0f; panel.translationY = act.dpF(motion.slideDp)
        panel.animate().scaleX(1f).scaleY(1f).alpha(1f).translationY(0f)
            .setDuration(motion.enterMs)
            .setInterpolator(act.enterInterpolator()).start()
    }

    /** Close, then run [after]. Focus and keyboard return to where the
     *  user was typing only when nothing else was chosen ([restore]). */
    fun dismiss(after: (() -> Unit)? = null, restore: Boolean = true) {
        if (closing) return
        closing = true
        // The screen may already have dropped this overlay.
        if (act.overlayView !== overlay) return
        act.activeOverlayDismiss = null
        act.overlayView = null
        act.contentHost.importantForAccessibility =
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        act.contentHost.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        val done = {
            act.root.removeView(overlay)
            act.hideKeyboard()
            after?.invoke()
            val next = act.queuedDialog
            act.queuedDialog = null
            if (next != null) next()
            else if (restore) act.restoreKeyboard(keyboardTarget)
        }
        if (!act.motionEnabled()) { done(); return }
        overlay.animate().alpha(0f).setDuration(Tokens.Motion.exitMs)
            .setInterpolator(act.exitInterpolator()).start()
        panel.animate().translationY(act.dpF(motion.slideDp))
            .scaleX(motion.scale).scaleY(motion.scale).alpha(0f)
            .setDuration(Tokens.Motion.exitMs).setInterpolator(act.exitInterpolator())
            .withEndAction { done() }
            .start()
    }
}

/** Quiet solid card shared by menus and dialogs. */
private fun MainActivity.panelBg(radiusDp: Float) = GradientDrawable().apply {
    cornerRadius = dpF(radiusDp); setColor(pal.surface)
    setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
}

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

// Dialog standard (v1.5.2, user clear-recents screenshot): short
// title at UI start, description under it (or title-only), TWO
// equal-width action buttons IN A ROW: cancel grey + confirm
// (destructive = red). RTL mirrors the row order. Single-action
// dialogs (errors/info) get one full-width button in the same row.
// The buttons stay visible; title, body and [content] scroll when the
// screen is short or the font large.
fun MainActivity.showDialog(title: String, body: String, primaryLabel: String,
               primary: () -> Unit, secondaryLabel: String? = Strings["cancel"],
               danger: Boolean = false,
               content: View? = null,
               secondaryAction: (() -> Unit)? = null) {
    val dialogGeneration = screenGeneration
    if (activeOverlayDismiss != null || overlayView != null) {
        // Something is open already (a menu, or this very dialog on a
        // double tap). A failed save must not vanish: show it next.
        if (dialogTitle != title) queuedDialog = {
            if (dialogGeneration == screenGeneration) showDialog(title, body,
                primaryLabel, primary, secondaryLabel, danger, content,
                secondaryAction)
        }
        return
    }
    dialogTitle = title
    val host = OverlayHost(this, pal.scrimDialog, DIALOG_MOTION)
    val panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.block), dp(Tokens.Size.dialogPadTop), dp(Tokens.Space.block), dp(Tokens.Space.block))
        background = panelBg(Tokens.Radius.dialog)
        elevation = dpF(Tokens.Elevation.dialog)
        isClickable = true // taps on the card are not taps outside
        isFocusable = false
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { dialogTitle = null }
        })
    }
    val message = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    message.addView(tv(bidi(title), Tokens.Type.dialogTitle, pal.text, bold = true)
        .apply { a11yHeading() })
    if (body.isNotBlank()) {
        message.addView(tv(body, Tokens.Type.body, pal.text2).apply {
            setPadding(0, dp(Tokens.Space.lg), 0, 0); setLineSpacing(dpF(Tokens.Space.xs), 1f)
        })
    }
    if (content != null) message.addView(content, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    panel.addView(ScrollView(this).apply {
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        addView(message)
    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

    fun dialogButton(label: String, fill: Int, fg: Int, action: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            layoutDirection = uiLayoutDirection()
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.pill); setColor(fill)
            }
            foreground = stateLayerBg(Tokens.Radius.pill)
            addView(tv(bidi(label), Tokens.Type.label, fg, bold = true,
                gravity = Gravity.CENTER).apply {
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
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
                if (act != null) host.dismiss({
                    if (dialogGeneration == screenGeneration) act()
                }, restore = false) else host.dismiss()
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        buttonRow.addView(space(dp(Tokens.Space.xl), 1))
    }
    val confirm = {
        host.dismiss({
            if (dialogGeneration == screenGeneration) primary()
        }, restore = false)
    }
    buttonRow.addView(
        dialogButton(primaryLabel,
            if (danger) pal.dangerFill else pal.accent,
            if (danger) pal.onDanger else pal.onAccent, confirm),
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    panel.addView(buttonRow, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(Tokens.Space.section)
    })
    // Keyboard "Done" in a dialog input confirms, like the button.
    (content as? android.widget.EditText)?.setOnEditorActionListener { _, id, _ ->
        if (id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
            confirm(); true
        } else false
    }
    val lp = FrameLayout.LayoutParams(
        minOf(dp(Tokens.Size.dialogMaxWidth), host.availableWidth - dp(Tokens.Size.touchMin.toFloat())),
        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
    lp.topMargin = dp(Tokens.Space.xxxl); lp.bottomMargin = dp(Tokens.Space.xxxl)
    host.show(panel, lp, title)
}
