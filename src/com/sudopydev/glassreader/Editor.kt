package com.sudopydev.glassreader

import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

fun MainActivity.showEditor(uri: Uri?, name: String, result: Detect.Result, bytes: ByteArray,
                            pending: PendingTextLoad? = null,
                            restoredDirty: Boolean = false,
                            restoredCursor: Int = 0,
                            restoredPreview: Boolean = false,
                            restoredBrandNew: Boolean = false,
                            restoredLossy: Boolean = false,
                            bytesCharset: String? = null) {
    EditorScreen(this, EditorRequest(uri, name, result, bytes, pending,
        restoredDirty, restoredCursor, restoredPreview, restoredBrandNew,
        restoredLossy, bytesCharset)).show()
}

/** Small label floating over content; never content itself. */
fun MainActivity.floatingNote(): TextView =
    tv("", Tokens.Type.small, pal.text2, gravity = Gravity.CENTER).apply {
        visibility = View.GONE
        isFocusable = false; isFocusableInTouchMode = false
        isClickable = false
        setPadding(dp(Tokens.Space.page), dp(Tokens.Space.md), dp(Tokens.Space.page), dp(Tokens.Space.md))
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.tab); setColor(pal.surface)
        }
    }

fun simpleWatcher(onChange: () -> Unit): TextWatcher = object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun afterTextChanged(s: Editable?) { onChange() }
}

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
    // v1.7.0: this percent chip existed (hidden, text "0%") even in a
    // brand-new editor and leaked in as content. Now it is not added
    // to the hierarchy at all without a pending stream and starts with
    // the stream's real percent.
    val loadingNote: TextView = act.floatingNote()

    val history = EditorHistory(act, doc, area) { edited -> textChanged(edited) }
    val save = EditorSave(this)
    val preview = EditorPreview(this)
    val find = EditorFind(this)

    private var tintRunnable: Runnable? = null
    private lateinit var undoButton: View
    private lateinit var redoButton: View
    // Save lives in the three-dots menu; pill = undo/redo/find.
    val bottomPill: GlassBar = act.makeBottomBar(listOf(
        act.bareIcon("undo", Strings["undo"]) { doUndo() }.also { undoButton = it },
        act.bareIcon("redo", Strings["redo"]) { doRedo() }.also { redoButton = it },
        act.bareIcon("search", Strings["find"]) { find.open() }
    ))
    private lateinit var moreButton: FrameLayout
    private val top = act.makeTopBar(state.name, subtitle(), { leave() }, listOf(
        act.iconButton("more", Strings["more"]) { showMenu() }.also { moreButton = it }))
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
                else -> leave()
            }
            true
        }
        act.setScreen("editor", container, top, bottomPill)
        // Registered AFTER setScreen (which clears the previous screen's):
        act.leaveGuard = { action -> confirmLeave(action) }
        act.saveAsHandler = { target -> save.saveTo(target, true) }
        act.stateProvider = { snapshot() }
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
    private fun ensureEditorAttached() {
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

    private fun countsText(): String {
        val t = edit.text.toString()
        val lines = if (t.isEmpty()) 0 else t.count { it == '\n' } + 1
        var words = 0
        var inWord = false
        for (c in t) {
            val space = c.isWhitespace()
            if (!space && !inWord) words++
            inWord = !space
        }
        return "$lines ${Strings["lines"]} · $words ${Strings["words"]} · ${t.length} ${Strings["chars"]}"
    }

    private fun subtitle(): String = "${doc.result.kind.label} · " +
        EncodingChoice.label(EncodingChoice.fromDetected(state.charset, state.bom)) +
        if (doc.result.via == "magic" || doc.result.via == "zip")
            " · ${Strings["detected"]}" else ""

    private fun showMenu() {
        state.dirty = tracker.isDirtyExact(edit.text)
        updateStatus()
        val items = mutableListOf(
            MenuItem(subtitle(), "file", header = true) {
                act.showDialog(state.name, subtitle() + "\n" + countsText(),
                    Strings["ok"], {}, null)
            },
            MenuItem(Strings["save"], "save", dirty = state.dirty) { save.save() },
            MenuItem(Strings["saveAs"], "file") { save.doSaveAs() },
            MenuItem(Strings["share"], "share") { share() })
        if (preview.isWebPage) items += MenuItem(Strings["darkReader"], "moon",
            checked = preview.darkReader) { preview.toggleDarkReader() }
        items += MenuItem(Strings["wrap"], "wrap", checked = state.wrap) {
            state.wrap = !state.wrap
            area.applyWrap()
            ensureEditorAttached()
        }
        items += MenuItem(Strings["lineNumbers"], "text", checked = act.lineNumbers) {
            act.lineNumbers = !act.lineNumbers
            area.showLineNumbers(act.lineNumbers)
        }
        act.showMenu(moreButton, items)
    }

    private fun share() {
        if (streamBlocked()) return
        val saved = state.uri
        if (saved != null && !state.dirty && !doc.streamIncomplete)
            act.shareUri(saved, state.name, state.kind)
        else act.shareText(edit.text.toString(), state.name)
    }

    private fun leave() = confirmLeave { act.hideKeyboard(); act.showHome() }

    private fun confirmLeave(action: () -> Unit) {
        // Exact compare: a pure reorder must warn (v1.10.1).
        state.dirty = tracker.isDirtyExact(edit.text)
        if (!state.dirty) {
            pending?.cancelled = true
            action(); return
        }
        // Stream cancels ONLY on confirm, never before the dialog:
        // cancelling the dialog keeps loading + edits intact.
        act.showDialog(Strings["discardTitle"], Strings["discardBody"],
            Strings["discard"], {
                pending?.cancelled = true
                action()
            }, danger = true)
    }

    private fun snapshot(): Bundle {
        // Never snapshot leaked chrome as a dirty buffer: a restored
        // "0%" would re-poison the next editor (v1.7.0).
        val leakedNow = doc.hasLeakedChrome(edit.text ?: "")
        val dirtyNow = tracker.isDirtyExact(edit.text) && !leakedNow
        val len = if (leakedNow) 0 else edit.text.length
        // Never snapshot a streamed prefix as the draft: restoring
        // it would truncate the file. Reopen by URI instead, with
        // an honest lost-changes flag when edits exist.
        val canSnapshot = StreamPolicy.canSnapshotText(pending != null,
            doc.streamFlushedComplete, doc.streamIncomplete)
        val whole = act.snapshotFullText
        if (whole && canSnapshot) {
            history.flushSnapshot()
            act.carriedHistory = state.undoStack.toList() to state.redoStack.toList()
        }
        return Bundle().apply {
            putString("screen", "editor")
            state.uri?.let { putString("uri", it.toString()) }
            putString("name", state.name)
            putString("kind", state.kind.name)
            putString("charset", state.charset)
            putBoolean("bom", state.bom)
            // Draft text is UTF-8 transport, tagged as such; charset
            // above is only the encoding to SAVE the file in.
            putString("textEncoding", DraftTransport.TEXT_ENCODING)
            putBoolean("binary", doc.copyOnlyReason == "binary")
            putBoolean("dirty", dirtyNow)
            putInt("cursor", edit.selectionStart.coerceAtLeast(0))
            putBoolean("preview", preview.isOn)
            putBoolean("brandNew", isBrandNew)
            putBoolean("userEdited", doc.userEdited)
            putBoolean("lossy", doc.lossy && state.uri == doc.uri)
            if (!leakedNow && canSnapshot && (whole ||
                    RestorePolicy.includeText(dirtyNow, len, state.uri != null)))
                putString("text", edit.text.toString())
            putBoolean("lostChanges",
                (!whole && RestorePolicy.lostChanges(dirtyNow, len)) ||
                    (!canSnapshot && dirtyNow))
        }
    }
}
