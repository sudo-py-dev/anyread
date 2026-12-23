package com.sudopydev.glassreader

import android.text.Editable
import android.text.TextWatcher

/** Follows every change of the text: dirty state, undo snapshots and
 *  protection against text that did not come from the user. */
class EditorHistory(private val act: MainActivity, private val doc: EditorDocument,
                    private val area: EditorArea,
                    /** After any change; true when the text is the user's edit. */
                    private val onChanged: (edited: Boolean) -> Unit) {
    private val state = doc.state
    private val tracker = doc.tracker
    private val edit = area.edit
    private var snapshotRunnable: Runnable? = null
    var streamingAppend = false

    init { edit.addTextChangedListener(Watcher()) }

    fun cancelSnapshot() {
        snapshotRunnable?.let { act.ui.removeCallbacks(it) }
        snapshotRunnable = null
    }

    /** Typing waiting for its snapshot becomes a step now. */
    fun flushSnapshot() {
        if (snapshotRunnable != null) { cancelSnapshot(); takeSnapshot() }
    }

    private fun scheduleSnapshot() {
        cancelSnapshot()
        val next = Runnable { takeSnapshot() }
        snapshotRunnable = next
        act.ui.postDelayed(next, 700)
    }

    private fun takeSnapshot() {
        // Never snapshot a streamed prefix: undoing to it would drop
        // the tail (v1.10.1).
        if (doc.streamBusy || edit.text.length > UndoPolicy.MAX_SNAPSHOT_CHARS) return
        val now = edit.text.toString()
        if (now == state.lastSnapshot || doc.hasLeakedChrome(now)) return
        UndoPolicy.push(state.undoStack, state.lastSnapshot)
        state.redoStack.clear()
        state.lastSnapshot = now
        onChanged(false)
    }

    fun undo() = step(state.undoStack, state.redoStack)
    fun redo() = step(state.redoStack, state.undoStack)

    private fun step(from: ArrayDeque<String>, to: ArrayDeque<String>) {
        // Typing not snapshotted yet is its own step, or undoing right
        // away would skip it together with the edit before it.
        flushSnapshot()
        if (from.isEmpty()) return
        val current = edit.text.toString()
        val next = from.removeLast()
        UndoPolicy.push(to, current)
        val changedAt = current.commonPrefixWith(next).length
        val sameTail = current.substring(changedAt)
            .commonSuffixWith(next.substring(changedAt)).length
        area.setTextQuietly(next, next.length - sameTail) // cursor at the change
        state.lastSnapshot = next
        tracker.setCurrent(next)
        state.dirty = tracker.isDirty
        doc.version++
        onChanged(true)
    }

    private inner class Watcher : TextWatcher {
        private var stripPlaceholder = false
        private var removedSegment: CharSequence = ""
        private var editBefore: CharSequence = ""
        private var editAfter: CharSequence = ""
        private var editWinStart = 0
        private var editWinEndOld = 0
        private var lastEditStart = 0

        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
            // Capture removed segment + 2 chars context each side
            // (O(removed)) for the order-sensitive dirty fingerprint:
            // a pure reorder must register dirty (v1.10.1).
            removedSegment = if (s != null && b > 0)
                s.subSequence(a, minOf(a + b, s.length)) else ""
            editBefore = if (s != null)
                s.subSequence(maxOf(0, a - 2), minOf(a, s.length)) else ""
            editAfter = if (s != null && a + b < s.length)
                s.subSequence(a + b, minOf(a + b + 2, s.length)) else ""
            lastEditStart = a
            // Chunk range the edit touches (v1.10.2 rolling hash):
            // the new-text window over it re-hashes only those chunks.
            val range = tracker.chunkRangeFor(a, b)
            editWinStart = range.first; editWinEndOld = range.second
        }

        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
            if (state.applyingHistory || s == null) { stripPlaceholder = false; return }
            // One-shot insertion of the placeholder into an empty
            // brand-new editor = external leak, not typing.
            stripPlaceholder = PlaceholderGuard.shouldStrip(doc.isBrandNew,
                doc.userEdited, (s.length - c).coerceAtLeast(0), c, s)
            if (removedSegment.isEmpty() && c == 0) return
            val inserted = if (c > 0) s.subSequence(a, minOf(a + c, s.length)) else ""
            val newTail = s.subSequence(maxOf(0, s.length - 64), s.length).toString()
            val window = s.subSequence(editWinStart,
                minOf(editWinEndOld + (c - b), s.length)).toString()
            tracker.edit(removedSegment, inserted,
                editBefore, editAfter, newTail,
                window = window, windowStart = editWinStart)
        }

        override fun afterTextChanged(s: Editable?) {
            if (stripPlaceholder) {
                stripPlaceholder = false
                area.setTextQuietly("")
                doc.resetEmpty()
                cancelSnapshot()
                area.applyContentDirection(force = true)
                onChanged(false)
                return
            }
            area.gutter.textChanged(lastEditStart)
            if (streamingAppend) {
                // Light path: tracker already updated by the stream;
                // no direction scan / tint / status per streamed part.
                area.gutter.invalidate()
                return
            }
            if (!state.applyingHistory) {
                doc.version++
                if (tracker.isDirty) doc.userEdited = true
                state.dirty = tracker.isDirty
                scheduleSnapshot()
            }
            area.applyContentDirection(editStart = lastEditStart)
            onChanged(!state.applyingHistory)
        }
    }
}
