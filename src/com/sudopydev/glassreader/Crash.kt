package com.sudopydev.glassreader

import java.net.URLEncoder

/**
 * Crash guard + minimal crash report (v1.8.0). Pure-JVM formatting
 * rules, unit-tested. Privacy contract: a report contains ONLY app
 * version, Android version, device model, screen/action, exception
 * class and top stack frames (class.method:line). Never the exception
 * message (it can embed file names/URIs), never file content/name/URI,
 * never personal data. Nothing leaves the device unless the user taps
 * Copy / Share / GitHub issue.
 */
object CrashReport {
    const val MAX_FRAMES = 8
    const val MAX_LOG_CHARS = 24_000
    const val ISSUE_URL =
        "https://github.com/sudo-py-dev/clearread/issues/new"

    data class Info(
        val appVersion: String,
        val androidVersion: String,
        val device: String,
        val screen: String,
        val action: String,
        val exceptionClass: String,
        val frames: List<String>
    )

    /** Keep only safe characters for single-line fields. */
    fun sanitizeField(value: String?, maxLen: Int = 80): String {
        val cleaned = (value ?: "")
            .replace(Regex("[^A-Za-z0-9 ._+\\-/()]"), "")
            .replace(Regex("\\s+"), " ").trim()
        return if (cleaned.length <= maxLen) cleaned
        else cleaned.substring(0, maxLen)
    }

    /** Frame = class.method:line only. File names and any message
     *  text are dropped on purpose. */
    fun frameLine(element: StackTraceElement): String {
        val cls = sanitizeField(element.className, 120)
        val method = sanitizeField(element.methodName, 60)
        val line = if (element.lineNumber > 0) ":${element.lineNumber}" else ""
        return "$cls.$method$line"
    }

    fun fromThrowable(
        appVersion: String, androidVersion: String, device: String,
        screen: String, action: String, error: Throwable
    ): Info = Info(
        appVersion = sanitizeField(appVersion, 24),
        androidVersion = sanitizeField(androidVersion, 40),
        device = sanitizeField(device, 80),
        screen = sanitizeField(screen, 40).ifEmpty { "unknown" },
        action = sanitizeField(action, 60).ifEmpty { "unknown" },
        // Class only — message deliberately excluded (privacy).
        exceptionClass = sanitizeField(error.javaClass.name, 120),
        frames = error.stackTrace.take(MAX_FRAMES).map { frameLine(it) }
    )

    fun format(info: Info): String = buildString {
        appendLine("ClearRead crash report")
        appendLine("App version: ${info.appVersion}")
        appendLine("Android: ${info.androidVersion}")
        appendLine("Device: ${info.device}")
        appendLine("Screen: ${info.screen}")
        appendLine("Action: ${info.action}")
        appendLine("Exception: ${info.exceptionClass}")
        appendLine("Stack (top frames):")
        if (info.frames.isEmpty()) appendLine("  (none)")
        else info.frames.forEach { appendLine("  at $it") }
        append("No file content, file name or personal data is included.")
    }

    /** Bounded local log: newest report last, oldest trimmed whole. */
    fun appendToLog(existing: String, report: String): String {
        val sep = "\n\n---\n\n"
        var log = if (existing.isBlank()) report else existing + sep + report
        while (log.length > MAX_LOG_CHARS) {
            val cut = log.indexOf(sep)
            if (cut < 0) { log = log.takeLast(MAX_LOG_CHARS); break }
            log = log.substring(cut + sep.length)
        }
        return log
    }

    fun latestReport(log: String): String =
        log.substringAfterLast("\n\n---\n\n").trim()

    /** How many reports the bounded log holds (0 = guard quiet). */
    fun reportCount(log: String): Int =
        if (log.isBlank()) 0
        else log.split("\n\n---\n\n").count { it.isNotBlank() }

    /** Clearly-labelled sample so users can see exactly what a
     *  report contains before any crash. Real app/Android/device,
     *  fake screen/exception, no file data. Parseable like a real
     *  report so Copy / GitHub issue behave identically. */
    fun sampleReport(appVersion: String, androidVersion: String,
                     device: String): String =
        "SAMPLE — not a real crash\n" + format(Info(
            appVersion = sanitizeField(appVersion, 24),
            androidVersion = sanitizeField(androidVersion, 40),
            device = sanitizeField(device, 80),
            screen = "sample",
            action = "preview only",
            exceptionClass = "SampleReport (not a crash)",
            frames = listOf(
                "com.sudopydev.glassreader.Example.open:42",
                "com.sudopydev.glassreader.MainActivity.onCreate:170")
        ))

    // ---- unclean-shutdown detection (v1.10.0) ----
    // A native PdfRenderer SIGSEGV or LMK/OOM kill never runs the
    // Java handler, so detection is persistent: a running marker +
    // breadcrumb sync-written before risky ops, cleared on clean
    // background/exit. Dirty marker next launch = closed
    // unexpectedly. Breadcrumb carries screen/action/render params
    // only — never file name, URI or content (sanitized fields).

    data class Breadcrumb(val appVersion: String, val screen: String,
                          val action: String, val detail: String)

    /** Detail is render params only: drop any token that looks
     *  like a path/URI/file name, defense in depth. */
    fun cleanDetail(detail: String): String =
        sanitizeField(detail, 160).split(" ")
            .filter { it.isNotBlank() && !it.contains("/") &&
                !it.contains("\\") }
            .joinToString(" ")

    fun formatBreadcrumb(crumb: Breadcrumb): String = listOf(
        sanitizeField(crumb.appVersion, 24),
        sanitizeField(crumb.screen, 40).ifEmpty { "unknown" },
        sanitizeField(crumb.action, 60).ifEmpty { "unknown" },
        cleanDetail(crumb.detail)
    ).joinToString("\n")

    fun parseBreadcrumb(text: String?): Breadcrumb? {
        val lines = (text ?: "").lines()
        if (lines.size < 3 || lines[0].isBlank()) return null
        return Breadcrumb(lines[0].trim(), lines[1].trim(),
            lines[2].trim(), lines.getOrElse(3) { "" }.trim())
    }

    /** Dirty marker should become a report only when: no Java
     *  report already covers it, the app version is unchanged
     *  (an upgrade kill is not a crash), and we did not die on
     *  the crash screen itself (no re-record loop). */
    fun shouldReportUnclean(crumb: Breadcrumb?, javaCrashPending: Boolean,
                            currentVersion: String): Boolean =
        crumb != null && !javaCrashPending &&
            crumb.appVersion == sanitizeField(currentVersion, 24) &&
            crumb.screen != "crash"

    fun uncleanReport(appVersion: String, androidVersion: String,
                      device: String, crumb: Breadcrumb): String =
        format(Info(
            appVersion = sanitizeField(appVersion, 24),
            androidVersion = sanitizeField(androidVersion, 40),
            device = sanitizeField(device, 80),
            screen = sanitizeField(crumb.screen, 40),
            action = sanitizeField(crumb.action, 60),
            exceptionClass =
                "Closed unexpectedly (native crash or system kill)",
            frames = listOfNotNull(
                cleanDetail(crumb.detail).takeIf { it.isNotBlank() },
                "no Java exception was recorded")
        ))

    private fun enc(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** Prefilled GitHub issue. Field ids match
     *  .github/ISSUE_TEMPLATE/crash_report.yml exactly. */
    fun issueUrl(info: Info): String {
        val title = "Crash: ${info.exceptionClass.substringAfterLast('.')}" +
            " on ${info.screen}"
        val stack = info.frames.joinToString("\n") { "at $it" }
        return ISSUE_URL +
            "?template=crash_report.yml" +
            "&title=" + enc(title) +
            "&app_version=" + enc(info.appVersion) +
            "&android_version=" + enc(info.androidVersion) +
            "&device=" + enc(info.device) +
            "&screen=" + enc(info.screen + " / " + info.action) +
            "&exception=" + enc(info.exceptionClass) +
            "&stack=" + enc(stack)
    }

    /** Parse a formatted report back for Settings display/actions.
     *  Tolerant: unknown/missing fields stay empty, never throws. */
    fun parse(report: String): Info {
        fun field(prefix: String): String = report.lineSequence()
            .firstOrNull { it.startsWith(prefix) }
            ?.removePrefix(prefix)?.trim().orEmpty()
        val frames = report.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("at ") }
            .map { it.removePrefix("at ").trim() }
            .take(MAX_FRAMES).toList()
        val screenAction = field("Screen:")
        return Info(
            appVersion = field("App version:"),
            androidVersion = field("Android:"),
            device = field("Device:"),
            screen = screenAction,
            action = field("Action:"),
            exceptionClass = field("Exception:"),
            frames = frames
        )
    }
}
