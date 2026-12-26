package com.sudopydev.anyread

import com.sudopydev.anyread.Office.Block
import com.sudopydev.anyread.Office.Doc
import com.sudopydev.anyread.Office.Heading
import com.sudopydev.anyread.Office.Para
import com.sudopydev.anyread.Office.ParseException
import com.sudopydev.anyread.Office.Run
import com.sudopydev.anyread.Office.Sheet
import com.sudopydev.anyread.Office.Slide
import com.sudopydev.anyread.Office.Table

internal fun Office.parseOdf(bytes: ByteArray, kind: Detect.Kind,
             cancelled: () -> Boolean = { false }): Doc =
    parseOdfParts(unzip(bytes, cancelled = cancelled), kind, cancelled)

internal fun Office.parseOdfParts(parts: Map<String, ByteArray>, kind: Detect.Kind,
                  cancelled: () -> Boolean = { false }): Doc {
    val xml = parts["content.xml"]?.toString(Charsets.UTF_8)
        ?: throw ParseException("OpenDocument file is missing its content")
    return when (kind) {
        Detect.Kind.ODS -> Doc(parseOds(xml, cancelled))
        Detect.Kind.ODP -> Doc(parseOdp(xml, cancelled))
        else -> textOnly(parseOdt(xml, cancelled))
    }
}

private fun Office.odfText(fragment: String): String {
    val spaced = fragment
        .replace(Regex("<text:s(?:\\s[^>]*)?/>"), " ")
        .replace(Regex("<text:tab(?:\\s[^>]*)?/>"), "\t")
        .replace(Regex("<text:line-break(?:\\s[^>]*)?/>"), "\n")
    return xmlUnescape(stripTags(spaced))
}

private fun Office.parseOdt(xml: String, cancelled: () -> Boolean = { false }): List<Block> {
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

private fun Office.parseOds(xml: String, cancelled: () -> Boolean = { false }): List<Sheet> {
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

private fun Office.parseOdp(xml: String, cancelled: () -> Boolean = { false }): List<Slide> {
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
