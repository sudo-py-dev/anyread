package com.sudopydev.glassreader

import kotlin.math.max
import kotlin.math.min

/**
 * PDF viewer geometry (v1.9.0) — pure JVM, unit-tested.
 *
 * Screenshot defects this fixes: a wide landscape table page rendered
 * as a tiny strip (fit-width with no smart start), page not centered
 * (matrix computed once, never on layout), indicator bidi-flipped in
 * Hebrew UI ("5 / 1"), invert defaulted on in dark theme.
 *
 * Coordinate model: page bitmap is pageW x pageH px (rendered size).
 * Display scale s = baseScale(fit mode) * userScale. Content size =
 * page * s. Translation clamps so content covers the viewport when
 * larger, centers when smaller — pan bounds can never lose the page.
 */
object PdfLogic {
    enum class Fit { WIDTH, PAGE, HEIGHT }

    const val MIN_USER_SCALE = 1f
    const val MAX_USER_SCALE = 6f
    const val DOUBLE_TAP_SCALE = 2.5f
    /** Wide page: fit-width height below this fraction of the
     *  viewport is an unreadable strip -> smart start zoom. */
    const val WIDE_STRIP_FRACTION = 0.35f
    /** Smart start aims for this fraction of viewport height. */
    const val WIDE_TARGET_FRACTION = 0.55f
    const val WIDE_MAX_BOOST = 3.5f
    /** Tile (sharp region) render caps: bounded memory at any zoom. */
    const val TILE_MAX_PIXELS = 2_000_000L // 8MB (v1.10.0 memory)
    const val TILE_MAX_DIM = 2_560
    /** Re-render sharp only when zoomed past this (base is ~1.6x). */
    const val TILE_MIN_USER_SCALE = 1.15f

    fun fitFromPref(name: String?): Fit = when (name) {
        "page" -> Fit.PAGE
        "height" -> Fit.HEIGHT
        else -> Fit.WIDTH
    }

    fun fitToPref(fit: Fit): String = when (fit) {
        Fit.WIDTH -> "width"; Fit.PAGE -> "page"; Fit.HEIGHT -> "height"
    }

    /** Invert is opt-in only, never a dark-theme default (v1.9.0). */
    fun invertDefault(pref: Boolean?): Boolean = pref ?: false

    /** Base scale (display px per bitmap px) for a fit mode. */
    fun baseScale(fit: Fit, pageW: Int, pageH: Int,
                  viewW: Int, viewH: Int): Float {
        val pw = max(pageW, 1).toFloat(); val ph = max(pageH, 1).toFloat()
        val vw = max(viewW, 1).toFloat(); val vh = max(viewH, 1).toFloat()
        return when (fit) {
            Fit.WIDTH -> vw / pw
            Fit.HEIGHT -> vh / ph
            Fit.PAGE -> min(vw / pw, vh / ph)
        }
    }

    /** True when fit-width would leave a wide page as a thin strip. */
    fun isWideStrip(pageW: Int, pageH: Int, viewW: Int, viewH: Int): Boolean {
        if (pageW <= pageH) return false
        val fitH = max(viewW, 1).toFloat() * max(pageH, 1) / max(pageW, 1)
        return fitH < WIDE_STRIP_FRACTION * max(viewH, 1)
    }

    /**
     * Initial userScale for a freshly shown page. Normal pages: 1
     * (fit mode rules). Wide strip pages in WIDTH fit: boost so the
     * page fills a readable height and pans horizontally, capped so
     * it never zooms absurdly. PAGE/HEIGHT fit: user chose, no boost.
     */
    fun initialUserScale(fit: Fit, pageW: Int, pageH: Int,
                         viewW: Int, viewH: Int): Float {
        if (fit != Fit.WIDTH) return 1f
        if (!isWideStrip(pageW, pageH, viewW, viewH)) return 1f
        val fitH = max(viewW, 1).toFloat() * max(pageH, 1) / max(pageW, 1)
        val target = WIDE_TARGET_FRACTION * max(viewH, 1)
        return (target / max(fitH, 1f)).coerceIn(1f, WIDE_MAX_BOOST)
    }

    /**
     * Clamp translation: content smaller than viewport centers;
     * larger clamps to edges (no lost page, no void beyond edge).
     * [startAnchored] wide-page start: pin to start edge instead of
     * centering horizontally (reading starts at the start side).
     */
    fun clampTrans(trans: Float, content: Float, view: Float): Float =
        if (content <= view) (view - content) / 2f
        else trans.coerceIn(view - content, 0f)

    fun startTrans(content: Float, view: Float, rtl: Boolean): Float =
        if (content <= view) (view - content) / 2f
        else if (rtl) view - content else 0f

    /** Top-anchor tall content (reading starts at top), center short. */
    fun topTrans(content: Float, view: Float): Float =
        if (content <= view) (view - content) / 2f else 0f

    fun clampUserScale(s: Float): Float =
        s.coerceIn(MIN_USER_SCALE, MAX_USER_SCALE)

    /** Double-tap: at fit -> zoom in at tap; zoomed -> back to fit. */
    fun doubleTapTarget(userScale: Float): Float =
        if (userScale > 1.05f) 1f else DOUBLE_TAP_SCALE

    /**
     * Page indicator, bidi-isolated LTR so Hebrew UI can never flip
     * it to "5 / 1" (user screenshot). U+2066 LRI ... U+2069 PDI.
     */
    fun indicator(pageIndex: Int, pageCount: Int): String =
        "\u2066${pageIndex + 1} / ${max(pageCount, 1)}\u2069"

    /** Swipe decision at fit: -1 prev, +1 next, 0 stay. RTL mirrored. */
    fun swipePage(dx: Float, velocityX: Float, thresholdPx: Float,
                  rtl: Boolean): Int {
        val fling = kotlin.math.abs(velocityX) > 900f &&
            kotlin.math.abs(dx) > thresholdPx * 0.4f
        if (kotlin.math.abs(dx) < thresholdPx && !fling) return 0
        val dir = if (fling && kotlin.math.abs(dx) < thresholdPx)
            velocityX else dx
        val forward = if (rtl) dir > 0 else dir < 0
        return if (forward) 1 else -1
    }

    data class TileRect(val left: Int, val top: Int,
                        val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
    }

    /**
     * Visible region of the page (in PDF points) for sharp tile
     * rendering, plus the render scale (tile px per PDF point) so
     * the tile is screen-sharp but pixel-capped.
     *
     * Display: screenX = transX + bitmapX * displayScale, and
     * bitmapX = pointX * bitmapW / pagePtW. Invert to find the
     * visible point rect, pad by 12% for small pans, clamp to page.
     */
    fun tileRegion(pagePtW: Int, pagePtH: Int, bitmapW: Int, bitmapH: Int,
                   viewW: Int, viewH: Int, displayScale: Float,
                   transX: Float, transY: Float): Pair<TileRect, Float>? {
        if (pagePtW <= 0 || pagePtH <= 0 || bitmapW <= 0 || bitmapH <= 0 ||
            viewW <= 0 || viewH <= 0 || displayScale <= 0f) return null
        val pxPerPtX = bitmapW.toFloat() / pagePtW
        val pxPerPtY = bitmapH.toFloat() / pagePtH
        // Visible bitmap-px window
        val bx0 = -transX / displayScale
        val by0 = -transY / displayScale
        val bx1 = (viewW - transX) / displayScale
        val by1 = (viewH - transY) / displayScale
        // To points, padded
        val padX = (bx1 - bx0) * 0.12f / pxPerPtX
        val padY = (by1 - by0) * 0.12f / pxPerPtY
        val left = max(0, (bx0 / pxPerPtX - padX).toInt())
        val top = max(0, (by0 / pxPerPtY - padY).toInt())
        val right = min(pagePtW, kotlin.math.ceil(bx1 / pxPerPtX + padX).toInt())
        val bottom = min(pagePtH, kotlin.math.ceil(by1 / pxPerPtY + padY).toInt())
        if (right - left < 2 || bottom - top < 2) return null
        // Tile px per point for screen sharpness:
        // screen px per point = displayScale * bitmapPxPerPt.
        var scale = displayScale * pxPerPtX
        val w = (right - left) * scale
        val h = (bottom - top) * scale
        val pixels = w.toDouble() * h
        if (pixels > TILE_MAX_PIXELS) {
            scale = (scale * kotlin.math.sqrt(
                TILE_MAX_PIXELS.toDouble() / pixels)).toFloat()
        }
        val maxDimScale = TILE_MAX_DIM.toFloat() /
            max(right - left, bottom - top)
        if (scale > maxDimScale) scale = maxDimScale
        if (scale <= 0f) return null
        return TileRect(left, top, right, bottom) to scale
    }

    /** Tile bitmap pixel size for a region+scale, at least 1x1. */
    fun tileBitmapSize(rect: TileRect, scale: Float): Pair<Int, Int> =
        max(1, (rect.width * scale).toInt()) to
            max(1, (rect.height * scale).toInt())

    /** True when a tile would actually sharpen vs the base bitmap. */
    fun tileWorthIt(userScale: Float): Boolean =
        userScale > TILE_MIN_USER_SCALE
}
