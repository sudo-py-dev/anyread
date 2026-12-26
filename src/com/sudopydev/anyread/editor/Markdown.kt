package com.sudopydev.anyread

/** Pure-JVM Markdown parser for the read-only preview. No HTML, no fetching:
 *  links/images are data only; the UI decides what a tap does. */
object Markdown {

    data class Run(
        val text: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val strike: Boolean = false,
        val code: Boolean = false,
        val link: String? = null,
        val imageAlt: Boolean = false
    )

    sealed class Block {
        data class Heading(val level: Int, val runs: List<Run>) : Block()
        data class Para(val runs: List<Run>) : Block()
        data class Quote(val runs: List<Run>) : Block()
        data class CodeBlock(val text: String, val lang: String) : Block()
        data class ListBlock(val items: List<Item>, val ordered: Boolean) : Block()
        data class Table(val rows: List<List<List<Run>>>) : Block()
        object Hr : Block()
    }

    data class Item(val runs: List<Run>, val checked: Boolean?, val depth: Int)

    private val headingRe = Regex("^(#{1,6})\\s+(.*)$")
    private val hrRe = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
    private val bulletRe = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val orderedRe = Regex("^(\\s*)\\d+[.)]\\s+(.*)$")
    private val checkRe = Regex("^\\[( |x|X)\\]\\s+(.*)$")
    private val fenceRe = Regex("^\\s*```(\\S*)\\s*$")
    private val TABLE_SEP_CELL = Regex(":?-{2,}:?")
    private val tableSepRe = Regex("^\\s*\\|?[\\s:|-]+\\|?\\s*$")

    fun parse(src: String): List<Block> {
        val lines = src.replace("\r\n", "\n").replace('\r', '\n').split("\n")
        val blocks = ArrayList<Block>()
        var i = 0
        val para = StringBuilder()
        fun flushPara() {
            val t = para.toString().trim()
            if (t.isNotEmpty()) blocks.add(Block.Para(parseInline(t)))
            para.setLength(0)
        }
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            val fence = fenceRe.find(line)
            when {
                fence != null -> {
                    flushPara()
                    val lang = fence.groupValues[1]
                    val body = StringBuilder()
                    i++
                    while (i < lines.size && fenceRe.find(lines[i]) == null) {
                        body.append(lines[i]).append('\n'); i++
                    }
                    if (i < lines.size) i++ // closing fence
                    blocks.add(Block.CodeBlock(body.toString().trimEnd('\n'), lang))
                }
                trimmed.isEmpty() -> { flushPara(); i++ }
                headingRe.matches(trimmed) -> {
                    flushPara()
                    val m = requireNotNull(headingRe.matchEntire(trimmed))
                    blocks.add(Block.Heading(
                        m.groupValues[1].length,
                        parseInline(m.groupValues[2].trim().trimEnd('#').trim())))
                    i++
                }
                hrRe.matches(line) && para.isEmpty() -> { blocks.add(Block.Hr); i++ }
                trimmed.startsWith(">") -> {
                    flushPara()
                    val q = StringBuilder()
                    while (i < lines.size && lines[i].trim().startsWith(">")) {
                        q.append(lines[i].trim().removePrefix(">").trim()).append(' ')
                        i++
                    }
                    blocks.add(Block.Quote(parseInline(q.toString().trim())))
                }
                isTableStart(lines, i) -> {
                    flushPara()
                    val rows = ArrayList<List<List<Run>>>()
                    rows.add(splitRow(line).map { parseInline(it) })
                    i += 2 // header + separator
                    while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank() && rows.size < 2000) {
                        rows.add(splitRow(lines[i]).map { parseInline(it) }); i++
                    }
                    blocks.add(Block.Table(rows))
                }
                bulletRe.matches(line) || orderedRe.matches(line) -> {
                    flushPara()
                    val ordered = orderedRe.matches(line)
                    val items = ArrayList<Item>()
                    while (i < lines.size) {
                        val b = bulletRe.find(lines[i])
                        val o = orderedRe.find(lines[i])
                        val m = if (ordered) o else b
                        if (m == null) break
                        val depth = (m.groupValues[1].length / 2).coerceAtMost(3)
                        val cm = checkRe.find(m.groupValues[2])
                        val checked = cm?.let { it.groupValues[1].lowercase() == "x" }
                        val content = (cm ?: m).groupValues[2]
                        items.add(Item(parseInline(content), checked, depth))
                        i++
                    }
                    blocks.add(Block.ListBlock(items, ordered))
                }
                else -> {
                    if (para.isNotEmpty()) para.append(' ')
                    para.append(trimmed)
                    i++
                }
            }
        }
        flushPara()
        return blocks
    }

    private fun isTableStart(lines: List<String>, i: Int): Boolean {
        if (i + 1 >= lines.size) return false
        if (!lines[i].contains('|')) return false
        val sep = lines[i + 1]
        return sep.contains('-') && tableSepRe.matches(sep) &&
            splitRow(sep).all { it.matches(TABLE_SEP_CELL) }
    }

    private fun splitRow(line: String): List<String> {
        return line.trim().removePrefix("|").removeSuffix("|").split('|').take(OfficeCaps.MAX_COLS).map { it.trim() }
    }

    const val MAX_INLINE_DEPTH = MarkdownInline.MAX_INLINE_DEPTH

    fun parseInline(src: String): List<Run> = MarkdownInline.parseInline(src)

}
