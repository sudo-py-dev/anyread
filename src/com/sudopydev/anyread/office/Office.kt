package com.sudopydev.anyread

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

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

    private fun textOnly(blocks: List<Block>, note: String? = null) = Doc(
        blocks.ifEmpty { listOf(Para(listOf(Run(Strings["noReadableText"])))) },
        note, truncated = blocks.size >= OfficeCaps.MAX_BLOCKS)

    class ParseException(msg: String) : Exception(msg)

    fun unzip(bytes: ByteArray, maxEntryBytes: Int = OfficeCaps.MAX_ENTRY_BYTES,
              cancelled: () -> Boolean = { false }): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            var total = 0L
            var count = 0
            while (entry != null) {
                if (cancelled()) throw InterruptedException()
                if (++count > OfficeCaps.MAX_ENTRIES)
                    throw ParseException("Document has too many parts to open safely")
                // Media/embeddings/fonts are never inflated: only the
                // XML parts the parsers read enter memory.
                if (!entry.isDirectory && OfficeCaps.keepEntry(entry.name)) {
                    val data = zis.readBytesCapped(maxEntryBytes)
                    total += data.size
                    if (total > OfficeCaps.MAX_TOTAL_BYTES)
                        throw ParseException("Document too large to open safely")
                    out[entry.name.replace('\\', '/')] = data
                }
                entry = zis.nextEntry
            }
        }
        if (out.isEmpty()) throw ParseException("Not a valid office document (empty archive)")
        return out
    }

    private fun ZipInputStream.readBytesCapped(cap: Int): ByteArray {
        val buf = ByteArray(8192)
        val acc = java.io.ByteArrayOutputStream()
        while (true) {
            val n = read(buf)
            if (n < 0) break
            acc.write(buf, 0, n)
            if (acc.size() > cap) throw ParseException("Document part too large")
        }
        return acc.toByteArray()
    }

    fun zipEntryNamesAndOdfMime(bytes: ByteArray): Pair<List<String>, String?> {
        val names = ArrayList<String>()
        var odf: String? = null
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (names.size >= OfficeCaps.MAX_ENTRIES) break
                    names.add(entry.name)
                    if (entry.name == "mimetype") {
                        odf = String(zis.readBytesCapped(256), Charsets.UTF_8).trim()
                    }
                    entry = zis.nextEntry
                }
            }
        } catch (e: Exception) { /* detection falls back */ }
        return names to odf
    }

    // ---------- XML helpers (namespace-agnostic, regex based) ----------

    /** Attributes of an element that HAS content. The last character
     *  can't be '/', so a self-closing sibling (`<c r="A1" s="1"/>`,
     *  `<w:p/>`, `<row/>`) is never read as an opening tag that
     *  swallows the element after it. */
    private const val OPEN_ATTRS = "(?:\\s(?:[^>]*[^/>])?)?"

    private fun codePoint(code: Int?): String =
        if (code != null && Character.isValidCodePoint(code) && code != 0)
            String(Character.toChars(code)) else ""

    fun xmlUnescape(s: String): String {
        if (!s.contains('&')) return s
        val named = s.replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'")
        val hexDone = HEX_ENTITY.replace(named) {
            codePoint(it.groupValues[1].toIntOrNull(16))
        }
        val out = DEC_ENTITY.replace(hexDone) {
            codePoint(it.groupValues[1].toIntOrNull())
        }
        return out.replace("&amp;", "&")
    }

    /** Built once each: a sheet asks for the same few in every cell. */
    private val tagPatterns = java.util.concurrent.ConcurrentHashMap<String, Regex>()
    private val attrPatterns = java.util.concurrent.ConcurrentHashMap<String, Regex>()

    private fun tagText(xml: String, local: String): List<String> =
        tagPatterns.getOrPut(local) {
            Regex("<(?:\\w+:)?$local$OPEN_ATTRS>(.*?)</(?:\\w+:)?$local>", RegexOption.DOT_MATCHES_ALL) }
            .findAll(xml).map { xmlUnescape(stripTags(it.groupValues[1])) }.toList()

    private val HEX_ENTITY = Regex("&#x([0-9a-fA-F]+);")
    private val DEC_ENTITY = Regex("&#(\\d+);")
    private val TAG_RE = Regex("<[^>]+>")
    fun stripTags(s: String): String = s.replace(TAG_RE, "")

    fun attr(tag: String, local: String): String? =
        attrPatterns.getOrPut(local) {
            Regex("(?:^|\\s)(?:\\w+:)?$local\\s*=\\s*\"([^\"]*)\"") }.find(tag)?.groupValues?.get(1)?.let { xmlUnescape(it) }

    // ---------- DOCX ----------

    fun parseDocx(bytes: ByteArray, cancelled: () -> Boolean = { false }): Doc =
        parseDocxParts(unzip(bytes, cancelled = cancelled), cancelled)

    fun parseDocxParts(parts: Map<String, ByteArray>,
                       cancelled: () -> Boolean = { false }): Doc {
        val xml = parts["word/document.xml"]?.toString(Charsets.UTF_8)
            ?: throw ParseException("Word document is missing its main part")
        return textOnly(parseWordBody(xml, cancelled))
    }

    private fun parseWordBody(xml: String, cancelled: () -> Boolean = { false }): List<Block> {
        val blocks = ArrayList<Block>()
        // Walk top-level paragraphs and tables in document order
        val token = Regex("<(?:\\w+:)?(p|tbl)$OPEN_ATTRS>(.*?)</(?:\\w+:)?\\1>", RegexOption.DOT_MATCHES_ALL)
        var consumedUntil = 0
        for (m in token.findAll(xml)) {
            if (blocks.size >= OfficeCaps.MAX_BLOCKS) break
            if (cancelled()) throw InterruptedException()
            if (m.range.first < consumedUntil) continue // nested p inside tbl
            consumedUntil = m.range.last + 1
            if (m.groupValues[1] == "tbl") {
                val rows = Regex("<(?:\\w+:)?tr$OPEN_ATTRS>(.*?)</(?:\\w+:)?tr>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(m.groupValues[2]).take(OfficeCaps.MAX_ROWS + 1).map { row ->
                        Regex("<(?:\\w+:)?tc$OPEN_ATTRS>(.*?)</(?:\\w+:)?tc>", RegexOption.DOT_MATCHES_ALL)
                            .findAll(row.groupValues[1]).take(OfficeCaps.MAX_COLS).map { cell ->
                                tagText(cell.groupValues[1], "t").joinToString("")
                            }.toList()
                    }.toList()
                if (rows.isNotEmpty()) blocks.add(Table(rows.take(OfficeCaps.MAX_ROWS),
                    truncated = rows.size > OfficeCaps.MAX_ROWS))
            } else {
                val pXml = m.groupValues[2]
                val style = Regex("<(?:\\w+:)?pStyle[^>]*?(?:\\w+:)?val\\s*=\\s*\"([^\"]*)\"")
                    .find(pXml)?.groupValues?.get(1) ?: ""
                val runs = parseRuns(pXml)
                val text = runs.joinToString("") { it.text }
                if (text.isBlank() && runs.isEmpty()) continue
                val heading = Regex("(?i)heading\\s*([1-6])").find(style)?.groupValues?.get(1)?.toIntOrNull()
                    ?: if (style.equals("Title", true)) 1 else null
                val bullet = pXml.contains("numPr") || style.contains("List", true)
                when {
                    heading != null -> blocks.add(Heading(heading, runs.ifEmpty { listOf(Run(text, true)) }))
                    text.isNotBlank() -> blocks.add(Para(runs, bullet))
                }
            }
        }
        return blocks
    }

    private fun parseRuns(pXml: String): List<Run> {
        val runs = ArrayList<Run>()
        val runRe = Regex("<(?:\\w+:)?r$OPEN_ATTRS>(.*?)</(?:\\w+:)?r>", RegexOption.DOT_MATCHES_ALL)
        for (m in runRe.findAll(pXml)) {
            val inner = m.groupValues[1]
            val bold = Regex("<(?:\\w+:)?b(?:\\s|/|>)").containsMatchIn(inner) &&
                !Regex("<(?:\\w+:)?b[^>]*(?:\\w+:)?val\\s*=\\s*\"(?:false|0)\"").containsMatchIn(inner)
            val italic = Regex("<(?:\\w+:)?i(?:\\s|/|>)").containsMatchIn(inner) &&
                !Regex("<(?:\\w+:)?i[^>]*(?:\\w+:)?val\\s*=\\s*\"(?:false|0)\"").containsMatchIn(inner)
            val sb = StringBuilder()
            val partRe = Regex("<(?:\\w+:)?(t|tab|br|cr)$OPEN_ATTRS(?:/>|>(.*?)</(?:\\w+:)?\\1>)", RegexOption.DOT_MATCHES_ALL)
            for (p in partRe.findAll(inner)) {
                when (p.groupValues[1]) {
                    "t" -> sb.append(xmlUnescape(p.groupValues[2]))
                    "tab" -> sb.append('\t')
                    else -> sb.append('\n')
                }
            }
            if (sb.isNotEmpty()) runs.add(Run(sb.toString(), bold, italic))
        }
        return runs
    }

    // ---------- XLSX ----------

    fun parseXlsx(bytes: ByteArray, cancelled: () -> Boolean = { false }): Doc =
        parseXlsxParts(unzip(bytes, cancelled = cancelled), cancelled)

    fun parseXlsxParts(parts: Map<String, ByteArray>,
                       cancelled: () -> Boolean = { false }): Doc {
        val shared = parts["xl/sharedStrings.xml"]?.toString(Charsets.UTF_8)?.let { xml ->
            Regex("<(?:\\w+:)?si$OPEN_ATTRS>(.*?)</(?:\\w+:)?si>", RegexOption.DOT_MATCHES_ALL)
                .findAll(xml).take(OfficeCaps.MAX_SHARED_STRINGS)
                .map { tagText(it.groupValues[1], "t").joinToString("").take(OfficeCaps.MAX_CELL_CHARS) }.toList()
        } ?: emptyList()

        val workbook = parts["xl/workbook.xml"]?.toString(Charsets.UTF_8) ?: ""
        val rels = parts["xl/_rels/workbook.xml.rels"]?.toString(Charsets.UTF_8) ?: ""
        val relMap = Regex("<Relationship[^>]*>").findAll(rels).mapNotNull { m ->
            val id = attr(m.value, "Id"); val target = attr(m.value, "Target")
            if (id != null && target != null) id to target else null
        }.toMap()

        val styles = SheetStyles(parts["xl/styles.xml"]?.toString(Charsets.UTF_8))
        val date1904 = Regex("<(?:\\w+:)?workbookPr\\s[^>]*>").find(workbook)
            ?.let { attr(it.value, "date1904") }.let { it == "1" || it == "true" }

        val sheets = ArrayList<Sheet>()
        val sheetTags = Regex("<(?:\\w+:)?sheet\\s[^>]*>").findAll(workbook).toList()
        if (sheetTags.isEmpty()) {
            // Fallback: every worksheet part
            parts.keys.filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
                .sorted().take(OfficeCaps.MAX_SHEETS).forEachIndexed { i, path ->
                    sheets.add(parseSheet("Sheet ${i + 1}", parts.getValue(path).toString(Charsets.UTF_8), shared, styles, date1904, cancelled))
                }
        } else {
            for (tag in sheetTags.take(OfficeCaps.MAX_SHEETS)) {
                if (cancelled()) throw InterruptedException()
                val name = attr(tag.value, "name") ?: "Sheet"
                val rid = attr(tag.value, "id") // r:id
                val target = rid?.let { relMap[it] }
                    ?: "worksheets/sheet${sheets.size + 1}.xml"
                val path = when {
                    target.startsWith("/") -> target.trimStart('/')
                    target.startsWith("xl/") -> target
                    else -> "xl/$target"
                }.replace("xl/xl/", "xl/")
                val xml = parts[path]?.toString(Charsets.UTF_8) ?: continue
                sheets.add(parseSheet(name, xml, shared, styles, date1904, cancelled))
            }
        }
        if (sheets.isEmpty()) throw ParseException("Excel workbook has no readable sheets")
        return Doc(sheets)
    }

    /** Zero-based column of a cell reference, or -1 past the cap. */
    private fun colIndex(ref: String): Int {
        var col = 0
        for (c in ref) {
            if (c.isLetter()) {
                col = col * 26 + (c.uppercaseChar() - 'A' + 1)
                if (col > OfficeCaps.MAX_COLS) return -1
            } else break
        }
        return maxOf(col - 1, 0)
    }

    private fun parseSheet(name: String, xml: String, shared: List<String>,
                           styles: SheetStyles, date1904: Boolean,
                           cancelled: () -> Boolean = { false }): Sheet {
        var truncated = false
        val rows = ArrayList<List<String>>()
        val looks = ArrayList<ByteArray>()
        val rowRe = Regex("<(?:\\w+:)?row($OPEN_ATTRS)>(.*?)</(?:\\w+:)?row>", RegexOption.DOT_MATCHES_ALL)
        val cellRe = Regex("<(?:\\w+:)?c\\s([^>]*[^/>])>(.*?)</(?:\\w+:)?c>|<(?:\\w+:)?c\\s([^>]*)/>", RegexOption.DOT_MATCHES_ALL)
        for (rowM in rowRe.findAll(xml)) {
            if (cancelled()) throw InterruptedException()
            // Rows are sparse: r="5" after r="2" means 3 and 4 are blank.
            val rowNumber = attr("<row${rowM.groupValues[1]}>", "r")?.toIntOrNull()
            if ((rowNumber ?: 0) > OfficeCaps.MAX_ROWS ||
                rows.size >= OfficeCaps.MAX_ROWS) {
                // Styled but empty rows past the cap lose nothing.
                if (!rowM.groupValues[2].contains("v>") &&
                    !rowM.groupValues[2].contains("t>")) continue
                truncated = true; break
            }
            if (rowNumber != null) {
                while (rows.size < rowNumber - 1) { rows.add(emptyList()); looks.add(NO_LOOK) }
            }
            val cells = sortedMapOf<Int, String>()
            val look = ByteArray(OfficeCaps.MAX_COLS)
            var nextCol = 0
            var cellCount = 0
            for (cellM in cellRe.findAll(rowM.groupValues[2])) {
                if (++cellCount > OfficeCaps.MAX_COLS) { truncated = true; break }
                val attrs = cellM.groupValues[1].ifEmpty { cellM.groupValues[3] }
                val inner = cellM.groupValues[2]
                val ref = attr("<c $attrs>", "r")
                val col = if (ref != null) colIndex(ref) else nextCol
                if (col < 0 || col >= OfficeCaps.MAX_COLS) { truncated = true; break }
                nextCol = col + 1
                val type = attr("<c $attrs>", "t") ?: "n"
                val v = tagText(inner, "v").firstOrNull()
                val inline = tagText(inner, "t").joinToString("")
                val style = styles[attr("<c $attrs>", "s")]
                val value = when (type) {
                    "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                    "inlineStr", "str" -> inline.ifEmpty { v ?: "" }
                    "b" -> if (v == "1") "TRUE" else "FALSE"
                    "e" -> v ?: ""
                    else -> if (v.isNullOrBlank()) ""
                        else style?.format?.format(v, date1904) ?: formatNumber(v)
                }
                val align = when {
                    style != null && style.align != SheetLook.NATURAL -> style.align
                    type == "n" -> SheetLook.RIGHT
                    type == "b" || type == "e" -> SheetLook.CENTER
                    else -> SheetLook.NATURAL
                }
                look[col] = (align or if (style?.bold == true) SheetLook.BOLD else 0).toByte()
                cells[col] = value.take(OfficeCaps.MAX_CELL_CHARS)
            }
            if (cells.isEmpty()) { rows.add(emptyList()); looks.add(NO_LOOK); continue }
            val max = cells.keys.max()
            looks.add(look.copyOf(max + 1))
            rows.add((0..max).map { cells[it] ?: "" })
        }
        while (rows.isNotEmpty() && rows.last().all { it.isBlank() }) rows.removeAt(rows.size - 1)
        return Sheet(name, rows, truncated, SheetLook.ofXlsx(
            // Everything but the cells themselves.
            xml.substringBefore("sheetData") + xml.substringAfterLast("sheetData", ""),
            looks, !styles.isEmpty))
    }

    private val NO_LOOK = ByteArray(0)

    /** Excel stores raw doubles: 1E20 must not lose its exponent's
     *  zero, and 0.1+0.2 noise is rounded to Excel's 15 digits. */
    fun formatNumber(v: String?): String {
        if (v.isNullOrBlank()) return ""
        val number = v.trim().toBigDecimalOrNull() ?: return v
        val rounded = number.round(java.math.MathContext(15)).stripTrailingZeros()
        if (rounded.signum() == 0) return "0"
        val magnitude = rounded.precision() - rounded.scale()
        return if (magnitude in -8..21) rounded.toPlainString() else rounded.toString()
    }

    // ---------- PPTX ----------

    fun parsePptx(bytes: ByteArray, cancelled: () -> Boolean = { false }): Doc =
        parsePptxParts(unzip(bytes, cancelled = cancelled), cancelled)

    fun parsePptxParts(parts: Map<String, ByteArray>,
                       cancelled: () -> Boolean = { false }): Doc {
        val slidePaths = parts.keys
            .filter { Regex("ppt/slides/slide\\d+\\.xml").matches(it) }
            .sortedBy { Regex("\\d+").find(it.substringAfterLast('/'))?.value?.toIntOrNull() ?: 0 }
        if (slidePaths.isEmpty()) throw ParseException("Presentation has no readable slides")
        val slides = slidePaths.take(OfficeCaps.MAX_SLIDES).mapIndexed { i, path ->
            if (cancelled()) throw InterruptedException()
            val xml = parts.getValue(path).toString(Charsets.UTF_8)
            val paras = Regex("<(?:\\w+:)?p$OPEN_ATTRS>(.*?)</(?:\\w+:)?p>", RegexOption.DOT_MATCHES_ALL)
                .findAll(xml).map { tagText(it.groupValues[1], "t").joinToString("") }
                .filter { it.isNotBlank() }.take(500).toList()
            Slide(i + 1, paras.firstOrNull() ?: "", paras.drop(1))
        }
        return Doc(slides, truncated = slidePaths.size > OfficeCaps.MAX_SLIDES)
    }

    // ---------- ODF (odt/ods/odp) ----------

    fun parseOdf(bytes: ByteArray, kind: Detect.Kind,
                 cancelled: () -> Boolean = { false }): Doc =
        parseOdfParts(unzip(bytes, cancelled = cancelled), kind, cancelled)

    fun parseOdfParts(parts: Map<String, ByteArray>, kind: Detect.Kind,
                      cancelled: () -> Boolean = { false }): Doc {
        val xml = parts["content.xml"]?.toString(Charsets.UTF_8)
            ?: throw ParseException("OpenDocument file is missing its content")
        return when (kind) {
            Detect.Kind.ODS -> Doc(parseOds(xml, cancelled))
            Detect.Kind.ODP -> Doc(parseOdp(xml, cancelled))
            else -> textOnly(parseOdt(xml, cancelled))
        }
    }

    private fun odfText(fragment: String): String {
        val spaced = fragment
            .replace(Regex("<text:s(?:\\s[^>]*)?/>"), " ")
            .replace(Regex("<text:tab(?:\\s[^>]*)?/>"), "\t")
            .replace(Regex("<text:line-break(?:\\s[^>]*)?/>"), "\n")
        return xmlUnescape(stripTags(spaced))
    }

    private fun parseOdt(xml: String, cancelled: () -> Boolean = { false }): List<Block> {
        val blocks = ArrayList<Block>()
        val token = Regex(
            "<text:(h|p)(?:\\s([^>]*[^/>])?)?>(.*?)</text:\\1>|<table:table$OPEN_ATTRS>(.*?)</table:table>",
            RegexOption.DOT_MATCHES_ALL)
        var consumed = 0
        for (m in token.findAll(xml)) {
            if (blocks.size >= OfficeCaps.MAX_BLOCKS) break
            if (cancelled()) throw InterruptedException()
            if (m.range.first < consumed) continue
            consumed = m.range.last + 1
            if (m.groupValues[4].isNotEmpty() || m.value.startsWith("<table")) {
                val rows = Regex("<table:table-row$OPEN_ATTRS>(.*?)</table:table-row>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(m.groupValues[4]).take(OfficeCaps.MAX_ROWS + 1).map { row ->
                        Regex("<table:(?:covered-)?table-cell$OPEN_ATTRS(?:/>|>(.*?)</table:(?:covered-)?table-cell>)", RegexOption.DOT_MATCHES_ALL)
                            .findAll(row.groupValues[1]).take(OfficeCaps.MAX_COLS).map { odfText(it.groupValues[1]).trim() }.toList()
                    }.toList()
                if (rows.isNotEmpty()) blocks.add(Table(rows.take(OfficeCaps.MAX_ROWS),
                    truncated = rows.size > OfficeCaps.MAX_ROWS))
            } else {
                val text = odfText(m.groupValues[3])
                if (text.isBlank()) continue
                if (m.groupValues[1] == "h") {
                    val level = attr("<h ${m.groupValues[2]}>", "outline-level")?.toIntOrNull() ?: 1
                    blocks.add(Heading(level.coerceIn(1, 6), listOf(Run(text, true))))
                } else blocks.add(Para(listOf(Run(text))))
            }
        }
        return blocks
    }

    private fun parseOds(xml: String, cancelled: () -> Boolean = { false }): List<Sheet> {
        val sheets = ArrayList<Sheet>()
        val tableRe = Regex("<table:table\\s([^>]*[^/>])>(.*?)</table:table>", RegexOption.DOT_MATCHES_ALL)
        for (m in tableRe.findAll(xml)) {
            if (sheets.size >= OfficeCaps.MAX_SHEETS) break
            if (cancelled()) throw InterruptedException()
            val name = attr("<t ${m.groupValues[1]}>", "name") ?: "Sheet ${sheets.size + 1}"
            val rows = ArrayList<List<String>>()
            val looks = ArrayList<ByteArray>()
            var truncated = false
            for (rowM in Regex("<table:table-row($OPEN_ATTRS)(?:/>|>(.*?)</table:table-row>)", RegexOption.DOT_MATCHES_ALL)
                .findAll(m.groupValues[2])) {
                val cells = ArrayList<String>()
                val look = ByteArray(OfficeCaps.MAX_COLS)
                for (cellM in Regex("<table:(?:table-cell|covered-table-cell)($OPEN_ATTRS)(?:/>|>(.*?)</table:(?:table-cell|covered-table-cell)>)",
                    RegexOption.DOT_MATCHES_ALL).findAll(rowM.groupValues[2])) {
                    val repeat = attr("<c ${cellM.groupValues[1]}>", "number-columns-repeated")
                        ?.toIntOrNull()?.coerceIn(1, 64) ?: 1
                    val value = odfText(cellM.groupValues[2]).trim()
                    val align = when (attr("<c ${cellM.groupValues[1]}>", "value-type")) {
                        "float", "percentage", "currency", "date", "time" -> SheetLook.RIGHT
                        "boolean" -> SheetLook.CENTER
                        else -> SheetLook.NATURAL
                    }
                    repeat(minOf(repeat, OfficeCaps.MAX_COLS)) {
                        if (cells.size < OfficeCaps.MAX_COLS) {
                            look[cells.size] = align.toByte()
                            cells.add(value)
                        }
                    }
                    if (cells.size >= OfficeCaps.MAX_COLS) break
                }
                while (cells.isNotEmpty() && cells.last().isBlank()) cells.removeAt(cells.size - 1)
                // Repeated (usually blank) rows keep their place.
                if (rows.size >= OfficeCaps.MAX_ROWS) {
                    if (cells.isEmpty()) continue
                    truncated = true; break
                }
                val rowRepeat = attr("<r${rowM.groupValues[1]}>", "number-rows-repeated")
                    ?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                repeat(minOf(rowRepeat, OfficeCaps.MAX_ROWS - rows.size)) { rows.add(cells); looks.add(look) }
            }
            while (rows.isNotEmpty() && rows.last().isEmpty()) rows.removeAt(rows.size - 1)
            sheets.add(Sheet(name, rows, truncated, SheetLook(looks)))
        }
        if (sheets.isEmpty()) throw ParseException("Spreadsheet has no readable sheets")
        return sheets
    }

    private fun parseOdp(xml: String, cancelled: () -> Boolean = { false }): List<Slide> {
        val pages = Regex("<draw:page$OPEN_ATTRS>(.*?)</draw:page>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).toList()
        if (pages.isEmpty()) return listOf(Slide(1, "",
            Regex("<text:p$OPEN_ATTRS>(.*?)</text:p>", RegexOption.DOT_MATCHES_ALL)
                .findAll(xml).map { odfText(it.groupValues[1]) }.filter { it.isNotBlank() }.toList()))
        if (cancelled()) throw InterruptedException()
        return pages.take(OfficeCaps.MAX_SLIDES).mapIndexed { i, page ->
            val lines = Regex("<text:(?:p|h)$OPEN_ATTRS>(.*?)</text:(?:p|h)>", RegexOption.DOT_MATCHES_ALL)
                .findAll(page.groupValues[1]).map { odfText(it.groupValues[1]) }
                .filter { it.isNotBlank() }.toList()
            Slide(i + 1, lines.firstOrNull() ?: "", lines.drop(1))
        }
    }

    // ---------- RTF ----------

    fun parseRtf(bytes: ByteArray, cancelled: () -> Boolean = { false }): Doc {
        val raw = String(bytes, Charsets.ISO_8859_1)
        val text = rtfToText(raw, cancelled)
        val blocks = text.split(Regex("\n{2,}")).map { it.trim() }.filter { it.isNotEmpty() }
            .map { Para(listOf(Run(it))) }
        return textOnly(blocks)
    }

    fun rtfToText(raw: String, cancelled: () -> Boolean = { false }): String {
        val out = StringBuilder()
        var i = 0
        var ucSkip = 1
        var skipChars = 0
        val groupStack = ArrayDeque<Boolean>() // true = ignorable destination
        var ignorable = false
        val destinations = setOf("fonttbl", "colortbl", "stylesheet", "info", "pict", "object",
            "header", "footer", "footnote", "annotation", "themedata", "colorschememapping",
            "latentstyles", "datastore", "generator", "filetbl", "revtbl", "rsidtbl", "listtable",
            "listoverridetable", "wgrffmtfilter", "mmathPr", "fldinst")
        while (i < raw.length) {
            if (out.length >= OfficeCaps.MAX_RTF_CHARS) break
            if ((i and 0x3FFFF) == 0 && cancelled()) throw InterruptedException()
            val c = raw[i]
            when {
                c == '{' -> { if (groupStack.size < OfficeCaps.MAX_RTF_DEPTH) groupStack.addLast(ignorable); i++ }
                c == '}' -> { ignorable = if (groupStack.isEmpty()) false else groupStack.removeLast(); i++ }
                c == '\\' -> {
                    if (i + 1 >= raw.length) break
                    val next = raw[i + 1]
                    when {
                        next == '\'' -> {
                            val hex = raw.substring(i + 2, minOf(i + 4, raw.length))
                            val code = hex.toIntOrNull(16)
                            if (code != null && !ignorable && skipChars == 0) {
                                out.append(String(byteArrayOf(code.toByte()), charset("windows-1252")))
                            }
                            if (skipChars > 0) skipChars--
                            i += 4
                        }
                        next == '*' -> { ignorable = true; i += 2 }
                        next == '\\' || next == '{' || next == '}' -> {
                            if (!ignorable) out.append(next); i += 2
                        }
                        next == '~' -> { if (!ignorable) out.append('\u00A0'); i += 2 }
                        next == '-' -> i += 2
                        next == '_' -> { if (!ignorable) out.append('-'); i += 2 }
                        next.isLetter() -> {
                            var j = i + 1
                            while (j < raw.length && raw[j].isLetter()) j++
                            val word = raw.substring(i + 1, j)
                            var num: Int? = null
                            var k = j
                            if (k < raw.length && (raw[k] == '-' || raw[k].isDigit())) {
                                val start = k
                                if (raw[k] == '-') k++
                                while (k < raw.length && raw[k].isDigit()) k++
                                num = raw.substring(start, k).toIntOrNull()
                            }
                            if (k < raw.length && raw[k] == ' ') k++ // delimiter
                            when {
                                word in destinations -> ignorable = true
                                ignorable -> { /* stay */ }
                                word == "par" || word == "sect" || word == "page" -> out.append("\n\n")
                                word == "line" -> out.append('\n')
                                word == "tab" -> out.append('\t')
                                word == "cell" -> out.append('\t')
                                word == "row" -> out.append('\n')
                                word == "uc" -> ucSkip = num ?: 1
                                word == "u" && num != null -> {
                                    val code = if (num < 0) num + 65536 else num
                                    out.append(code.toChar())
                                    skipChars = ucSkip
                                }
                                word == "bullet" -> out.append("• ")
                                word == "endash" -> out.append('–')
                                word == "emdash" -> out.append('\u2014')
                                word == "lquote" -> out.append('‘')
                                word == "rquote" -> out.append('’')
                                word == "ldblquote" -> out.append('“')
                                word == "rdblquote" -> out.append('”')
                            }
                            i = k
                        }
                        else -> i += 2
                    }
                }
                c == '\r' || c == '\n' -> i++
                else -> {
                    if (!ignorable) {
                        if (skipChars > 0) skipChars-- else out.append(c)
                    }
                    i++
                }
            }
        }
        return out.toString().replace(RTF_TRAIL, "\n").trim()
    }

    private val RTF_TRAIL = Regex("[ \t]+\n")

    // ---------- Legacy OLE2 (doc/xls/ppt) best-effort text ----------

    fun parseLegacy(bytes: ByteArray, kind: Detect.Kind,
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
    fun extractStrings(bytes: ByteArray, cancelled: () -> Boolean = { false }): List<String> {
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
