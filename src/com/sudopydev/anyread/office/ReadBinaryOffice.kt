package com.sudopydev.anyread

import com.sudopydev.anyread.Office.Doc
import com.sudopydev.anyread.Office.Para
import com.sudopydev.anyread.Office.Run

internal fun Office.parseLegacy(bytes: ByteArray, kind: Detect.Kind,
                cancelled: () -> Boolean = { false }): Doc {
    val strings = extractStrings(bytes, cancelled)
    val blocks = strings.chunked(6).map { Para(listOf(Run(it.joinToString("\n")))) }
    val modern = when (kind) {
        Detect.Kind.LEGACY_DOC -> "DOCX"
        Detect.Kind.LEGACY_XLS -> "XLSX"
        else -> "PPTX"
    }
    return textOnly(blocks, Strings["legacyNote"].format(kind.label, modern))
}

/** Extract readable UTF-16LE and ASCII runs, filtering binary noise. */
internal fun Office.extractStrings(bytes: ByteArray, cancelled: () -> Boolean = { false }): List<String> {
    val out = LinkedHashSet<String>()
    var totalChars = 0
    // UTF-16LE runs, bounded total + run length (incremental:
    // stops as soon as enough readable text is collected).
    var i = 0
    while (i + 1 < bytes.size && totalChars < OfficeCaps.MAX_LEGACY_CHARS) {
        if ((i and 0xFFFFF) == 0 && cancelled()) throw InterruptedException()
        val sb = StringBuilder()
        var j = i
        while (j + 1 < bytes.size && sb.length < OfficeCaps.MAX_LEGACY_RUN) {
            val lo = bytes[j].toInt() and 0xFF
            val hi = bytes[j + 1].toInt() and 0xFF
            val code = lo or (hi shl 8)
            if (isReadable(code)) { sb.append(code.toChar()); j += 2 } else break
        }
        if (sb.length >= 4 && sb.count { it.isLetterOrDigit() } >= sb.length * 3 / 5) {
            val t = sb.toString().trim()
            if (out.add(t)) totalChars += t.length
            i = j
        } else i += 2
    }
    // ASCII runs (only if UTF-16 found little, e.g. old xls labels)
    if (out.size < 3) {
        var k = 0
        while (k < bytes.size && totalChars < OfficeCaps.MAX_LEGACY_CHARS) {
            if ((k and 0xFFFFF) == 0 && cancelled()) throw InterruptedException()
            val sb = StringBuilder()
            var j = k
            while (j < bytes.size && sb.length < OfficeCaps.MAX_LEGACY_RUN) {
                val c = bytes[j].toInt() and 0xFF
                if (c in 0x20..0x7E || c == 0x09) { sb.append(c.toChar()); j++ } else break
            }
            if (sb.length >= 6 && sb.count { it.isLetterOrDigit() || it == ' ' } >= sb.length * 4 / 5 &&
                sb.any { it.isLetter() }) {
                val t = sb.toString().trim()
                if (out.add(t)) totalChars += t.length
                k = j
            } else k++
        }
    }
    return out.filter { it.length >= 3 && it.any { ch -> ch.isLetterOrDigit() } }
        .filterNot { it.contains("Root Entry") || it.contains("WordDocument") ||
            it.contains("Workbook") || it.contains("PowerPoint Document") ||
            it.contains("SummaryInformation") || it.contains("DocumentSummary") ||
            it.contains("CompObj") || it.contains("Microsoft") && it.length < 40 }
        .take(4000)
}

private fun isReadable(code: Int): Boolean = when {
    code in 0x20..0x7E -> true
    code == 0x09 || code == 0x0A || code == 0x0D -> true
    code in 0x0590..0x05FF -> true // Hebrew
    code in 0x00C0..0x024F -> true // Latin extended
    code in 0x0400..0x04FF -> true // Cyrillic
    code in 0x0600..0x06FF -> true // Arabic
    code in 0x2010..0x2027 -> true // punctuation
    code == 0x20AC || code == 0x00A3 || code == 0x00A9 || code == 0x00AE -> true
    else -> false
}
