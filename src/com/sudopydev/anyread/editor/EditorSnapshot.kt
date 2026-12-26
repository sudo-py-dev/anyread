package com.sudopydev.anyread

import android.os.Bundle

internal fun EditorScreen.editorSnapshot(): Bundle {
    val state = doc.state
    val edit = area.edit
    // Never snapshot leaked chrome as a dirty buffer: a restored
    // "0%" would re-poison the next editor.
    val leakedNow = doc.hasLeakedChrome(edit.text ?: "")
    val dirtyNow = doc.tracker.isDirtyExact(edit.text) && !leakedNow
    val len = if (leakedNow) 0 else edit.text.length
    // Never snapshot a streamed prefix as the draft: restoring
    // it would truncate the file. Reopen by URI instead, with
    // an honest lost-changes flag when edits exist.
    val canSnapshot = StreamPolicy.canSnapshotText(doc.pending != null,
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
        putBoolean("binary", doc.copyOnlyReason == "binary")
        putBoolean("dirty", dirtyNow)
        putInt("cursor", edit.selectionStart.coerceAtLeast(0))
        putBoolean("preview", preview.isOn)
        putBoolean("brandNew", doc.isBrandNew)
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
