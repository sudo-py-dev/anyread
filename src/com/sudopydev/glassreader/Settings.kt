package com.sudopydev.glassreader

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

fun MainActivity.showSettings() {
    onBackAction = { showHome(); true }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pageMargin(), dp(Tokens.Space.sm), pageMargin(), dp(Tokens.Space.section))
    }

    // Grouped grey cards like the reference: section label outside,
    // rows inside a #2C2C2E card with #38383A hairlines.
    var target: LinearLayout = col
    fun sectionLabel(title: String) {
        col.addView(tv(title.uppercase(), Tokens.Type.small, pal.text2, bold = true).apply {
            setPadding(dp(Tokens.Space.xs), dp(Tokens.Space.section), dp(Tokens.Space.xs), dp(Tokens.Space.md))
            letterSpacing = 0.08f
        })
    }
    fun startCard(pad: Float = Tokens.Space.xxl) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(pad), dp(Tokens.Space.sm), dp(pad), dp(Tokens.Space.sm))
            background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.card); setColor(pal.surface)
            }
        }
        col.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        target = card
    }
    fun endCard() { target = col }

    fun hairline() {
        target.addView(View(this).apply { setBackgroundColor(pal.divider) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Tokens.Space.hairline)))
    }

    // Reference nav row: label at start, current value in grey and a
    // chevron at the end (mirrored in RTL by layout direction).
    fun navRow(label: String, value: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.sm), dp(Tokens.Space.huge), dp(Tokens.Space.xxs), dp(Tokens.Space.huge))
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            m3Button(label); tooltipText = null
        }
        row.addView(tv(label, Tokens.Type.labelPlus, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(tv(bidi(value), Tokens.Type.label, pal.text2).apply { maxLines = 1 })
        row.addView(space(dp(Tokens.Space.md), 1))
        row.addView(IconView(this, if (Strings.hebrew) "chevL" else "chevR", pal.text3),
            LinearLayout.LayoutParams(dp(Tokens.Space.page), dp(Tokens.Space.page)))
        row.setOnClickListener { onClick() }
        row.pressSpring()
        target.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // Crash-guard row (v1.9.1, user: "I dont see the crash guard"):
    // shield icon + label + live status, near the top of Settings,
    // always visible whether or not any crash was recorded.
    fun crashRow() {
        val count = CrashReport.reportCount(crashLog())
        val status = when {
            count == 0 -> Strings["noCrashes"]
            count == 1 -> Strings["crashCountOne"]
            else -> Strings["crashCountMany"].format(count)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.sm), dp(Tokens.Space.xl),
                dp(Tokens.Space.xxs), dp(Tokens.Space.xl))
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            m3Button(Strings["crashReports"] + ": " + status)
            tooltipText = null
        }
        row.addView(IconView(this, "shield", pal.text2),
            LinearLayout.LayoutParams(dp(Tokens.Space.page),
                dp(Tokens.Space.page)))
        row.addView(space(dp(Tokens.Space.xl), 1))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        texts.addView(tv(Strings["crashReports"], Tokens.Type.labelPlus,
            pal.text))
        texts.addView(tv(status, Tokens.Type.small, pal.text2).apply {
            setPadding(0, dp(Tokens.Space.micro), 0, 0); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        row.addView(texts, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(IconView(this,
            if (Strings.hebrew) "chevL" else "chevR", pal.text3),
            LinearLayout.LayoutParams(dp(Tokens.Space.page),
                dp(Tokens.Space.page)))
        row.setOnClickListener { showCrashReport(false, backToSettings = true) }
        row.pressSpring()
        target.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT))
    }


    // Support row (v1.10.2, user reference adapted): label at start,
    // external arrow (What's new / Help Center) or chevron (Send
    // feedback / Legal) at the end, mirrored in RTL.
    fun supportRow(label: String, external: Boolean, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.sm), dp(Tokens.Space.huge), dp(Tokens.Space.xxs), dp(Tokens.Space.huge))
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            m3Button(label); tooltipText = null
        }
        row.addView(tv(label, Tokens.Type.labelPlus, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(IconView(this, when {
            external -> "external"
            Strings.hebrew -> "chevL"
            else -> "chevR"
        }, pal.text3),
            LinearLayout.LayoutParams(dp(Tokens.Space.page), dp(Tokens.Space.page)))
        row.setOnClickListener { onClick() }
        row.pressSpring()
        target.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun toggleRow(label: String, value: Boolean, onToggle: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(Tokens.Space.xxxl), 0, dp(Tokens.Space.xxxl))
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            // Switch semantics: label + on/off state for assistive tech.
            m3Button(label + ": " + Strings[if (value) "on" else "off"])
            tooltipText = null
            isSelected = value
        }
        row.addView(tv(label, Tokens.Type.label, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val track = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.toggle)
                setColor(if (value) pal.toggleOnTrack else pal.toggleOffTrack)
            }
        }
        val knob = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (value) pal.toggleOnKnob else pal.toggleOffKnob)
            }
        }
        val knobLp = FrameLayout.LayoutParams(dp(Tokens.Space.section), dp(Tokens.Space.section),
            Gravity.CENTER_VERTICAL or if (value) Gravity.END else Gravity.START)
        knobLp.setMargins(dp(Tokens.Space.micro), 0, dp(Tokens.Space.micro), 0)
        track.addView(knob, knobLp)
        row.addView(track, LinearLayout.LayoutParams(dp(Tokens.Size.toggleWidth), dp(Tokens.Size.toggleHeight)))
        row.setOnClickListener { onToggle(!value); showSettings() }
        row.pressSpring()
        target.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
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
        "en" -> "English"
        "he" -> "עברית"
        else -> Strings["system"]
    }) { showLanguage() }
    hairline()
    crashRow()
    endCard()

    sectionLabel(Strings["editor"])
    startCard()
    navRow(Strings["encoding"], EncodingChoice.label(encodingMode)) {
        showEncoding()
    }
    hairline()
    val fontValue = tv(fontSizeSp.toInt().toString(), Tokens.Type.label, pal.text2)
    val fontLabel = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(Tokens.Space.sm), dp(Tokens.Space.xxxl), dp(Tokens.Space.sm), dp(Tokens.Space.xxs))
    }
    fontLabel.addView(tv(Strings["fontSize"], Tokens.Type.labelPlus, pal.text),
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    fontLabel.addView(fontValue)
    target.addView(fontLabel)
    val fontRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(Tokens.Space.sm), 0, dp(Tokens.Space.sm))
    }
    fontRow.addView(tv("A", Tokens.Type.small, pal.text2))
    fontRow.addView(space(dp(Tokens.Space.xl), 1))
    val slider = android.widget.SeekBar(this).apply {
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
    fontRow.addView(tv("A", Tokens.Type.display, pal.text, bold = true))
    target.addView(fontRow)
    hairline()
    toggleRow(Strings["defaultWrap"], wrapDefault) { wrapDefault = it }
    hairline()
    toggleRow(Strings["lineNumbers"], lineNumbers) { lineNumbers = it }
    endCard()

    // Support (v1.10.2, user reference adapted to ClearRead):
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
    endCard()

    // Footer: centered ClearRead icon, name, version (code) in grey.
    val footer = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, dp(Tokens.Space.section), 0, dp(Tokens.Space.xxl))
    }
    val iconRes = resources.getIdentifier("ic_launcher", "mipmap", packageName)
    if (iconRes != 0) {
        footer.addView(android.widget.ImageView(this).apply {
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
    footer.addView(tv(bidi(appVersionName() + " (" + appVersionCode() + ")"),
        Tokens.Type.label, pal.text2, gravity = Gravity.CENTER).apply {
        setPadding(0, dp(Tokens.Space.md), 0, 0)
        layoutDirection = View.LAYOUT_DIRECTION_LTR
    })
    col.addView(footer)

    val top = makeTopBar(Strings["settings"], null, { showHome() }, emptyList())
    setScreen("settings", scrollable(readingColumn(col), bottomPad = navBarHeight() + dp(Tokens.Space.xxxl)), top, null)
    stateProvider = { android.os.Bundle().apply { putString("screen", "settings") } }
}
