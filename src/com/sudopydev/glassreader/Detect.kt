package com.sudopydev.glassreader

import java.nio.charset.Charset

/** Pure-JVM file type detection: metadata (MIME, name) + magic bytes + content sniffing. */
object Detect {

    enum class Kind(val label: String, val editable: Boolean) {
        TEXT("Text", true), MARKDOWN("Markdown", true), HTML("HTML", true),
        SVG("SVG", true), JSON("JSON", true),
        XML("XML", true), CSV("CSV", true), CODE("Code", true), LOG("Log", true),
        PDF("PDF", false), DOCX("Word", false), XLSX("Excel", false),
        PPTX("PowerPoint", false), ODT("ODT", false), ODS("ODS", false),
        ODP("ODP", false), RTF("RTF", false),
        LEGACY_DOC("Word (legacy)", false), LEGACY_XLS("Excel (legacy)", false),
        LEGACY_PPT("PowerPoint (legacy)", false), UNKNOWN("File", false)
    }

    data class Result(val kind: Kind, val charset: String, val bom: Boolean, val via: String,
                      val binary: Boolean = false, val encrypted: Boolean = false)

    val TEXT_EXTS = mapOf(
        "txt" to Kind.TEXT, "text" to Kind.TEXT, "md" to Kind.MARKDOWN,
        "markdown" to Kind.MARKDOWN, "json" to Kind.JSON, "jsonc" to Kind.JSON,
        "xml" to Kind.XML, "html" to Kind.HTML, "htm" to Kind.HTML,
        "xhtml" to Kind.HTML, "svg" to Kind.SVG,
        "csv" to Kind.CSV, "tsv" to Kind.CSV, "log" to Kind.LOG,
        "kt" to Kind.CODE, "kts" to Kind.CODE, "java" to Kind.CODE, "py" to Kind.CODE,
        "js" to Kind.CODE, "ts" to Kind.CODE, "tsx" to Kind.CODE, "jsx" to Kind.CODE,
        "c" to Kind.CODE, "h" to Kind.CODE, "cpp" to Kind.CODE, "hpp" to Kind.CODE,
        "cs" to Kind.CODE, "go" to Kind.CODE, "rs" to Kind.CODE, "rb" to Kind.CODE,
        "php" to Kind.CODE, "sh" to Kind.CODE, "bash" to Kind.CODE, "zsh" to Kind.CODE,
        "css" to Kind.CODE, "scss" to Kind.CODE, "sql" to Kind.CODE, "yaml" to Kind.CODE,
        "yml" to Kind.CODE, "toml" to Kind.CODE, "ini" to Kind.CODE, "cfg" to Kind.CODE,
        "conf" to Kind.CODE, "properties" to Kind.CODE, "gradle" to Kind.CODE,
        "swift" to Kind.CODE, "dart" to Kind.CODE, "lua" to Kind.CODE, "pl" to Kind.CODE,
        "r" to Kind.CODE, "m" to Kind.CODE, "mm" to Kind.CODE, "vue" to Kind.CODE,
        "srt" to Kind.TEXT, "vtt" to Kind.TEXT, "env" to Kind.CODE, "gitignore" to Kind.CODE
    )

    val OFFICE_EXTS = mapOf(
        "pdf" to Kind.PDF, "docx" to Kind.DOCX, "xlsx" to Kind.XLSX, "pptx" to Kind.PPTX,
        "odt" to Kind.ODT, "ods" to Kind.ODS, "odp" to Kind.ODP, "rtf" to Kind.RTF,
        "doc" to Kind.LEGACY_DOC, "xls" to Kind.LEGACY_XLS, "ppt" to Kind.LEGACY_PPT
    )

    private val HTML_SNIFF = Regex("(?i)^<!doctype\\s+html|^<html[\\s>]")
    private val SVG_SNIFF = Regex("(?i)^<svg[\\s>]")
    private val SVG_ANY = Regex("(?i)<svg[\\s>]")

    fun extensionOf(name: String?): String {
        if (name.isNullOrBlank()) return ""
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        if (dot <= 0 || dot == base.length - 1) return ""
        return base.substring(dot + 1).lowercase()
    }

    fun kindForExtension(ext: String): Kind? = TEXT_EXTS[ext] ?: OFFICE_EXTS[ext]

    fun kindForMime(mime: String?): Kind? {
        if (mime.isNullOrBlank()) return null
        val m = mime.lowercase().substringBefore(';').trim()
        return when {
            m == "application/pdf" -> Kind.PDF
            m.contains("wordprocessingml") -> Kind.DOCX
            m.contains("spreadsheetml") -> Kind.XLSX
            m.contains("presentationml") -> Kind.PPTX
            m == "application/vnd.oasis.opendocument.text" -> Kind.ODT
            m == "application/vnd.oasis.opendocument.spreadsheet" -> Kind.ODS
            m == "application/vnd.oasis.opendocument.presentation" -> Kind.ODP
            m == "application/rtf" || m == "text/rtf" -> Kind.RTF
            m == "application/msword" -> Kind.LEGACY_DOC
            m == "application/vnd.ms-excel" -> Kind.LEGACY_XLS
            m == "application/vnd.ms-powerpoint" -> Kind.LEGACY_PPT
            m == "application/json" || m.endsWith("+json") -> Kind.JSON
            m == "application/xml" || m.endsWith("+xml") || m == "text/xml" -> Kind.XML
            m == "text/csv" -> Kind.CSV
            m == "text/markdown" -> Kind.MARKDOWN
            m == "text/html" || m == "application/xhtml+xml" -> Kind.HTML
            m == "image/svg+xml" -> Kind.SVG
            m.startsWith("text/") -> Kind.TEXT
            else -> null
        }
    }

    /** ZIP subtype from entry names (+ ODF mimetype entry content when available). */
    fun zipKind(entries: List<String>, odfMime: String?): Kind? {
        val set = entries.map { it.replace('\\', '/') }.toSet()
        if (odfMime != null) {
            when {
                odfMime.contains("opendocument.text") -> return Kind.ODT
                odfMime.contains("opendocument.spreadsheet") -> return Kind.ODS
                odfMime.contains("opendocument.presentation") -> return Kind.ODP
            }
        }
        return when {
            set.any { it.startsWith("word/") } -> Kind.DOCX
            set.any { it.startsWith("xl/") } -> Kind.XLSX
            set.any { it.startsWith("ppt/") } -> Kind.PPTX
            "content.xml" in set && "META-INF/manifest.xml" in set -> Kind.ODT
            else -> null
        }
    }

    fun isZip(head: ByteArray): Boolean =
        head.size >= 4 && head[0] == 0x50.toByte() && head[1] == 0x4B.toByte() &&
            (head[2] == 3.toByte() || head[2] == 5.toByte() || head[2] == 7.toByte())

    fun isPdf(head: ByteArray): Boolean {
        // %PDF- may appear within first 1024 bytes per spec tolerance
        val limit = minOf(head.size - 5, 1024)
        if (limit < 0) return false
        for (i in 0..limit) {
            if (head[i] == '%'.code.toByte() && head[i + 1] == 'P'.code.toByte() &&
                head[i + 2] == 'D'.code.toByte() && head[i + 3] == 'F'.code.toByte() &&
                head[i + 4] == '-'.code.toByte()) return true
        }
        return false
    }

    fun isOle2(head: ByteArray): Boolean {
        val magic = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte())
        if (head.size < magic.size) return false
        return magic.indices.all { head[it] == magic[it] }
    }

    fun isRtf(head: ByteArray): Boolean {
        var i = 0
        while (i < head.size && (head[i] == 0xEF.toByte() || head[i] == 0xBB.toByte() ||
                head[i] == 0xBF.toByte() || head[i] == ' '.code.toByte() ||
                head[i] == '\n'.code.toByte() || head[i] == '\r'.code.toByte())) i++
        val sig = "{\\rtf"
        if (head.size - i < sig.length) return false
        return sig.indices.all { head[i + it] == sig[it].code.toByte() }
    }

    /** Charset from BOM, else UTF-8 validity, else windows-1255 (Hebrew) fallback. */
    fun detectCharset(head: ByteArray): Pair<String, Boolean> {
        fun b(i: Int) = head[i].toInt() and 0xFF
        if (head.size >= 4 && b(0) == 0xFF && b(1) == 0xFE && b(2) == 0 && b(3) == 0) return "UTF-32LE" to true
        if (head.size >= 4 && b(0) == 0 && b(1) == 0 && b(2) == 0xFE && b(3) == 0xFF) return "UTF-32BE" to true
        if (head.size >= 3 && b(0) == 0xEF && b(1) == 0xBB && b(2) == 0xBF) return "UTF-8" to true
        if (head.size >= 2 && b(0) == 0xFF && b(1) == 0xFE) return "UTF-16LE" to true
        if (head.size >= 2 && b(0) == 0xFE && b(1) == 0xFF) return "UTF-16BE" to true
        // UTF-16 without BOM: NUL pattern
        if (head.size >= 8) {
            var evenNul = 0; var oddNul = 0; val n = minOf(head.size, 512) / 2
            for (i in 0 until n) {
                if (head[2 * i] == 0.toByte()) evenNul++
                if (head[2 * i + 1] == 0.toByte()) oddNul++
            }
            if (oddNul > n * 3 / 4 && evenNul < n / 8) return "UTF-16LE" to false
            if (evenNul > n * 3 / 4 && oddNul < n / 8) return "UTF-16BE" to false
            // UTF-16 Hebrew/Arabic/Cyrillic: high byte is a small constant (0x05/0x06/0x04)
            var oddSmall = 0; var evenSmall = 0
            for (i in 0 until n) {
                if ((head[2 * i + 1].toInt() and 0xFF) in 1..0x07) oddSmall++
                if ((head[2 * i].toInt() and 0xFF) in 1..0x07) evenSmall++
            }
            if (oddSmall > n * 3 / 4 && evenSmall < n / 4) return "UTF-16LE" to false
            if (evenSmall > n * 3 / 4 && oddSmall < n / 4) return "UTF-16BE" to false
        }
        return if (isValidUtf8(head)) "UTF-8" to false else "windows-1255" to false
    }

    fun isValidUtf8(bytes: ByteArray): Boolean {
        var i = 0
        val end = bytes.size
        while (i < end) {
            val c = bytes[i].toInt() and 0xFF
            when {
                c < 0x80 -> i++
                c in 0xC2..0xDF -> { if (!cont(bytes, i + 1, end)) return truncatedOk(i, end, 2); i += 2 }
                c in 0xE0..0xEF -> { if (!cont(bytes, i + 1, end) || !cont(bytes, i + 2, end)) return truncatedOk(i, end, 3); i += 3 }
                c in 0xF0..0xF4 -> { if (!cont(bytes, i + 1, end) || !cont(bytes, i + 2, end) || !cont(bytes, i + 3, end)) return truncatedOk(i, end, 4); i += 4 }
                else -> return false
            }
        }
        return true
    }

    private fun cont(b: ByteArray, i: Int, end: Int): Boolean =
        i < end && (b[i].toInt() and 0xC0) == 0x80

    private fun truncatedOk(i: Int, end: Int, need: Int): Boolean = end - i < need

    /** Text vs binary heuristic on a sample (after charset known). */
    fun looksLikeText(head: ByteArray, charset: String): Boolean {
        if (head.isEmpty()) return true
        if (charset.startsWith("UTF-16") || charset.startsWith("UTF-32")) return true
        var control = 0; var total = 0
        val n = minOf(head.size, 32768)
        for (i in 0 until n) {
            val c = head[i].toInt() and 0xFF
            total++
            if (c == 0) return false
            if (c < 0x09 || (c in 0x0E..0x1A) || (c in 0x1C..0x1F) || c == 0x7F) control++
        }
        return control * 100 / maxOf(total, 1) < 5
    }

    /**
     * The charset is guessed from a sample. When the WHOLE file is
     * known and disproves a BOM-less UTF-8 guess (Hebrew bytes after
     * 256KB of ASCII), fall back exactly as the sample check would.
     */
    fun recheckCharset(result: Result, all: ByteArray): Result =
        if (result.charset == "UTF-8" && !result.bom && !isValidUtf8(all))
            result.copy(charset = detectCharset(all).first) else result

    /**
     * Full detection. Magic bytes win over extension/MIME so misnamed files open right.
     * [zipEntries]/[odfMime] supplied by caller when head is a ZIP.
     */
    fun detect(name: String?, mime: String?, head: ByteArray,
               zipEntries: List<String> = emptyList(), odfMime: String? = null): Result {
        val (charset, bom) = detectCharset(head)
        val extKind = kindForExtension(extensionOf(name))
        val mimeKind = kindForMime(mime)

        if (isPdf(head)) return Result(Kind.PDF, charset, bom, "magic")
        if (isRtf(head)) return Result(Kind.RTF, charset, bom, "magic")
        if (isZip(head)) {
            val zk = zipKind(zipEntries, odfMime)
            if (zk != null) return Result(zk, charset, bom, "zip")
            // ZIP container we cannot classify: trust ext/mime if office, else unknown
            val fallback = listOf(extKind, mimeKind).firstOrNull { it != null && !it.editable }
            return Result(fallback ?: Kind.UNKNOWN, charset, bom, "zip-unknown")
        }
        if (isOle2(head)) {
            // Encrypted OOXML is OLE2, not ZIP: password notice, not
            // garbage legacy extraction.
            if (EncryptedOffice.isEncryptedOle(head, name, mime))
                return Result(extKind ?: mimeKind ?: Kind.DOCX, charset, bom,
                    "ole2-encrypted", encrypted = true)
            val legacy = listOf(extKind, mimeKind).firstOrNull {
                it == Kind.LEGACY_DOC || it == Kind.LEGACY_XLS || it == Kind.LEGACY_PPT
            } ?: Kind.LEGACY_DOC
            return Result(legacy, charset, bom, "ole2")
        }
        if (looksLikeText(head, charset)) {
            // Content sniff for extensionless/misnamed text
            val sample = try {
                String(head, 0, minOf(head.size, 4096), Charset.forName(charset)).trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            } catch (e: Exception) { "" }
            val sniffed = when {
                sample.startsWith("{") || sample.startsWith("[") ->
                    if (sample.contains("\":") || sample.startsWith("[{") || sample.startsWith("[\"")) Kind.JSON else null
                HTML_SNIFF.containsMatchIn(sample) -> Kind.HTML
                SVG_SNIFF.containsMatchIn(sample) ||
                    (sample.startsWith("<?xml") &&
                        SVG_ANY.containsMatchIn(sample)) -> Kind.SVG
                sample.startsWith("<?xml") || sample.startsWith("<!DOCTYPE") -> Kind.XML
                sample.startsWith("# ") || sample.startsWith("## ") -> Kind.MARKDOWN
                else -> null
            }
            val kind = when {
                extKind != null && extKind.editable -> extKind
                sniffed != null -> sniffed
                mimeKind != null && mimeKind.editable -> mimeKind
                extKind != null -> extKind // named office but content is text: edit as text kind below
                else -> Kind.TEXT
            }
            val finalKind = if (kind.editable) kind else Kind.TEXT
            return Result(finalKind, charset, bom, if (sniffed != null && extKind == null) "sniff" else "text")
        }
        val fallback = extKind ?: mimeKind ?: Kind.UNKNOWN
        // Binary content behind an editable name/MIME: open read-only
        // with a warning, save-over blocked (editing would destroy it).
        return Result(fallback, charset, bom, "fallback",
            binary = fallback.editable)
    }

    fun mimeForKind(kind: Kind): String = when (kind) {
        Kind.PDF -> "application/pdf"
        Kind.DOCX -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        Kind.XLSX -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        Kind.PPTX -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        Kind.JSON -> "application/json"
        Kind.XML -> "application/xml"
        Kind.CSV -> "text/csv"
        Kind.MARKDOWN -> "text/markdown"
        Kind.HTML -> "text/html"
        Kind.SVG -> "image/svg+xml"
        Kind.RTF -> "application/rtf"
        Kind.ODT -> "application/vnd.oasis.opendocument.text"
        Kind.ODS -> "application/vnd.oasis.opendocument.spreadsheet"
        Kind.ODP -> "application/vnd.oasis.opendocument.presentation"
        Kind.LEGACY_DOC -> "application/msword"
        Kind.LEGACY_XLS -> "application/vnd.ms-excel"
        Kind.LEGACY_PPT -> "application/vnd.ms-powerpoint"
        else -> "text/plain"
    }
}
