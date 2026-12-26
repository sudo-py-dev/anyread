package com.sudopydev.anyread

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

/** One distinct icon per file type (FileIcons, unit-tested). */
fun MainActivity.kindIcon(kind: Detect.Kind): String = FileIcons.iconFor(kind)

fun MainActivity.mainHomeBar(): LinearLayout {
    // M3: New text lives once, as the labeled tonal button below;
    // the top bar keeps one tonal icon button (settings). No
    // duplicated action, no ambiguous pencil icon.
    return makeTopBarCustom(
        Strings["app"],
        null,
        iconButton("settings", Strings["settings"]) { showSettings() }
    )
}

fun MainActivity.mainHomeAddButton(): FrameLayout {
    // ONE action button: grey circle + (user example) opening a
    // slide-up menu with Open file / New text (icon+label).
    return FrameLayout(this).apply {
        background = circleBg() // identical to settings/top circles
        m3Button(Strings["open"] + " / " + Strings["new"])
        addView(IconView(this@mainHomeAddButton, "plus", pal.text),
            FrameLayout.LayoutParams(dp(Tokens.Icon.pill), dp(Tokens.Icon.pill), Gravity.CENTER))
        pressSpring()
        setOnClickListener {
            showMenu(it, listOf(
                MenuItem(Strings["open"], "file") { pickFile() },
                MenuItem(Strings["new"], "edit") { newTextFile() }
            ))
        }
    }
}

fun MainActivity.homeBottomActions(vararg circles: View) = SurfaceBar(this, pal, Tokens.Radius.homeAction).apply {
    plain()
    for (circle in circles) addView(circle, FrameLayout.LayoutParams(
        dp(Sizing.PILL_HEIGHT_DP.toFloat()), dp(Sizing.PILL_HEIGHT_DP.toFloat()), Gravity.CENTER))
}

fun MainActivity.showEmptyHome(homeBar: View, plus: View) {
    // Empty state stays reference-clean: centered icon, title, grey
    // body; actions in the same bottom bar as recents home.
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(Tokens.Space.hero), 0, dp(Tokens.Space.hero), 0)
    }
    col.addView(IconView(this, "book", pal.text),
        LinearLayout.LayoutParams(dp(Tokens.Space.hero), dp(Tokens.Space.hero)))
    col.addView(tv(Strings["emptyTitle"], Tokens.Type.headline, pal.text, bold = true,
        gravity = Gravity.CENTER).apply { setPadding(0, dp(Tokens.Icon.top), 0, 0) })
    col.addView(tv(Strings["emptyBody"], Tokens.Type.bodyPlus, pal.text2,
        gravity = Gravity.CENTER).apply {
        setPadding(0, dp(Tokens.Space.lg), 0, 0); setLineSpacing(dpF(Tokens.Space.fine), 1f)
    })
    val centered = FrameLayout(this).apply {
        addView(col, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER))
    }
    setScreen("home", centered, homeBar, homeBottomActions(plus),
        Gravity.BOTTOM or Gravity.END)
    stateProvider = { android.os.Bundle().apply { putString("screen", "home") } }
}

fun MainActivity.newTextFile() {
    // New files use the Settings encoding choice.
    showEditor(null, Strings["untitled"],
        Detect.Result(Detect.Kind.TEXT,
            EncodingChoice.charsetName(encodingMode),
            EncodingChoice.bom(encodingMode), "new"), ByteArray(0))
}
