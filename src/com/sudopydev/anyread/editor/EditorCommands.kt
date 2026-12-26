package com.sudopydev.anyread

import android.view.View

private fun EditorScreen.countsText(): String {
    val t = area.edit.text.toString()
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

internal fun EditorScreen.editorSubtitle(): String = "${doc.result.kind.label} · " +
    EncodingChoice.label(EncodingChoice.fromDetected(doc.state.charset, doc.state.bom)) +
    if (doc.result.via == "magic" || doc.result.via == "zip")
        " · ${Strings["detected"]}" else ""

internal fun EditorScreen.openEditorMenu(moreButton: View) {
    val state = doc.state
    state.dirty = doc.tracker.isDirtyExact(area.edit.text)
    updateStatus()
    val items = mutableListOf(
        MenuItem(editorSubtitle(), "file", header = true) {
            act.showDialog(state.name, editorSubtitle() + "\n" + countsText(),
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

private fun EditorScreen.share() {
    if (streamBlocked()) return
    val state = doc.state
    val saved = state.uri
    if (saved != null && !state.dirty && !doc.streamIncomplete)
        act.shareUri(saved, state.name, state.kind)
    else act.shareText(area.edit.text.toString(), state.name)
}

internal fun EditorScreen.leaveEditor() = confirmEditorLeave { act.hideKeyboard(); act.showHome() }

internal fun EditorScreen.confirmEditorLeave(action: () -> Unit) {
    val state = doc.state
    val pending = doc.pending
    // Exact compare: a pure reorder must warn.
    state.dirty = doc.tracker.isDirtyExact(area.edit.text)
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
