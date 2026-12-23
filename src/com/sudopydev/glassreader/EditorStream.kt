package com.sudopydev.glassreader

/** Feeds the parts of a big file into the open editor as they arrive.
 *  Appends are coalesced (every 120ms or 256KB), so a fast stream can't
 *  flood the UI thread with layout passes. */
class EditorStream(private val screen: EditorScreen, private val pending: PendingTextLoad) {
    private val act = screen.act
    private val doc = screen.doc
    private val edit = screen.area.edit
    private val appendBuffer = StringBuilder()
    private var appendFlush: Runnable? = null
    private val note = screen.loadingNote

    fun start() {
        pending.onAppend = { chunk, isFinal, percent ->
            if (pending.lossy && !doc.lossy) {
                doc.lossy = true; screen.showNotice("lossy")
            }
            if (chunk.isNotEmpty()) appendBuffer.append(chunk)
            if (isFinal || appendBuffer.length >= 256 * 1024) flush()
            else {
                note.visibility = android.view.View.VISIBLE
                note.text = "$percent%"
                if (appendFlush == null) appendFlush = Runnable { flush() }
                    .also { act.ui.postDelayed(it, 120) }
            }
            if (isFinal) finished()
        }
        pending.onError = {
            // Keep editor + edits; mark incomplete, save-over blocked.
            flush()
            doc.streamIncomplete = true
            ended()
            act.showDialog(Strings["incompleteTitle"], Strings["incompleteBody"],
                Strings["saveCopy"], { screen.save.saveCopy() })
        }
    }

    private fun flush() {
        appendFlush?.let { act.ui.removeCallbacks(it) }; appendFlush = null
        if (appendBuffer.isEmpty()) return
        val chunk = appendBuffer.toString()
        appendBuffer.setLength(0)
        screen.history.streamingAppend = true
        doc.state.applyingHistory = true
        val cursor = edit.selectionStart
        edit.append(chunk)
        if (cursor >= 0) edit.setSelection(minOf(cursor, edit.text.length))
        doc.state.applyingHistory = false
        screen.history.streamingAppend = false
        doc.tracker.addSegment(chunk)
        doc.tracker.addBaselineSegment(chunk)
    }

    /** Whole file is now IN the editor: save/undo/share unblock only
     *  from here (v1.10.1 tail-drop fix). */
    private fun finished() {
        pending.complete = true
        doc.streamFlushedComplete = true
        doc.state.dirty = doc.tracker.isDirty
        ended()
        screen.area.applyContentDirection(force = true)
        screen.scheduleTint()
    }

    private fun ended() {
        screen.history.cancelSnapshot()
        doc.restartHistory(edit.text)
        note.visibility = android.view.View.GONE
        screen.updateStatus()
    }
}
