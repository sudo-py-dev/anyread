package com.sudopydev.glassreader

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

// ---------- Appearance subpage (v1.4.1, user reference) ----------
// Large rounded option cards: selected = filled sampled grey with white
// icon + label, unselected = transparent with a hairline outline and
// grey icon + label. Row 1: System / Light / Dark. Row 2: Black
// (true-black dark bg, white dot) / Grey (sampled #1E1E1E dark bg,
// color wheel). Picking applies live via rebuild(), staying here.
fun MainActivity.showAppearance() {
    onBackAction = { showSettings(); true }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pageMargin(), dp(Tokens.Space.block), pageMargin(), dp(Tokens.Space.section))
    }

    fun optionColumn(label: String, selected: Boolean, icon: View,
                     onClick: () -> Unit): LinearLayout {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            m3Button(label); tooltipText = null
            isSelected = selected
        }
        val card = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.sheet)
                if (selected) setColor(pal.surface)
                else {
                    setColor(Tokens.transparent)
                    setStroke(dp(Tokens.Space.hairline), pal.divider)
                }
            }
            addView(icon, FrameLayout.LayoutParams(dp(Tokens.Icon.option), dp(Tokens.Icon.option), Gravity.CENTER))
        }
        column.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(Tokens.Size.optionCardHeight)))
        column.addView(tv(label, Tokens.Type.labelPlus, if (selected) pal.text else pal.text2,
            gravity = Gravity.CENTER).apply {
            setPadding(0, dp(Tokens.Space.xl), 0, 0); maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        column.setOnClickListener { if (!selected) onClick() }
        column.pressSpring()
        return column
    }

    fun optionRow(columns: List<LinearLayout>): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        columns.forEachIndexed { i, c ->
            if (i > 0) row.addView(space(dp(Tokens.Space.xl), 1))
            row.addView(c, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    fun pickTheme(mode: String) {
        themeMode = mode; currentScreen = "appearance"; rebuild()
    }
    fun pickDarkStyle(style: String) {
        darkStyle = style; currentScreen = "appearance"; rebuild()
    }
    fun glyph(name: String, selected: Boolean): IconView =
        IconView(this, name, if (selected) pal.text else pal.text2)

    col.addView(optionRow(listOf(
        optionColumn(Strings["system"], themeMode == "system",
            HalfCircleView(this, if (themeMode == "system") pal.text else pal.text2)
        ) { pickTheme("system") },
        optionColumn(Strings["light"], themeMode == "light",
            glyph("sun", themeMode == "light")) { pickTheme("light") },
        optionColumn(Strings["dark"], themeMode == "dark",
            glyph("moon", themeMode == "dark")) { pickTheme("dark") }
    )))

    col.addView(space(1, dp(Tokens.Space.gap)))
    col.addView(optionRow(listOf(
        optionColumn(Strings["black"], darkStyle == "black",
            DotView(this, if (pal.dark) Tokens.white else Tokens.black)
        ) { pickDarkStyle("black") },
        optionColumn(Strings["grey"], darkStyle == "grey",
            WheelView(this)) { pickDarkStyle("grey") }
    )))

    if (!pal.dark) {
        col.addView(tv(Strings["darkStyleNote"], Tokens.Type.smallPlus, pal.text2,
            gravity = Gravity.CENTER).apply { setPadding(0, dp(Tokens.Icon.top), 0, 0) })
    }

    val top = makeSubpageTopBar(Strings["appearance"]) { showSettings() }
    setScreen("appearance",
        scrollable(readingColumn(col), bottomPad = navBarHeight() + dp(Tokens.Space.xxxl)), top, null)
    stateProvider = { android.os.Bundle().apply { putString("screen", "appearance") } }
}

// ---------- Language subpage (v1.4.1, user reference) ----------
// One grouped grey card, tall rows, hairlines inset from the start,
// checkmark at the end of the selected row. System / English / עברית
// (native names). Picking persists and flips RTL live via rebuild().
fun MainActivity.showLanguage() {
    onBackAction = { showSettings(); true }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pageMargin(), dp(Tokens.Space.block), pageMargin(), dp(Tokens.Space.section))
    }
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.sheet); setColor(pal.surface)
        }
        clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dpF(Tokens.Radius.sheet))
            }
        }
    }
    val options = listOf(
        "system" to Strings["system"],
        "en" to "English",
        "he" to "עברית"
    )
    options.forEachIndexed { index, (value, label) ->
        val selected = langMode == value
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.page), dp(Tokens.Space.page), dp(Tokens.Space.page), dp(Tokens.Space.page))
            minimumHeight = dp(Tokens.Size.languageRowMin)
            m3Button(label); tooltipText = null
            isSelected = selected
        }
        row.addView(tv(bidi(label), Tokens.Type.titlePlus, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (selected) {
            row.addView(IconView(this, "check", pal.text),
                LinearLayout.LayoutParams(dp(Tokens.Icon.top), dp(Tokens.Icon.top)))
        } else {
            row.addView(space(dp(Tokens.Icon.top), 1))
        }
        row.setOnClickListener {
            if (!selected) {
                langMode = value; currentScreen = "language"; rebuild()
            }
        }
        row.pressSpring()
        card.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (index < options.size - 1) {
            card.addView(View(this).apply { setBackgroundColor(pal.divider) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Tokens.Space.hairline)).apply {
                    marginStart = dp(Tokens.Space.page)
                })
        }
    }
    col.addView(card, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    val top = makeSubpageTopBar(Strings["language"]) { showSettings() }
    setScreen("language",
        scrollable(readingColumn(col), bottomPad = navBarHeight() + dp(Tokens.Space.xxxl)), top, null)
    stateProvider = { android.os.Bundle().apply { putString("screen", "language") } }
}

// ---------- Encoding subpage (v1.7.0, Settings only) ----------
// Same grouped-card/checkmark/RTL pattern as Language. The choice is
// the default for new files; changing it queues conversion of the
// current document on save (see MainActivity.encodingMode). There is
// deliberately no encoding selector in the editor three-dots menu.
fun MainActivity.showEncoding() {
    onBackAction = { showSettings(); true }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pageMargin(), dp(Tokens.Space.block), pageMargin(), dp(Tokens.Space.section))
    }
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.sheet); setColor(pal.surface)
        }
        clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dpF(Tokens.Radius.sheet))
            }
        }
    }
    EncodingChoice.ids.forEachIndexed { index, id ->
        val label = EncodingChoice.label(id)
        val selected = encodingMode == id
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.page), dp(Tokens.Space.page), dp(Tokens.Space.page), dp(Tokens.Space.page))
            minimumHeight = dp(Tokens.Size.languageRowMin)
            m3Button(label); tooltipText = null
            isSelected = selected
        }
        row.addView(tv(bidi(label), Tokens.Type.titlePlus, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (selected) {
            row.addView(IconView(this, "check", pal.text),
                LinearLayout.LayoutParams(dp(Tokens.Icon.top), dp(Tokens.Icon.top)))
        } else {
            row.addView(space(dp(Tokens.Icon.top), 1))
        }
        row.setOnClickListener {
            if (!selected) { encodingMode = id; showEncoding() }
        }
        row.pressSpring()
        card.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (index < EncodingChoice.ids.size - 1) {
            card.addView(View(this).apply { setBackgroundColor(pal.divider) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Tokens.Space.hairline)).apply {
                    marginStart = dp(Tokens.Space.page)
                })
        }
    }
    col.addView(card, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    col.addView(tv(Strings["encodingNote"], Tokens.Type.smallPlus, pal.text2).apply {
        setPadding(dp(Tokens.Space.xs), dp(Tokens.Space.xxl), dp(Tokens.Space.xs), 0)
        setLineSpacing(dpF(Tokens.Space.fine), 1f)
    })

    val top = makeSubpageTopBar(Strings["encoding"]) { showSettings() }
    setScreen("encoding",
        scrollable(readingColumn(col), bottomPad = navBarHeight() + dp(Tokens.Space.xxxl)), top, null)
    stateProvider = { android.os.Bundle().apply { putString("screen", "encoding") } }
}
