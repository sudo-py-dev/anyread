package com.sudopydev.glassreader

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.util.concurrent.Executors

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
    var destroyed = false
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

    // ---------- standard motion (Tokens.Motion) ----------
    // Subpages/menus/dialogs open sliding up (fade + subtle scale) and
    // close sliding down; screens slide/fade forward, back reverses.
    // Animator duration scale 0 (reduced motion) = instant, no transforms.
    var suppressNextTransition = false
    var firstScreen = true
    var activeOverlayDismiss: (() -> Unit)? = null

    var motionCache = true
    var motionCacheAt = 0L

    var statusBarId = -2
    var navBarId = -2

    var navInsetPx = -1

    // ---------- shared components ----------

    val typefaceCache = HashMap<Int, Typeface>()

    // One quiet floating glass pill. Items are bare icons / small text.

    // ---------- glass menu / dialog ----------

    // Reliable keyboard. Root causes fixed vs v1.1.0: (1) SHOW_IMPLICIT is
    // suppressible and was ignored before the window had focus; (2) top/bottom
    // icon buttons were touch-focusable and stole initial focus from the
    // editor, so the IME had no served view; (3) single post() raced layout.
    // Now: requestFocusFromTouch, WindowInsetsController.show(ime) on API 30+,
    // IMM fallback, and bounded retries until the window is focused.
    var pendingKeyboardTarget: View? = null
    var keyboardGeneration = 0

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) pendingKeyboardTarget?.let { showKeyboard(it) }
    }

    // ---------- recents ----------

    // Recents metadata cached in memory: cold-start home renders
    // instantly, JSON parsed once, invalidated only on mutation.
    // (Bounded at 30 small entries; parsing off-UI would flash the
    // empty state for returning users, so it stays synchronous.)
    var recentsCache: List<Recent>? = null

    // ---------- file opening ----------

    var pendingRestoreNotice = false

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

    @Deprecated("deprecated")
    override fun onBackPressed() {
        // Open menu/dialog closes sliding down first (standard motion).
        activeOverlayDismiss?.let { it(); return }
        if (onBackAction?.invoke() == true) return
        if (currentScreen != "home") { showHome(); return }
        super.onBackPressed()
    }

}
