package com.sudopydev.glassreader

import android.view.View
import android.view.WindowInsets

// contentHost is padded by the real system bars, cutout and keyboard,
// so everything inside it (top row, floating pill, content) is laid out
// from its own edges and follows rotation without being rebuilt.

/** Space the floating top row takes above scrolling content. */
fun MainActivity.topInset() = dp(Tokens.Space.md) + dp(Tokens.Size.topInsetExtra)

/** Space the floating bottom pill takes below scrolling content. */
fun MainActivity.bottomInset() = dp(Sizing.contentBottomClearanceDp(0).toFloat())

/** Edge to edge, with bar icons readable on the current theme. */
@Suppress("DEPRECATION")
fun MainActivity.applySystemBars() {
    window.statusBarColor = Tokens.transparent
    window.navigationBarColor = Tokens.transparent
    window.decorView.systemUiVisibility =
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            if (pal.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
}

fun MainActivity.installImeInsets() {
    root.setOnApplyWindowInsetsListener { _, insets ->
        applyContentInsets(insets)
        insets
    }
    root.requestApplyInsets()
}

private fun MainActivity.applyContentInsets(insets: WindowInsets) {
    if (android.os.Build.VERSION.SDK_INT >= 30) {
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or
            WindowInsets.Type.displayCutout())
        val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
        navInsetPx = bars.bottom
        // The keyboard covers the navigation bar: the larger one wins,
        // adding both left a dead strip above the keyboard.
        contentHost.setPadding(bars.left, bars.top, bars.right,
            maxOf(ime, navInsetPx))
    } else {
        @Suppress("DEPRECATION")
        contentHost.setPadding(insets.systemWindowInsetLeft,
            insets.systemWindowInsetTop, insets.systemWindowInsetRight,
            insets.systemWindowInsetBottom)
    }
    // An open dialog with an input follows the keyboard too.
    overlayView?.setPadding(contentHost.paddingLeft, contentHost.paddingTop,
        contentHost.paddingRight, contentHost.paddingBottom)
}
