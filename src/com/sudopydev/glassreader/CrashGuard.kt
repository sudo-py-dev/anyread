package com.sudopydev.glassreader

import android.os.Build
import android.os.Looper

fun MainActivity.appVersionName(): String = try {
    @Suppress("DEPRECATION")
    packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
} catch (e: Exception) { "unknown" }

fun MainActivity.appVersionCode(): Long = try {
    val info = packageManager.getPackageInfo(packageName, 0)
    // longVersionCode is Android 9+; without the check opening Settings
    // crashed on 8.0 and 8.1.
    @Suppress("DEPRECATION")
    if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
    else info.versionCode.toLong()
} catch (e: Exception) { 0L }

fun MainActivity.crashInfo(error: Throwable): CrashReport.Info =
    CrashReport.fromThrowable(
        appVersionName(),
        "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")",
        Build.MANUFACTURER + " " + Build.MODEL,
        currentScreen, lastAction, error)

/** Append to the bounded local crash log. Synchronous + tiny so
 *  it survives the process dying right after. */
fun MainActivity.recordCrash(error: Throwable): String {
    val report = CrashReport.format(crashInfo(error))
    try {
        val file = java.io.File(filesDir, "crash-log.txt")
        val existing = if (file.exists()) file.readText() else ""
        file.writeText(CrashReport.appendToLog(existing, report))
    } catch (_: Throwable) { }
    return report
}

fun MainActivity.crashLog(): String = try {
    val file = java.io.File(filesDir, "crash-log.txt")
    if (file.exists()) file.readText() else ""
} catch (_: Throwable) { "" }

fun MainActivity.clearCrashLog() {
    try { java.io.File(filesDir, "crash-log.txt").delete() }
    catch (_: Throwable) { }
}

// ---- unclean-shutdown marker + breadcrumbs (v1.10.0) ----
/** Marker writes come from several threads: after a clean stop, work
 *  still finishing in the background must not bring the marker back,
 *  or the next launch reports a crash that never happened. */
private val markerLock = Any()

fun MainActivity.markerFile() = java.io.File(filesDir, "running.marker")

/** Sync-write marker+breadcrumb BEFORE a risky op, so a native
 *  crash / LMK kill leaves evidence. Detail = render params
 *  only; callers must never pass file name/URI/content. */
fun MainActivity.breadcrumb(screen: String, action: String, detail: String) {
    lastAction = action
    try {
        val text = CrashReport.formatBreadcrumb(CrashReport.Breadcrumb(
            appVersionName(), screen, action, detail))
        val onUi = Looper.myLooper() == Looper.getMainLooper()
        // A native crash or kill keeps the page cache, so the write
        // alone survives it; fsync covers power loss. Never on the
        // UI thread, where it stalls screen transitions.
        val out = synchronized(markerLock) {
            if (stopped) return
            java.io.FileOutputStream(markerFile()).also {
                it.write(text.toByteArray(Charsets.UTF_8))
            }
        }
        out.use { if (!onUi) it.fd.sync() }
    } catch (_: Throwable) { }
}

fun MainActivity.readBreadcrumb(): CrashReport.Breadcrumb? = try {
    val f = markerFile()
    if (f.exists()) CrashReport.parseBreadcrumb(f.readText()) else null
} catch (_: Throwable) { null }

fun MainActivity.clearRunningMarker() = synchronized(markerLock) {
    stopped = true
    try { markerFile().delete() } catch (_: Throwable) { }
}

fun MainActivity.recordUnclean(crumb: CrashReport.Breadcrumb) {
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

/** The activity the process-wide handler reports for. Weak: the
 *  handler outlives every recreation and must not keep one alive. */
private var crashOwner = java.lang.ref.WeakReference<MainActivity>(null)
private var crashGuardInstalled = false

/** Global handler: record + flag, then delegate to the system
 *  handler. Next launch shows the report screen instead of
 *  reopening whatever crashed — no blank screen, no loop.
 *  Installed once per process: chaining one handler per recreation
 *  recorded the same crash several times. */
fun MainActivity.installCrashGuard() {
    crashOwner = java.lang.ref.WeakReference(this)
    if (crashGuardInstalled) return
    crashGuardInstalled = true
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        try {
            crashOwner.get()?.let { owner ->
                owner.recordCrash(error)
                owner.prefs.edit()
                    .putBoolean("crashPending", true).commit()
            }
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
fun <T> MainActivity.guard(action: String, block: () -> T): T? {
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
