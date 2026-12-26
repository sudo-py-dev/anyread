package com.sudopydev.anyread

import android.content.res.Configuration
import android.widget.FrameLayout

fun MainActivity.applyTheme() {
    val systemDark = (resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    val dark = SettingsLogic.isDark(themeMode, systemDark)
    pal = Palette(dark, blackBg = darkStyle == "black")
}

// Live-apply appearance/language: rebuild the whole view tree with
// the new palette/direction, staying on the same settings screen.
// No activity restart, no flash of the wrong theme.
fun MainActivity.rebuild() {
    suppressNextTransition = true // theme/language live-apply: no motion, no glitch
    // Capture document state + tear down old screen resources
    // (PDF renderer, WebView) BEFORE the tree is replaced.
    val docState = if (currentScreen in setOf("editor", "pdf", "office")) {
        snapshotFullText = true
        try { stateProvider?.invoke() } catch (e: Exception) { null }
        finally { snapshotFullText = false }
    } else null
    // The old editor's callback would save its own, detached text.
    if (pendingSaveAs != null) { pendingSaveAs = null; awaitingSaveAs = true }
    try { screenTeardown?.invoke() } catch (e: Exception) { }
    screenTeardown = null; leaveGuard = null; stateProvider = null
    saveAsHandler = null
    activeOverlayDismiss = null; queuedDialog = null; overlayView = null
    applyLanguage()
    applyTheme()
    root.removeAllViews()
    root.addView(BackgroundView(this, pal), matchParent())
    contentHost = FrameLayout(this)
    root.addView(contentHost, matchParent())
    root.layoutDirection = uiLayoutDirection()
    root.requestApplyInsets()
    applySystemBars()
    when (currentScreen) {
        "settings" -> showSettings()
        "crash" -> showCrashReport(false, backToSettings = crashFromSettings)
        "appearance" -> showAppearance()
        "language" -> showLanguage()
        "encoding" -> showEncoding()
        "whatsNew" -> showWhatsNew()
        "helpCenter" -> showHelpCenter()
        "legal" -> showLegal()
        "editor", "pdf", "office" -> {
            if (docState == null || !restoreState(docState)) showHome()
            carriedHistory = null; carriedOffice = null
        }
        else -> showHome()
    }
}
