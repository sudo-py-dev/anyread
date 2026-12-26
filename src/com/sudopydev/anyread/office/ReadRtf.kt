package com.sudopydev.anyread

import com.sudopydev.anyread.Office.Doc
import com.sudopydev.anyread.Office.Para
import com.sudopydev.anyread.Office.Run

internal fun Office.parseRtf(bytes: ByteArray, cancelled: () -> Boolean = { false }): Doc {
    val raw = String(bytes, Charsets.ISO_8859_1)
    val text = rtfToText(raw, cancelled)
    val blocks = text.split(Regex("\n{2,}")).map { it.trim() }.filter { it.isNotEmpty() }
        .map { Para(listOf(Run(it))) }
    return textOnly(blocks)
}

internal fun Office.rtfToText(raw: String, cancelled: () -> Boolean = { false }): String {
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
