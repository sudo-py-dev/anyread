package com.sudopydev.anyread

import com.sudopydev.anyread.Office.Doc
import com.sudopydev.anyread.Office.ParseException
import com.sudopydev.anyread.Office.Sheet

internal fun Office.parseXlsx(bytes: ByteArray, cancelled: () -> Boolean = { false }): Doc =
    parseXlsxParts(unzip(bytes, cancelled = cancelled), cancelled)

internal fun Office.parseXlsxParts(parts: Map<String, ByteArray>,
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

private fun Office.parseSheet(name: String, xml: String, shared: List<String>,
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
internal fun Office.formatNumber(v: String?): String {
    if (v.isNullOrBlank()) return ""
    val number = v.trim().toBigDecimalOrNull() ?: return v
    val rounded = number.round(java.math.MathContext(15)).stripTrailingZeros()
    if (rounded.signum() == 0) return "0"
    val magnitude = rounded.precision() - rounded.scale()
    return if (magnitude in -8..21) rounded.toPlainString() else rounded.toString()
}
