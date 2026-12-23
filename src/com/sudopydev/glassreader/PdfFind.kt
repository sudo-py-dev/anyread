package com.sudopydev.glassreader

/** A rectangle on a page, in points from its top left. */
data class PdfBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    /** 0 inside, else how far away (squared). */
    fun distance(x: Float, y: Float): Float {
        val dx = maxOf(left - x, 0f, x - right)
        val dy = maxOf(top - y, 0f, y - bottom)
        return dx * dx + dy * dy
    }
}

/** A link area: to a web address, or to height [y] of a [page]. */
class PdfLink(val boxes: List<PdfBox>, val url: String? = null,
              val page: Int = -1, val y: Float = 0f) {
    companion object {
        /** The link under a finger; the closest one within [slop]. */
        fun at(links: List<PdfLink>, x: Float, y: Float, slop: Float): PdfLink? = links
            .mapNotNull { link -> link.boxes.minOfOrNull { it.distance(x, y) }?.let { link to it } }
            .filter { it.second <= slop * slop }
            .minByOrNull { it.second }?.first
    }
}

/**
 * One search through a PDF: pages are looked at from the one being read
 * to the end, then from the start, and hits can be stepped through while
 * later pages are still being searched. Pure JVM, tested.
 */
class PdfFind(val query: String, private val from: Int, private val count: Int,
              private val most: Int = LoadPolicy.FIND_MAX_MATCHES) {
    data class Hit(val page: Int, val index: Int)

    private val found = java.util.TreeMap<Int, List<List<PdfBox>>>()
    private var searched = 0
    /** "Next" was asked before a next hit was known. */
    private var owed = false

    var total = 0; private set
    var current: Hit? = null; private set
    val capped: Boolean get() = total >= most
    val done: Boolean get() = searched >= count || capped

    /** The next [limit] pages to search, in order. */
    fun pending(limit: Int): List<Int> =
        if (done) emptyList()
        else (searched until minOf(count, searched + limit)).map { (from + it) % count }

    /** Results of the next page in order. True when [current] moved. */
    fun add(page: Int, hits: List<List<PdfBox>>): Boolean {
        if (done) return false
        searched++
        val kept = hits.take(most - total)
        if (kept.isNotEmpty()) { found[page] = kept; total += kept.size }
        val before = current
        if (kept.isNotEmpty() && (before == null || owed)) {
            owed = false
            current = Hit(page, 0)
        } else if (done && owed) {
            // Nothing further on: around to the first hit of the search.
            owed = false
            current = first()
        }
        return current != before
    }

    /** First hit in search order, from the page where it began. */
    private fun first(): Hit? =
        (found.ceilingKey(from) ?: found.firstEntry()?.key)?.let { Hit(it, 0) }

    /** To the next (+1) or previous (-1) hit. False when none is known yet. */
    fun step(direction: Int): Boolean {
        val at = current ?: return false
        val index = at.index + direction
        if (index in found.getValue(at.page).indices) {
            current = Hit(at.page, index)
            return true
        }
        val page = if (direction > 0) found.higherKey(at.page) else found.lowerKey(at.page)
        // Past the last page the search goes on at the first one.
        val wraps = page == null || (direction > 0 && at.page < from && page >= from)
        if (direction > 0 && wraps && !done &&
            (at.page < from || found.firstKey() >= from)) {
            owed = true
            return false
        }
        val next = page ?: if (direction > 0) found.firstKey() else found.lastKey()
        current = Hit(next, if (direction > 0) 0 else found.getValue(next).lastIndex)
        return true
    }

    fun onPage(page: Int): List<List<PdfBox>> = found[page] ?: emptyList()
    fun boxes(hit: Hit): List<PdfBox> = found.getValue(hit.page)[hit.index]

    /** Place of [current] in the document, from 1. */
    fun number(): Int {
        val at = current ?: return 0
        return found.headMap(at.page).values.sumOf { it.size } + at.index + 1
    }

    /** "3/12", with a sign that more may come. */
    fun label(): String = when {
        query.isEmpty() -> ""
        total == 0 -> if (done) "0" else "…"
        else -> "${number()}/$total" + if (capped) "+" else if (!done) "…" else ""
    }
}
