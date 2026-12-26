package com.sudopydev.anyread

import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue

/** Text sizes and paints of a sheet at zoom 1; safe off the UI thread. */
class SheetText(act: MainActivity) {
    val plain = paint(act, false)
    val bold = paint(act, true)
    val metrics = SheetLayout.Companion.Metrics(act.dpF(Tokens.Space.lg), act.dpF(Tokens.Space.md),
        plain.fontMetricsInt.let { it.descent - it.ascent }.toFloat(),
        act.dpF(Tokens.Size.cellMinWidth), act.dpF(Tokens.Size.cellMaxWidth), MAX_LINES)

    private fun paint(act: MainActivity, bold: Boolean) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = act.pal.text
        typeface = act.cachedTypeface(mono = false, bold = bold)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
            Tokens.Type.smallPlus, act.resources.displayMetrics)
    }

    fun measure(sheet: Office.Sheet): SheetLayout {
        val a = TextPaint(plain); val b = TextPaint(bold)
        return SheetLayout.measure(sheet.rows, sheet.look, metrics,
            { text, heavy -> (if (heavy) b else a).measureText(text) },
            { text, heavy, width -> layout(text, if (heavy) b else a, width.toInt(),
                SheetLook.NATURAL, MAX_LINES).lineCount })
    }

    fun layout(text: CharSequence, paint: TextPaint, width: Int, align: Int, lines: Int): StaticLayout {
        val direction = TextDirectionHeuristics.FIRSTSTRONG_LTR
        val rtl = direction.isRtl(text, 0, text.length)
        // Layouts only know "start" and "end" of the text's own direction.
        val alignment = when (align) {
            SheetLook.CENTER -> Layout.Alignment.ALIGN_CENTER
            SheetLook.RIGHT -> if (rtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE
            SheetLook.LEFT -> if (rtl) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, maxOf(1, width))
            .setAlignment(alignment).setTextDirection(direction).setIncludePad(false)
            .setMaxLines(maxOf(1, lines)).setEllipsize(TextUtils.TruncateAt.END).build()
    }

    private companion object { const val MAX_LINES = 6 }
}
