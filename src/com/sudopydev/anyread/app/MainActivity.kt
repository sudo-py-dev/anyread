package com.sudopydev.anyread

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
     *  native render on the UI thread (native-crash audit). */
    val pdfExecutor = Executors.newSingleThreadExecutor()
    /** Saves get their own threads: a write in progress must finish even
     *  when the activity goes away (io is interrupted then), and one hung
     *  provider must not block saving a copy elsewhere. */
    val saveExecutor = Executors.newCachedThreadPool()
    val ui = Handler(Looper.getMainLooper())
    lateinit var root: FrameLayout
    lateinit var contentHost: FrameLayout
    var topBar: View? = null
    var bottomBar: SurfaceBar? = null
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
    /** Current editor's save-as target handler. Outlives the callback of
     *  a create request when the editor was rebuilt meanwhile. */
    var saveAsHandler: ((Uri) -> Unit)? = null
    /** Rebuild in progress: state providers keep the whole text, there is
     *  no Bundle size limit when the state never leaves memory. */
    var snapshotFullText = false
    /** Undo history handed from the old editor to its rebuilt twin. */
    var carriedHistory: Pair<List<String>, List<String>>? = null
    /** Parsed document and position handed across an office rebuild. */
    /** In the background: no running marker (see breadcrumb). */
    @Volatile var stopped = false
    var carriedPdfUnlock: PdfUnlock? = null
    var carriedOffice: Pair<Detect.Result, Office.Doc>? = null
    var pendingOfficeView: Bundle? = null
    /** SEND_MULTIPLE remainder: tried in order when an open fails. */
    var openFallbacks: List<Uri> = emptyList()
    var openFallbackFlags = 0
    var homeGeneration = 0
    var destroyed = false
    var loadingBar: android.widget.ProgressBar? = null
    /** Last user-visible action, for the minimal crash report. */
    @Volatile var lastAction = "launch"
    var loadingPct: TextView? = null

    val prefs by lazy { getSharedPreferences("anyread", MODE_PRIVATE) }
    internal val choiceCache = ChoiceCache()
    /** Current/last-opened editor document (for encoding conversion):
     *  changing Encoding in Settings converts THIS document on save,
     *  never every existing file. In-memory only. */
    var lastEditorUri: String? = null
    var lastEditorCharset: String = "UTF-8"
    var lastEditorBom: Boolean = false
    var pendingConversionUri: String? = null
    var pendingConversionChoice: String? = null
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
        applySystemBars()
        root.layoutDirection = uiLayoutDirection()

        io.execute { Icons.prewarm() } // icon paths parsed once, off UI
        lastConfig = Configuration(resources.configuration)
        loadInitialScreen(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        saveScreenSnapshot(outState)
    }

    override fun onPause() {
        persistRecovery()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        // Foreground again: running marker back on.
        stopped = false
        breadcrumb(currentScreen, lastAction, "")
    }

    override fun onStop() {
        // Clean background: a later system kill is not a crash.
        clearRunningMarker()
        super.onStop()
    }

    override fun onDestroy() {
        closeSession()
        super.onDestroy()
    }

    internal var lastConfig: Configuration? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateConfiguration(newConfig)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        acceptNewDocumentIntent(intent)
    }

    var suppressNextTransition = false
    var firstScreen = true
    var activeOverlayDismiss: (() -> Unit)? = null
    /** The menu/dialog layer on screen, and its title if a dialog. */
    var overlayView: View? = null
    var dialogTitle: String? = null

    var motionCache = true
    var motionCacheAt = 0L

    /** Real bottom system bar inset; the resource dimen overestimates
     *  gesture navigation. */
    var navInsetPx = 0
    /** A dialog requested while another overlay is up, shown after it. */
    var queuedDialog: (() -> Unit)? = null
    /** Crash screen was opened from Settings, so Back returns there. */
    var crashFromSettings = false

    val typefaceCache = HashMap<Int, Typeface>()

    // Reliable keyboard. Root causes it avoids: (1) SHOW_IMPLICIT is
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

    // Recents metadata cached in memory: cold-start home renders
    // instantly, JSON parsed once, invalidated only on mutation.
    // (Bounded at 30 small entries; parsing off-UI would flash the
    // empty state for returning users, so it stays synchronous.)
    var recentsCache: List<Recent>? = null

    var pendingRestoreNotice = false

    var pendingSaveAs: ((Uri) -> Unit)? = null
    /** A create request is out whose callback did not survive (process
     *  death, rebuild): the restored editor takes the new file. */
    var awaitingSaveAs = false

    @Deprecated("deprecated")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        handlePickerResult(requestCode, resultCode, data)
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
