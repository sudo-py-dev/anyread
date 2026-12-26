package com.sudopydev.anyread

import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/** The text editor screen. Owns the layout and connects the parts:
 *  [doc] what is open, [area] the text, [history] changes and undo,
 *  [save], [find], [preview] and [EditorStream] for big files. */
class EditorScreen(val act: MainActivity, private val request: EditorRequest) {
    private val pal = act.pal
    val doc = EditorDocument(act, request)
    private val state = doc.state
    private val tracker = doc.tracker
    private val pending = doc.pending
    private val isBrandNew = doc.isBrandNew

    val area = EditorArea(act, doc)
    private val edit = area.edit
    val container = FrameLayout(act)
    /** Holds the text, clear of the floating bars. */
    val padded = FrameLayout(act)
    // This percent chip existed (hidden, text "0%") even in a
    // brand-new editor and leaked in as content. Now it is not added
    // to the hierarchy at all without a pending stream and starts with
    // the stream's real percent.
    val loadingNote: TextView = act.floatingNote()

    val history = EditorHistory(act, doc, area) { edited -> textChanged(edited) }
    val save = EditorSave(this)
    val preview = EditorPreview(this)
    val find = EditorFind(this)

    private var tintRunnable: Runnable? = null
    private val undoButton = act.bareIcon("undo", Strings["undo"]) { doUndo() }
    private val redoButton = act.bareIcon("redo", Strings["redo"]) { doRedo() }
    // Save lives in the three-dots menu; pill = undo/redo/find.
    val bottomPill: SurfaceBar = act.makeBottomBar(listOf(
        undoButton, redoButton,
        act.bareIcon("search", Strings["find"]) { find.open() }
    ))
    private val moreButton: View = act.iconButton("more", Strings["more"]) { openEditorMenu(moreButtonRef()) }
    private fun moreButtonRef() = moreButton
    private val top = act.makeTopBar(state.name, editorSubtitle(), { leaveEditor() },
        listOf(moreButton))
    private val titleView = top.getChildAt(1) as? TextView

    init {
        padded.addView(area.editorRow, act.matchParent())
        container.addView(padded, act.matchParent())
        preview.attach()
        setBottomClearance(0)
        container.addView(find.bar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(act.dp(Tokens.Space.page), 0, act.dp(Tokens.Space.page),
                act.dp(Sizing.PILL_BOTTOM_MARGIN_DP.toFloat()))
        })
        if (pending != null) container.addView(loadingNote, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = act.bottomInset() + act.dp(Tokens.Space.md)
        })
        if (pending != null && !pending.complete) {
            loadingNote.text = "${pending.percent()}%"
            loadingNote.visibility = View.VISIBLE
        }
        container.setOnTouchListener { _, e ->
            if (!preview.isOn && e.actionMasked == MotionEvent.ACTION_DOWN &&
                !edit.hasFocus()) act.showKeyboard(edit)
            false
        }
    }

    fun show() {
        act.onBackAction = {
            when {
                find.isOpen -> find.close()
                preview.isOn -> preview.setMode(false)
                else -> leaveEditor()
            }
            true
        }
        act.setScreen("editor", container, top, bottomPill)
        // Registered AFTER setScreen (which clears the previous screen's):
        act.leaveGuard = { action -> confirmEditorLeave(action) }
        act.saveAsHandler = { target -> save.saveTo(target, true) }
        act.stateProvider = { editorSnapshot() }
        act.screenTeardown = {
            pending?.cancelled = true
            history.cancelSnapshot()
            tintRunnable?.let { act.ui.removeCallbacks(it) }
            find.cancel()
            preview.destroy()
        }
        pending?.let { EditorStream(this, it).start() }
        if (doc.result.binary) showNotice("binary")
        else if (doc.lossy && !request.restoredLossy) showNotice("lossy")
        else if (act.pendingRestoreNotice) {
            act.pendingRestoreNotice = false
            showNotice("restoreLost")
        }
        area.applyContentDirection(force = true)
        ensureEditorAttached()
        edit.post { ensureEditorAttached() }
        updateStatus()
        scheduleTint()
        // Open at the top, unfocused: no clipped first line, no cursor
        // blink, no keyboard. A restored document goes back to where
        // the user was. Only New text raises the keyboard.
        edit.setSelection(request.restoredCursor.coerceIn(0, edit.text.length))
        edit.scrollTo(0, 0)
        if (request.restoredCursor > 0) edit.post {
            edit.bringPointIntoView(edit.selectionStart)
        }
        if (request.restoredPreview) preview.setMode(true)
        if (isBrandNew) edit.post { act.showKeyboard(edit) }
    }

    fun showNotice(key: String) = act.showDialog(Strings[key + "Title"],
        Strings[key + "Body"], Strings["ok"], {}, null)

    /** Room for the bars around the text; [extra] for a taller search. */
    fun setBottomClearance(extra: Int) {
        val toggle = if (preview.available) act.dp(Tokens.Size.segmentedOffset) else 0
        val bottom = act.bottomInset() + extra
        padded.setPadding(0, act.topInset() + act.dp(Tokens.Space.xxs) + toggle, 0, bottom)
        preview.host.setPadding(0, act.topInset() + toggle, 0, bottom)
    }

    fun streamBlocked(): Boolean {
        if (StreamPolicy.blocked(pending != null,
                doc.streamFlushedComplete, doc.streamIncomplete)) {
            act.toast(Strings["stillLoading"]); return true
        }
        return false
    }

    private fun doUndo() { if (!streamBlocked()) history.undo() }
    private fun doRedo() { if (!streamBlocked()) history.redo() }

    private fun textChanged(edited: Boolean) {
        updateStatus()
        scheduleTint()
        if (edited) find.textChanged()
    }

    /** Self-heal: the text must be attached, visible, colored, and show
     *  the file's content (or the hint when it is truly empty). */
    internal fun ensureEditorAttached() {
        val row = area.editorRow
        if (row.parent == null) padded.addView(row, act.matchParent())
        if (!preview.isOn) padded.visibility = View.VISIBLE
        row.visibility = View.VISIBLE; row.alpha = 1f
        edit.visibility = View.VISIBLE; edit.alpha = 1f
        // Only before the first edit: later an empty text is the user's.
        if (doc.version == 0 && !state.dirty && doc.initialText.isNotEmpty() &&
            edit.text.isNullOrEmpty()) {
            area.setTextQuietly(doc.initialText)
            tracker.setCurrent(doc.initialText)
        }
        if (doc.hasLeakedChrome(edit.text ?: "")) {
            area.setTextQuietly("")
            doc.resetEmpty()
        }
        area.gutter.invalidate()
    }

    /** Dirty shows as a dot after the filename; counts live in the menu. */
    fun updateStatus() {
        titleView?.text = act.bidi(state.name) + if (state.dirty) "  ●" else ""
        titleView?.contentDescription = if (state.dirty)
            "${state.name}, ${Strings["unsaved"]}" else state.name
        setAvailable(undoButton, state.undoStack.isNotEmpty())
        setAvailable(redoButton, state.redoStack.isNotEmpty())
        area.gutter.invalidate()
    }

    private fun setAvailable(button: View, hasSteps: Boolean) {
        val on = hasSteps && !doc.streamBusy
        button.isEnabled = on
        button.alpha = if (on) 1f else Tokens.Alpha.disabled
    }

    fun scheduleTint() {
        tintRunnable?.let { act.ui.removeCallbacks(it) }
        val next = Runnable { act.applySyntaxTint(edit, state.kind) }
        tintRunnable = next
        act.ui.postDelayed(next, 350)
    }
}
