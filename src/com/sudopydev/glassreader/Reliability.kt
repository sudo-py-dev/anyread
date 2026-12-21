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

/** Position-independent text fingerprint: length + two mixes.
 *  Maintained incrementally in O(changed chars) per keystroke instead
 *  of an O(n) full-text compare/copy. Collision needs length, sum and
 *  xor of mixed code units to all match — negligible for dirty state. */
data class Fingerprint(val length: Int, val sum: Long, val xor: Long) {
    companion object {
        fun mix(c: Char): Long {
            var x = c.code.toLong() - 7046029254386353131L // splitmix64 gamma
            x = (x xor (x ushr 30)) * -4658895280553007687L
            x = (x xor (x ushr 27)) * -7723592293110705685L
            return x xor (x ushr 31)
        }
        fun of(text: CharSequence): Fingerprint {
            var sum = 0L; var xor = 0L
            for (i in text.indices) { val m = mix(text[i]); sum += m; xor = xor xor m }
            return Fingerprint(text.length, sum, xor)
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

    fun reset(text: CharSequence) {
        baseline = Fingerprint.of(text); current = baseline; forceDirty = false
    }
    /** Full recompute (setText / undo / redo): O(n), once per action. */
    fun setCurrent(text: CharSequence) { current = Fingerprint.of(text) }
    fun addSegment(seg: CharSequence) {
        var sum = current.sum; var xor = current.xor
        for (i in seg.indices) { val m = Fingerprint.mix(seg[i]); sum += m; xor = xor xor m }
        current = Fingerprint(current.length + seg.length, sum, xor)
    }
    fun removeSegment(seg: CharSequence) {
        var sum = current.sum; var xor = current.xor
        for (i in seg.indices) { val m = Fingerprint.mix(seg[i]); sum -= m; xor = xor xor m }
        current = Fingerprint(current.length - seg.length, sum, xor)
    }
    /** A save of [snapshot] succeeded: baseline is that snapshot. */
    fun markSaved(snapshot: CharSequence) {
        baseline = Fingerprint.of(snapshot); forceDirty = false
    }
    /** Streaming finished: whole loaded text is the new baseline. */
    fun markLoaded(text: CharSequence) = reset(text)
    /** A streamed chunk joins BOTH current and baseline, so edits the
     *  user made while parts were arriving stay dirty. */
    fun addBaselineSegment(seg: CharSequence) {
        var sum = baseline.sum; var xor = baseline.xor
        for (i in seg.indices) { val m = Fingerprint.mix(seg[i]); sum += m; xor = xor xor m }
        baseline = Fingerprint(baseline.length + seg.length, sum, xor)
    }
    val isDirty: Boolean get() = forceDirty || current != baseline
    val length: Int get() = current.length
}

/** Save serialization: one write in flight, extras queue (latest text
 *  re-saved after), never parallel truncating writes to one URI. */
class SaveGate {
    enum class Decision { START, QUEUED }
    private var inFlight = false
    private var queued = false
    @Synchronized fun request(): Decision =
        if (!inFlight) { inFlight = true; Decision.START }
        else { queued = true; Decision.QUEUED }
    /** Returns true when a queued save must run now. */
    @Synchronized fun finish(): Boolean {
        if (queued) { queued = false; return true } // stays inFlight
        inFlight = false; return false
    }
    @Synchronized fun reset() { inFlight = false; queued = false }
    val busy: Boolean @Synchronized get() = inFlight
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
        var w = targetWidth.coerceIn(320, MAX_WIDTH)
        val pw = maxOf(pageW, 1); val ph = maxOf(pageH, 1)
        var h = maxOf(1, (w.toLong() * ph / pw).toInt())
        if (h > MAX_HEIGHT) { h = MAX_HEIGHT; w = maxOf(1, (h.toLong() * pw / ph).toInt()) }
        val pixels = w.toLong() * h
        if (pixels > MAX_PIXELS) {
            val scale = kotlin.math.sqrt(MAX_PIXELS.toDouble() / pixels)
            w = maxOf(1, (w * scale).toInt()); h = maxOf(1, (h * scale).toInt())
        }
        return w to h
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
