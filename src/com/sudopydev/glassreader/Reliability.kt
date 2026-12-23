package com.sudopydev.glassreader

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Pure-JVM reliability rules (v1.6.0, unit-tested). Everything here is
 * Android-free so the save/dirty/caps/state decisions are proven by
 * tests, not by hope. UI files only wire these rules to views.
 */

/** Order-sensitive text fingerprint (v1.10.1 pair/triple mixes,
 *  v1.10.2 position-weighted rolling hash): length + multiset mixes
 *  + adjacent-pair/triple mixes + rolling = sum of mix(c_i) * BASE^i.
 *  Pair/triple mixes miss an adjacency-preserving reorder (swap two
 *  equal-length blocks between identical boundary chars: same
 *  characters, same adjacencies, new order) — and the exact-baseline
 *  compare that used to catch it was capped at 4M chars, so a big
 *  file reorder could skip the unsaved-changes warning. The rolling
 *  hash weights every character by its position, so ANY reorder
 *  changes it, at any size; the fingerprint alone is the gate now
 *  (exact compare is only belt-and-suspenders when retained).
 *  Maintained incrementally: DirtyTracker keeps per-chunk polynomial
 *  hashes, an edit re-chunks only the watcher-supplied window around
 *  it, and the total is recombined in O(chunks) per edit. */
data class Fingerprint(val length: Int, val sum: Long, val xor: Long,
                       val pair: Long = 0L, val triple: Long = 0L,
                       val rolling: Long = 0L) {
    /** One sequence segment: polynomial hash sum of mix(c_t)*BASE^t. */
    data class Chunk(val length: Int, val hash: Long)
    companion object {
        const val BASE = 1099511628211L // FNV prime, odd
        const val CHUNK_CHARS = 8192
        fun mix(c: Char): Long {
            var x = c.code.toLong() - 7046029254386353131L // splitmix64 gamma
            x = (x xor (x ushr 30)) * -4658895280553007687L
            x = (x xor (x ushr 27)) * -7723592293110705685L
            return x xor (x ushr 31)
        }
        fun mixPair(a: Char, b: Char): Long =
            mix(a) * 1000003L + mix(b) * 9176L + 2685821657736338717L
        fun mixTriple(a: Char, b: Char, c: Char): Long =
            mix(a) * 1000033L + mix(b) * 9176L + mix(c) * 131L -
                7046029254386353131L
        /** Pair+triple contribution of one window of text. */
        fun windowOrder(text: CharSequence): Pair<Long, Long> {
            var pair = 0L; var triple = 0L
            for (i in 0 until text.length - 1)
                pair += mixPair(text[i], text[i + 1])
            for (i in 0 until text.length - 2)
                triple += mixTriple(text[i], text[i + 1], text[i + 2])
            return pair to triple
        }
        fun powBase(exp: Int): Long {
            var result = 1L; var base = BASE; var e = exp
            while (e > 0) {
                if (e and 1 == 1) result *= base
                base *= base; e = e ushr 1
            }
            return result
        }
        /** Polynomial hash of text[from, to), positions relative to from. */
        fun poly(text: CharSequence, from: Int = 0,
                 to: Int = text.length): Long {
            var hash = 0L; var pow = 1L
            for (i in from until to) { hash += mix(text[i]) * pow; pow *= BASE }
            return hash
        }
        fun chunkify(text: CharSequence): MutableList<Chunk> {
            val chunks = mutableListOf<Chunk>()
            var i = 0
            while (i < text.length) {
                val end = minOf(i + CHUNK_CHARS, text.length)
                chunks.add(Chunk(end - i, poly(text, i, end)))
                i = end
            }
            return chunks
        }
        /** Whole-sequence rolling hash recombined from chunk hashes:
         *  chunk j sits at offset sum of previous lengths, so its
         *  contribution is BASE^offset * chunk.hash. */
        fun totalRolling(chunks: List<Chunk>): Long {
            var total = 0L; var pow = 1L
            for (chunk in chunks) {
                total += pow * chunk.hash
                pow *= powBase(chunk.length)
            }
            return total
        }
        fun of(text: CharSequence): Fingerprint {
            var sum = 0L; var xor = 0L
            for (i in text.indices) { val m = mix(text[i]); sum += m; xor = xor xor m }
            val (pair, triple) = windowOrder(text)
            return Fingerprint(text.length, sum, xor, pair, triple,
                poly(text))
        }
    }
}

/** Incremental dirty tracking. Baseline = last saved/loaded snapshot
 *  fingerprint ONLY (never "whatever the editor shows when the async
 *  save finishes" — edits during save stay dirty). */
class DirtyTracker {
    private var baseline = Fingerprint(0, 0, 0)
    private var current = Fingerprint(0, 0, 0)
    /** Restored dirty buffer whose original is unknown: force dirty
     *  until the next successful save sets a real baseline. */
    var forceDirty = false
    // Exact baseline for the leave/share compare, bounded for memory:
    // a reference to the loaded/saved string (no copy) or, while
    // streaming, an append-built copy only while it stays small.
    // v1.10.2: this is NO LONGER the gate — the rolling fingerprint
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
     *  are re-hashed — O(window + chunks), never O(file). */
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
     *  last chunk via its polynomial hash — no content needed. */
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
     * rolling hash updates incrementally — a pure reorder (cut/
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
     *  the gate at any size (v1.10.2); the retained exact baseline,
     *  when available, is an additional check — never a cap that
     *  lets a >4M reorder through. */
    fun isDirtyExact(currentText: CharSequence): Boolean {
        if (forceDirty) return true
        // Retained exact baseline is authoritative for the passed
        // text; past the retention cap the rolling fingerprint
        // (maintained incrementally from the same edits) is the
        // gate — a >4M reorder cannot slip through either way.
        val exact = baselineText
        if (exact != null) return currentText.toString() != exact
        return fingerprintDirty()
    }
    val length: Int get() = current.length
}

/** Save serialization: one write in flight, extras queue (latest text
 *  re-saved after), never parallel truncating writes to one URI.
 *
 *  v1.10.1: finish() RELEASES the slot and reports whether a save was
 *  queued; the caller immediately starts that queued save, whose
 *  request() now returns START. The old finish() kept the slot held
 *  for the queued run, so the queued saveTo() re-queued itself and
 *  the gate stayed locked forever — every later save blocked.
 *  A hung provider write is abandoned after [TIMEOUT_MS]: the
 *  generation bumps, so the stale completion is ignored (it must not
 *  mark saved or release a newer save's slot) and later saves run. */
class SaveGate {
    enum class Decision { START, QUEUED }
    private var inFlight = false
    private var queued = false
    private var generation = 0
    private var startedAtMs = 0L

    @Synchronized fun request(
        nowMs: Long = System.currentTimeMillis()): Decision {
        abandonStaleLocked(nowMs)
        return if (!inFlight) {
            inFlight = true; startedAtMs = nowMs; generation++
            Decision.START
        } else { queued = true; Decision.QUEUED }
    }
    /** Token of the save that just STARTed; completion must present
     *  it via [isCurrent] before touching gate/UI/dirty state. */
    @Synchronized fun token(): Int = generation
    @Synchronized fun isCurrent(token: Int): Boolean =
        inFlight && token == generation
    /** Release the slot. Returns true when a queued save exists and
     *  must be started by the caller right away (its request() will
     *  START). Also used on failure/cancel: gate and queue clear, so
     *  Retry / Save-a-copy / any later save proceeds. */
    @Synchronized fun finish(): Boolean {
        val hadQueued = queued
        queued = false; inFlight = false
        return hadQueued
    }
    /** Abandon a save running past the timeout. True when abandoned:
     *  slot+queue cleared, stale completion no longer current. */
    @Synchronized fun abandonStale(
        nowMs: Long = System.currentTimeMillis()): Boolean =
        abandonStaleLocked(nowMs)
    private fun abandonStaleLocked(nowMs: Long): Boolean {
        if (!inFlight || nowMs - startedAtMs <= TIMEOUT_MS) return false
        generation++; inFlight = false; queued = false
        return true
    }
    @Synchronized fun reset() {
        generation++; inFlight = false; queued = false
    }
    val busy: Boolean @Synchronized get() = inFlight
    val hasQueued: Boolean @Synchronized get() = queued

    companion object { const val TIMEOUT_MS = 120_000L }
}

/** Actual-write serialization per URI (v1.10.2). The SaveGate
 *  watchdog abandons a hung save so the gate/UI unblock — but the
 *  abandoned write may still be running in the provider and finish
 *  LATER. Without this, that stale write landing after a newer save
 *  overwrites the newer content with old text. Here the per-URI
 *  lock is held until the IO truly ends (open/write/verify/close),
 *  whatever the gate did: a newer write to the same URI queues
 *  behind actual completion and therefore always lands last.
 *  Generation is checked at write START (after the lock is held):
 *  a write that was abandoned/superseded before it began is skipped
 *  entirely (returns null) instead of writing stale text. Global
 *  (not per-editor) so leave+reopen of the same URI still serializes.
 *  Different URIs never block each other (Save-a-copy escapes a
 *  hung provider). */
object WriteSerializer {
    private class Slot { var users = 0 }
    private val slots = HashMap<String, Slot>()

    /** Run [block] holding [key]'s writer lock. Returns null without
     *  running [block] when [stillCurrent] is false at write start. */
    fun <T> run(key: String, stillCurrent: () -> Boolean,
                block: () -> T): T? {
        val slot = synchronized(slots) {
            slots.getOrPut(key) { Slot() }.also { it.users++ }
        }
        try {
            synchronized(slot) {
                if (!stillCurrent()) return null
                return block()
            }
        } finally {
            synchronized(slots) {
                if (--slot.users == 0) slots.remove(key)
            }
        }
    }
}

/** Internal text transport (v1.10.1): drafts/restored buffers and
 *  shared text are ALWAYS UTF-8 inside the app, whatever encoding
 *  the file will be saved in. The file encoding applies only at
 *  write time (StrictEncode). Decoding UTF-8 transport bytes as
 *  windows-1255/UTF-16 garbled restored drafts and shared text. */
object DraftTransport {
    const val TEXT_ENCODING = "UTF-8"
    fun encode(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)
    fun decode(bytes: ByteArray): String =
        String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
    /** A stored draft tag is trusted only when it says UTF-8; legacy
     *  drafts (no tag) were UTF-8 transport too. Never decode a
     *  draft as the file's save encoding. */
    fun decodeCharsetFor(tag: String?): String = TEXT_ENCODING
}

/** Post-write verification: SAF gives no atomic replace, so we write
 *  chunked, flush/close, then verify. The provider SIZE column is NOT
 *  proof: newly created SAF documents commonly report 0 or a stale
 *  size until the provider rescans (v1.7.0 false "Couldn't save" on a
 *  16-byte Untitled). Content read-back is the proof; SIZE is only a
 *  fallback when read-back is unavailable, and unknown size (-1) is
 *  tolerated. Never fail a save whose bytes read back identical. */
object WriteVerify {
    enum class Result { OK, UNKNOWN, MISMATCH }
    enum class ReadBack { MATCH, DIFFER, UNAVAILABLE }

    /** Legacy size-only check (fallback path). */
    fun check(writtenBytes: Long, reportedSize: Long): Result = when {
        reportedSize < 0 -> Result.UNKNOWN // provider won't say: not proof
        reportedSize == writtenBytes -> Result.OK
        else -> Result.MISMATCH
    }

    /** One verification attempt's verdict. Read-back MATCH wins over
     *  any reported size (stale/0/-1); DIFFER is a real mismatch;
     *  UNAVAILABLE falls back to the size check. */
    fun decide(writtenBytes: Long, reportedSize: Long,
               readBack: ReadBack): Result = when (readBack) {
        ReadBack.MATCH -> Result.OK
        ReadBack.DIFFER -> Result.MISMATCH
        ReadBack.UNAVAILABLE -> check(writtenBytes, reportedSize)
    }

    /** Stream-compare [data] against everything readable from [input]
     *  (exact bytes + exact EOF; shorter, longer or different content
     *  all DIFFER). Bounded memory: one 64KB buffer regardless of
     *  file size. Throws on IO error — caller maps to UNAVAILABLE. */
    fun compareStream(data: ByteArray,
                      input: java.io.InputStream): ReadBack {
        val buf = ByteArray(64 * 1024)
        var off = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (off + n > data.size) return ReadBack.DIFFER
            for (i in 0 until n)
                if (buf[i] != data[off + i]) return ReadBack.DIFFER
            off += n
        }
        return if (off == data.size) ReadBack.MATCH else ReadBack.DIFFER
    }

    /** Delays before attempts 2..n: providers settle asynchronously. */
    val RETRY_DELAYS_MS = longArrayOf(150, 400, 900)

    /**
     * Verify with retries. [attempt] returns (reportedSize, readBack)
     * for one try; [sleep] is injected so tests run instantly.
     * Stops at the first OK. A DIFFER read-back is retried too (the
     * provider may still be flushing its own copy), but only a final
     * non-OK verdict fails the save. UNKNOWN (no read-back, provider
     * won't report size) is accepted after retries — no evidence of
     * loss is not a failure.
     */
    fun verifyWithRetries(writtenBytes: Long,
                          sleep: (Long) -> Unit,
                          attempt: () -> Pair<Long, ReadBack>): Result {
        var verdict = Result.MISMATCH
        for (i in 0..RETRY_DELAYS_MS.size) {
            if (i > 0) sleep(RETRY_DELAYS_MS[i - 1])
            val (reported, readBack) = attempt()
            verdict = decide(writtenBytes, reported, readBack)
            if (verdict == Result.OK) return Result.OK
        }
        return if (verdict == Result.UNKNOWN) Result.OK else verdict
    }
}

/** Strict-decode check: bytes the charset can't represent show up as
 *  U+FFFD, and saving would write that replacement over the original
 *  bytes for good. A lossy document may only be saved as a copy. */
object LossyDecode {
    private const val REPLACEMENT = '\uFFFD'
    fun isLossy(bytes: ByteArray, charsetName: String, decoded: String): Boolean {
        // Cheap path: nothing was replaced. A genuine U+FFFD in the
        // file decodes strictly, so it is not mistaken for damage.
        if (decoded.indexOf(REPLACEMENT) < 0) return false
        return try {
            Charset.forName(charsetName).newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
            false
        } catch (e: java.nio.charset.CharacterCodingException) { true }
    }
}

/** Strict encode: unmappable characters are an ERROR, never '?'
 *  silently written over the original (e.g. emoji into windows-1255). */
object StrictEncode {
    class UnmappableException(val charset: String) :
        Exception("Text cannot be encoded as $charset")

    fun encode(text: String, charsetName: String, bom: Boolean): ByteArray {
        val cs = Charset.forName(charsetName)
        val encoder = cs.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val buf: ByteBuffer = try {
            encoder.encode(CharBuffer.wrap(text))
        } catch (e: Exception) {
            throw UnmappableException(charsetName)
        }
        val body = ByteArray(buf.remaining()).also { buf.get(it) }
        if (!bom) return body
        val bomBytes = when (charsetName.uppercase()) {
            "UTF-8" -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
            "UTF-16LE" -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
            "UTF-16BE" -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
            "UTF-32LE" -> byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0)
            "UTF-32BE" -> byteArrayOf(0, 0, 0xFE.toByte(), 0xFF.toByte())
            else -> ByteArray(0)
        }
        // UTF-16/32 encoders may already emit BOM; avoid doubling.
        return if (bomBytes.isNotEmpty() && body.size >= bomBytes.size &&
            bomBytes.indices.all { body[it] == bomBytes[it] }) body
        else bomBytes + body
    }
}

/** Instance-state payload policy: dirty text rides in the Bundle only
 *  when small (~400KB as UTF-16); larger dirty buffers restore by URI
 *  with an honest "changes could not be restored" notice. */
object RestorePolicy {
    const val MAX_TEXT_CHARS = 200_000
    fun includeText(dirty: Boolean, textLength: Int, hasUri: Boolean): Boolean =
        textLength <= MAX_TEXT_CHARS && (dirty || !hasUri)
    fun lostChanges(dirty: Boolean, textLength: Int): Boolean =
        dirty && textLength > MAX_TEXT_CHARS
}

/** Preview bounds: parse/sanitize input is capped, note shown. */
object PreviewPolicy {
    const val MAX_CHARS = 2_000_000
    const val MAX_BLOCKS = 4_000
    data class Capped(val text: String, val truncated: Boolean)
    fun cap(source: String): Capped =
        if (source.length <= MAX_CHARS) Capped(source, false)
        else Capped(source.substring(0, MAX_CHARS), true)
}

/** Undo/redo bounds: count AND total size (60 x 500k snapshots was
 *  up to ~60MB of strings). Oldest evicted first. */
object UndoPolicy {
    const val MAX_ENTRIES = 60
    const val MAX_TOTAL_CHARS = 4_000_000
    const val MAX_SNAPSHOT_CHARS = 500_000
    fun trim(stack: ArrayDeque<String>) {
        while (stack.size > MAX_ENTRIES) stack.removeFirst()
        var total = stack.sumOf { it.length }
        while (total > MAX_TOTAL_CHARS && stack.size > 1) {
            total -= stack.removeFirst().length
        }
    }
    fun push(stack: ArrayDeque<String>, snapshot: String) {
        if (snapshot.length > MAX_SNAPSHOT_CHARS) return
        stack.addLast(snapshot); trim(stack)
    }
}

/** Office parser hard caps (zip bombs, runaway tables/slides). */
object OfficeCaps {
    const val MAX_ENTRIES = 2_048
    const val MAX_ENTRY_BYTES = 24 * 1024 * 1024
    const val MAX_TOTAL_BYTES = 64L * 1024 * 1024
    const val MAX_BLOCKS = 20_000
    const val MAX_SHEETS = 32
    const val MAX_SLIDES = 500
    const val MAX_ROWS = 2_000
    const val MAX_COLS = 64
    const val MAX_SHARED_STRINGS = 100_000
    const val MAX_CELL_CHARS = 10_000
    const val MAX_RTF_DEPTH = 512
    const val MAX_RTF_CHARS = 4_000_000
    const val MAX_LEGACY_CHARS = 2_000_000
    const val MAX_LEGACY_RUN = 100_000
    /** Only XML-ish parts are inflated; media/embeddings/fonts are
     *  skipped unread (a 40MB embedded video never enters memory). */
    fun keepEntry(name: String): Boolean {
        val n = name.replace('\\', '/').lowercase()
        return n == "mimetype" || n.endsWith(".xml") || n.endsWith(".rels")
    }
}

/** PDF render bounds: page geometry from a hostile file cannot force
 *  a multi-hundred-MB bitmap. */
object PdfRenderPolicy {
    const val MAX_WIDTH = 2_048
    const val MAX_HEIGHT = 8_192
    const val MAX_PIXELS = 3_000_000L // 12MB bitmap max (v1.10.0 memory)
    /** (w,h) for rendering a pageW x pageH page at ~targetWidth. */
    fun size(pageW: Int, pageH: Int, targetWidth: Int): Pair<Int, Int> {
        val wide = targetWidth.coerceIn(320, MAX_WIDTH)
        val pw = maxOf(pageW, 1); val ph = maxOf(pageH, 1)
        val tall = maxOf(1, (wide.toLong() * ph / pw).toInt())
        val (w, h) = if (tall <= MAX_HEIGHT) wide to tall
            else maxOf(1, (MAX_HEIGHT.toLong() * pw / ph).toInt()) to MAX_HEIGHT
        val pixels = w.toLong() * h
        if (pixels <= MAX_PIXELS) return w to h
        val scale = kotlin.math.sqrt(MAX_PIXELS.toDouble() / pixels)
        return maxOf(1, (w * scale).toInt()) to maxOf(1, (h * scale).toInt())
    }
}

/** External-modification check before overwrite (size/mtime when the
 *  provider reports them; unknown never blocks a save). */
object ExternalChange {
    fun changed(knownSize: Long, knownMtime: Long,
                nowSize: Long, nowMtime: Long): Boolean {
        if (knownSize >= 0 && nowSize >= 0 && knownSize != nowSize) return true
        if (knownMtime > 0 && nowMtime > 0 && knownMtime != nowMtime) return true
        return false
    }
}

/** Share bounds: huge EXTRA_TEXT can crash receivers / Binder. */
object SharePolicy {
    const val MAX_TEXT_CHARS = 200_000
    const val MAX_SEND_CHARS = 2_000_000
    fun textTooLarge(length: Int): Boolean = length > MAX_TEXT_CHARS
    fun capSendText(text: String): String =
        if (text.length <= MAX_SEND_CHARS) text
        else text.substring(0, MAX_SEND_CHARS)
}

/** Encrypted OOXML: an OLE2 container (not ZIP) whose streams are
 *  EncryptionInfo/EncryptedPackage, or an OOXML name/MIME on OLE2. */
object EncryptedOffice {
    fun isEncryptedOle(head: ByteArray, name: String?, mime: String?): Boolean {
        if (!Detect.isOle2(head)) return false
        val ext = Detect.extensionOf(name)
        if (ext in setOf("docx", "xlsx", "pptx")) return true
        val m = mime?.lowercase().orEmpty()
        if (m.contains("openxmlformats")) return true
        // CFB directory names are UTF-16LE inside the container.
        return containsUtf16Le(head, "EncryptionInfo") ||
            containsUtf16Le(head, "EncryptedPackage")
    }
    fun containsUtf16Le(bytes: ByteArray, needle: String): Boolean {
        if (needle.isEmpty() || bytes.size < needle.length * 2) return false
        outer@ for (i in 0..bytes.size - needle.length * 2) {
            for (j in needle.indices) {
                if (bytes[i + 2 * j] != needle[j].code.toByte() ||
                    bytes[i + 2 * j + 1] != 0.toByte()) continue@outer
            }
            return true
        }
        return false
    }
}
