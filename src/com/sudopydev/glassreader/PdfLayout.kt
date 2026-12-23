package com.sudopydev.glassreader

import kotlin.math.max

/**
 * Where every page sits in the continuous PDF view. Pure JVM, tested.
 *
 * Pages are stacked top to bottom at the chosen fit; [zoom] multiplies
 * the whole stack. A scroll offset is the content point (in zoomed px)
 * at the viewport's top left. Doubles, because a long file at high zoom
 * is taller than a Float can address to the pixel.
 *
 * Sizes start as a guess (every page like the first) and are corrected
 * by [setSize] as pages are measured, so a 3,000 page file opens at once.
 */
class PdfLayout(val count: Int, firstW: Int, firstH: Int, private val gap: Float) {
    private val ptW = IntArray(count) { max(firstW, 1) }
    private val ptH = IntArray(count) { max(firstH, 1) }
    private val known = BooleanArray(count).also { if (count > 0) it[0] = true }
    private val tops = DoubleArray(count + 1)

    var fit = PdfLogic.Fit.WIDTH; private set
    var viewW = 0; private set
    var viewH = 0; private set
    /** Widest page at zoom 1, never narrower than the viewport. */
    private var stackW = 0.0

    /** A place in the document that survives any change of size. */
    data class Anchor(val page: Int, val fraction: Float) {
        /** Both in one number: 4.25 is a quarter into page index 4. */
        val position: Double get() = page + fraction.coerceIn(0f, 0.999f).toDouble()
        companion object {
            fun of(position: Double): Anchor {
                val safe = if (position.isFinite()) position.coerceIn(0.0, 1e9) else 0.0
                return Anchor(safe.toInt(), (safe - safe.toInt()).toFloat())
            }
        }
    }

    fun pointsW(page: Int) = ptW[page]
    fun pointsH(page: Int) = ptH[page]
    fun isKnown(page: Int) = known[page]

    /** True when the page differs from the guess: positions moved. */
    fun setSize(page: Int, w: Int, h: Int): Boolean {
        known[page] = true
        if (w <= 0 || h <= 0 || (w == ptW[page] && h == ptH[page])) return false
        ptW[page] = w; ptH[page] = h
        return true
    }

    /** Unmeasured pages nearest to [from] first. */
    fun nextUnknown(from: Int, limit: Int): List<Int> {
        val out = ArrayList<Int>(limit)
        var step = 0
        while (out.size < limit && step < count) {
            val after = from + step
            val before = from - step
            if (after < count && !known[after]) out.add(after)
            if (step > 0 && before >= 0 && !known[before] && out.size < limit)
                out.add(before)
            step++
        }
        return out
    }

    fun arrange(fit: PdfLogic.Fit, viewW: Int, viewH: Int) {
        this.fit = fit; this.viewW = viewW; this.viewH = viewH
        var y = 0.0
        stackW = viewW.toDouble()
        for (i in 0 until count) {
            tops[i] = y
            y += height(i) + gap
            stackW = max(stackW, width(i).toDouble())
        }
        tops[count] = y
    }

    private fun scale(page: Int) =
        PdfLogic.baseScale(fit, ptW[page], ptH[page], viewW, viewH)

    /** Page size on screen at zoom 1. */
    fun width(page: Int): Float = ptW[page] * scale(page)
    fun height(page: Int): Float = ptH[page] * scale(page)

    fun left(page: Int, zoom: Float): Double = (stackW - width(page)) / 2 * zoom
    fun top(page: Int, zoom: Float): Double = tops[page] * zoom
    private fun contentH(zoom: Float): Double =
        if (count == 0) 0.0 else (tops[count] - gap) * zoom

    fun maxScrollY(zoom: Float): Double = max(0.0, contentH(zoom) - viewH)
    fun maxScrollX(zoom: Float): Double = max(0.0, stackW * zoom - viewW)

    /** Short content is centered, longer content stops at its edges. */
    fun clampY(y: Double, zoom: Float): Double {
        val content = contentH(zoom)
        return if (content <= viewH) (content - viewH) / 2
        else y.coerceIn(0.0, content - viewH)
    }

    fun clampX(x: Double, zoom: Float): Double {
        val content = stackW * zoom
        return if (content <= viewW) (content - viewW) / 2
        else x.coerceIn(0.0, content - viewW)
    }

    /** Last page starting at or above [y] (zoomed px). */
    fun pageAt(y: Double, zoom: Float): Int {
        var low = 0; var high = count - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (tops[mid] * zoom <= y) low = mid else high = mid - 1
        }
        return low
    }

    fun visible(scrollY: Double, zoom: Float): IntRange {
        if (count == 0) return IntRange.EMPTY
        val first = pageAt(scrollY, zoom)
        // The gap under the last page above the fold is not that page.
        val start = if (first < count - 1 &&
            top(first, zoom) + height(first) * zoom <= scrollY) first + 1 else first
        return start..max(start, pageAt(scrollY + viewH - 1, zoom))
    }

    /**
     * The page being read. The reference line slides from the top edge
     * at the start of the file to the bottom edge at its end, so the
     * first and the last page can both become current.
     */
    fun currentPage(scrollY: Double, zoom: Float): Int {
        val most = maxScrollY(zoom)
        if (most <= 0) return 0
        val progress = (scrollY / most).coerceIn(0.0, 1.0)
        return pageAt(scrollY + progress * viewH, zoom)
    }

    fun anchor(scrollY: Double, zoom: Float): Anchor {
        val page = pageAt(max(0.0, scrollY), zoom)
        val h = height(page) * zoom
        return Anchor(page,
            ((max(0.0, scrollY) - top(page, zoom)) / max(h, 1f)).toFloat().coerceIn(0f, 1f))
    }

    fun scrollFor(anchor: Anchor, zoom: Float): Double {
        val page = anchor.page.coerceIn(0, max(count - 1, 0))
        return clampY(top(page, zoom) + anchor.fraction * height(page) * zoom, zoom)
    }
}

/** What to render next, and what may stay in memory. Pure JVM, tested. */
object PdfRenderPlan {
    /** A page drawn this much larger than its bitmap looks soft. */
    const val SOFT = 1.1f
    /** Pages measured in one go, between renders. */
    const val MEASURE_BATCH = 24

    fun needsTile(bitmapW: Int, shownW: Float): Boolean = shownW > bitmapW * SOFT

    /** Pages to have ready: visible ones from the middle of the screen
     *  outwards, then the next one in the direction of travel. */
    fun order(visible: IntRange, current: Int, forward: Boolean, count: Int): List<Int> {
        if (visible.isEmpty()) return emptyList()
        val middle = current.coerceIn(visible.first, visible.last)
        val pages = visible.sortedBy { kotlin.math.abs(it - middle) }
        val ahead = if (forward) visible.last + 1 else visible.first - 1
        return if (ahead in 0 until count) pages + ahead else pages
    }

    /** Pages to drop, farthest first, until [budget] holds. Visible
     *  pages always stay, whatever they weigh. */
    fun evict(bytes: Map<Int, Int>, visible: IntRange, budget: Int): List<Int> {
        var total = bytes.values.sumOf { it.toLong() }
        val out = ArrayList<Int>()
        fun distance(page: Int) =
            if (page < visible.first) visible.first - page else page - visible.last
        for (page in bytes.keys.filter { it !in visible }
            .sortedByDescending { distance(it) }) {
            if (total <= budget) break
            total -= bytes.getValue(page)
            out.add(page)
        }
        return out
    }
}
