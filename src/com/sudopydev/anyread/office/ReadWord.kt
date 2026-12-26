package com.sudopydev.anyread

import com.sudopydev.anyread.Office.Block
import com.sudopydev.anyread.Office.Doc
import com.sudopydev.anyread.Office.Heading
import com.sudopydev.anyread.Office.Para
import com.sudopydev.anyread.Office.ParseException
import com.sudopydev.anyread.Office.Run
import com.sudopydev.anyread.Office.Table

internal fun Office.parseDocx(bytes: ByteArray, cancelled: () -> Boolean = { false }): Doc =
    parseDocxParts(unzip(bytes, cancelled = cancelled), cancelled)

internal fun Office.parseDocxParts(parts: Map<String, ByteArray>,
                   cancelled: () -> Boolean = { false }): Doc {
    val xml = parts["word/document.xml"]?.toString(Charsets.UTF_8)
        ?: throw ParseException("Word document is missing its main part")
    return textOnly(parseWordBody(xml, cancelled))
}

private fun Office.parseWordBody(xml: String, cancelled: () -> Boolean = { false }): List<Block> {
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

private fun Office.parseRuns(pXml: String): List<Run> {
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
