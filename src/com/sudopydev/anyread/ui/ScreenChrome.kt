package com.sudopydev.anyread

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

fun MainActivity.makeBottomBar(items: List<View>): SurfaceBar {
    // Floating toolbar (M3 docked/floating toolbar replaces the
    // bottom app bar): 56dp pill, 48dp items (M3 minimum target,
    // save circle fills its item), 24dp icons, even 4dp gaps.
    val bar = SurfaceBar(this, pal, Sizing.PILL_HEIGHT_DP / 2f)
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.md), dp(Tokens.Space.xs), dp(Tokens.Space.md), dp(Tokens.Space.xs))
    }
    items.forEachIndexed { i, v ->
        if (i > 0) row.addView(space(dp(Tokens.Space.xs), 1))
        if (v is TextView) {
            v.gravity = Gravity.CENTER
            v.minWidth = dp(Sizing.PILL_ITEM_DP.toFloat())
            row.addView(v, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(Sizing.PILL_ITEM_DP.toFloat())))
        } else {
            row.addView(v, LinearLayout.LayoutParams(
                dp(Sizing.PILL_ITEM_DP.toFloat()), dp(Sizing.PILL_ITEM_DP.toFloat())))
        }
    }
    bar.addView(row, FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    return bar
}

fun MainActivity.space(w: Int, h: Int): View = View(this).apply {
    layoutParams = LinearLayout.LayoutParams(w, h)
}

fun MainActivity.scrollable(content: View, topPad: Int = topInset(), bottomPad: Int = bottomInset()): ScrollView {
    val sv = ScrollView(this).apply {
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        // Viewport ends below top circles / above bottom pill and
        // CLIPS there: scrolling text never runs behind buttons
        // (DOCX screenshot), scroll end still reachable.
        setPadding(0, topPad, 0, bottomPad)
        clipToPadding = true
    }
    val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    wrap.addView(content, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    sv.addView(wrap, ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    return sv
}

/** Bidi isolate: filename/label keeps its own reading order
 *  (name.ext, English, עברית) while placement follows UI start. */
fun MainActivity.bidi(text: String): String = UiDirection.isolate(text)

fun MainActivity.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun MainActivity.loadingView(label: String): View {
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
    }
    val spinner = android.widget.ProgressBar(this).apply {
        indeterminateTintList = android.content.res.ColorStateList.valueOf(pal.text2)
    }
    col.addView(spinner, LinearLayout.LayoutParams(dp(Tokens.Size.spinner), dp(Tokens.Size.spinner)))
    col.addView(tv(bidi(label), Tokens.Type.body, pal.text2).apply { setPadding(0, dp(Tokens.Space.xxxl), 0, 0); gravity = Gravity.CENTER; maxLines = 1 })
    val bar = android.widget.ProgressBar(this, null,
        android.R.attr.progressBarStyleHorizontal).apply {
        max = 100; progress = 0; visibility = View.GONE
        progressTintList = android.content.res.ColorStateList.valueOf(pal.text)
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(pal.surfaceHi)
    }
    loadingBar = bar
    col.addView(bar, LinearLayout.LayoutParams(dp(Tokens.Size.dialogMaxWidth) / 2,
        ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(Tokens.Space.xxl) })
    val pct = tv("", Tokens.Type.small, pal.text2, mono = true, gravity = Gravity.CENTER)
        .apply { setPadding(0, dp(Tokens.Space.lg), 0, 0); visibility = View.GONE }
    loadingPct = pct
    col.addView(pct)
    return FrameLayout(this).apply {
        addView(col, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }
}
