package com.sudopydev.glassreader

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout

// ---------- Support subpages (v1.10.2) ----------
// In-app pages from the Settings Support card: changelog, help and
// legal. Body blocks separated by blank lines; "## " = heading.
// Optional GitHub link row at the end (user tap -> browser).
fun MainActivity.showSupportPage(titleKey: String, bodyKey: String,
                                 githubLink: Boolean) {
    onBackAction = { showSettings(); true }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pageMargin(), dp(Tokens.Space.block), pageMargin(),
            dp(Tokens.Space.section))
    }
    for (block in Strings[bodyKey].split("\n\n")) {
        val lines = block.split("\n")
        var start = 0
        if (lines.firstOrNull()?.startsWith("## ") == true) {
            col.addView(tv(lines[0].removePrefix("## "),
                Tokens.Type.labelPlus, pal.text, bold = true).apply {
                setPadding(0, dp(Tokens.Space.xxl), 0, dp(Tokens.Space.md))
            })
            start = 1
        }
        if (start < lines.size) {
            col.addView(tv(lines.drop(start).joinToString("\n"),
                Tokens.Type.body, pal.text2).apply {
                setLineSpacing(dpF(Tokens.Space.fine), 1f)
            })
        }
    }
    if (githubLink) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.xxl), dp(Tokens.Space.huge),
                dp(Tokens.Space.xxl), dp(Tokens.Space.huge))
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.card); setColor(pal.surface)
            }
            m3Button(Strings["openGithub"]); tooltipText = null
        }
        row.addView(tv(Strings["openGithub"], Tokens.Type.labelPlus, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(IconView(this, "external", pal.text3),
            LinearLayout.LayoutParams(dp(Tokens.Space.page), dp(Tokens.Space.page)))
        row.setOnClickListener { openExternal(SupportLinks.REPO) }
        row.pressSpring()
        col.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(Tokens.Space.section)
        })
    }
    val top = makeSubpageTopBar(Strings[titleKey]) { showSettings() }
    setScreen(titleKey,
        scrollable(readingColumn(col),
            bottomPad = navBarHeight() + dp(Tokens.Space.xxxl)), top, null)
    stateProvider = { android.os.Bundle().apply {
        putString("screen", "settings") } }
}

fun MainActivity.showWhatsNew() =
    showSupportPage("whatsNew", "changelogBody", githubLink = false)

fun MainActivity.showHelpCenter() =
    showSupportPage("helpCenter", "helpBody", githubLink = true)

fun MainActivity.showLegal() =
    showSupportPage("legal", "legalBody", githubLink = true)
