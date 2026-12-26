package com.sudopydev.anyread

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

fun MainActivity.showSettings() {
    onBackAction = { showHome(); true }
    val act = this
    val col = pageColumn(Tokens.Space.sm)

    with(GroupedList(this, col)) {
        // Crash-guard row (user: "I dont see the crash guard"):
        // live status, visible whether or not a crash was recorded.
        fun crashRow() {
            val count = CrashReport.reportCount(crashLog())
            statusRow("shield", Strings["crashReports"], when (count) {
                0 -> Strings["noCrashes"]
                1 -> Strings["crashCountOne"]
                else -> Strings["crashCountMany"].format(count)
            }) { showCrashReport(false, backToSettings = true) }
        }

        sectionLabel(Strings["general"])
        startCard()
        navRow(Strings["appearance"], when (themeMode) {
            "light" -> Strings["light"]
            "dark" -> Strings["dark"]
            else -> Strings["system"]
        }) { showAppearance() }
        hairline()
        navRow(Strings["language"], when (langMode) {
            "en" -> Strings["english"]
            "he" -> Strings["hebrew"]
            else -> Strings["system"]
        }) { showLanguage() }
        hairline()
        crashRow()

        sectionLabel(Strings["editor"])
        startCard()
        navRow(Strings["encoding"], EncodingChoice.label(encodingMode)) {
            showEncoding()
        }
        hairline()
        val fontValue = tv(fontSizeSp.toInt().toString(), Tokens.Type.label, pal.text2)
        val fontLabel = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.sm), dp(Tokens.Space.xxxl), dp(Tokens.Space.sm), dp(Tokens.Space.xxs))
        }
        fontLabel.addView(tv(Strings["fontSize"], Tokens.Type.labelPlus, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fontLabel.addView(fontValue)
        add(fontLabel)
        val fontRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(Tokens.Space.sm), 0, dp(Tokens.Space.sm))
        }
        fontRow.addView(tv(Strings["fontSample"], Tokens.Type.small, pal.text2))
        fontRow.addView(space(dp(Tokens.Space.xl), 1))
        val slider = android.widget.SeekBar(act).apply {
            layoutDirection = uiLayoutDirection()
            contentDescription = Strings["fontSize"]
            max = 14
            progress = (fontSizeSp - 11f).toInt().coerceIn(0, 14)
            progressTintList = android.content.res.ColorStateList.valueOf(pal.text)
            thumbTintList = android.content.res.ColorStateList.valueOf(pal.text)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) { fontSizeSp = 11f + p; fontValue.text = (11 + p).toString() }
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
            })
        }
        fontRow.addView(slider, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fontRow.addView(space(dp(Tokens.Space.xl), 1))
        fontRow.addView(tv(Strings["fontSample"], Tokens.Type.display, pal.text, bold = true))
        add(fontRow)
        hairline()
        toggleRow(Strings["defaultWrap"], wrapDefault) { wrapDefault = it }
        hairline()
        toggleRow(Strings["lineNumbers"], lineNumbers) { lineNumbers = it }

        // Support (user reference adapted to AnyRead):
        // grouped card, external arrows for What's new / Help Center,
        // chevrons for Send feedback / Legal. Sampled palette/tokens.
        sectionLabel(Strings["support"])
        startCard()
        supportRow(Strings["whatsNew"], external = true) { showWhatsNew() }
        hairline()
        supportRow(Strings["helpCenter"], external = true) { showHelpCenter() }
        hairline()
        supportRow(Strings["sendFeedback"], external = false) {
            openExternal(SupportLinks.ISSUE_CHOOSER)
        }
        hairline()
        supportRow(Strings["legal"], external = false) { showLegal() }
    }

    // Footer: centered AnyRead icon, name, version (code) in grey.
    val footer = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, dp(Tokens.Space.section), 0, dp(Tokens.Space.xxl))
    }
    val iconRes = resources.getIdentifier("ic_launcher", "mipmap", packageName)
    if (iconRes != 0) {
        footer.addView(android.widget.ImageView(act).apply {
            setImageResource(iconRes)
            contentDescription = Strings["app"]
        }, LinearLayout.LayoutParams(dp(Tokens.Space.hero + Tokens.Space.xxl),
            dp(Tokens.Space.hero + Tokens.Space.xxl)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
    }
    footer.addView(tv(Strings["app"], Tokens.Type.title, pal.text,
        gravity = Gravity.CENTER).apply {
        setPadding(0, dp(Tokens.Space.xxl), 0, 0)
    })
    footer.addView(tv(bidi(Strings["version"].format(appVersionName() + " (" + appVersionCode() + ")")),
        Tokens.Type.label, pal.text2, gravity = Gravity.CENTER).apply {
        setPadding(0, dp(Tokens.Space.md), 0, 0)
        layoutDirection = View.LAYOUT_DIRECTION_LTR
    })
    col.addView(footer)

    showPage("settings", col,
        makeTopBar(Strings["settings"], null, { showHome() }, emptyList()))
}
