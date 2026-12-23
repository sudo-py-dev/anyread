package com.sudopydev.glassreader

/**
 * Pure-JVM load policy + chunking + file-type icons (v1.5.0).
 * Big files load in parts: first part shown immediately, the rest
 * streamed in background; nothing here touches Android or the UI.
 */
object LoadPolicy {
    /** Text above this streams in parts instead of one read+decode. */
    const val TEXT_CHUNKED_BYTES = 2L * 1024 * 1024
    /** Any file above this gets determinate progress + async parts. */
    const val BIG_FILE_BYTES = 20L * 1024 * 1024
    /** Hard caps (memory bounded, honest dialog beyond). */
    const val TEXT_CAP_BYTES = 64L * 1024 * 1024
    const val OFFICE_CAP_BYTES = 64L * 1024 * 1024
    /** Stream part size; first part is smaller so the editor opens fast. */
    const val FIRST_PART_BYTES = 256 * 1024
    const val PART_BYTES = 512 * 1024
    /** Syntax tint never regex-scans more than this many chars. */
    const val TINT_MAX_CHARS = 200_000
    /** Find runs off the UI thread above this many chars. */
    const val FIND_ASYNC_CHARS = 500_000
    const val FIND_MAX_MATCHES = 2000
    /** Home rows rendered per batch (first batch instant). */
    const val HOME_BATCH = 14
    /** Office blocks / table rows rendered per batch. */
    const val OFFICE_BATCH = 60
    /** PDF render cache bound in bytes. */
    const val PDF_CACHE_BYTES = 24 * 1024 * 1024
    /** A PDF that arrives as a stream is copied to disk up to this. */
    const val PDF_COPY_CAP_BYTES = 256L * 1024 * 1024
    const val PDF_COPY_BUFFER = 64 * 1024
    /** PDF search pauses this often to let pages be drawn. */
    const val PDF_SEARCH_SLICE_MS = 60L
    const val PDF_SEARCH_BATCH = 24

    fun isChunkedText(sizeBytes: Long): Boolean =
        sizeBytes > TEXT_CHUNKED_BYTES

    fun isBig(sizeBytes: Long): Boolean = sizeBytes > BIG_FILE_BYTES

    fun overTextCap(sizeBytes: Long): Boolean =
        sizeBytes > TEXT_CAP_BYTES

    fun percent(loaded: Long, total: Long): Int =
        if (total <= 0) 0 else ((loaded * 100) / total).toInt().coerceIn(0, 100)
}

/** One distinct icon per file type; the row shows this ONE icon only. */
object FileIcons {
    fun iconFor(kind: Detect.Kind): String = when (kind) {
        Detect.Kind.TEXT -> "text"
        Detect.Kind.MARKDOWN -> "markdown"
        Detect.Kind.HTML -> "globe"
        Detect.Kind.SVG -> "image"
        Detect.Kind.JSON -> "json"
        Detect.Kind.XML -> "code"
        Detect.Kind.CSV -> "table"
        Detect.Kind.CODE -> "code"
        Detect.Kind.LOG -> "list"
        Detect.Kind.PDF -> "book"
        Detect.Kind.DOCX, Detect.Kind.ODT, Detect.Kind.RTF,
        Detect.Kind.LEGACY_DOC -> "article"
        Detect.Kind.XLSX, Detect.Kind.ODS, Detect.Kind.LEGACY_XLS -> "grid"
        Detect.Kind.PPTX, Detect.Kind.ODP, Detect.Kind.LEGACY_PPT -> "slides"
        Detect.Kind.UNKNOWN -> "file"
    }
}

/**
 * Safe decode boundaries for streamed text parts: a part must never
 * end inside a multi-byte character, or decoding parts separately
 * would corrupt text (Hebrew UTF-8 / UTF-16 / UTF-32).
 */
object Chunker {
    /**
     * Largest prefix length of [bytes] (<= length) that is safe to
     * decode now, holding back a possibly-incomplete trailing
     * character. Returns length when [final] (end of stream).
     */
    fun safeCut(bytes: ByteArray, length: Int, charset: String, final: Boolean): Int {
        if (final || length <= 0) return length
        val cs = charset.uppercase()
        return when {
            cs.startsWith("UTF-32") -> length - (length % 4)
            cs.startsWith("UTF-16") -> {
                val cut = length - (length % 2)
                // Hold back a trailing high surrogate (needs its pair).
                val splitsPair = cut >= 2 && run {
                    val le = cs.contains("LE")
                    val unit = if (le)
                        (bytes[cut - 2].toInt() and 0xFF) or
                            ((bytes[cut - 1].toInt() and 0xFF) shl 8)
                    else ((bytes[cut - 2].toInt() and 0xFF) shl 8) or
                        (bytes[cut - 1].toInt() and 0xFF)
                    unit in 0xD800..0xDBFF
                }
                if (splitsPair) cut - 2 else cut
            }
            cs == "UTF-8" -> {
                // Walk back over continuation bytes to the lead byte;
                // if the sequence is incomplete, hold it back.
                var i = length - 1
                var cont = 0
                while (i >= 0 && cont < 4 &&
                    (bytes[i].toInt() and 0xC0) == 0x80) { i--; cont++ }
                if (i < 0) return length
                val lead = bytes[i].toInt() and 0xFF
                val need = when {
                    lead < 0x80 -> 1
                    lead in 0xC2..0xDF -> 2
                    lead in 0xE0..0xEF -> 3
                    lead in 0xF0..0xF4 -> 4
                    else -> 1 // invalid lead: decoder will replace, don't stall
                }
                if (length - i < need) i else length
            }
            else -> length // single-byte charsets (windows-1255 etc.)
        }
    }

}

/** Capped, allocation-light find used on and off the UI thread. */
object FindEngine {
    fun findAll(haystack: String, query: String,
                cap: Int = LoadPolicy.FIND_MAX_MATCHES): List<Int> {
        if (query.isEmpty() || haystack.isEmpty()) return emptyList()
        val found = ArrayList<Int>()
        var from = 0
        while (found.size < cap) {
            val idx = haystack.indexOf(query, from, ignoreCase = true)
            if (idx < 0) break
            found.add(idx)
            from = idx + maxOf(query.length, 1)
        }
        return found
    }
}

/**
 * Shared state for a text file still streaming in parts. The loader
 * (io thread) appends decoded parts; the editor registers
 * [onAppend] to receive them on the UI thread. Back cancels.
 */
class PendingTextLoad(val totalBytes: Long) {
    @Volatile var cancelled = false
    @Volatile var complete = false
    /** Stream failed after the editor opened: content is a prefix.
     *  Save-over stays blocked; Save-as-copy keeps the edits. */
    @Volatile var incomplete = false
    /** A part held bytes the charset can't represent: saving over the
     *  original would replace them for good. */
    @Volatile var lossy = false
    @Volatile var shown = false
    @Volatile var loadedBytes = 0L
    /** (chunkText, isFinal, percent) — always called on UI thread. */
    var onAppend: ((String, Boolean, Int) -> Unit)? = null
    /** Mid-stream failure after first part shown (UI thread). */
    var onError: ((String) -> Unit)? = null
    fun percent(): Int = LoadPolicy.percent(loadedBytes, totalBytes)
}

/**
 * Streamed-file safety (v1.10.1): the loader's [PendingTextLoad.complete]
 * flips on the IO thread BEFORE the final chunk is flushed into the
 * editor, so it must never gate save/undo/share. Only
 * [flushedComplete] — set on the UI thread after the final append is
 * actually in the editor — means the editor holds the whole file.
 * Until then save/save-as/share/undo/redo are blocked: a snapshot or
 * undo stack entry taken on the prefix would drop the tail.
 * An incomplete stream (failure after first part) may save a COPY of
 * what is shown, never overwrite the original with the prefix.
 */
object StreamPolicy {
    fun blocked(streaming: Boolean, flushedComplete: Boolean,
                incomplete: Boolean): Boolean =
        streaming && !flushedComplete && !incomplete
    fun canSave(streaming: Boolean, flushedComplete: Boolean,
                incomplete: Boolean, isNewCopy: Boolean): Boolean = when {
        !streaming || flushedComplete -> true
        incomplete -> isNewCopy
        else -> false
    }
    fun canUndoRedo(streaming: Boolean, flushedComplete: Boolean,
                    incomplete: Boolean): Boolean =
        !blocked(streaming, flushedComplete, incomplete)
    /** Draft/state snapshot may carry editor text only once the whole
     *  file is in the editor; a prefix snapshot restores truncated. */
    fun canSnapshotText(streaming: Boolean, flushedComplete: Boolean,
                        incomplete: Boolean): Boolean =
        !streaming || flushedComplete
}
