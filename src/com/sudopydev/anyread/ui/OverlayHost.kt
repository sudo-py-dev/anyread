package com.sudopydev.anyread

import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/** One menu row. [checked] makes it a checkable option (announced with
 *  its state), [dirty] shows the unsaved dot. */
data class MenuItem(val label: String, val icon: String?, val danger: Boolean = false,
                    val header: Boolean = false,
                    val checked: Boolean? = null,
                    val dirty: Boolean = false,
                    val action: () -> Unit)

/** Start scale and slide distance of an overlay panel. */
internal class OverlayMotion(val scale: Float, val slideDp: Float, val enterMs: Long)

internal val MENU_MOTION = OverlayMotion(Tokens.Motion.menuScale,
    Tokens.Motion.menuSlideDp, Tokens.Motion.menuMs)
internal val DIALOG_MOTION = OverlayMotion(Tokens.Motion.dialogScale,
    Tokens.Motion.dialogSlideDp, Tokens.Motion.dialogMs)

/**
 * The scrim layer shared by menus and dialogs: one at a time, above
 * everything, screen behind it hidden from assistive tech and keyboard
 * focus, padded like the content so panels avoid bars and keyboard.
 */
internal class OverlayHost(val act: MainActivity, scrim: Int, val motion: OverlayMotion) {
    val overlay = FrameLayout(act)
    val keyboardTarget = act.captureKeyboardTarget()
    private lateinit var panel: View
    private var closing = false

    init {
        act.hideKeyboard()
        // Physical coordinates (root cause): overlay must NOT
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
internal fun MainActivity.panelBg(radiusDp: Float) = GradientDrawable().apply {
    cornerRadius = dpF(radiusDp); setColor(pal.surface)
    setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
}
