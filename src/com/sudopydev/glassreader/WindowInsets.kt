package com.sudopydev.glassreader

import android.os.Build
import android.widget.FrameLayout

fun MainActivity.statusBarHeight(): Int {
    if (statusBarId == -2)
        statusBarId = resources.getIdentifier("status_bar_height", "dimen", "android")
    return if (statusBarId > 0) resources.getDimensionPixelSize(statusBarId)
    else dp(Tokens.Space.section)
}

fun MainActivity.navBarHeight(): Int {
    // Real inset wins: the dimen overestimates gesture navigation,
    // which floated the pill high with dead space under it (v1.4.0).
    if (navInsetPx >= 0) return navInsetPx
    if (navBarId == -2)
        navBarId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
    return if (navBarId > 0) resources.getDimensionPixelSize(navBarId)
    else dp(Tokens.Space.page)
}

fun MainActivity.topInset() = statusBarHeight() + dp(Tokens.Size.topInsetExtra)

fun MainActivity.bottomInset() = navBarHeight() + dp((Sizing.PILL_BOTTOM_MARGIN_DP + Sizing.PILL_HEIGHT_DP + Sizing.PILL_CONTENT_GAP_DP).toFloat())

// Lift content (editor, bottom pill, find pill) above the keyboard.
fun MainActivity.installImeInsets() {
    root.setOnApplyWindowInsetsListener { _, insets ->
        val ime = if (android.os.Build.VERSION.SDK_INT >= 30) {
            insets.getInsets(android.view.WindowInsets.Type.ime()).bottom
        } else {
            @Suppress("DEPRECATION") insets.systemWindowInsetBottom
        }
        contentHost.setPadding(0, 0, 0, ime)
        val nav = if (android.os.Build.VERSION.SDK_INT >= 30) {
            insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
        } else {
            @Suppress("DEPRECATION") insets.systemWindowInsetBottom
        }
        if (nav != navInsetPx) {
            navInsetPx = nav
            // Re-anchor the floating pill to the real bottom inset.
            (bottomBar?.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.bottomMargin = navBarHeight() + dp(Sizing.PILL_BOTTOM_MARGIN_DP.toFloat())
                bottomBar?.layoutParams = lp
            }
        }
        insets
    }
    root.requestApplyInsets()
}
