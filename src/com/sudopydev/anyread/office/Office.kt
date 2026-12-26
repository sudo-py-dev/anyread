package com.sudopydev.anyread

/** Pure-JVM read-only office parsers (OOXML, ODF, RTF, legacy OLE2 text extraction). */
object Office {

    data class Run(val text: String, val bold: Boolean = false, val italic: Boolean = false)
    sealed class Block
    data class Heading(val level: Int, val runs: List<Run>) : Block()
    data class Para(val runs: List<Run>, val bullet: Boolean = false) : Block()
    /** [truncated]: rows or columns past the caps were left out, which
     *  the viewer must say. */
    data class Table(val rows: List<List<String>>,
                     val truncated: Boolean = false) : Block()
    data class Sheet(val name: String, val rows: List<List<String>>,
                     val truncated: Boolean = false,
                     val look: SheetLook = SheetLook()) : Block()
    data class Slide(val index: Int, val title: String, val lines: List<String>) : Block()

    data class Doc(val blocks: List<Block>, val note: String? = null,
                   val truncated: Boolean = false) {
        fun plainText(): String = buildString {
            for (b in blocks) when (b) {
                is Heading -> appendLine(b.runs.joinToString("") { it.text })
                is Para -> appendLine(b.runs.joinToString("") { it.text })
                is Table -> b.rows.forEach { appendLine(it.joinToString("\t")) }
                is Sheet -> { appendLine(b.name); b.rows.forEach { appendLine(it.joinToString("\t")) } }
                is Slide -> { appendLine(b.title); b.lines.forEach { appendLine(it) } }
            }
        }
    }

    internal fun textOnly(blocks: List<Block>, note: String? = null) = Doc(
        blocks.ifEmpty { listOf(Para(listOf(Run(Strings["noReadableText"])))) },
        note, truncated = blocks.size >= OfficeCaps.MAX_BLOCKS)

    class ParseException(msg: String) : Exception(msg)

    fun parse(bytes: ByteArray, kind: Detect.Kind,
              cancelled: () -> Boolean = { false }): Doc = when (kind) {
        Detect.Kind.DOCX -> parseDocx(bytes, cancelled)
        Detect.Kind.XLSX -> parseXlsx(bytes, cancelled)
        Detect.Kind.PPTX -> parsePptx(bytes, cancelled)
        Detect.Kind.ODT, Detect.Kind.ODS, Detect.Kind.ODP -> parseOdf(bytes, kind, cancelled)
        Detect.Kind.RTF -> parseRtf(bytes, cancelled)
        Detect.Kind.LEGACY_DOC, Detect.Kind.LEGACY_XLS, Detect.Kind.LEGACY_PPT ->
            parseLegacy(bytes, kind, cancelled)
        else -> throw ParseException("Unsupported document type")
    }

    /** Parse from already-unzipped parts: detection and parsing share
     *  ONE unzip pass (no second inflation of the same archive). */
    fun parseParts(parts: Map<String, ByteArray>, kind: Detect.Kind,
                   cancelled: () -> Boolean = { false }): Doc = when (kind) {
        Detect.Kind.DOCX -> parseDocxParts(parts, cancelled)
        Detect.Kind.XLSX -> parseXlsxParts(parts, cancelled)
        Detect.Kind.PPTX -> parsePptxParts(parts, cancelled)
        Detect.Kind.ODT, Detect.Kind.ODS, Detect.Kind.ODP ->
            parseOdfParts(parts, kind, cancelled)
        else -> throw ParseException("Unsupported document type")
    }
}
