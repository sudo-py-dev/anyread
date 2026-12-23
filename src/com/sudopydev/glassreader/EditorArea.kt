package com.sudopydev.glassreader

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

private fun MainActivity.editorTextView(content: String): EditText = EditText(this).apply {
    setText(content)
    textSize = EditorGuard.clampFontSp(fontSizeSp)
    setTextColor(pal.text)
    hint = Strings["tapToEdit"] // grey hint only, never content
    // No external insertion into content: autofill and view-state
    // restore are both off (v1.5.3 placeholder leak class).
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
    // Natural keyboard (v1.4.0): opening an existing file must not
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
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        textCursorDrawable = GradientDrawable().apply {
            setSize(dp(Tokens.Space.xxs), dp(Tokens.Space.page)); setColor(pal.text)
        }
        val handle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setSize(dp(Tokens.Icon.top), dp(Tokens.Icon.top)); setColor(pal.text)
        }
        setTextSelectHandle(handle)
        setTextSelectHandleLeft(handle)
        setTextSelectHandleRight(handle)
    }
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

/** The text, its line numbers and their arrangement: wrap or sideways
 *  scroll, and the side the numbers sit on. */
class EditorArea(private val act: MainActivity, private val doc: EditorDocument) {
    private val state = doc.state
    val edit = act.editorTextView(doc.initialText)
    val gutter = LineGutter(act, edit)
    val editorRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
    private val hScroll = HorizontalScrollView(act).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
    }
    // Gutter side follows the FILE's direction, not the UI language
    // (v1.3.2 screenshot: English text, Hebrew UI, numbers on the right).
    private var rtl: Boolean? = null

    init {
        gutter.visibility = if (act.lineNumbers) View.VISIBLE else View.GONE
        editorRow.addView(gutter, LinearLayout.LayoutParams(gutterWidth(),
            ViewGroup.LayoutParams.MATCH_PARENT))
        applyWrap()
        edit.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> gutter.invalidate() }
        edit.setOnScrollChangeListener { _, _, _, _, _ -> gutter.invalidate() }
        gutter.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                edit.setSelection(edit.text.length)
                act.showKeyboard(edit)
            }
            true
        }
        // Tap anywhere focuses and opens the keyboard. Touch (not click) so it
        // fires even where the empty EditText does not consume the gesture, and
        // never consumes, so cursor placement and selection keep working.
        edit.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) act.showKeyboard(edit)
            false
        }
    }

    private fun gutterWidth() =
        act.dp(GutterMath.gutterWidthDp(edit.lineCount).toFloat())

    /** Replace the text without it counting as the user typing. */
    fun setTextQuietly(text: String, cursor: Int = 0) {
        state.applyingHistory = true
        edit.setText(text)
        edit.setSelection(cursor.coerceIn(0, edit.text.length))
        state.applyingHistory = false
        gutter.textChanged(0)
    }

    /** Row flips so the gutter sits on the text-start side; editor
     *  padding is tight on the gutter side. */
    fun applyContentDirection(force: Boolean = false, editStart: Int = 0) {
        // Bounded scan of the Editable in place (first 8000 chars, no
        // full copy); edits past the sample cannot flip direction.
        if (force || editStart <= 8000) {
            val now = ContentDirection.isRtl(edit.text ?: "", Strings.hebrew)
            if (force || now != rtl) {
                rtl = now; gutter.rtl = now
                val direction = if (now) View.LAYOUT_DIRECTION_RTL
                    else View.LAYOUT_DIRECTION_LTR
                editorRow.layoutDirection = direction
                edit.layoutDirection = direction
                val end = act.dp(Sizing.editorPaddingDp(act.screenWidthDp()).toFloat())
                val start = if (act.lineNumbers) act.dp(Tokens.Space.md) else end
                val vertical = act.dp(Tokens.Space.xl)
                if (now) edit.setPadding(end, vertical, start, vertical)
                else edit.setPadding(start, vertical, end, vertical)
            }
        }
        val params = gutter.layoutParams
        if (params.width != gutterWidth()) {
            params.width = gutterWidth(); gutter.layoutParams = params
        }
        gutter.invalidate()
    }

    fun showLineNumbers(on: Boolean) {
        gutter.visibility = if (on) View.VISIBLE else View.GONE
        applyContentDirection(force = true)
    }

    /** Only swaps edit/hScroll inside editorRow, never editorRow's own
     *  parent: detaching the row once blanked the screen (v1.3.1). */
    fun applyWrap() {
        hScroll.removeAllViews()
        (edit.parent as? ViewGroup)?.removeView(edit)
        (hScroll.parent as? ViewGroup)?.removeView(hScroll)
        edit.setHorizontallyScrolling(!state.wrap)
        val fill = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        if (state.wrap) editorRow.addView(edit, fill)
        else {
            hScroll.addView(edit, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            editorRow.addView(hScroll, fill)
        }
    }
}
