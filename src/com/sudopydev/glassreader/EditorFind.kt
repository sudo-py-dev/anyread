package com.sudopydev.glassreader

import android.text.InputType
import android.text.Spannable
import android.text.style.BackgroundColorSpan
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText

/** Find in the document, in the text or in its preview. */
class EditorFind(private val screen: EditorScreen) {
    private val act = screen.act
    private val pal = act.pal
    private val edit = screen.area.edit
    private val findInput = EditText(act).apply {
        hint = Strings["find"]; textSize = Tokens.Type.body
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false; freezesText = false
        setTextColor(pal.text); setHintTextColor(pal.text3)
        setBackgroundColor(Tokens.transparent)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN
        maxLines = 1
    }
    private val findCount = act.tv("", Tokens.Type.small, pal.text2, mono = true)
    val bar: View = act.searchModeBar(findInput, findCount,
        prev = { step(-1) }, next = { step(1) }, onClose = { close() })
    var isOpen = false
        private set
    private var keyboardBefore = false
    private var matches: List<Int> = emptyList()
    private var matchIndex = -1
    private var generation = 0
    private var debounce: Runnable? = null

    init {
        bar.visibility = View.GONE
        findInput.addTextChangedListener(simpleWatcher { schedule() })
        findInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { step(1); true } else false
        }
    }

    fun cancel() { generation++; debounce?.let { act.ui.removeCallbacks(it) } }

    private fun schedule(jump: Boolean = true) {
        cancel()
        val next = Runnable { run(jump) }
        debounce = next
        act.ui.postDelayed(next, 250)
    }

    /** The text changed under an open search: the old positions are
     *  wrong (or past the end), so look again without moving. */
    fun textChanged() {
        if (!isOpen || screen.preview.isOn) return
        matches = emptyList(); matchIndex = -1
        schedule(jump = false)
    }

    fun open() {
        keyboardBefore = edit.hasFocus()
        isOpen = true
        bar.visibility = View.VISIBLE
        act.bottomBar?.visibility = View.GONE // search replaces the pill
        screen.preview.pill.visibility = View.GONE
        // Single search line takes the pill's place; the narrow two-row
        // search needs one extra row so no text sits under it.
        screen.setBottomClearance(if (SearchLayout.rows(act.screenWidthDp()) == 2)
            act.dp(Tokens.Size.touchMin.toFloat()) + act.dp(Tokens.Space.md) else 0)
        act.showKeyboard(findInput)
    }

    fun close() {
        isOpen = false
        cancel()
        bar.visibility = View.GONE
        val previewing = screen.preview.isOn
        act.bottomBar?.visibility = if (previewing) View.GONE else View.VISIBLE
        screen.preview.pill.visibility = if (previewing) View.VISIBLE else View.GONE
        screen.setBottomClearance(0)
        clearMarks()
        screen.preview.clearSearch()
        if (!previewing && keyboardBefore) act.showKeyboard(edit) else act.hideKeyboard()
    }

    /** Switched between text and preview: search the visible one. */
    fun modeChanged() { if (isOpen) schedule() }

    fun showPreviewCount(count: Int) {
        findCount.text = if (findInput.text.isEmpty()) "" else "$count"
    }

    private fun run(jump: Boolean) {
        val query = findInput.text.toString()
        if (screen.preview.isOn) { screen.preview.search(query); return }
        clearMarks()
        matches = emptyList(); matchIndex = -1
        if (query.isEmpty()) { findCount.text = ""; return }
        val gen = ++generation
        if (edit.text.length <= LoadPolicy.FIND_ASYNC_CHARS) {
            show(FindEngine.findAll(edit.text.toString(), query), query, jump)
            return
        }
        // Big text: scan in background, typing never blocks. Results
        // for a text that changed meanwhile are stale.
        val hay = edit.text.toString()
        val versionAtStart = screen.doc.version
        act.io.execute {
            val found = FindEngine.findAll(hay, query)
            act.ui.post {
                val docVersion = screen.doc.version
                if (gen == generation && versionAtStart == docVersion)
                    show(found, query, jump)
            }
        }
    }

    private fun show(found: List<Int>, query: String, jump: Boolean) {
        matches = found
        if (found.isEmpty()) { findCount.text = "0"; return }
        val text = edit.text
        for (at in found) if (at + query.length <= text.length)
            text.setSpan(BackgroundColorSpan(withAlpha(pal.selection, 110)),
                at, at + query.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (jump) {
            val cursor = edit.selectionStart
            select(found.indexOfFirst { it >= cursor }.coerceAtLeast(0))
        } else findCount.text = "0/${found.size}"
    }

    private fun step(delta: Int) {
        if (screen.preview.isOn) { screen.preview.stepSearch(delta > 0); return }
        if (matches.isEmpty()) return
        select(when {
            matchIndex < 0 -> 0
            else -> (matchIndex + delta + matches.size) % matches.size
        })
    }

    private class CurrentMatch(color: Int) : BackgroundColorSpan(color)

    private fun select(index: Int) {
        matchIndex = index
        findCount.text = "${index + 1}/${matches.size}"
        val text = edit.text
        val start = matches[index]
        val end = minOf(start + findInput.text.length, text.length)
        if (start > end) return
        text.getSpans(0, text.length, CurrentMatch::class.java)
            .forEach { text.removeSpan(it) }
        text.setSpan(CurrentMatch(pal.selection), start, end,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        edit.setSelection(start, end)
        val layout = edit.layout ?: return
        edit.scrollTo(edit.scrollX,
            maxOf(0, layout.getLineTop(layout.getLineForOffset(start)) - edit.height / 3))
    }

    private fun clearMarks() {
        val text = edit.text ?: return
        text.getSpans(0, text.length, BackgroundColorSpan::class.java)
            .forEach { text.removeSpan(it) }
    }
}
