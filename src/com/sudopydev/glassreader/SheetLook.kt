package com.sudopydev.glassreader

/**
 * How a sheet looks beyond its texts: alignment and bold per cell,
 * merged areas, frozen panes, direction. Pure JVM, tested.
 */
class SheetLook(
    /** Per row, one byte per cell; short rows and cells are plain. */
    private val cells: List<ByteArray> = emptyList(),
    val merges: List<Area> = emptyList(),
    val frozenRows: Int = 0, val frozenColumns: Int = 0,
    /** Null when the file does not say. */
    val rtl: Boolean? = null,
    /** Without styles of its own, the first row is taken for headings. */
    private val styled: Boolean = false
) {
    /** Rows and columns from 0, both ends included. */
    data class Area(val top: Int, val left: Int, val bottom: Int, val right: Int)

    private fun at(row: Int, column: Int): Int =
        cells.getOrNull(row)?.getOrNull(column)?.toInt() ?: 0

    fun align(row: Int, column: Int): Int = at(row, column) and ALIGN
    fun isBold(row: Int, column: Int): Boolean =
        at(row, column) and BOLD != 0 || (!styled && row == 0)

    companion object {
        /** By the direction of the text itself. */
        const val NATURAL = 0
        const val RIGHT = 1
        const val CENTER = 2
        const val LEFT = 3
        private const val ALIGN = 3
        const val BOLD = 4
        /** Every merge is looked at while drawing. */
        private const val MOST_MERGES = 1_000

        /** What a worksheet part says about merges, panes and direction. */
        fun ofXlsx(xml: String, cells: List<ByteArray>, styled: Boolean): SheetLook {
            val view = Regex("<(?:\\w+:)?sheetView\\s[^>]*>").find(xml)?.value ?: ""
            val pane = Regex("<(?:\\w+:)?pane\\s[^>]*>").find(xml)?.value
                ?.takeIf { Office.attr(it, "state")?.startsWith("frozen") == true } ?: ""
            fun frozen(name: String, most: Int) =
                (Office.attr(pane, name)?.toDoubleOrNull()?.toInt() ?: 0).coerceIn(0, most)
            return SheetLook(cells,
                Regex("<(?:\\w+:)?mergeCell\\s[^>]*>").findAll(xml).take(MOST_MERGES)
                    .mapNotNull { area(Office.attr(it.value, "ref") ?: "") }.toList(),
                frozen("ySplit", OfficeCaps.MAX_ROWS), frozen("xSplit", OfficeCaps.MAX_COLS),
                // Excel leaves the mark out for left to right.
                rtl = Office.attr(view, "rightToLeft")?.let { it == "1" || it == "true" }
                    ?: if (view.isEmpty()) null else false,
                styled = styled)
        }

        /** "B2:D5"; null for a single cell or one past the caps. */
        fun area(ref: String): Area? {
            val m = Regex("([A-Z]{1,3})(\\d{1,7}):([A-Z]{1,3})(\\d{1,7})").matchEntire(ref) ?: return null
            val (a, b, c, d) = m.destructured
            val area = Area(b.toInt() - 1, columnNumber(a), d.toInt() - 1, columnNumber(c))
            if (area.top < 0 || area.bottom < area.top || area.right < area.left) return null
            if (area.top >= OfficeCaps.MAX_ROWS || area.left >= OfficeCaps.MAX_COLS) return null
            return area
        }

        private fun columnNumber(letters: String) = letters.fold(0) { n, c -> n * 26 + (c - 'A' + 1) } - 1

        /** 0 is A, 26 is AA. */
        fun letters(column: Int): String {
            var n = column + 1
            val out = StringBuilder()
            while (n > 0) { out.append('A' + (n - 1) % 26); n = (n - 1) / 26 }
            return out.reverse().toString()
        }
    }
}

/** Cell styles of an Excel file: number format, bold, alignment. */
class SheetStyles(xml: String?, locale: java.util.Locale = java.util.Locale.getDefault()) {
    class Style(val format: SheetFormat?, val bold: Boolean, val align: Int)

    private val styles: List<Style>
    val isEmpty: Boolean get() = styles.isEmpty()

    init {
        fun part(name: String) = xml?.let {
            Regex("<(?:\\w+:)?$name(?:\\s[^>]*)?>(.*?)</(?:\\w+:)?$name>", RegexOption.DOT_MATCHES_ALL)
                .find(it)?.groupValues?.get(1)
        } ?: ""
        fun items(xml: String, name: String) =
            Regex("<(?:\\w+:)?$name(?:\\s[^>]*?)?(?:/>|>(.*?)</(?:\\w+:)?$name>)", RegexOption.DOT_MATCHES_ALL)
                .findAll(xml).take(MOST)
        val custom = items(part("numFmts"), "numFmt").mapNotNull { m ->
            val id = Office.attr(m.value, "numFmtId")?.toIntOrNull() ?: return@mapNotNull null
            id to (Office.attr(m.value, "formatCode") ?: return@mapNotNull null)
        }.toMap()
        val bold = items(part("fonts"), "font").map { m ->
            val tag = Regex("<(?:\\w+:)?b(?:\\s[^>]*)?/?>").find(m.groupValues[1])?.value
            tag != null && Office.attr(tag, "val").let { it != "0" && it != "false" }
        }.toList()
        val formats = HashMap<Int, SheetFormat?>()
        styles = items(part("cellXfs"), "xf").map { m ->
            val head = m.value.substringBefore('>')
            val id = Office.attr(head, "numFmtId")?.toIntOrNull() ?: 0
            Style(formats.getOrPut(id) { SheetFormat.of(id, custom, locale) },
                bold.getOrElse(Office.attr(head, "fontId")?.toIntOrNull() ?: -1) { false },
                when (Office.attr(m.groupValues[1].substringBefore("/>"), "horizontal")) {
                    "right" -> SheetLook.RIGHT
                    "center", "centerContinuous" -> SheetLook.CENTER
                    "left" -> SheetLook.LEFT
                    else -> SheetLook.NATURAL
                })
        }.toList()
    }

    operator fun get(id: String?): Style? = styles.getOrNull(id?.toIntOrNull() ?: 0)

    private companion object { const val MOST = 65_000 }
}
