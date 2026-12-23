package com.sudopydev.glassreader

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout

/** Search in the PDF on screen: the bar, and what its buttons do. */
class PdfFindBar(private val act: MainActivity, private val view: PdfPagesView,
                 private val count: Int, private val onOpen: (Boolean) -> Unit) {
    private val input = EditText(act).apply {
        hint = Strings["searchDoc"]; textSize = Tokens.Type.body
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false; freezesText = false
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN
        maxLines = 1
    }
    private val label = act.tv("", Tokens.Type.small, act.pal.text2, mono = true).apply {
        maxLines = 1
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val bar: View = act.searchModeBar(input, label,
        prev = { step(-1) }, next = { step(1) }, onClose = { close() })
    val isOpen: Boolean get() = bar.visibility == View.VISIBLE
    /** "No results" is said once per search, not on every step. */
    private var saidNothing = false
    private val start = Runnable { search() }

    init {
        bar.visibility = View.GONE
        input.addTextChangedListener(simpleWatcher {
            act.ui.removeCallbacks(start)
            act.ui.postDelayed(start, Tokens.Motion.menuMs)
        })
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) { step(1); true } else false
        }
    }

    fun open() {
        if (!isOpen) {
            bar.visibility = View.VISIBLE
            act.bottomBar?.visibility = View.GONE // search replaces the pill
            onOpen(true)
        }
        act.showKeyboard(input)
    }

    fun close() {
        stop()
        view.queue.find = null
        bar.visibility = View.GONE
        act.bottomBar?.visibility = View.VISIBLE
        input.setText("")
        act.ui.removeCallbacks(start) // setText just scheduled it
        label.text = ""
        act.hideKeyboard()
        onOpen(false)
        view.invalidate()
    }

    fun stop() = act.ui.removeCallbacks(start)

    private fun search() {
        val query = input.text.toString().trim()
        if (query == view.queue.find?.query.orEmpty()) return
        saidNothing = false
        view.queue.find = if (query.isEmpty()) null else PdfFind(query, view.page, count)
        label.text = view.queue.find?.label().orEmpty()
        view.invalidate()
    }

    private fun step(direction: Int) {
        // Typed and pressed Search at once: do not wait for the pause.
        act.ui.removeCallbacks(start)
        search()
        if (view.queue.find?.step(direction) == true) progress(true)
    }

    /** More pages were searched, or another hit is current ([moved]). */
    fun progress(moved: Boolean) {
        val find = view.queue.find ?: return
        label.text = find.label()
        if (moved) find.current?.let { hit ->
            val boxes = find.boxes(hit)
            view.reveal(hit.page, PdfBox(boxes.minOf { it.left }, boxes.minOf { it.top },
                boxes.maxOf { it.right }, boxes.maxOf { it.bottom }))
        }
        if (find.done && find.total == 0 && !saidNothing) {
            saidNothing = true
            act.toast(Strings["pdfNoMatch"])
        }
        view.invalidate()
    }
}
