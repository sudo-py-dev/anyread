package com.sudopydev.anyread

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

fun MainActivity.dp(v: Float): Int = (v * resources.displayMetrics.density).toInt()

fun MainActivity.dpF(v: Float): Float = v * resources.displayMetrics.density

// Best sizing: margins/widths adapt to screen width (Sizing, unit-tested).
fun MainActivity.screenWidthDp(): Int =
    (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()

fun MainActivity.pageMargin(): Int = dp(Sizing.pageMarginDp(screenWidthDp()).toFloat())

/** Column capped at the reading width, measured on every layout pass
 *  so rotation and split-screen resize never clip or shrink it. */
private class ReadingColumn(context: android.content.Context, val maxWidthPx: Int) :
    FrameLayout(context) {
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val given = View.MeasureSpec.getSize(widthSpec)
        val side = maxOf(0, (given - maxWidthPx) / 2)
        if (paddingLeft != side) setPadding(side, 0, side, 0)
        super.onMeasure(widthSpec, heightSpec)
    }
}

/** Center [content] in a reading column capped at 720dp on wide screens. */
fun MainActivity.readingColumn(content: View): FrameLayout =
    ReadingColumn(this, dp(Sizing.READING_MAX_DP.toFloat())).apply {
        addView(content, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

fun MainActivity.matchParent() = FrameLayout.LayoutParams(
    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

fun MainActivity.uiLayoutDirection(): Int =
    if (Strings.hebrew) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

fun MainActivity.uiTextDirection(): Int =
    if (Strings.hebrew) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR

// UI text follows the UI language: without a forced
// textDirection, Gravity.START resolves by each label's own
// paragraph direction, so "English" stuck left inside Hebrew UI.
// Content views override with TEXT_DIRECTION_FIRST_STRONG after.
fun MainActivity.tv(text: String, size: Float, color: Int, bold: Boolean = false,
       mono: Boolean = false, gravity: Int = Gravity.START): TextView =
    TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color)
        // Labels are never content (percent-chip leak):
        // no focus, no autofill harvesting, no view-state save/
        // restore, so a label like "0%"/"100%" cannot be inserted
        // into the editor by autofill/IME/state machinery.
        isFocusable = false; isFocusableInTouchMode = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false; freezesText = false
        this.gravity = gravity
        layoutDirection = uiLayoutDirection()
        textDirection = uiTextDirection()
        textAlignment = View.TEXT_ALIGNMENT_GRAVITY
        typeface = cachedTypeface(mono, bold)
        includeFontPadding = false
    }

fun MainActivity.cachedTypeface(mono: Boolean, bold: Boolean): Typeface {
    val key = (if (mono) 2 else 0) + (if (bold) 1 else 0)
    return typefaceCache.getOrPut(key) {
        when {
            mono && bold -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            mono -> Typeface.MONOSPACE
            bold -> Typeface.create("sans-serif-medium", Typeface.BOLD)
            else -> Typeface.create("sans-serif", Typeface.NORMAL)
        }
    }
}
