package com.sudopydev.anyread

import android.os.Bundle

fun MainActivity.loadInitialScreen(savedInstanceState: Bundle?) {
    // Restored state wins: never replay the original intent after
    // recreation/process death (it would drop restored edits).
    // After a crash: clean report screen first, never auto-reopen
    // the crashing screen (no crash loop). Restore is explicit.
    val javaPending = prefs.getBoolean("crashPending", false)
    val prevCrumb = readBreadcrumb()
    val unclean = CrashReport.shouldReportUnclean(
        prevCrumb, javaPending, appVersionName())
    // This run is now "running": marker+breadcrumb from here on.
    breadcrumb("launch", "start", "")
    if (javaPending) {
        prefs.edit().putBoolean("crashPending", false).apply()
        showCrashReport(fromCrash = true)
        return
    }
    if (unclean && prevCrumb != null) {
        // Native crash / system kill: no Java report exists.
        recordUnclean(prevCrumb)
        showCrashReport(fromCrash = true, unclean = true)
        return
    }
    awaitingSaveAs = savedInstanceState?.getBoolean("awaitingSaveAs") == true
    val restored = savedInstanceState?.getBundle("screenState")
    if (restored != null && guard("restore") { restoreState(restored) } == true) return
    val handled = handleIntent(intent)
    if (!handled) showHome()
}
