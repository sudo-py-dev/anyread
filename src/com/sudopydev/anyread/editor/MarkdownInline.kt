package com.sudopydev.anyread

import com.sudopydev.anyread.Markdown.Run

internal object MarkdownInline {
    /** `[text](target "title")` starting exactly at [open]. */
    private class Link(val text: String, val target: String, val end: Int)

    /** Next position of [mark] at or after an index. Remembers the last
     *  answer, so a paragraph full of openers without closers costs one
     *  scan instead of one scan per opener. */
    private class Finder(private val src: String, private val mark: String) {
        private var from = 0
        private var found = -2 // -2 = never searched
        fun next(index: Int): Int {
            val reusable = found != -2 && index >= from && (found < 0 || index <= found)
            if (!reusable) { found = src.indexOf(mark, index); from = index }
            return found
        }
    }

    /** Longest link target/title accepted: bounds the scan per link. */
    private const val MAX_TARGET = 4_096

    private fun linkAt(src: String, open: Int, closers: Finder): Link? {
        val close = closers.next(open + 1)
        if (close < 0 || close + 1 >= src.length || src[close + 1] != '(') return null
        val limit = minOf(src.length, close + 2 + MAX_TARGET)
        var end = close + 2
        while (end < limit && src[end] != ')' && !src[end].isWhitespace()) end++
        if (end == close + 2 || end >= limit) return null
        val target = src.substring(close + 2, end)
        if (src[end] != ')') { // optional "title"
            while (end < limit && src[end].isWhitespace()) end++
            if (end >= limit || src[end] != '"') return null
            end = src.indexOf('"', end + 1)
            if (end < 0 || end >= limit) return null
            end++
            if (end >= src.length || src[end] != ')') return null
        }
        return Link(src.substring(open + 1, close), target, end + 1)
    }
    const val MAX_INLINE_DEPTH = 32

    /** Inline: **bold** __bold__ *italic* _italic_ ~~strike~~ `code`
     *  [text](url) ![alt](src): image becomes an alt run, never fetched.
     *  Linear per nesting level, recursion depth capped. */
    fun parseInline(src: String): List<Run> = parseInline(src, 0)

    private fun parseInline(src: String, depth: Int): List<Run> {
        if (depth > MAX_INLINE_DEPTH) return listOf(Run(src))
        val runs = ArrayList<Run>()
        val plain = StringBuilder()
        fun flush() {
            if (plain.isNotEmpty()) { runs.add(Run(plain.toString())); plain.setLength(0) }
        }
        var i = 0
        val brackets = Finder(src, "]")
        val marks = HashMap<String, Finder>()
        fun closer(mark: String, from: Int): Int =
            marks.getOrPut(mark) { Finder(src, mark) }.next(from)
        while (i < src.length) {
            val c = src[i]
            val img = if (c == '!' && src.startsWith("[", i + 1))
                linkAt(src, i + 1, brackets) else null
            val link = if (c == '[') linkAt(src, i, brackets)
                ?.takeIf { it.text.isNotEmpty() } else null
            when {
                img != null -> {
                    flush()
                    val alt = img.text.ifBlank { "image" }
                    runs.add(Run("🖼 $alt", italic = true, imageAlt = true))
                    i = img.end
                }
                link != null -> {
                    flush()
                    val url = link.target
                    parseInline(link.text, depth + 1).forEach {
                        runs.add(it.copy(link = url))
                    }
                    i = link.end
                }
                (c == '*' || c == '_') && i + 1 < src.length && src[i + 1] == c -> {
                    val mark = src.substring(i, i + 2)
                    val end = closer(mark, i + 2)
                    if (end > i + 2) {
                        flush()
                        parseInline(src.substring(i + 2, end), depth + 1).forEach {
                            runs.add(it.copy(bold = true))
                        }
                        i = end + 2
                    } else { plain.append(c); i++ }
                }
                c == '~' && i + 1 < src.length && src[i + 1] == '~' -> {
                    val end = closer("~~", i + 2)
                    if (end > i + 2) {
                        flush()
                        parseInline(src.substring(i + 2, end), depth + 1).forEach {
                            runs.add(it.copy(strike = true))
                        }
                        i = end + 2
                    } else { plain.append(c); i++ }
                }
                c == '`' -> {
                    val end = closer("`", i + 1)
                    if (end > i) {
                        flush()
                        runs.add(Run(src.substring(i + 1, end), code = true))
                        i = end + 1
                    } else { plain.append(c); i++ }
                }
                c == '*' || c == '_' -> {
                    val end = closer(c.toString(), i + 1)
                    if (end > i + 1) {
                        flush()
                        parseInline(src.substring(i + 1, end), depth + 1).forEach {
                            runs.add(it.copy(italic = true))
                        }
                        i = end + 1
                    } else { plain.append(c); i++ }
                }
                c == '\\' && i + 1 < src.length -> {
                    plain.append(src[i + 1]); i += 2
                }
                else -> { plain.append(c); i++ }
            }
        }
        flush()
        return runs
    }
}
