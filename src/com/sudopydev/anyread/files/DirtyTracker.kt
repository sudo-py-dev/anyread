package com.sudopydev.anyread

/** Incremental dirty tracking. Baseline = last saved/loaded snapshot
 *  fingerprint ONLY (never "whatever the editor shows when the async
 *  save finishes": edits during save stay dirty). */
class DirtyTracker {
    private var baseline = Fingerprint(0, 0, 0)
    private var current = Fingerprint(0, 0, 0)
    /** Restored dirty buffer whose original is unknown: force dirty
     *  until the next successful save sets a real baseline. */
    var forceDirty = false
    // Exact baseline for the leave/share compare, bounded for memory:
    // a reference to the loaded/saved string (no copy) or, while
    // streaming, an append-built copy only while it stays small.
    // This is not the gate; the rolling fingerprint
    // detects reorders at any size; exact compare only adds a check
    // when the baseline happens to be retained.
    private var baselineText: String? = ""
    private var baselineBuilder: StringBuilder? = null
    private var currentTail = ""   // last <=64 chars of current
    private var baselineTail = ""  // last <=2 chars of baseline
    // Chunk hashes backing the rolling hash (current + baseline).
    private var chunks = mutableListOf<Fingerprint.Chunk>()
    private var baselineChunks = mutableListOf<Fingerprint.Chunk>()
    /** False only if an edit arrived without its watcher window
     *  (legacy/test path): rolling is then excluded from compare
     *  until the next reset/setCurrent/append rebuilds it. The app
     *  watcher always supplies the window. */
    private var rollingValid = true

    companion object { const val MAX_EXACT_BASELINE_CHARS = 4_000_000 }

    private fun tailOf(text: CharSequence): String =
        text.subSequence(maxOf(0, text.length - 64), text.length).toString()

    fun reset(text: CharSequence) {
        baseline = Fingerprint.of(text); current = baseline; forceDirty = false
        chunks = Fingerprint.chunkify(text)
        baselineChunks = chunks.toMutableList()
        rollingValid = true
        baselineText = if (text.length <= MAX_EXACT_BASELINE_CHARS)
            text.toString() else null
        baselineBuilder = null
        currentTail = tailOf(text); baselineTail = tailOf(text).takeLast(2)
    }
    /** Full recompute (setText / undo / redo): O(n), once per action. */
    fun setCurrent(text: CharSequence) {
        current = Fingerprint.of(text); currentTail = tailOf(text)
        chunks = Fingerprint.chunkify(text); rollingValid = true
    }

    /** Old-text range [start, end) of the chunks an edit at [pos]
     *  removing [removedLen] chars touches. The watcher extracts the
     *  same range from the NEW text (end shifted by the length
     *  delta) and passes it as the edit window, so only those chunks
     *  are re-hashed: O(window + chunks), never O(file). */
    fun chunkRangeFor(pos: Int, removedLen: Int): Pair<Int, Int> {
        if (chunks.isEmpty()) return 0 to 0
        var offset = 0; var start = 0; var end = current.length
        var foundStart = false
        for (chunk in chunks) {
            val chunkEnd = offset + chunk.length
            if (!foundStart && pos < chunkEnd) { start = offset; foundStart = true }
            if (pos + removedLen <= chunkEnd) { end = chunkEnd; break }
            offset = chunkEnd
        }
        if (!foundStart) start = offset // pos at/past end: last chunk
        if (pos + removedLen > current.length) end = current.length
        return start to end
    }

    /** Replace chunks overlapping old range [windowStart, endOld)
     *  with chunks of the new-text [window] and recombine rolling. */
    private fun applyWindow(window: CharSequence, windowStart: Int,
                            endOld: Int) {
        val kept = mutableListOf<Fingerprint.Chunk>()
        var offset = 0; var inserted = false
        for (chunk in chunks) {
            val chunkEnd = offset + chunk.length
            when {
                chunkEnd <= windowStart -> kept.add(chunk)
                offset >= endOld -> {
                    if (!inserted) { kept.addAll(Fingerprint.chunkify(window)); inserted = true }
                    kept.add(chunk)
                }
                // overlapping chunk: dropped, window replaces it
            }
            offset = chunkEnd
        }
        if (!inserted) kept.addAll(Fingerprint.chunkify(window))
        chunks = kept
        current = current.copy(rolling = Fingerprint.totalRolling(chunks))
        rollingValid = true
    }

    /** Append [seg] to a chunk list (streaming), merging into the
     *  last chunk via its polynomial hash; no content needed. */
    private fun appendChunks(list: MutableList<Fingerprint.Chunk>,
                             seg: CharSequence) {
        var i = 0
        val last = list.lastOrNull()
        if (last != null && last.length < Fingerprint.CHUNK_CHARS &&
            seg.isNotEmpty()) {
            val take = minOf(Fingerprint.CHUNK_CHARS - last.length, seg.length)
            list[list.lastIndex] = Fingerprint.Chunk(
                last.length + take,
                last.hash + Fingerprint.powBase(last.length) *
                    Fingerprint.poly(seg, 0, take))
            i = take
        }
        while (i < seg.length) {
            val end = minOf(i + Fingerprint.CHUNK_CHARS, seg.length)
            list.add(Fingerprint.Chunk(end - i, Fingerprint.poly(seg, i, end)))
            i = end
        }
    }

    /**
     * One edit: [removed] replaced by [inserted] at some position.
     * [before]/[after] are up to 2 chars of context on each side of
     * the replaced region (from the TextWatcher), so pair/triple
     * order mixes update exactly across the boundaries.
     * [window]/[windowStart]: new text covering the chunks the edit
     * touched (see [chunkRangeFor]) so the position-weighted
     * rolling hash updates incrementally: a pure reorder (cut/
     * paste, drag, block swap) registers dirty at ANY file size.
     * [newTail], when given, is the editor's new last <=64 chars.
     */
    fun edit(removed: CharSequence, inserted: CharSequence,
             before: CharSequence = "", after: CharSequence = "",
             newTail: String? = null,
             window: CharSequence? = null, windowStart: Int = -1) {
        var sum = current.sum; var xor = current.xor
        for (i in removed.indices) {
            val m = Fingerprint.mix(removed[i]); sum -= m; xor = xor xor m
        }
        for (i in inserted.indices) {
            val m = Fingerprint.mix(inserted[i]); sum += m; xor = xor xor m
        }
        val oldWindow = StringBuilder().append(before).append(removed)
            .append(after).toString()
        val newWindow = StringBuilder().append(before).append(inserted)
            .append(after).toString()
        val (oldPair, oldTriple) = Fingerprint.windowOrder(oldWindow)
        val (newPair, newTriple) = Fingerprint.windowOrder(newWindow)
        current = Fingerprint(
            current.length - removed.length + inserted.length, sum, xor,
            current.pair - oldPair + newPair,
            current.triple - oldTriple + newTriple,
            current.rolling)
        if (window != null && windowStart >= 0) {
            val endOld = windowStart + window.length -
                (inserted.length - removed.length)
            applyWindow(window, windowStart, endOld)
        } else rollingValid = false
        if (newTail != null) currentTail = newTail
    }

    /** Append at the end (streamed chunk joining the editor). */
    fun addSegment(seg: CharSequence) {
        val wasValid = rollingValid
        edit("", seg, before = currentTail.takeLast(2))
        appendChunks(chunks, seg)
        current = current.copy(rolling = Fingerprint.totalRolling(chunks))
        rollingValid = wasValid
        currentTail = tailOf(currentTail + seg.toString())
    }
    /** Remove a suffix segment (legacy/test path; watcher uses edit).
     *  Chunk hashes truncate exactly: the removed suffix's polynomial
     *  contribution is subtracted from the partial chunk. */
    fun removeSegment(seg: CharSequence) {
        val before = if (currentTail.endsWith(seg.toString()))
            currentTail.dropLast(seg.length).takeLast(2) else ""
        val wasValid = rollingValid
        edit(seg, "", before = before)
        var remaining = seg.length
        var segEnd = seg.length
        while (remaining > 0 && chunks.isNotEmpty()) {
            val last = chunks.last()
            if (last.length <= remaining) {
                chunks.removeAt(chunks.lastIndex)
                remaining -= last.length; segEnd -= last.length
            } else {
                val keepLen = last.length - remaining
                val removedHash = Fingerprint.poly(
                    seg, segEnd - remaining, segEnd)
                chunks[chunks.lastIndex] = Fingerprint.Chunk(keepLen,
                    last.hash - Fingerprint.powBase(keepLen) * removedHash)
                remaining = 0
            }
        }
        current = current.copy(rolling = Fingerprint.totalRolling(chunks))
        rollingValid = wasValid
        if (currentTail.endsWith(seg.toString()))
            currentTail = currentTail.dropLast(seg.length)
    }
    /** A save of [snapshot] succeeded: baseline is that snapshot. */
    fun markSaved(snapshot: CharSequence) {
        baseline = Fingerprint.of(snapshot); forceDirty = false
        baselineChunks = Fingerprint.chunkify(snapshot)
        baselineText = if (snapshot.length <= MAX_EXACT_BASELINE_CHARS)
            snapshot.toString() else null
        baselineBuilder = null
        baselineTail = tailOf(snapshot).takeLast(2)
    }
    /** A streamed chunk joins the baseline (the editor side joins via
     *  addSegment), so edits made while parts arrived stay dirty. */
    fun addBaselineSegment(seg: CharSequence) {
        var sum = baseline.sum; var xor = baseline.xor
        for (i in seg.indices) {
            val m = Fingerprint.mix(seg[i]); sum += m; xor = xor xor m
        }
        val oldWindow = baselineTail
        val newWindow = baselineTail + seg.toString()
        val (oldPair, oldTriple) = Fingerprint.windowOrder(oldWindow)
        val (newPair, newTriple) = Fingerprint.windowOrder(newWindow)
        appendChunks(baselineChunks, seg)
        baseline = Fingerprint(baseline.length + seg.length, sum, xor,
            baseline.pair - oldPair + newPair,
            baseline.triple - oldTriple + newTriple,
            Fingerprint.totalRolling(baselineChunks))
        baselineTail = newWindow.takeLast(2)
        // Keep the exact baseline while it stays bounded.
        val exact = baselineText
        if (exact != null) {
            val builder = baselineBuilder ?: StringBuilder(exact)
                .also { baselineBuilder = it }
            if (builder.length + seg.length <= MAX_EXACT_BASELINE_CHARS) {
                builder.append(seg); baselineText = builder.toString()
            } else { baselineText = null; baselineBuilder = null }
        }
    }
    private fun fingerprintDirty(): Boolean =
        current.length != baseline.length || current.sum != baseline.sum ||
            current.xor != baseline.xor || current.pair != baseline.pair ||
            current.triple != baseline.triple ||
            (rollingValid && current.rolling != baseline.rolling)
    val isDirty: Boolean get() = forceDirty || fingerprintDirty()
    /** Dirty check for leave/share/state. The rolling fingerprint is
     *  the gate at any size; the retained exact baseline,
     *  when available, is an additional check, never a cap that
     *  lets a >4M reorder through. */
    fun isDirtyExact(currentText: CharSequence): Boolean {
        if (forceDirty) return true
        // Retained exact baseline is authoritative for the passed
        // text; past the retention cap the rolling fingerprint
        // (maintained incrementally from the same edits) is the
        // gate: a >4M reorder cannot slip through either way.
        val exact = baselineText
        if (exact != null) return currentText.toString() != exact
        return fingerprintDirty()
    }
    val length: Int get() = current.length
}
