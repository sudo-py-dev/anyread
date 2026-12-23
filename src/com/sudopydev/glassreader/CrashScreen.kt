package com.sudopydev.glassreader

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

fun MainActivity.copyReport(report: String) {
    try {
        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText(
            "ClearRead crash report", report))
        toast(Strings["copied"])
    } catch (e: Exception) { toast(Strings["unsupported"]) }
}

fun MainActivity.shareReport(report: String) {
    try {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "ClearRead crash report")
            putExtra(Intent.EXTRA_TEXT, report)
        }
        startActivity(Intent.createChooser(send, Strings["share"]))
    } catch (e: Exception) { toast(Strings["unsupported"]) }
}

fun MainActivity.openCrashIssue(report: String) {
    try {
        val url = CrashReport.issueUrl(CrashReport.parse(report))
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) { toast(Strings["linkBlocked"]) }
}

/** Clean crash-report screen: guard-active empty state (status +
 *  what a report contains/never contains, no example report)
 *  when no crash; minimal real report + Copy / Share / GitHub
 *  issue / Restore / Clear when there is one. */
fun MainActivity.showCrashReport(fromCrash: Boolean,
                    backToSettings: Boolean = false,
                    unclean: Boolean = false) {
    onBackAction = { if (backToSettings) showSettings() else showHome(); true }
    crashFromSettings = backToSettings
    val log = crashLog()
    val report = CrashReport.latestReport(log)
    val count = CrashReport.reportCount(log)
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
    if (report.isBlank()) {
        // Empty state: prove the guard exists and is on.
        val hero = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(pal.surface)
                setStroke(dp(Tokens.Space.hairline), pal.divider)
            }
            addView(IconView(this@showCrashReport, "shield", pal.text),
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
        actionRow(Strings["clearReports"], false) {
            clearCrashLog()
            showCrashReport(false, backToSettings = backToSettings)
        }
    }
    val top = makeTopBar(Strings["crashReports"], null,
        { if (backToSettings) showSettings() else showHome() },
        emptyList())
    setScreen("crash", scrollable(readingColumn(col),
        bottomPad = dp(Tokens.Space.xxxl)), top, null)
    stateProvider = { Bundle().apply { putString("screen", "home") } }
}
