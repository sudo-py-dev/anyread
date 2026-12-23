package com.sudopydev.glassreader

/**
 * Where the cells of a sheet are, in pixels at zoom 1, counted from the
 * corner where reading starts. Pure JVM, tested.
 */
class SheetLayout(private val widths: FloatArray, private val heights: FloatArray,
                  merges: List<SheetLook.Area> = emptyList()) {
    val columns: Int get() = widths.size
    val rows: Int get() = heights.size
    private val xs = sums(widths)
    private val ys = sums(heights)

    /** Merges cut to the sheet; ones of a single cell are none. */
    val merges: List<SheetLook.Area> = merges.mapNotNull { m ->
        val cut = m.copy(bottom = minOf(m.bottom, rows - 1), right = minOf(m.right, columns - 1))
        cut.takeIf { it.top <= it.bottom && it.left <= it.right &&
            (it.top < it.bottom || it.left < it.right) }
    }
    private val covered = HashMap<Int, SheetLook.Area>().also { map ->
        // One huge merge must not fill memory; it is drawn all the same.
        var left = MOST_COVERED
        for (m in this.merges) for (r in m.top..m.bottom) for (c in m.left..m.right)
            if (left-- > 0) map[r * columns + c] = m
    }

    fun merge(row: Int, column: Int): SheetLook.Area? = covered[row * columns + column]
    fun x(column: Int): Float = xs[column]
    fun y(row: Int): Float = ys[row]
    fun width(from: Int, to: Int = from): Float = xs[to + 1] - xs[from]
    fun height(from: Int, to: Int = from): Float = ys[to + 1] - ys[from]
    val totalWidth: Float get() = xs[columns]
    val totalHeight: Float get() = ys[rows]

    fun columnAt(x: Float): Int = at(xs, x)
    fun rowAt(y: Float): Int = at(ys, y)

    private fun at(sums: FloatArray, value: Float): Int {
        val found = java.util.Arrays.binarySearch(sums, value)
        return (if (found >= 0) found else -found - 2).coerceIn(0, maxOf(0, sums.size - 2))
    }

    companion object {
        private const val MOST_COVERED = 200_000

        private fun sums(sizes: FloatArray) = FloatArray(sizes.size + 1).also {
            for (i in sizes.indices) it[i + 1] = it[i] + sizes[i]
        }

        /** Sizes in pixels at zoom 1 that [measure] needs to know. */
        class Metrics(val padX: Float, val padY: Float, val line: Float,
                      val minWidth: Float, val maxWidth: Float, val maxLines: Int)

        /**
         * Columns fit their longest text up to a limit, rows fit the
         * lines that wrap there. [lines] is asked only about texts that
         * do not fit, so a big sheet is measured quickly.
         */
        fun measure(rows: List<List<String>>, look: SheetLook, m: Metrics,
                    width: (text: String, bold: Boolean) -> Float,
                    lines: (text: String, bold: Boolean, width: Float) -> Int): SheetLayout {
            val columns = maxOf(OfficeLogic.columnCount(rows),
                look.merges.filter { it.top < rows.size && it.left < OfficeLogic.columnCount(rows) }
                    .maxOfOrNull { minOf(it.right + 1, OfficeCaps.MAX_COLS) } ?: 0)
            val merged = HashSet<Int>()
            for (a in look.merges) merged.add(a.top * columns + a.left)
            val widest = FloatArray(columns)
            val longest = IntArray(columns)
            val inner = m.maxWidth - 2 * m.padX
            for (r in rows.indices) for (c in rows[r].indices) {
                val text = rows[r][c]
                // Much shorter than one already measured: cannot be wider.
                if (c >= columns || text.isEmpty() || widest[c] >= inner ||
                    text.length * SHORTER < longest[c] || r * columns + c in merged) continue
                longest[c] = maxOf(longest[c], text.length)
                for (line in text.lineSequence())
                    widest[c] = maxOf(widest[c], width(line.take(MEASURED), look.isBold(r, c)))
            }
            val widths = FloatArray(columns) {
                Math.ceil((widest[it] + 2 * m.padX).toDouble()).toFloat().coerceIn(m.minWidth, m.maxWidth)
            }
            val heights = FloatArray(rows.size) { r ->
                var most = 1
                for (c in rows[r].indices) {
                    val text = rows[r][c]
                    if (c >= columns || most >= m.maxLines || text.isEmpty()) continue
                    if (text.length < FITS && text.indexOf('\n') < 0) continue
                    if (r * columns + c in merged) continue
                    val room = widths[c] - 2 * m.padX
                    val bold = look.isBold(r, c)
                    if (text.indexOf('\n') < 0 && text.length < MEASURED && width(text, bold) <= room) continue
                    most = maxOf(most, lines(text, bold, room))
                }
                minOf(most, m.maxLines) * m.line + 2 * m.padY
            }
            return SheetLayout(widths, heights, look.merges)
        }

        private const val SHORTER = 3
        private const val MEASURED = 200
        /** Texts this short fit the narrowest wrapped column. */
        private const val FITS = 12
    }
}
