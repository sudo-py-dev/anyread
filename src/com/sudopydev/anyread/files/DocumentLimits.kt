package com.sudopydev.anyread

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
    const val MAX_PIXELS = 3_000_000L // 12MB bitmap max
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
