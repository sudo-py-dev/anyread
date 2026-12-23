package com.sudopydev.glassreader

/** Pure viewer rules for Office documents (unit-tested): how content is
 *  cut into render pieces, how it is searched, how wide columns are.
 *  Search runs on the data, never on views, so text that has not been
 *  scrolled to yet is found too. */
object OfficeLogic {
    /** Table rows per render piece: a long table loads as it is read. */
    const val TABLE_PIECE_ROWS = 40

    /** Most cells a table in the Markdown preview draws at once. */
    const val INLINE_CELLS = 6_000

    /** One lazily rendered unit: a block, or rows [from, to) of a table. */
    class Piece(val block: Office.Block, val from: Int = 0, val to: Int = 0)

    fun pieces(blocks: List<Office.Block>): List<Piece> {
        val out = ArrayList<Piece>(blocks.size)
        for (block in blocks) {
            if (block !is Office.Table) { out.add(Piece(block)); continue }
            var from = 0
            while (from < block.rows.size) {
                val to = minOf(from + TABLE_PIECE_ROWS, block.rows.size)
                out.add(Piece(block, from, to))
                from = to
            }
        }
        return out
    }

    /** Columns shown: blank ones after the last used are dropped. */
    fun columnCount(rows: List<List<String>>): Int = rows.maxOfOrNull { row ->
        row.indexOfLast { it.isNotBlank() } + 1
    } ?: 0

    /** A piece's texts, in the order its views are created. */
    fun texts(piece: Piece): List<String> = when (val block = piece.block) {
        is Office.Heading -> listOf(block.runs.joinToString("") { it.text })
        is Office.Para -> listOf(block.runs.joinToString("") { it.text })
        is Office.Slide -> (if (block.title.isBlank()) emptyList()
            else listOf(block.title)) + block.lines
        is Office.Table -> cells(block.rows.subList(piece.from, piece.to),
            columnCount(block.rows))
        is Office.Sheet -> emptyList()
    }

    /** Row by row, short rows padded so index = row * columns + column. */
    fun cells(rows: List<List<String>>, columns: Int): List<String> =
        rows.flatMap { row -> List(columns) { row.getOrElse(it) { "" } } }

    /** A text item holding the query: [piece] index, [item] within it. */
    data class Hit(val piece: Int, val item: Int)

    fun find(texts: Sequence<List<String>>, query: String,
             cap: Int = LoadPolicy.FIND_MAX_MATCHES): List<Hit> {
        if (query.isEmpty()) return emptyList()
        val hits = ArrayList<Hit>()
        texts.forEachIndexed { p, items ->
            items.forEachIndexed { i, text ->
                if (text.contains(query, ignoreCase = true)) {
                    hits.add(Hit(p, i))
                    if (hits.size >= cap) return hits
                }
            }
        }
        return hits
    }

    /** The longest single line of every column: what its width must fit.
     *  One width per column keeps cells aligned down the whole table. */
    fun longestPerColumn(rows: List<List<String>>, columns: Int): List<String> {
        val longest = Array(columns) { "" }
        for (row in rows) for (c in 0 until minOf(columns, row.size))
            for (line in row[c].lineSequence())
                if (line.length > longest[c].length) longest[c] = line
        return longest.toList()
    }
}
