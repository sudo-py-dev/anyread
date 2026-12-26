package com.sudopydev.anyread

import android.content.Intent
import android.content.res.Configuration

fun MainActivity.closeSession() {
    destroyed = true
    openGeneration++ // loads still running deliver nothing
    try { screenTeardown?.invoke() } catch (e: Exception) { }
    screenTeardown = null
    activePending?.cancelled = true
    ui.removeCallbacksAndMessages(null)
    if (isFinishing) clearRunningMarker()
    io.shutdownNow()
    saveExecutor.shutdown() // a save in flight still completes
    pdfExecutor.shutdown() // queued renderer close still runs
}

fun MainActivity.updateConfiguration(newConfig: Configuration) {
    val old = lastConfig
    lastConfig = Configuration(newConfig)
    motionCacheAt = 0 // animator scale may have changed too
    if (old == null) return
    val uiModeChanged = (old.uiMode and Configuration.UI_MODE_NIGHT_MASK) !=
        (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK)
    val fontChanged = old.fontScale != newConfig.fontScale
    val densityChanged = old.densityDpi != newConfig.densityDpi
    val localeChanged = old.locales != newConfig.locales
    if (uiModeChanged || fontChanged || densityChanged || localeChanged) {
        // Theme/font/density/language: rebuild the tree, preserving the
        // current document screen (editor text/dirty, PDF page).
        rebuild()
    }
    // Rotation/resize: layout adapts in place; anchored overlays
    // would point at stale coordinates, so close them.
    activeOverlayDismiss?.invoke()
    root.requestApplyInsets()
}

fun MainActivity.acceptNewDocumentIntent(intent: Intent) {
    // Launcher re-tap: nothing to open, so nothing to discard.
    if (!opensDocument(intent)) return
    setIntent(intent)
    // Dirty editor must confirm before a new file replaces it.
    val guard = leaveGuard
    if (guard != null) guard { handleIntent(intent) }
    else handleIntent(intent)
}

fun MainActivity.saveScreenSnapshot(outState: android.os.Bundle) {
    // State is saved before onDestroy: a picker still open now
    // counts, or its answer finds no editor after process death.
    outState.putBoolean("awaitingSaveAs",
        awaitingSaveAs || pendingSaveAs != null)
    try { stateProvider?.invoke()?.let { outState.putBundle("screenState", it) } }
    catch (e: Exception) { /* state too large etc: reopen by intent */ }
}
