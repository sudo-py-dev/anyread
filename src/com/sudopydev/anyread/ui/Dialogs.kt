package com.sudopydev.anyread

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

// Dialog standard (user clear-recents screenshot): short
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
