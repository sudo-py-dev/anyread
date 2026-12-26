package com.sudopydev.anyread

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText

internal fun MainActivity.editorTextView(content: String): EditText = EditText(this).apply {
    setText(content)
    textSize = EditorGuard.clampFontSp(fontSizeSp)
    setTextColor(pal.text)
    hint = Strings["tapToEdit"] // grey hint only, never content
    // No external insertion into content: autofill and view-state
    // restore are both off (placeholder leak class).
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    isSaveEnabled = false
    freezesText = false
    setHintTextColor(pal.text3)
    typeface = Typeface.MONOSPACE
    setBackgroundColor(Tokens.transparent)
    gravity = Gravity.TOP or Gravity.START
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
        InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN
    includeFontPadding = false
    setLineSpacing(dpF(Tokens.Space.micro), 1f)
    highlightColor = pal.selection
    // Natural keyboard: opening an existing file must not
    // auto-focus, blink a cursor, or raise the keyboard. Focus is
    // granted by showKeyboard() on tap / New text / find only.
    isFocusable = false
    isFocusableInTouchMode = false
    isCursorVisible = true
    isVerticalScrollBarEnabled = false
    isHorizontalScrollBarEnabled = false
    // Per-paragraph direction: each paragraph aligns to its own
    // first-strong side (Hebrew para right, English/code para
    // left) while the gutter follows the document majority.
    textDirection = View.TEXT_DIRECTION_FIRST_STRONG
    textAlignment = View.TEXT_ALIGNMENT_GRAVITY
    styleTextMarkers(this)
}

/** Line numbers synced to the editor's own scroll. A number sits on the
 *  baseline of the first visual line of its logical line, taken from
 *  getLineBounds (padding, scroll and spacing included), so wrapped
 *  lines never drift. Only visible lines are drawn, scanning the
 *  Editable in place; numbering resumes from an anchor (offset -> line)
 *  so a scroll scans only the distance moved. */
class LineGutter(private val act: MainActivity, private val edit: EditText) : View(act) {
    var rtl = false
    private var anchorOffset = 0
    private var anchorLine = 1
    private val bounds = Rect()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = act.pal.gutter; typeface = Typeface.MONOSPACE
    }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** Text before the anchor may have changed: count from the top. */
    fun textChanged(from: Int) {
        if (from < anchorOffset) { anchorOffset = 0; anchorLine = 1 }
    }

    override fun onDraw(canvas: Canvas) {
        paint.textSize = edit.textSize * 0.75f
        // Numbers align toward the text on either side.
        paint.textAlign = if (rtl) Paint.Align.LEFT else Paint.Align.RIGHT
        val x = if (rtl) act.dpF(Tokens.Space.lg) else width - act.dpF(Tokens.Space.lg)
        val layout = edit.layout
        if (layout == null) {
            val baseline = edit.getLineBounds(0, bounds)
            canvas.drawText("1", x, (baseline - edit.scrollY).toFloat(), paint)
            return
        }
        val text = edit.text ?: return
        val firstVisual = layout.getLineForVertical(edit.scrollY)
            .coerceIn(0, layout.lineCount - 1)
        val lastVisual = layout.getLineForVertical(edit.scrollY + height)
            .coerceIn(firstVisual, layout.lineCount - 1)
        val firstStart = layout.getLineStart(firstVisual)
        if (anchorOffset > firstStart || anchorOffset > text.length) {
            anchorOffset = 0; anchorLine = 1
        }
        var line = anchorLine
        for (i in anchorOffset until minOf(firstStart, text.length))
            if (text[i] == '\n') line++
        anchorOffset = firstStart; anchorLine = line
        for (visual in firstVisual..lastVisual) {
            val start = layout.getLineStart(visual)
            if (start != 0 && (start > text.length || text[start - 1] != '\n')) continue
            val baseline = edit.getLineBounds(visual, bounds) - edit.scrollY
            canvas.drawText(line.toString(), x, baseline.toFloat(), paint)
            line++
        }
    }
}
