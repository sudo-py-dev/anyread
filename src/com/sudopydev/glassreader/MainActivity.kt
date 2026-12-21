package com.sudopydev.glassreader

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.provider.Settings
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

data class MenuItem(val label: String, val icon: String?, val danger: Boolean = false,
                    val header: Boolean = false,
                    val action: () -> Unit)

class MainActivity : Activity() {

    lateinit var pal: Palette
    val io = Executors.newFixedThreadPool(3)
    /** ALL PdfRenderer access (ctor/pageCount/openPage/render/tile/
     *  close/FD) runs on this one thread: PdfRenderer is not
     *  thread-safe, and close must never race or block behind a
     *  native render on the UI thread (v1.10.0 native-crash audit). */
    val pdfExecutor = Executors.newSingleThreadExecutor()
    val ui = Handler(Looper.getMainLooper())
    lateinit var root: FrameLayout
    lateinit var contentHost: FrameLayout
    var topBar: View? = null
    var bottomBar: GlassBar? = null
    var currentScreen = "home"
    var onBackAction: (() -> Boolean)? = null
    var refreshBackdrop: (() -> Unit)? = null
    var openGeneration = 0
    var activePending: PendingTextLoad? = null
    /** Bumped on every setScreen: async completions and menu/dialog
     *  actions capture it and die silently if the screen moved on. */
    var screenGeneration = 0
    /** Teardown for the current screen (PDF close, WebView destroy,
     *  batch cancel): run when leaving the screen and onDestroy. */
    var screenTeardown: (() -> Unit)? = null
    /** Editor registers confirmLeave here; new intents / picker opens
     *  must pass it so dirty edits are never silently dropped. */
    var leaveGuard: ((() -> Unit) -> Unit)? = null
    /** Current screen's instance-state snapshot (process death /
     *  config-change rebuild). */
    var stateProvider: (() -> Bundle?)? = null
    /** SEND_MULTIPLE remainder: tried in order when an open fails. */
    var openFallbacks: List<Uri> = emptyList()
    var openFallbackFlags = 0
    var homeGeneration = 0
    private var destroyed = false
    var loadingBar: android.widget.ProgressBar? = null
    /** Last user-visible action, for the minimal crash report. */
    @Volatile var lastAction = "launch"
    var loadingPct: TextView? = null

    val prefs by lazy { getSharedPreferences("glassreader", MODE_PRIVATE) }
    // Prefs cached in memory after first read (cold start + hot paths
    // never re-read SharedPreferences); setters update cache + disk.
    private var cacheTheme: String? = null
    private var cacheDarkStyle: String? = null
    private var cacheLang: String? = null
    private var cacheFont: Float? = null
    private var cacheWrap: Boolean? = null
    private var cacheLineNumbers: Boolean? = null
    private var cacheEncoding: String? = null
    /** Current/last-opened editor document (for encoding conversion):
     *  changing Encoding in Settings converts THIS document on save,
     *  never every existing file. In-memory only. */
    var lastEditorUri: String? = null
    var lastEditorCharset: String = "UTF-8"
    var lastEditorBom: Boolean = false
    var pendingConversionUri: String? = null
    var pendingConversionChoice: String? = null
    /** Persisted encoding choice (Settings only, v1.7.0): default for
     *  new files; a change queues conversion of the current doc. */
    var encodingMode: String
        get() = cacheEncoding ?: EncodingChoice.normalize(
            prefs.getString("encoding", null)).also { cacheEncoding = it }
        set(v) {
            val next = EncodingChoice.normalize(v)
            if (next == encodingMode) return
            cacheEncoding = next
            prefs.edit().putString("encoding", next).apply()
            val doc = lastEditorUri
            if (doc != null) {
                if (EncodingChoice.same(next, lastEditorCharset, lastEditorBom)) {
                    pendingConversionUri = null; pendingConversionChoice = null
                } else {
                    pendingConversionUri = doc; pendingConversionChoice = next
                }
            }
        }
    var themeMode: String
        get() = cacheTheme ?: SettingsLogic.normalizeTheme(
            prefs.getString("theme", "system")).also { cacheTheme = it }
        set(v) { cacheTheme = SettingsLogic.normalizeTheme(v)
            prefs.edit().putString("theme", cacheTheme).apply() }
    // Dark background style (v1.4.1): "grey" sampled #1E1E1E (default)
    // or "black" true black. Applies whenever effective theme is dark.
    var darkStyle: String
        get() = cacheDarkStyle ?: SettingsLogic.normalizeDarkStyle(
            prefs.getString("darkStyle", "grey")).also { cacheDarkStyle = it }
        set(v) { cacheDarkStyle = SettingsLogic.normalizeDarkStyle(v)
            prefs.edit().putString("darkStyle", cacheDarkStyle).apply() }
    // Language (v1.4.1): "system" | "en" | "he". Legacy installs have
    // "en"/"he" or no value; no value = system, same as before.
    var langMode: String
        get() = cacheLang ?: SettingsLogic.normalizeLang(
            prefs.getString("lang", null)).also { cacheLang = it }
        set(v) { cacheLang = SettingsLogic.normalizeLang(v)
            prefs.edit().putString("lang", cacheLang).apply() }

    fun systemHebrew(): Boolean {
        val l = java.util.Locale.getDefault().language
        return l == "he" || l == "iw"
    }
    fun applyLanguage() {
        Strings.hebrew = SettingsLogic.hebrewFor(langMode, systemHebrew())
    }
    var fontSizeSp: Float
        get() = cacheFont ?: EditorGuard.clampFontSp(
            prefs.getFloat("fontSize", 15f)).also { cacheFont = it }
        set(v) { cacheFont = v; prefs.edit().putFloat("fontSize", v).apply() }
    var wrapDefault: Boolean
        get() = cacheWrap ?: prefs.getBoolean("wrap", true).also { cacheWrap = it }
        set(v) { cacheWrap = v; prefs.edit().putBoolean("wrap", v).apply() }
    var lineNumbers: Boolean
        get() = cacheLineNumbers
            ?: prefs.getBoolean("lineNumbers", true).also { cacheLineNumbers = it }
        set(v) { cacheLineNumbers = v
            prefs.edit().putBoolean("lineNumbers", v).apply() }

    fun dp(v: Float): Int = (v * resources.displayMetrics.density).toInt()
    fun dpF(v: Float): Float = v * resources.displayMetrics.density

    // Best sizing: margins/widths adapt to screen width (Sizing, unit-tested).
    fun screenWidthDp(): Int =
        (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
    fun pageMargin(): Int = dp(Sizing.pageMarginDp(screenWidthDp()).toFloat())

    /** Center [content] in a reading column capped at 720dp on wide screens. */
    fun readingColumn(content: View): FrameLayout {
        val host = FrameLayout(this)
        val lp = FrameLayout.LayoutParams(
            minOf(dp(Sizing.READING_MAX_DP.toFloat()), ViewGroup.LayoutParams.MATCH_PARENT),
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL)
        // MATCH_PARENT sentinel above is huge; clamp by width instead:
        lp.width = minOf(dp(Sizing.READING_MAX_DP.toFloat()),
            resources.displayMetrics.widthPixels)
        host.addView(content, lp)
        return host
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installCrashGuard()
        super.onCreate(savedInstanceState)
        applyLanguage()
        applyTheme()
        root = FrameLayout(this)
        root.addView(BackgroundView(this, pal), matchParent())
        contentHost = FrameLayout(this)
        root.addView(contentHost, matchParent())
        setContentView(root)
        installImeInsets()
        window.statusBarColor = Tokens.transparent
        window.navigationBarColor = Tokens.transparent
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                if (pal.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        root.layoutDirection = if (Strings.hebrew) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

        io.execute { Icons.prewarm() } // icon paths parsed once, off UI
        lastConfig = Configuration(resources.configuration)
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
        val restored = savedInstanceState?.getBundle("screenState")
        if (restored != null && guard("restore") { restoreState(restored) } == true) return
        val handled = handleIntent(intent)
        if (!handled) showHome()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        try { stateProvider?.invoke()?.let { outState.putBundle("screenState", it) } }
        catch (e: Exception) { /* state too large etc: reopen by intent */ }
    }

    override fun onPause() {
        persistRecovery()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        // Foreground again: running marker back on.
        breadcrumb(currentScreen, lastAction, "")
    }

    override fun onStop() {
        // Clean background: a later system kill is not a crash.
        clearRunningMarker()
        super.onStop()
    }

    override fun onDestroy() {
        destroyed = true
        try { screenTeardown?.invoke() } catch (e: Exception) { }
        screenTeardown = null
        activePending?.cancelled = true
        ui.removeCallbacksAndMessages(null)
        if (isFinishing) clearRunningMarker()
        io.shutdownNow()
        pdfExecutor.shutdown() // queued renderer close still runs
        super.onDestroy()
    }

    private var lastConfig: Configuration? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val old = lastConfig
        lastConfig = Configuration(newConfig)
        motionCacheAt = 0 // animator scale may have changed too
        if (old == null) return
        val uiModeChanged = (old.uiMode and Configuration.UI_MODE_NIGHT_MASK) !=
            (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK)
        val fontChanged = old.fontScale != newConfig.fontScale
        val densityChanged = old.densityDpi != newConfig.densityDpi
        if (uiModeChanged || fontChanged || densityChanged) {
            // Theme/font/density: rebuild the tree, preserving the
            // current document screen (editor text/dirty, PDF page).
            rebuild()
        }
        // Rotation/resize: layout adapts in place; anchored overlays
        // would point at stale coordinates, so close them.
        activeOverlayDismiss?.invoke()
        root.requestApplyInsets()
        refreshBackdrop?.invoke()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Dirty editor must confirm before a new file replaces it.
        val guard = leaveGuard
        if (guard != null) guard { handleIntent(intent) }
        else handleIntent(intent)
    }

    // ---------- crash guard + minimal report (v1.8.0) ----------
    fun appVersionName(): String = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
    } catch (e: Exception) { "unknown" }

    private fun crashInfo(error: Throwable): CrashReport.Info =
        CrashReport.fromThrowable(
            appVersionName(),
            "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")",
            Build.MANUFACTURER + " " + Build.MODEL,
            currentScreen, lastAction, error)

    /** Append to the bounded local crash log. Synchronous + tiny so
     *  it survives the process dying right after. */
    fun recordCrash(error: Throwable): String {
        val report = CrashReport.format(crashInfo(error))
        try {
            val file = java.io.File(filesDir, "crash-log.txt")
            val existing = if (file.exists()) file.readText() else ""
            file.writeText(CrashReport.appendToLog(existing, report))
        } catch (_: Throwable) { }
        return report
    }

    fun crashLog(): String = try {
        val file = java.io.File(filesDir, "crash-log.txt")
        if (file.exists()) file.readText() else ""
    } catch (_: Throwable) { "" }

    fun clearCrashLog() {
        try { java.io.File(filesDir, "crash-log.txt").delete() }
        catch (_: Throwable) { }
    }

    // ---- unclean-shutdown marker + breadcrumbs (v1.10.0) ----
    private fun markerFile() = java.io.File(filesDir, "running.marker")

    /** Sync-write marker+breadcrumb BEFORE a risky op, so a native
     *  crash / LMK kill leaves evidence. Detail = render params
     *  only; callers must never pass file name/URI/content. */
    fun breadcrumb(screen: String, action: String, detail: String) {
        lastAction = action
        try {
            val text = CrashReport.formatBreadcrumb(CrashReport.Breadcrumb(
                appVersionName(), screen, action, detail))
            java.io.FileOutputStream(markerFile()).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
        } catch (_: Throwable) { }
    }

    private fun readBreadcrumb(): CrashReport.Breadcrumb? = try {
        val f = markerFile()
        if (f.exists()) CrashReport.parseBreadcrumb(f.readText()) else null
    } catch (_: Throwable) { null }

    private fun clearRunningMarker() {
        try { markerFile().delete() } catch (_: Throwable) { }
    }

    private fun recordUnclean(crumb: CrashReport.Breadcrumb) {
        try {
            val report = CrashReport.uncleanReport(appVersionName(),
                "Android " + Build.VERSION.RELEASE +
                    " (API " + Build.VERSION.SDK_INT + ")",
                Build.MANUFACTURER + " " + Build.MODEL, crumb)
            val file = java.io.File(filesDir, "crash-log.txt")
            val existing = if (file.exists()) file.readText() else ""
            file.writeText(CrashReport.appendToLog(existing, report))
        } catch (_: Throwable) { }
    }

    /** Global handler: record + flag, then delegate to the system
     *  handler. Next launch shows the report screen instead of
     *  reopening whatever crashed — no blank screen, no loop. */
    private fun installCrashGuard() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                recordCrash(error)
                getSharedPreferences("glassreader", MODE_PRIVATE).edit()
                    .putBoolean("crashPending", true).commit()
            } catch (_: Throwable) { }
            if (previous != null) previous.uncaughtException(thread, error)
            else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    /** Per-screen guard: a failure becomes a recorded report +
     *  clean dialog/home, never a crash or blank screen. */
    fun <T> guard(action: String, block: () -> T): T? {
        lastAction = action
        return try { block() } catch (e: Throwable) {
            if (e is InterruptedException) throw e
            recordCrash(e)
            ui.post {
                if (!destroyed) {
                    showHome()
                    showDialog(Strings["crashTitle"], Strings["crashBody"],
                        Strings["viewReport"], { showCrashReport(false) },
                        Strings["ok"])
                }
            }
            null
        }
    }

    /** Persist last-screen snapshot (incl. dirty editor text when it
     *  fits RestorePolicy) so a crash can offer explicit Restore.
     *  Local only; never part of the crash report. */
    fun persistRecovery() {
        try {
            val state = stateProvider?.invoke() ?: return
            val edit = prefs.edit()
            for (key in prefs.all.keys.filter { it.startsWith("rec_") })
                edit.remove(key)
            for (key in state.keySet()) {
                when (val v = state.get(key)) {
                    is String -> edit.putString("rec_" + key, v)
                    is Int -> edit.putInt("rec_" + key, v)
                    is Boolean -> edit.putBoolean("rec_" + key, v)
                }
            }
            edit.apply()
        } catch (_: Throwable) { }
    }

    private fun recoveryBundle(): Bundle? {
        val keys = prefs.all.keys.filter { it.startsWith("rec_") }
        if (keys.isEmpty()) return null
        val bundle = Bundle()
        for (key in keys) {
            val name = key.removePrefix("rec_")
            when (val v = prefs.all[key]) {
                is String -> bundle.putString(name, v)
                is Int -> bundle.putInt(name, v)
                is Boolean -> bundle.putBoolean(name, v)
            }
        }
        return bundle
    }

    fun copyReport(report: String) {
        try {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText(
                "ClearRead crash report", report))
            toast(Strings["copied"])
        } catch (e: Exception) { toast(Strings["unsupported"]) }
    }

    fun shareReport(report: String) {
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "ClearRead crash report")
                putExtra(Intent.EXTRA_TEXT, report)
            }
            startActivity(Intent.createChooser(send, Strings["share"]))
        } catch (e: Exception) { toast(Strings["unsupported"]) }
    }

    fun openCrashIssue(report: String) {
        try {
            val url = CrashReport.issueUrl(CrashReport.parse(report))
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) { toast(Strings["linkBlocked"]) }
    }

    /** Clean crash-report screen (v1.9.1 discoverable): guard-active
     *  empty state with sample preview when no crash, minimal report
     *  + Copy / Share / GitHub issue / Restore / Clear when there is. */
    fun showCrashReport(fromCrash: Boolean, showSample: Boolean = false,
                        backToSettings: Boolean = false,
                        unclean: Boolean = false) {
        onBackAction = { if (backToSettings) showSettings() else showHome(); true }
        val log = crashLog()
        val report = CrashReport.latestReport(log)
        val count = CrashReport.reportCount(log)
        val sample = CrashReport.sampleReport(appVersionName(),
            "Android " + Build.VERSION.RELEASE +
                " (API " + Build.VERSION.SDK_INT + ")",
            Build.MANUFACTURER + " " + Build.MODEL)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pageMargin(), dp(Tokens.Space.sm), pageMargin(),
                dp(Tokens.Space.section))
        }
        fun actionRow(label: String, primary: Boolean, act: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(Tokens.Size.touchMin.toFloat())
                background = GradientDrawable().apply {
                    cornerRadius = dpF(Tokens.Radius.pill)
                    setColor(if (primary) pal.accent else pal.surface)
                }
                m3Button(label); tooltipText = null
                pressSpring()
                setOnClickListener { act() }
            }
            row.addView(tv(bidi(label), Tokens.Type.label,
                if (primary) pal.onAccent else pal.text, bold = true,
                gravity = Gravity.CENTER).apply {
                setPadding(dp(Tokens.Space.md), dp(Tokens.Space.xl),
                    dp(Tokens.Space.md), dp(Tokens.Space.xl))
            })
            col.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(Tokens.Space.xl)
            })
        }
        fun reportCard(text: String) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(Tokens.Space.xxl), dp(Tokens.Space.xl),
                    dp(Tokens.Space.xxl), dp(Tokens.Space.xl))
                background = GradientDrawable().apply {
                    cornerRadius = dpF(Tokens.Radius.card); setColor(pal.surface)
                }
            }
            card.addView(tv(text, Tokens.Type.small, pal.text2).apply {
                typeface = Typeface.MONOSPACE
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                textDirection = View.TEXT_DIRECTION_LTR
                setTextIsSelectable(true)
            })
            col.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(Tokens.Space.xl)
            })
        }
        fun sampleActions() {
            actionRow(Strings[if (showSample) "hideSample" else "previewSample"],
                report.isBlank()) {
                showCrashReport(fromCrash, !showSample, backToSettings)
            }
            if (showSample) {
                col.addView(tv(Strings["sampleNote"], Tokens.Type.small,
                    pal.text3).apply {
                    setPadding(0, dp(Tokens.Space.xl), 0, 0)
                })
                reportCard(sample)
            }
            actionRow(Strings["copySample"], false) { copyReport(sample) }
            actionRow(Strings["githubIssue"], false) { openCrashIssue(sample) }
        }
        if (report.isBlank()) {
            // Empty state: prove the guard exists and is on.
            val hero = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setColor(pal.surface)
                    setStroke(dp(Tokens.Space.hairline), pal.divider)
                }
                addView(IconView(this@MainActivity, "shield", pal.text),
                    FrameLayout.LayoutParams(dp(Tokens.Space.hero),
                        dp(Tokens.Space.hero), Gravity.CENTER))
            }
            col.addView(hero, LinearLayout.LayoutParams(
                dp(Tokens.Size.touchMin.toFloat() + Tokens.Space.section),
                dp(Tokens.Size.touchMin.toFloat() + Tokens.Space.section)
            ).apply { gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(Tokens.Space.section) })
            col.addView(tv(Strings["crashGuardOn"], Tokens.Type.headline,
                pal.text, bold = true, gravity = Gravity.CENTER).apply {
                setPadding(0, dp(Tokens.Space.xxl), 0, 0)
            })
            col.addView(tv(Strings["noCrashes"], Tokens.Type.label,
                pal.text2, gravity = Gravity.CENTER).apply {
                setPadding(0, dp(Tokens.Space.md), 0, 0)
            })
            col.addView(tv(Strings["crashEmptyBody"], Tokens.Type.body,
                pal.text2).apply {
                setPadding(0, dp(Tokens.Space.xxl), 0, 0)
                setLineSpacing(dpF(Tokens.Space.fine), 1f)
            })
            col.addView(tv(Strings["crashContains"], Tokens.Type.body,
                pal.text2).apply {
                setPadding(0, dp(Tokens.Space.xl), 0, 0)
                setLineSpacing(dpF(Tokens.Space.fine), 1f)
            })
            col.addView(tv(Strings["crashNever"], Tokens.Type.body,
                pal.text2).apply {
                setPadding(0, dp(Tokens.Space.xl), 0, 0)
                setLineSpacing(dpF(Tokens.Space.fine), 1f)
            })
            sampleActions()
        } else {
            col.addView(tv(Strings[if (unclean) "closedTitle" else "crashTitle"],
                Tokens.Type.headline, pal.text, bold = true))
            col.addView(tv(Strings[if (unclean) "closedBody" else "crashBody"],
                Tokens.Type.body, pal.text2)
                .apply { setPadding(0, dp(Tokens.Space.lg), 0, 0) })
            col.addView(tv(Strings["crashGuardOn"] + " · " + when {
                count == 1 -> Strings["crashCountOne"]
                else -> Strings["crashCountMany"].format(count)
            }, Tokens.Type.small, pal.text3).apply {
                setPadding(0, dp(Tokens.Space.md), 0, 0)
            })
            reportCard(report)
            actionRow(Strings["githubIssue"], true) { openCrashIssue(report) }
            actionRow(Strings["copyReport"], false) { copyReport(report) }
            actionRow(Strings["share"], false) { shareReport(report) }
            val recovery = recoveryBundle()
            if (fromCrash && recovery != null &&
                recovery.getString("screen") in setOf("editor", "pdf", "office")) {
                actionRow(Strings["restoreLast"], false) {
                    if (guard("restore last screen") {
                            restoreState(recovery) } != true) showHome()
                }
            }
            sampleActions()
            actionRow(Strings["clearReports"], false) {
                clearCrashLog()
                showCrashReport(false, backToSettings = backToSettings)
            }
        }
        val top = makeTopBar(Strings["crashReports"], null,
            { if (backToSettings) showSettings() else showHome() },
            emptyList())
        setScreen("crash", scrollable(readingColumn(col),
            bottomPad = navBarHeight() + dp(Tokens.Space.xxxl)), top, null)
        stateProvider = { Bundle().apply { putString("screen", "home") } }
    }


    fun applyTheme() {
        val systemDark = (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val dark = SettingsLogic.isDark(themeMode, systemDark)
        pal = Palette(dark, blackBg = darkStyle == "black")
    }

    // Live-apply appearance/language: rebuild the whole view tree with
    // the new palette/direction, staying on the same settings screen.
    // No activity restart, no flash of the wrong theme.
    fun rebuild() {
        suppressNextTransition = true // theme/language live-apply: no motion, no glitch
        // Capture document state + tear down old screen resources
        // (PDF renderer, WebView) BEFORE the tree is replaced.
        val docState = if (currentScreen in setOf("editor", "pdf", "office"))
            try { stateProvider?.invoke() } catch (e: Exception) { null } else null
        try { screenTeardown?.invoke() } catch (e: Exception) { }
        screenTeardown = null; leaveGuard = null; stateProvider = null
        activeOverlayDismiss = null
        applyLanguage()
        applyTheme()
        root.removeAllViews()
        root.addView(BackgroundView(this, pal), matchParent())
        contentHost = FrameLayout(this)
        root.addView(contentHost, matchParent())
        root.layoutDirection = if (Strings.hebrew) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        root.requestApplyInsets()
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                if (pal.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        when (currentScreen) {
            "settings" -> showSettings()
            "crash" -> showCrashReport(false)
            "appearance" -> showAppearance()
            "language" -> showLanguage()
            "encoding" -> showEncoding()
            "editor", "pdf", "office" -> {
                if (docState == null || !restoreState(docState)) showHome()
            }
            else -> showHome()
        }
    }

    fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    fun wrapContent(gravity: Int = Gravity.CENTER) = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, gravity)

    // ---------- standard motion (Tokens.Motion) ----------
    // Subpages/menus/dialogs open sliding up (fade + subtle scale) and
    // close sliding down; screens slide/fade forward, back reverses.
    // Animator duration scale 0 (reduced motion) = instant, no transforms.
    var suppressNextTransition = false
    private var firstScreen = true
    var activeOverlayDismiss: (() -> Unit)? = null

    private var motionCache = true
    private var motionCacheAt = 0L
    fun motionEnabled(): Boolean {
        val now = System.currentTimeMillis()
        if (now - motionCacheAt < 2000) return motionCache
        motionCacheAt = now
        motionCache = try {
            Settings.Global.getFloat(contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
        } catch (e: Exception) { true }
        return motionCache
    }

    fun enterInterpolator() = PathInterpolator(
        Tokens.Motion.enterEasing[0], Tokens.Motion.enterEasing[1],
        Tokens.Motion.enterEasing[2], Tokens.Motion.enterEasing[3])
    fun exitInterpolator() = PathInterpolator(
        Tokens.Motion.exitEasing[0], Tokens.Motion.exitEasing[1],
        Tokens.Motion.exitEasing[2], Tokens.Motion.exitEasing[3])

    private fun screenDepth(screen: String): Int = when (screen) {
        "home" -> 0
        "appearance", "language", "encoding" -> 2
        else -> 1 // settings, editor, pdf, office, loading
    }

    fun setScreen(screen: String, view: View, top: View?, bottom: GlassBar?,
                  bottomGravity: Int = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL) {
        // Leaving a screen: run its teardown, kill any overlay orphan
        // (its view is about to be removed), invalidate async work.
        if (screen != currentScreen || screenTeardown != null) {
            try { screenTeardown?.invoke() } catch (e: Exception) { }
        }
        screenTeardown = null
        leaveGuard = null
        stateProvider = null
        activeOverlayDismiss = null
        screenGeneration++
        val prev = currentScreen
        val animate = motionEnabled() && !suppressNextTransition && !firstScreen &&
            prev.isNotEmpty() && prev != screen
        suppressNextTransition = false
        firstScreen = false
        val forward = screenDepth(screen) > screenDepth(prev)
        val back = screenDepth(screen) < screenDepth(prev)
        val subpage = screen == "appearance" || screen == "language" ||
            screen == "encoding"
        // Capture outgoing views for the close/back slide-down overlay.
        val oldChildren = ArrayList<View>()
        if (animate && back) {
            for (i in 0 until contentHost.childCount) oldChildren.add(contentHost.getChildAt(i))
        }
        currentScreen = screen
        breadcrumb(screen, "show " + screen, "")
        topBar = top; bottomBar = bottom
        contentHost.removeAllViews()
        contentHost.addView(view, matchParent())
        top?.let {
            val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Sizing.TOP_CIRCLE_DP.toFloat()))
            lp.setMargins(0, statusBarHeight() + dp(Tokens.Space.md), 0, 0)
            contentHost.addView(it, lp)
        }
        bottom?.let {
            val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, bottomGravity)
            lp.setMargins(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), navBarHeight() + dp(Sizing.PILL_BOTTOM_MARGIN_DP.toFloat()))
            contentHost.addView(it, lp)
        }
        refreshBackdrop = { bottom?.refreshBackdrop(view) }
        view.post { refreshBackdrop?.invoke() }

        if (!animate) return
        val incoming = listOfNotNull(view, top, bottom)
        if (back && oldChildren.isNotEmpty()) {
            // Close: outgoing screen slides down + fades over the new one.
            val overlay = FrameLayout(this).apply {
                setBackgroundColor(pal.bg)
                isClickable = true; isFocusable = false
            }
            for (child in oldChildren) {
                val lp = child.layoutParams
                (child.parent as? ViewGroup)?.removeView(child)
                overlay.addView(child, lp)
            }
            contentHost.addView(overlay, matchParent())
            overlay.animate()
                .translationY(dpF(Tokens.Motion.slideDownDp)).alpha(0f)
                .setDuration(Tokens.Motion.exitMs)
                .setInterpolator(exitInterpolator())
                .withEndAction { contentHost.removeView(overlay) }
                .start()
            // New screen settles in quietly underneath (no layout jump:
            // transforms only, layout is already final).
            for (v in incoming) {
                v.alpha = 0.6f
                v.animate().alpha(1f).setDuration(Tokens.Motion.exitMs)
                    .setInterpolator(enterInterpolator()).start()
            }
        } else {
            // Open/forward: slide up for subpages, slide from the end
            // side for other screens (mirrored in RTL), fade + scale.
            val dx = if (subpage) 0f else
                dpF(Tokens.Motion.screenSlideDp) * if (Strings.hebrew) -1f else 1f
            val dy = if (subpage) dpF(Tokens.Motion.slideUpDp) else 0f
            val dur = if (subpage) Tokens.Motion.subpageMs else Tokens.Motion.screenMs
            for (v in incoming) {
                v.alpha = 0f; v.translationX = dx; v.translationY = dy
                v.scaleX = Tokens.Motion.enterScale; v.scaleY = Tokens.Motion.enterScale
                v.animate().alpha(1f).translationX(0f).translationY(0f)
                    .scaleX(1f).scaleY(1f)
                    .setDuration(dur).setInterpolator(enterInterpolator())
                    .start()
            }
        }
        // Alpha safeguard (v1.9.0, PDF screenshot: top bar invisible):
        // if the enter animation is interrupted (pause, rapid screen
        // change, animator hiccup) alpha can stick below 1 forever.
        // Force final state once the animation should be done.
        val settleMs = Tokens.Motion.screenMs + Tokens.Motion.exitMs
        contentHost.postDelayed({
            for (v in incoming) {
                if (v.isAttachedToWindow && v.alpha < 1f) {
                    v.animate().cancel()
                    v.alpha = 1f; v.translationX = 0f; v.translationY = 0f
                    v.scaleX = 1f; v.scaleY = 1f
                }
            }
        }, settleMs)
    }

    private var statusBarId = -2
    private var navBarId = -2
    fun statusBarHeight(): Int {
        if (statusBarId == -2)
            statusBarId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (statusBarId > 0) resources.getDimensionPixelSize(statusBarId)
        else dp(Tokens.Space.section)
    }

    var navInsetPx = -1
    fun navBarHeight(): Int {
        // Real inset wins: the dimen overestimates gesture navigation,
        // which floated the pill high with dead space under it (v1.4.0).
        if (navInsetPx >= 0) return navInsetPx
        if (navBarId == -2)
            navBarId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (navBarId > 0) resources.getDimensionPixelSize(navBarId)
        else dp(Tokens.Space.page)
    }

    fun topInset() = statusBarHeight() + dp(Tokens.Size.topInsetExtra)
    fun bottomInset() = navBarHeight() + dp((Sizing.PILL_BOTTOM_MARGIN_DP + Sizing.PILL_HEIGHT_DP + Sizing.PILL_CONTENT_GAP_DP).toFloat())

    // ---------- shared components ----------

    fun uiLayoutDirection(): Int =
        if (Strings.hebrew) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
    fun uiTextDirection(): Int =
        if (Strings.hebrew) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
    /** Pin a container to the app UI direction (not the system one). */
    fun <T : View> T.uiDir(): T = apply { layoutDirection = uiLayoutDirection() }

    // UI text follows the UI language (v1.5.2): without a forced
    // textDirection, Gravity.START resolves by each label's own
    // paragraph direction, so "English" stuck left inside Hebrew UI.
    // Content views override with TEXT_DIRECTION_FIRST_STRONG after.
    fun tv(text: String, size: Float, color: Int, bold: Boolean = false,
           mono: Boolean = false, gravity: Int = Gravity.START): TextView =
        TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            // Labels are never content (v1.7.0 percent-chip leak):
            // no focus, no autofill harvesting, no view-state save/
            // restore, so a label like "0%"/"100%" cannot be inserted
            // into the editor by autofill/IME/state machinery.
            isFocusable = false; isFocusableInTouchMode = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            isSaveEnabled = false; freezesText = false
            this.gravity = gravity
            layoutDirection = uiLayoutDirection()
            textDirection = uiTextDirection()
            textAlignment = View.TEXT_ALIGNMENT_GRAVITY
            typeface = cachedTypeface(mono, bold)
            includeFontPadding = false
        }

    private val typefaceCache = HashMap<Int, Typeface>()
    fun cachedTypeface(mono: Boolean, bold: Boolean): Typeface {
        val key = (if (mono) 2 else 0) + (if (bold) 1 else 0)
        return typefaceCache.getOrPut(key) {
            when {
                mono && bold -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                mono -> Typeface.MONOSPACE
                bold -> Typeface.create("sans-serif-medium", Typeface.BOLD)
                else -> Typeface.create("sans-serif", Typeface.NORMAL)
            }
        }
    }

    // M3 button semantics for every tappable control: accessibility
    // label describes the action, tooltip (long-press/hover) repeats
    // it for icon-only buttons, keyboard/switch focusable but never
    // touch-focusable (touch focus stole the editor keyboard, v1.2.0).
    fun View.m3Button(desc: String) {
        contentDescription = desc
        tooltipText = desc
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = false
    }

    // M3 pressed/focused state layer (10% on-surface) as a ripple
    // masked to the control shape; quiet grey look unchanged at rest.
    fun stateLayerBg(radiusDp: Float): android.graphics.drawable.RippleDrawable {
        val mask = GradientDrawable().apply {
            cornerRadius = dpF(radiusDp); setColor(Tokens.white)
        }
        val states = android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_pressed),
                intArrayOf(android.R.attr.state_focused),
                intArrayOf()),
            intArrayOf(pal.stateLayer, pal.stateLayer, Tokens.transparent))
        return android.graphics.drawable.RippleDrawable(states, null, mask)
    }

    /** THE circle: one flat sampled fill+stroke for every circular
     *  button (top bar, settings, +, search X, prev/next). */
    fun circleBg(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; setColor(pal.surface)
        setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
    }

    // Tonal icon button (M3): quiet grey circle for separation from
    // the background, reference style. Glass only as press sheen.
    fun iconButton(icon: String, desc: String, tint: Int = pal.text,
                   sizeDp: Float = Sizing.TOP_CIRCLE_DP.toFloat(),
                   iconDp: Float = Tokens.Icon.top,
                   onClick: () -> Unit): FrameLayout {
        val holder = FrameLayout(this)
        // Same flat sampled circle as + / search X: pal.surface fill,
        // pal.searchStroke hairline. No gradient/darker variant.
        holder.background = circleBg()
        holder.m3Button(desc)
        val iv = IconView(this, icon, tint)
        holder.addView(iv, FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER))
        holder.pressSpring()
        holder.setOnClickListener { onClick() }
        return holder
    }

    // Standard icon button (M3, lowest emphasis): bare icon, no
    // container, for inside the bottom toolbar pill / find pill.
    fun bareIcon(icon: String, desc: String, tint: Int = pal.text, onClick: () -> Unit): FrameLayout {
        val holder = FrameLayout(this)
        holder.m3Button(desc)
        holder.addView(IconView(this, icon, tint),
            FrameLayout.LayoutParams(dp(Sizing.PILL_ICON_DP.toFloat()),
                dp(Sizing.PILL_ICON_DP.toFloat()), Gravity.CENTER))
        holder.pressSpring()
        holder.setOnClickListener { onClick() }
        return holder
    }

    // Labeled buttons (M3 hierarchy in the grey reference look):
    // primary = filled (one per screen), grey = tonal secondary,
    // plain = text button for low-emphasis escape (dialog cancel).
    // Labels, not icons, because these actions are primary/ambiguous.
    fun glassPill(label: String, icon: String? = null, primary: Boolean = false,
                  grey: Boolean = false, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            if (primary || grey) { setPadding(dp(Tokens.Size.pillPadH), dp(Tokens.Space.xxl), dp(Tokens.Size.pillPadH), dp(Tokens.Space.xxl)); minimumHeight = dp(Sizing.PILL_HEIGHT_DP.toFloat()) }
            else setPadding(dp(Tokens.Space.xxxl), dp(Tokens.Space.xl), dp(Tokens.Space.xxxl), dp(Tokens.Space.xl))
        }
        if (primary || grey) {
            row.background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.pill)
                setColor(if (primary) pal.accent else pal.surface)
            }
            row.pressSpring() // flat token fill, no glass gradient
            row.addView(tv(label, Tokens.Type.label, if (primary) pal.onAccent else pal.text, bold = true))
        } else {
            row.addView(tv(label, Tokens.Type.bodyPlus, pal.text2, bold = true))
        }
        row.minimumHeight = dp(Tokens.Size.touchMin.toFloat())
        row.setOnClickListener { onClick() }
        row.m3Button(label)
        row.tooltipText = null // visible label needs no tooltip
        return row
    }

    // Reference top row: circle left, centered title, circle right. No bar,
    // no subtitle. Callers keep file info in the overflow menu.
    fun makeTopBar(title: String, subtitle: String?, back: (() -> Unit)?,
                   actions: List<View>): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutDirection = uiLayoutDirection()
            setPadding(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), 0)
        }
        if (back != null) {
            val btn = iconButton("back", Strings["back"]) { back() }
            if (Strings.hebrew) btn.rotationY = 180f
            row.addView(btn, LinearLayout.LayoutParams(dp(Sizing.TOP_CIRCLE_DP.toFloat()), dp(Sizing.TOP_CIRCLE_DP.toFloat())))
        } else {
            row.addView(space(dp(Sizing.TOP_CIRCLE_DP.toFloat()), 1))
        }
        row.addView(tv(bidi(title), Tokens.Type.title, pal.text, bold = true, gravity = Gravity.CENTER).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE
            // Title lives BETWEEN the circles: gap both sides, never
            // running under them (long Hebrew DOCX name screenshot).
            setPadding(dp(Tokens.Space.xl), 0, dp(Tokens.Space.xl), 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (actions.isEmpty()) {
            row.addView(space(dp(Sizing.TOP_CIRCLE_DP.toFloat()), 1))
        } else {
            for (a in actions) row.addView(a, LinearLayout.LayoutParams(dp(Sizing.TOP_CIRCLE_DP.toFloat()), dp(Sizing.TOP_CIRCLE_DP.toFloat())))
        }
        return row
    }

    // Top row variant with a custom left circle (home: new text).
    fun makeTopBarCustom(title: String, left: View?, right: View?): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutDirection = uiLayoutDirection()
            setPadding(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), 0)
        }
        if (left != null) row.addView(left, LinearLayout.LayoutParams(dp(Sizing.TOP_CIRCLE_DP.toFloat()), dp(Sizing.TOP_CIRCLE_DP.toFloat())))
        else row.addView(space(dp(Sizing.TOP_CIRCLE_DP.toFloat()), 1))
        row.addView(tv(bidi(title), Tokens.Type.title, pal.text, bold = true, gravity = Gravity.CENTER).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE
            // Title lives BETWEEN the circles: gap both sides, never
            // running under them (long Hebrew DOCX name screenshot).
            setPadding(dp(Tokens.Space.xl), 0, dp(Tokens.Space.xl), 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (right != null) row.addView(right, LinearLayout.LayoutParams(dp(Sizing.TOP_CIRCLE_DP.toFloat()), dp(Sizing.TOP_CIRCLE_DP.toFloat())))
        else row.addView(space(dp(Sizing.TOP_CIRCLE_DP.toFloat()), 1))
        return row
    }

    // Settings subpage header (v1.4.1, user reference): back chevron in
    // a grey circle at the start, title start-aligned next to it.
    // LinearLayout + layoutDirection mirrors it in Hebrew RTL: circle
    // and title move to the right, chevron flips to point right.
    fun makeSubpageTopBar(title: String, back: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutDirection = uiLayoutDirection()
            setPadding(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), 0)
        }
        val btn = iconButton("chevL", Strings["back"], iconDp = Tokens.Icon.chevron) { back() }
        if (Strings.hebrew) btn.rotationY = 180f
        row.addView(btn, LinearLayout.LayoutParams(
            dp(Sizing.TOP_CIRCLE_DP.toFloat()), dp(Sizing.TOP_CIRCLE_DP.toFloat())))
        row.addView(space(dp(Tokens.Space.xxxl), 1))
        row.addView(tv(title, Tokens.Type.headline, pal.text, bold = false).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, dp(Tokens.Space.xl), 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    // One quiet floating glass pill. Items are bare icons / small text.

    /**
     * Clean search like the user reference: long grey pill input
     * (sampled surface + stroke, search icon inside start, grey
     * placeholder) and X as a SEPARATE grey circle outside the input.
     */
    fun searchPillRow(input: android.widget.EditText, onClose: () -> Unit): LinearLayout {
        input.setTextColor(pal.text); input.setHintTextColor(pal.placeholder)
        input.setBackgroundColor(Tokens.transparent)
        // Placeholder/cursor/typed text start at the UI start side in
        // both directions; X circle sits at the end (row mirrors).
        input.layoutDirection = uiLayoutDirection()
        input.textDirection = uiTextDirection()
        input.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
        input.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutDirection = uiLayoutDirection()
            setPadding(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), 0)
            background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.pill); setColor(pal.surface)
                setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
            }
        }
        pill.addView(IconView(this, "search", pal.text),
            LinearLayout.LayoutParams(dp(Tokens.Icon.pill), dp(Tokens.Icon.pill))
                .apply { marginEnd = dp(Tokens.Space.xl) })
        (input.parent as? ViewGroup)?.removeView(input)
        pill.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutDirection = uiLayoutDirection()
        }
        row.addView(pill, LinearLayout.LayoutParams(0, dp(Sizing.PILL_HEIGHT_DP.toFloat()), 1f))
        row.addView(space(dp(Tokens.Space.xl), 1))
        val xCircle = FrameLayout(this).apply {
            background = circleBg()
            m3Button(Strings["cancel"])
            addView(IconView(this@MainActivity, "close", pal.text),
                FrameLayout.LayoutParams(dp(Tokens.Icon.pill), dp(Tokens.Icon.pill), Gravity.CENTER))
            pressSpring()
            setOnClickListener { onClose() }
        }
        row.addView(xCircle, LinearLayout.LayoutParams(
            dp(Sizing.PILL_HEIGHT_DP.toFloat()), dp(Sizing.PILL_HEIGHT_DP.toFloat())))
        return row
    }

    /**
     * Search mode replaces the bottom pill (v1.5.2, user screenshot:
     * three stacked rows over text). ONE line: X circle + search pill
     * (search icon inside start, count inside end) + prev/next compact
     * circles. Narrow screens (<360dp) get a second slim row with
     * prev/next at the end. Row mirrors in RTL.
     */
    fun searchModeBar(input: android.widget.EditText, count: TextView,
                      prev: () -> Unit, next: () -> Unit,
                      onClose: () -> Unit): LinearLayout {
        input.setTextColor(pal.text); input.setHintTextColor(pal.placeholder)
        input.setBackgroundColor(Tokens.transparent)
        input.layoutDirection = uiLayoutDirection()
        input.textDirection = uiTextDirection()
        input.textAlignment = View.TEXT_ALIGNMENT_GRAVITY
        input.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        fun circle(icon: String, desc: String, action: () -> Unit): FrameLayout =
            FrameLayout(this).apply {
                background = circleBg()
                m3Button(desc)
                addView(IconView(this@MainActivity, icon, pal.text),
                    FrameLayout.LayoutParams(dp(Tokens.Icon.pill), dp(Tokens.Icon.pill), Gravity.CENTER))
                pressSpring()
                setOnClickListener { action() }
            }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutDirection = uiLayoutDirection()
            setPadding(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), 0)
            background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.pill); setColor(pal.surface)
                setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
            }
        }
        pill.addView(IconView(this, "search", pal.text),
            LinearLayout.LayoutParams(dp(Tokens.Icon.pill), dp(Tokens.Icon.pill))
                .apply { marginEnd = dp(Tokens.Space.xl) })
        (input.parent as? ViewGroup)?.removeView(input)
        pill.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        (count.parent as? ViewGroup)?.removeView(count)
        pill.addView(count, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = dp(Tokens.Space.md) })
        val circleSize = dp(Tokens.Size.touchMin.toFloat())
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutDirection = uiLayoutDirection()
        }
        row1.addView(circle("close", Strings["cancel"], onClose),
            LinearLayout.LayoutParams(circleSize, circleSize))
        row1.addView(space(dp(Tokens.Space.md), 1))
        row1.addView(pill, LinearLayout.LayoutParams(0, dp(Sizing.PILL_HEIGHT_DP.toFloat()), 1f))
        val host = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = uiLayoutDirection()
        }
        if (SearchLayout.rows(screenWidthDp()) == 1) {
            row1.addView(space(dp(Tokens.Space.md), 1))
            row1.addView(circle("up", Strings["previous"], prev),
                LinearLayout.LayoutParams(circleSize, circleSize))
            row1.addView(space(dp(Tokens.Space.md), 1))
            row1.addView(circle("down", Strings["next"], next),
                LinearLayout.LayoutParams(circleSize, circleSize))
            host.addView(row1, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        } else {
            host.addView(row1, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val row2 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                layoutDirection = uiLayoutDirection()
            }
            row2.addView(space(1, 1), LinearLayout.LayoutParams(0, 1, 1f))
            row2.addView(circle("up", Strings["previous"], prev),
                LinearLayout.LayoutParams(circleSize, circleSize))
            row2.addView(space(dp(Tokens.Space.md), 1))
            row2.addView(circle("down", Strings["next"], next),
                LinearLayout.LayoutParams(circleSize, circleSize))
            host.addView(row2, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(Tokens.Space.md) })
        }
        return host
    }

    fun makeBottomBar(items: List<View>): GlassBar {
        // Floating toolbar (M3 docked/floating toolbar replaces the
        // bottom app bar): 56dp pill, 48dp items (M3 minimum target,
        // save circle fills its item), 24dp icons, even 4dp gaps.
        val bar = GlassBar(this, pal, Sizing.PILL_HEIGHT_DP / 2f)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutDirection = uiLayoutDirection()
            setPadding(dp(Tokens.Space.md), dp(Tokens.Space.xs), dp(Tokens.Space.md), dp(Tokens.Space.xs))
        }
        items.forEachIndexed { i, v ->
            if (i > 0) row.addView(space(dp(Tokens.Space.xs), 1))
            if (v is TextView) {
                v.gravity = Gravity.CENTER
                v.minWidth = dp(Sizing.PILL_ITEM_DP.toFloat())
                row.addView(v, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(Sizing.PILL_ITEM_DP.toFloat())))
            } else {
                row.addView(v, LinearLayout.LayoutParams(
                    dp(Sizing.PILL_ITEM_DP.toFloat()), dp(Sizing.PILL_ITEM_DP.toFloat())))
            }
        }
        bar.addView(row, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        return bar
    }

    fun space(w: Int, h: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(w, h)
    }

    fun scrollable(content: View, topPad: Int = topInset(), bottomPad: Int = bottomInset()): ScrollView {
        val sv = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            // Viewport ends below top circles / above bottom pill and
            // CLIPS there: scrolling text never runs behind buttons
            // (DOCX screenshot), scroll end still reachable.
            setPadding(0, topPad, 0, bottomPad)
            clipToPadding = true
        }
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(content, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        sv.addView(wrap, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        sv.setOnScrollChangeListener { _, _, _, _, _ -> refreshBackdrop?.invoke() }
        return sv
    }

    // ---------- glass menu / dialog ----------

    /**
     * Overlay keyboard rule (v1.5.3): opening any dialog/menu hides
     * the keyboard. Cancel/outside/back restores focus+keyboard ONLY
     * if the user was editing/searching (an EditText had focus);
     * choosing an action never restores (it may navigate/open input).
     */
    fun captureKeyboardTarget(): View? =
        (currentFocus as? android.widget.EditText)?.takeIf { it.isAttachedToWindow }
    fun restoreKeyboard(target: View?) {
        if (target != null && target.isAttachedToWindow) showKeyboard(target)
    }

    // Clean anchored menu: solid quiet panel, plain rows, hairlines.
    fun showMenu(anchor: View, items: List<MenuItem>) {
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
    fun showDialog(title: String, body: String, primaryLabel: String,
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


    // Reliable keyboard. Root causes fixed vs v1.1.0: (1) SHOW_IMPLICIT is
    // suppressible and was ignored before the window had focus; (2) top/bottom
    // icon buttons were touch-focusable and stole initial focus from the
    // editor, so the IME had no served view; (3) single post() raced layout.
    // Now: requestFocusFromTouch, WindowInsetsController.show(ime) on API 30+,
    // IMM fallback, and bounded retries until the window is focused.
    var pendingKeyboardTarget: View? = null
    var keyboardGeneration = 0

    fun showKeyboard(target: View) {
        // Only ever called from an intentional action (tap text, New
        // text, find). Opening an existing file never calls this.
        val gen = ++keyboardGeneration
        pendingKeyboardTarget = target
        target.isFocusable = true
        target.isFocusableInTouchMode = true
        target.requestFocusFromTouch()
        target.requestFocus()
        fun attempt() {
            if (gen != keyboardGeneration) return // dismissed/superseded
            if (!target.isAttachedToWindow) return
            if (!target.hasFocus()) { target.requestFocusFromTouch(); target.requestFocus() }
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                window.insetsController?.show(android.view.WindowInsets.Type.ime())
            }
            val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(target, 0)
        }
        target.post { attempt() }
        target.postDelayed({ attempt() }, 160)
        target.postDelayed({ attempt() }, 420)
        // Pending is only for the window-focus race right after the tap;
        // clear it so later focus changes never re-open the keyboard.
        target.postDelayed({
            if (gen == keyboardGeneration) pendingKeyboardTarget = null
        }, 600)
    }

    fun hideKeyboard() {
        keyboardGeneration++
        pendingKeyboardTarget = null
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.hide(android.view.WindowInsets.Type.ime())
        }
        val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
            as android.view.inputmethod.InputMethodManager
        currentFocus?.windowToken?.let { imm.hideSoftInputFromWindow(it, 0) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) pendingKeyboardTarget?.let { showKeyboard(it) }
    }

    /** Bidi isolate: filename/label keeps its own reading order
     *  (name.ext, English, עברית) while placement follows UI start. */
    fun bidi(text: String): String = UiDirection.isolate(text)

    // Lift content (editor, bottom pill, find pill) above the keyboard.
    fun installImeInsets() {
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

    fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    fun loadingView(label: String): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        }
        val spinner = android.widget.ProgressBar(this).apply {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(pal.text2)
        }
        col.addView(spinner, LinearLayout.LayoutParams(dp(Tokens.Size.spinner), dp(Tokens.Size.spinner)))
        col.addView(tv(bidi(label), Tokens.Type.body, pal.text2).apply { setPadding(0, dp(Tokens.Space.xxxl), 0, 0); gravity = Gravity.CENTER; maxLines = 1 })
        val bar = android.widget.ProgressBar(this, null,
            android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0; visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(pal.text)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(pal.surfaceHi)
        }
        loadingBar = bar
        col.addView(bar, LinearLayout.LayoutParams(dp(Tokens.Size.dialogMaxWidth) / 2,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(Tokens.Space.xxl) })
        val pct = tv("", Tokens.Type.small, pal.text2, mono = true, gravity = Gravity.CENTER)
            .apply { setPadding(0, dp(Tokens.Space.lg), 0, 0); visibility = View.GONE }
        loadingPct = pct
        col.addView(pct)
        return FrameLayout(this).apply {
            addView(col, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
    }

    // ---------- recents ----------

    data class Recent(val uri: String, val name: String, val kind: String, val time: Long)

    // Recents metadata cached in memory: cold-start home renders
    // instantly, JSON parsed once, invalidated only on mutation.
    // (Bounded at 30 small entries; parsing off-UI would flash the
    // empty state for returning users, so it stays synchronous.)
    private var recentsCache: List<Recent>? = null

    fun recents(): List<Recent> {
        recentsCache?.let { return it }
        val raw = prefs.getString("recents", "[]") ?: "[]"
        val arr = try { JSONArray(raw) } catch (e: Exception) { JSONArray() }
        val out = ArrayList<Recent>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(Recent(o.optString("uri"), o.optString("name"),
                o.optString("kind"), o.optLong("time")))
        }
        recentsCache = out
        return out
    }

    fun clearRecents() {
        recentsCache = emptyList()
        prefs.edit().remove("recents").apply()
        releaseStaleGrants()
    }

    /** Called ONLY after a file actually opened (never on failure). */
    fun addRecent(uri: Uri, name: String, kind: Detect.Kind) {
        val list = recents().filter { it.uri != uri.toString() }.toMutableList()
        list.add(0, Recent(uri.toString(), name, kind.name, System.currentTimeMillis()))
        val arr = JSONArray()
        list.take(30).forEach {
            arr.put(JSONObject().put("uri", it.uri).put("name", it.name)
                .put("kind", it.kind).put("time", it.time))
        }
        recentsCache = list.take(30)
        prefs.edit().putString("recents", arr.toString()).apply()
        releaseStaleGrants()
    }

    fun removeRecent(uri: String) {
        val kept = recents().filter { it.uri != uri }
        val arr = JSONArray()
        kept.forEach {
            arr.put(JSONObject().put("uri", it.uri).put("name", it.name)
                .put("kind", it.kind).put("time", it.time))
        }
        recentsCache = kept
        prefs.edit().putString("recents", arr.toString()).apply()
        releaseStaleGrants()
    }

    /** Persistable grants are a finite system resource: release any
     *  we hold for files no longer in recents. Off the UI thread. */
    fun releaseStaleGrants() {
        val keep = recents().map { it.uri }.toSet()
        io.execute {
            try {
                for (perm in contentResolver.persistedUriPermissions) {
                    if (perm.uri.toString() !in keep) {
                        val flags = (if (perm.isReadPermission)
                            Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                            (if (perm.isWritePermission)
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                        if (flags != 0) try {
                            contentResolver.releasePersistableUriPermission(perm.uri, flags)
                        } catch (e: Exception) { }
                    }
                }
            } catch (e: Exception) { }
        }
    }

    // ---------- file opening ----------

    fun displayName(uri: Uri): String {
        var name: String? = null
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        } catch (e: Exception) { }
        if (name.isNullOrBlank()) {
            name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        }
        return name!!
    }

    fun fileSize(uri: Uri): Long {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) return c.getLong(0)
            }
        } catch (e: Exception) { }
        return -1
    }

    /** (size, lastModified) for external-change + write-verify checks.
     *  -1/0 when the provider won't say. IO thread only. */
    fun fileMeta(uri: Uri): Pair<Long, Long> {
        var size = -1L; var mtime = 0L
        try {
            contentResolver.query(uri,
                arrayOf(OpenableColumns.SIZE,
                    android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    if (!c.isNull(0)) size = c.getLong(0)
                    if (c.columnCount > 1 && !c.isNull(1)) mtime = c.getLong(1)
                }
            }
        } catch (e: Exception) {
            size = fileSize(uri)
        }
        return size to mtime
    }

    class TooLargeException : Exception()

    /** Persistable grant, off the UI thread (provider IPC). */
    fun takePersistable(uri: Uri, flags: Int) {
        val take = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (take == 0) return
        io.execute {
            try { contentResolver.takePersistableUriPermission(uri, take) }
            catch (e: Exception) { }
        }
    }

    /** Determinate progress on the loading screen (big files). UI thread. */
    fun showLoadProgress(percent: Int) {
        loadingBar?.visibility = View.VISIBLE
        loadingBar?.progress = percent
        loadingPct?.visibility = View.VISIBLE
        loadingPct?.text = "$percent%"
    }

    /** Read whole file in parts with progress; io thread only.
     *  Cap enforced WHILE reading (unknown-size providers included). */
    fun readAllProgress(uri: Uri, capBytes: Long, total: Long,
                        gen: Int): ByteArray {
        contentResolver.openInputStream(uri)?.use { input ->
            val acc = ByteArrayOutputStream()
            val buf = ByteArray(LoadPolicy.PART_BYTES)
            var lastPct = -1
            while (true) {
                if (gen != openGeneration) throw InterruptedException()
                val n = input.read(buf)
                if (n < 0) break
                acc.write(buf, 0, n)
                if (acc.size() > capBytes) throw TooLargeException()
                if (LoadPolicy.isBig(total)) {
                    val pct = LoadPolicy.percent(acc.size().toLong(), total)
                    if (pct != lastPct) { lastPct = pct; ui.post { showLoadProgress(pct) } }
                }
            }
            return acc.toByteArray()
        } ?: throw IllegalStateException("Cannot open file")
    }

    /**
     * Stream a big text file in parts: first part opens the editor
     * immediately, remaining parts append in background. Decode-safe
     * boundaries (Chunker), cancel via generation/pending flag.
     * Runs on io thread; UI updates posted. A failure after the first
     * part keeps the editor (incomplete), never discards edits.
     */
    fun streamText(uri: Uri, name: String, result: Detect.Result,
                   total: Long, gen: Int) {
        val pending = PendingTextLoad(total)
        activePending = pending
        val charset = java.nio.charset.Charset.forName(result.charset)
        var shown = false
        var carry = ByteArray(0)
        var loaded = 0L
        try {
            contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(LoadPolicy.PART_BYTES)
                while (true) {
                    if (gen != openGeneration || pending.cancelled)
                        throw InterruptedException()
                    val n = input.read(buf)
                    val eof = n < 0
                    if (!eof) {
                        loaded += n
                        if (loaded > LoadPolicy.TEXT_CAP_BYTES) throw TooLargeException()
                        carry += buf.copyOf(n)
                    }
                    pending.loadedBytes = loaded
                    val want = if (shown) LoadPolicy.PART_BYTES else LoadPolicy.FIRST_PART_BYTES
                    if (carry.size >= want || eof) {
                        val cut = Chunker.safeCut(carry, carry.size, result.charset, eof)
                        if (cut > 0 || eof) {
                            val part = carry.copyOf(cut)
                            carry = carry.copyOfRange(cut, carry.size)
                            val textPart = String(part, charset)
                            if (!shown) {
                                shown = true
                                pending.shown = true
                                if (eof) pending.complete = true
                                ui.post {
                                    if (gen == openGeneration && !destroyed) {
                                        // EOF in first part: editor already
                                        // holds the whole file, no pending.
                                        showEditor(uri, name, result, part,
                                            if (eof) null else pending)
                                        addRecent(uri, name, result.kind)
                                        openFallbacks = emptyList()
                                    }
                                }
                            } else {
                                val pct = pending.percent()
                                ui.post {
                                    if (gen == openGeneration && !pending.cancelled)
                                        pending.onAppend?.invoke(textPart, eof, pct)
                                }
                            }
                        }
                    }
                    if (eof) break
                }
            } ?: throw IllegalStateException("Cannot open file")
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            if (shown) { markStreamIncomplete(pending, gen, e); return }
            throw e
        } catch (e: OutOfMemoryError) {
            if (shown) { markStreamIncomplete(pending, gen, e); return }
            throw e
        }
        pending.complete = true
        if (!shown) { // empty file streamed: open empty editor
            ui.post {
                if (gen == openGeneration && !destroyed) {
                    showEditor(uri, name, result, ByteArray(0), null)
                    addRecent(uri, name, result.kind)
                    openFallbacks = emptyList()
                }
            }
        }
    }

    private fun markStreamIncomplete(pending: PendingTextLoad, gen: Int, cause: Throwable) {
        pending.incomplete = true
        pending.complete = false
        ui.post {
            if (gen == openGeneration && !destroyed) {
                val handler = pending.onError
                if (handler != null) handler(cause.message ?: "")
                else showDialog(Strings["incompleteTitle"],
                    Strings["incompleteBody"], Strings["ok"], {}, null)
            }
        }
    }

    /** Central open-failure UI: try the next SEND_MULTIPLE file first,
     *  dialog over home only when nothing is left to try. UI thread. */
    fun failOpen(gen: Int, title: String, body: String) {
        if (gen != openGeneration || destroyed) return
        val next = openFallbacks.firstOrNull()
        if (next != null) {
            openFallbacks = openFallbacks.drop(1)
            toast(Strings["multipleNotice"])
            openUri(next, openFallbackFlags)
            return
        }
        showHome()
        showDialog(title, body, Strings["ok"], {}, null)
    }

    fun openUri(uri: Uri, grantFlags: Int = 0) {
        takePersistable(uri, grantFlags)
        activePending?.cancelled = true
        val gen = ++openGeneration
        // Loading screen first; ALL provider queries + IO off main.
        val provisional = uri.lastPathSegment?.substringAfterLast('/') ?: Strings["loadingFile"]
        setScreen("loading", loadingView(provisional),
            makeTopBar(provisional, null, { cancelOpen(gen) }, emptyList()), null)
        onBackAction = { cancelOpen(gen); true }
        io.execute {
            try {
                val name = displayName(uri)
                val mime = try { contentResolver.getType(uri) } catch (e: Exception) { null }
                val size = fileSize(uri)
                if (size > LoadPolicy.OFFICE_CAP_BYTES) throw TooLargeException()
                // 256KB detect sample: full file when small, so charset
                // and binary checks see the tail, not just the head.
                val head = ByteArrayOutputStream()
                contentResolver.openInputStream(uri)?.use { input ->
                    val buf = ByteArray(65536)
                    var read = 0
                    while (read < 262144) {
                        if (gen != openGeneration) throw InterruptedException()
                        val n = input.read(buf, 0, minOf(buf.size, 262144 - read))
                        if (n < 0) break
                        head.write(buf, 0, n); read += n
                    }
                } ?: throw IllegalStateException("Cannot open")
                val headBytes = head.toByteArray()
                if (Detect.isZip(headBytes)) {
                    val all = readAllProgress(uri, LoadPolicy.OFFICE_CAP_BYTES, size, gen)
                    // ONE unzip pass shared by detection and parsing.
                    val parts = Office.unzip(all) { gen != openGeneration }
                    val names = parts.keys.toList()
                    val odf = parts["mimetype"]?.let {
                        String(it, 0, minOf(it.size, 256), Charsets.UTF_8).trim()
                    }
                    val result = Detect.detect(name, mime, headBytes, names, odf)
                    when {
                        result.kind.editable ->
                            ui.post { if (gen == openGeneration)
                                dispatchOpen(uri, name, result, all) }
                        result.kind == Detect.Kind.PDF ->
                            ui.post { if (gen == openGeneration) showPdf(uri, name, gen) }
                        result.kind == Detect.Kind.UNKNOWN ->
                            ui.post { failOpen(gen, Strings["unsupported"],
                                Strings["unsupportedBody"]) }
                        else -> {
                            val doc = Office.parseParts(parts, result.kind) {
                                gen != openGeneration
                            }
                            ui.post {
                                if (gen == openGeneration && !destroyed) {
                                    buildOfficeScreen(uri, name, result, doc)
                                    addRecent(uri, name, result.kind)
                                    openFallbacks = emptyList()
                                }
                            }
                        }
                    }
                    return@execute
                }
                val result = Detect.detect(name, mime, headBytes)
                when {
                    result.encrypted -> ui.post {
                        failOpen(gen, Strings["encryptedTitle"],
                            Strings["encryptedBody"])
                    }
                    size == 0L && !result.kind.editable -> ui.post {
                        failOpen(gen, Strings["emptyFile"],
                            Strings["emptyFileBody"])
                    }
                    result.kind == Detect.Kind.PDF -> ui.post {
                        if (gen == openGeneration) showPdf(uri, name, gen)
                    }
                    result.kind.editable && LoadPolicy.isChunkedText(size) ->
                        streamText(uri, name, result, size, gen)
                    result.kind.editable && size < 0 ->
                        // Unknown size: stream too, cap enforced while reading.
                        streamText(uri, name, result, -1, gen)
                    result.kind.editable -> {
                        val all = if (size in 0..262144 && headBytes.size.toLong() == size)
                            headBytes // already read whole small file
                        else readAllProgress(uri, LoadPolicy.TEXT_CAP_BYTES, size, gen)
                        if (all.isEmpty() && size > 0) throw IllegalStateException(
                            "File could not be read (empty read)")
                        ui.post { if (gen == openGeneration)
                            dispatchOpen(uri, name, result, all) }
                    }
                    result.kind == Detect.Kind.RTF ||
                        result.kind.name.startsWith("LEGACY") -> {
                        val all = readAllProgress(uri, LoadPolicy.OFFICE_CAP_BYTES, size, gen)
                        val doc = Office.parse(all, result.kind) {
                            gen != openGeneration
                        }
                        ui.post {
                            if (gen == openGeneration && !destroyed) {
                                buildOfficeScreen(uri, name, result, doc)
                                addRecent(uri, name, result.kind)
                                openFallbacks = emptyList()
                            }
                        }
                    }
                    else -> ui.post {
                        failOpen(gen, Strings["unsupported"],
                            Strings["unsupportedBody"])
                    }
                }
            } catch (e: InterruptedException) {
                // Cancelled by back / newer open: no UI update.
            } catch (e: TooLargeException) {
                ui.post { failOpen(gen, Strings["tooLarge"], Strings["tooLargeBody"]) }
            } catch (e: OutOfMemoryError) {
                ui.post { failOpen(gen, Strings["tooLarge"], Strings["tooLargeBody"]) }
            } catch (e: StackOverflowError) {
                ui.post { failOpen(gen, Strings["tooLarge"], Strings["tooLargeBody"]) }
            } catch (e: Exception) {
                ui.post {
                    failOpen(gen, Strings["unsupported"],
                        Strings["unsupportedBody"] + "\n\n" + (e.message ?: ""))
                }
            }
        }
    }

    fun cancelOpen(gen: Int) {
        if (gen == openGeneration) openGeneration++
        activePending?.cancelled = true
        openFallbacks = emptyList()
        showHome()
    }

    private fun dispatchOpen(uri: Uri, name: String, result: Detect.Result, bytes: ByteArray) {
        try {
            when {
                result.kind.editable -> showEditor(uri, name, result, bytes)
                result.kind == Detect.Kind.PDF -> { showPdf(uri, name, openGeneration); return }
                else -> { showOffice(uri, name, result, bytes); return }
            }
            // Recent only after the screen actually opened.
            addRecent(uri, name, result.kind)
            openFallbacks = emptyList()
        } catch (e: OutOfMemoryError) {
            failOpen(openGeneration, Strings["tooLarge"], Strings["tooLargeBody"])
        } catch (e: StackOverflowError) {
            failOpen(openGeneration, Strings["tooLarge"], Strings["tooLargeBody"])
        } catch (e: Exception) {
            failOpen(openGeneration, Strings["unsupported"],
                Strings["unsupportedBody"] + "\n\n" + (e.message ?: ""))
        }
    }

    /** Restore a screen snapshot (recreation / process death / config
     *  rebuild). Returns false when nothing usable was stored. */
    fun restoreState(state: Bundle): Boolean {
        return try {
            when (state.getString("screen")) {
                "home" -> { showHome(); true }
                "settings" -> { showSettings(); true }
                "appearance" -> { showAppearance(); true }
                "language" -> { showLanguage(); true }
                "encoding" -> { showEncoding(); true }
                "pdf" -> {
                    val uri = state.getString("uri")?.let { Uri.parse(it) }
                        ?: return false
                    showPdf(uri, state.getString("name") ?: "PDF",
                        ++openGeneration, state.getInt("page", 0))
                    true
                }
                "office" -> {
                    val uri = state.getString("uri")?.let { Uri.parse(it) }
                        ?: return false
                    openUri(uri)
                    true
                }
                "editor" -> {
                    val uri = state.getString("uri")?.let { Uri.parse(it) }
                    val name = state.getString("name") ?: Strings["untitled"]
                    val kind = try {
                        Detect.Kind.valueOf(state.getString("kind") ?: "TEXT")
                    } catch (e: Exception) { Detect.Kind.TEXT }
                    val result = Detect.Result(kind,
                        state.getString("charset") ?: "UTF-8",
                        state.getBoolean("bom"), "restore",
                        binary = state.getBoolean("binary"))
                    val text = state.getString("text")
                    val brandNew = state.getBoolean("brandNew")
                    // A brand-new buffer restored with sole leaked
                    // chrome ("0%", loading placeholder) and no
                    // genuine edit is empty + clean, never dirty.
                    val leakedRestore = brandNew &&
                        !state.getBoolean("userEdited") && text != null &&
                        PlaceholderGuard.isLeakedChrome(text)
                    when {
                        text != null -> {
                            // Draft transport is UTF-8 (tagged), even
                            // when the file saves as windows-1255/
                            // UTF-16: decode as UTF-8, keep charset
                            // for the next save only (v1.10.1).
                            showEditor(uri, name, result,
                                DraftTransport.encode(text), null,
                                restoredDirty = state.getBoolean("dirty") &&
                                    !leakedRestore,
                                restoredCursor = state.getInt("cursor", 0),
                                restoredPreview = state.getBoolean("preview"),
                                restoredBrandNew = brandNew,
                                bytesCharset = DraftTransport
                                    .decodeCharsetFor(
                                        state.getString("textEncoding")))
                            true
                        }
                        uri != null -> {
                            // Dirty buffer too large for the Bundle (or
                            // clean file): reopen from disk, honestly.
                            pendingRestoreNotice = state.getBoolean("lostChanges")
                            openUri(uri)
                            true
                        }
                        else -> false
                    }
                }
                else -> false
            }
        } catch (e: Exception) { false }
    }

    var pendingRestoreNotice = false

    fun handleIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        return try {
            when (intent.action) {
                Intent.ACTION_VIEW, Intent.ACTION_EDIT -> {
                    val uri = intent.data ?: clipUris(intent).firstOrNull()
                        ?: return false
                    openUri(uri, intent.flags); true
                }
                Intent.ACTION_SEND -> {
                    @Suppress("DEPRECATION")
                    val uri = try {
                        intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                    } catch (e: Exception) { null }
                        ?: clipUris(intent).firstOrNull()
                    if (uri != null) { openUri(uri, intent.flags); true }
                    else {
                        val text = try {
                            intent.getStringExtra(Intent.EXTRA_TEXT)
                        } catch (e: Exception) { null }
                        if (!text.isNullOrEmpty()) {
                            showEditor(null, Strings["untitled"],
                                Detect.Result(Detect.Kind.TEXT,
                                    EncodingChoice.charsetName(encodingMode),
                                    EncodingChoice.bom(encodingMode), "send"),
                                DraftTransport.encode(
                                    SharePolicy.capSendText(text)),
                                bytesCharset = DraftTransport.TEXT_ENCODING)
                            true
                        } else {
                            toast(Strings["nothingToOpen"])
                            showHome(); true
                        }
                    }
                }
                Intent.ACTION_SEND_MULTIPLE -> {
                    @Suppress("DEPRECATION")
                    val uris = try {
                        intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                    } catch (e: Exception) { null }?.filterNotNull()
                        ?: clipUris(intent)
                    val first = uris.firstOrNull()
                    if (first == null) {
                        toast(Strings["nothingToOpen"]); showHome(); true
                    } else {
                        if (uris.size > 1) toast(Strings["multipleNotice"])
                        openFallbacks = uris.drop(1)
                        openFallbackFlags = intent.flags
                        openUri(first, intent.flags); true
                    }
                }
                else -> false
            }
        } catch (e: Exception) {
            // Malformed extras from another app must never crash us.
            showHome(); true
        }
    }

    private fun clipUris(intent: Intent): List<Uri> {
        val clip = try { intent.clipData } catch (e: Exception) { null }
            ?: return emptyList()
        val out = ArrayList<Uri>()
        for (i in 0 until clip.itemCount) {
            try { clip.getItemAt(i).uri?.let { out.add(it) } }
            catch (e: Exception) { }
        }
        return out
    }

    // SAF results
    var pendingSaveAs: ((Uri) -> Unit)? = null

    @Deprecated("deprecated")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_OPEN -> {
                if (resultCode == RESULT_OK) data?.data?.let { uri ->
                    val guard = leaveGuard
                    if (guard != null) guard { openUri(uri, data.flags) }
                    else openUri(uri, data.flags)
                }
            }
            REQ_SAVE_AS -> {
                // Always clear, cancel included: a stale callback must
                // never fire into a later, unrelated create.
                val callback = pendingSaveAs
                pendingSaveAs = null
                if (resultCode == RESULT_OK) data?.data?.let { uri ->
                    takePersistable(uri, data.flags)
                    callback?.invoke(uri)
                }
            }
        }
    }

    fun pickFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                "text/*", "application/pdf", "application/json", "application/xml",
                "application/rtf", "application/msword", "application/vnd.ms-excel",
                "application/vnd.ms-powerpoint",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "application/vnd.oasis.opendocument.text",
                "application/vnd.oasis.opendocument.spreadsheet",
                "application/vnd.oasis.opendocument.presentation",
                "application/octet-stream"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(intent, REQ_OPEN) }
        catch (e: Exception) { toast(Strings["unsupported"]) }
    }

    fun createFile(suggestedName: String, mime: String, onCreated: (Uri) -> Unit) {
        pendingSaveAs = onCreated
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_TITLE, suggestedName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(intent, REQ_SAVE_AS) }
        catch (e: Exception) {
            pendingSaveAs = null
            toast(Strings["saveFailed"])
        }
    }

    fun shareUri(uri: Uri, name: String, kind: Detect.Kind) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = Detect.mimeForKind(kind)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, name)
            // ClipData carries the grant to every chooser target.
            clipData = android.content.ClipData.newUri(contentResolver, name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { startActivity(Intent.createChooser(intent, Strings["share"])) }
        catch (e: Exception) { toast(Strings["unsupported"]) }
    }

    fun shareText(text: String, name: String) {
        if (SharePolicy.textTooLarge(text.length)) {
            showDialog(Strings["share"], Strings["shareTooLargeBody"],
                Strings["ok"], {}, null)
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_SUBJECT, name)
        }
        try { startActivity(Intent.createChooser(intent, Strings["share"])) }
        catch (e: Exception) { toast(Strings["unsupported"]) }
    }

    @Deprecated("deprecated")
    override fun onBackPressed() {
        // Open menu/dialog closes sliding down first (standard motion).
        activeOverlayDismiss?.let { it(); return }
        if (onBackAction?.invoke() == true) return
        if (currentScreen != "home") { showHome(); return }
        super.onBackPressed()
    }

    companion object {
        const val REQ_OPEN = 4101
        const val REQ_SAVE_AS = 4102
    }
}
