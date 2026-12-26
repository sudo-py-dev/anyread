package com.sudopydev.anyread

import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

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
    // (screenshot: English text, Hebrew UI, numbers on the right).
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
     *  parent: detaching the row once blanked the screen. */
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
