package com.sudopydev.glassreader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import kotlin.math.min

fun withAlpha(color: Int, alpha: Int): Int =
    Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

/**
 * Floating bar: flat sampled token fill+stroke, identical to
 * circles/menu/search/dialog buttons. (The old backdrop-blur capture
 * was dead work — its ImageView was permanently GONE — so the whole
 * capture path is removed; refreshBackdrop is a no-op kept for the
 * scroll listeners that call it.)
 */
class GlassBar(context: Context, private val pal: Palette, radiusDp: Float = 28f) : FrameLayout(context) {
    init {
        background = GradientDrawable().apply {
            cornerRadius = radiusDp * resources.displayMetrics.density
            setColor(pal.surface)
            setStroke((1f * resources.displayMetrics.density).toInt().coerceAtLeast(1),
                pal.searchStroke)
        }
        clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height,
                    radiusDp * resources.displayMetrics.density)
            }
        }
    }

    /** No capsule at all: child (primary pill) is the only surface. */
    fun plain() { background = null }

    fun refreshBackdrop(content: View, force: Boolean = false) {
        // Intentionally empty: flat token fill needs no backdrop capture.
    }
}

/** Flat true-black / true-white background. Clean means empty. */
class BackgroundView(context: Context, private val pal: Palette) : View(context) {
    override fun onDraw(canvas: Canvas) { canvas.drawColor(pal.bg) }
}

/**
 * Material icons: real filled Material path geometry on the 24dp grid,
 * parsed from path data (M/L/H/V/C/S/Q/T/A/Z, absolute + relative).
 * One optical size everywhere; no hand-drawn thin strokes.
 */
object Icons {
    private val paths = mapOf(
        "save" to "M17 3H5c-1.11 0-2 .9-2 2v14c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V7l-4-4zm-5 16c-1.66 0-3-1.34-3-3s1.34-3 3-3 3 1.34 3 3-1.34 3-3 3zm3-10H5V5h10v4z",
        "search" to "M15.5 14h-.79l-.28-.27C15.41 12.59 16 11.11 16 9.5 16 5.91 13.09 3 9.5 3S3 5.91 3 9.5 5.91 16 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z",
        "undo" to "M12.5 8c-2.65 0-5.05.99-6.9 2.6L2 7v9h9l-3.62-3.62c1.39-1.16 3.16-1.88 5.12-1.88 3.54 0 6.55 2.31 7.6 5.5l2.37-.78C21.08 11.03 17.15 8 12.5 8z",
        "redo" to "M18.4 10.6C16.55 8.99 14.15 8 11.5 8c-4.65 0-8.58 3.03-9.96 7.22L3.9 16c1.05-3.19 4.06-5.5 7.6-5.5 1.96 0 3.73.72 5.12 1.88L13 16h9V7l-3.6 3.6z",
        "back" to "M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z",
        "more" to "M12 8c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm0 2c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z",
        "settings" to "M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94L14.4 2.81c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41L9.25 5.35C8.66 5.59 8.12 5.92 7.63 6.29L5.24 5.33c-.23-.09-.47 0-.59.22L2.74 8.85c-.12.22-.07.47.12.61l2.03 1.58c-.05.3-.09.63-.09.96s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 8c-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4-1.79-4-4-4z",
        "edit" to "M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04c.39-.39.39-1.02 0-1.41l-2.34-2.34c-.39-.39-1.02-.39-1.41 0l-1.83 1.83 3.75 3.75 1.83-1.83z",
        "share" to "M18 16.08c-.76 0-1.44.3-1.96.77L8.91 12.7c.05-.23.09-.46.09-.7s-.04-.47-.09-.7l7.05-4.11C16.5 7.69 17.19 8 18 8c1.66 0 3-1.34 3-3s-1.34-3-3-3-3 1.34-3 3c0 .24.04.47.09.7L8.2 9.8C7.68 9.3 7 9 6.24 9c-1.66 0-3 1.34-3 3s1.34 3 3 3c.76 0 1.44-.3 1.96-.77l7.12 4.16c-.05.21-.08.43-.08.65 0 1.61 1.31 2.92 2.92 2.92s2.92-1.31 2.92-2.92-1.31-2.92-2.92-2.92z",
        "check" to "M9 16.17L4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z",
        "close" to "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z",
        "plus" to "M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z",
        "minus" to "M19 13H5v-2h14v2z",
        "up" to "M12 8l-6 6 1.41 1.41L12 10.83l4.59 4.58L18 14z",
        "down" to "M16.59 8.59L12 13.17 7.41 8.59 6 10l6 6 6-6z",
        "chevL" to "M15.41 7.41L14 6l-6 6 6 6 1.41-1.41L10.83 12z",
        "chevR" to "M10 6L8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z",
        "wrap" to "M4 5h16v2H4V5zm0 6h13v2H4v-2zm0 6h7v2H4v-2zm13-3l4 4-4 4v-3H8v-2h9v-3z",
        "text" to "M19 3H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm-9 14H7v-2h3v2zm0-4H7v-2h3v2zm0-4H7V7h3v2zm7 8h-5v-2h5v2zm0-4h-5v-2h5v2zm0-4h-5V7h5v2z",
        "file" to "M14 2H6c-1.1 0-1.99.9-1.99 2L4 20c0 1.1.89 2 1.99 2H18c1.1 0 2-.9 2-2V8l-6-6zm2 16H8v-2h8v2zm0-4H8v-2h8v2zm-3-5V3.5L18.5 9H13z",
        "folder" to "M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z",
        "book" to "M18 2H6c-1.1 0-2 .9-2 2v16c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zM6 4h5v8l-2.5-1.5L6 12V4z",
        "grid" to "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z",
        "slides" to "M21 3H3c-1.1 0-2 .9-2 2v11c0 1.1.9 2 2 2h5v2H8v2h8v-2h-2v-2h5c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm0 13H3V5h18v11z",
        "trash" to "M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z",
        "shield" to "M12 1L3 5v6c0 5.55 3.84 10.74 9 12 5.16-1.26 9-6.45 9-12V5l-9-4z",
        "lock" to "M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zm-6 9c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2zm3.1-9H8.9V6c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2z",
        "eye" to "M12 4.5C7 4.5 2.73 7.61 1 12c1.73 4.39 6 7.5 11 7.5s9.27-3.11 11-7.5c-1.73-4.39-6-7.5-11-7.5zM12 17c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5zm0-8c-1.66 0-3 1.34-3 3s1.34 3 3 3 3-1.34 3-3-1.34-3-3-3z",
        "sun" to "M12 7c-2.76 0-5 2.24-5 5s2.24 5 5 5 5-2.24 5-5-2.24-5-5-5zM2 13h2c.55 0 1-.45 1-1s-.45-1-1-1H2c-.55 0-1 .45-1 1s.45 1 1 1zm18 0h2c.55 0 1-.45 1-1s-.45-1-1-1h-2c-.55 0-1 .45-1 1s.45 1 1 1zM11 2v2c0 .55.45 1 1 1s1-.45 1-1V2c0-.55-.45-1-1-1s-1 .45-1 1zm0 18v2c0 .55.45 1 1 1s1-.45 1-1v-2c0-.55-.45-1-1-1s-1 .45-1 1zM5.99 4.58c-.39-.39-1.03-.39-1.41 0-.39.39-.39 1.03 0 1.41l1.06 1.06c.39.39 1.03.39 1.41 0s.39-1.03 0-1.41L5.99 4.58zm12.37 12.37c-.39-.39-1.03-.39-1.41 0-.39.39-.39 1.03 0 1.41l1.06 1.06c.39.39 1.03.39 1.41 0 .39-.39.39-1.03 0-1.41l-1.06-1.06zm1.06-10.96c.39-.39.39-1.03 0-1.41-.39-.39-1.03-.39-1.41 0l-1.06 1.06c-.39.39-.39 1.03 0 1.41s1.03.39 1.41 0l1.06-1.06zM7.05 16.95c.39-.39 1.03-.39 1.41 0 .39.39.39 1.03 0 1.41l-1.06 1.06c-.39.39-1.03.39-1.41 0s-.39-1.03 0-1.41l1.06-1.06z",
        "code" to "M9.4 16.6L4.8 12l4.6-4.6L8 6l-6 6 6 6 1.4-1.4zm5.2 0l4.6-4.6-4.6-4.6L16 6l6 6-6 6-1.4-1.4z",
        "json" to "M8.5 3.4C7.3 3.4 6.4 4.3 6.4 5.5v2.1c0 .6-.4 1-1 1H5v2.8h.4c.6 0 1 .4 1 1v2.1c0 1.2.9 2.1 2.1 2.1h.9v-2h-.7c-.5 0-.9-.4-.9-.9v-2.2c0-.9-.5-1.7-1.3-2 .8-.3 1.3-1.1 1.3-2V5.3c0-.5.4-.9.9-.9h.7v-2h-.9zm7 0v2h.7c.5 0 .9.4.9.9v2.2c0 .9.5 1.7 1.3 2-.8.3-1.3 1.1-1.3 2v2.2c0 .5-.4.9-.9.9h-.7v2h.9c1.2 0 2.1-.9 2.1-2.1v-2.1c0-.6.4-1 1-1h.4v-2.8h-.4c-.6 0-1-.4-1-1V5.5c0-1.2-.9-2.1-2.1-2.1h-.9z",
        "markdown" to "M22 4H2c-.55 0-1 .45-1 1v14c0 .55.45 1 1 1h20c.55 0 1-.45 1-1V5c0-.55-.45-1-1-1zm-9.5 13.5h-2V11l-1.7 2.2L7 11v6.5H5V7h2l1.8 2.4L10.5 7h2v10.5zm5.5.5l-3.5-3.5h2.5V7h2v7.5H21.5L18 18z",
        "globe" to "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm-1 17.93c-3.95-.49-7-3.85-7-7.93 0-.62.08-1.21.21-1.79L9 15v1c0 1.1.9 2 2 2v1.93zm6.9-2.54c-.26-.81-1-1.39-1.9-1.39h-1v-3c0-.55-.45-1-1-1H8v-2h2c.55 0 1-.45 1-1V7h2c1.1 0 2-.9 2-2v-.41c2.93 1.19 5 4.06 5 7.41 0 2.08-.8 3.97-2.1 5.39z",
        "image" to "M21 19V5c0-1.1-.9-2-2-2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2zM8.5 13.5l2.5 3.01L14.5 12l4.5 6H5l3.5-4.5z",
        "article" to "M19 3H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm-5 14H7v-2h7v2zm3-4H7v-2h10v2zm0-4H7V7h10v2z",
        "table" to "M19 3H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zM11 19H5v-6h6v6zm0-8H5V5h6v6zm8 8h-6v-6h6v6zm0-8h-6V5h6v6z",
        "list" to "M3 13h2v-2H3v2zm0 4h2v-2H3v2zm0-8h2V7H3v2zm4 4h14v-2H7v2zm0 4h14v-2H7v2zM7 7v2h14V7H7z",
        "fit" to "M7 14H5v5h5v-2H7v-3zm-2-4h2V7h3V5H5v5zm12 7h-3v2h5v-5h-2v3zM14 5v2h3v3h2V5h-5z",
        "rotate" to "M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 0 6.84-2.55 7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z",
        "external" to "M9 5v2h6.59L5 17.59 6.41 19 17 8.41V15h2V5H9z",
        "moon" to "M12 3c.46 0 .92.04 1.36.1C12.18 4.02 11.5 5.4 11.5 7c0 3.31 2.69 6 6 6 1.6 0 2.98-.68 3.9-1.86.06.44.1.9.1 1.36 0 5.25-4.25 9.5-9.5 9.5S2.5 17.75 2.5 12.5 6.75 3 12 3z"
    )
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Path>()

    /** Parse every icon path once, off the UI thread at startup. */
    fun prewarm() { for (name in paths.keys) pathFor(name) }

    // Prewarm runs off-UI while first draw may race it: concurrent map
    // + synchronized parse, each path parsed exactly once.
    fun pathFor(name: String): Path {
        cache[name]?.let { return it }
        return synchronized(cache) {
            cache.getOrPut(name) { parse(paths[name] ?: paths["file"]!!) }
        }
    }

    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun draw(canvas: Canvas, name: String, cx: Float, cy: Float, size: Float, color: Int, stroke: Float) {
        val paint = drawPaint.apply { this.color = color }
        val s = size / 24f
        canvas.save()
        canvas.translate(cx - 12f * s, cy - 12f * s)
        canvas.scale(s, s)
        val path = pathFor(name)
        // Material settings gear: outer + center-hole subpaths wind
        // the SAME direction (signed areas -240/-50), so WINDING
        // fills the hole -> blob. EVEN_ODD for gear only; WINDING
        // elsewhere (EVEN_ODD ate overlapping slider subpaths).
        path.fillType = if (name == "settings") Path.FillType.EVEN_ODD
            else Path.FillType.WINDING
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    private fun parse(data: String): Path {
        val path = Path()
        val tokens = Regex("[MLHVCSTQAZmlhvcstqaz]|-?\\d*\\.?\\d+(?:[eE]-?\\d+)?")
            .findAll(data).map { it.value }.toList()
        var i = 0; var cmd = 'M'
        var cx = 0f; var cy = 0f; var sx = 0f; var sy = 0f
        var pcx = 0f; var pcy = 0f; var hasPrevC = false
        fun num(): Float = tokens[i++].toFloat()
        fun isCmd(t: String) = t.length == 1 && t[0].isLetter()
        while (i < tokens.size) {
            if (isCmd(tokens[i])) { cmd = tokens[i][0]; i++ }
            val rel = cmd.isLowerCase()
            when (cmd.uppercaseChar()) {
                'M' -> {
                    var x = num(); var y = num()
                    if (rel) { x += cx; y += cy }
                    path.moveTo(x, y); cx = x; cy = y; sx = x; sy = y
                    cmd = if (rel) 'l' else 'L'; hasPrevC = false
                }
                'L' -> {
                    var x = num(); var y = num()
                    if (rel) { x += cx; y += cy }
                    path.lineTo(x, y); cx = x; cy = y; hasPrevC = false
                }
                'H' -> { var x = num(); if (rel) x += cx; path.lineTo(x, cy); cx = x; hasPrevC = false }
                'V' -> { var y = num(); if (rel) y += cy; path.lineTo(cx, y); cy = y; hasPrevC = false }
                'C' -> {
                    var x1 = num(); var y1 = num(); var x2 = num(); var y2 = num()
                    var x = num(); var y = num()
                    if (rel) { x1 += cx; y1 += cy; x2 += cx; y2 += cy; x += cx; y += cy }
                    path.cubicTo(x1, y1, x2, y2, x, y)
                    pcx = x2; pcy = y2; cx = x; cy = y; hasPrevC = true
                }
                'S' -> {
                    var x2 = num(); var y2 = num(); var x = num(); var y = num()
                    if (rel) { x2 += cx; y2 += cy; x += cx; y += cy }
                    val x1 = if (hasPrevC) 2 * cx - pcx else cx
                    val y1 = if (hasPrevC) 2 * cy - pcy else cy
                    path.cubicTo(x1, y1, x2, y2, x, y)
                    pcx = x2; pcy = y2; cx = x; cy = y; hasPrevC = true
                }
                'Q' -> {
                    var x1 = num(); var y1 = num(); var x = num(); var y = num()
                    if (rel) { x1 += cx; y1 += cy; x += cx; y += cy }
                    path.quadTo(x1, y1, x, y)
                    pcx = x1; pcy = y1; cx = x; cy = y; hasPrevC = true
                }
                'T' -> {
                    var x = num(); var y = num()
                    if (rel) { x += cx; y += cy }
                    val x1 = if (hasPrevC) 2 * cx - pcx else cx
                    val y1 = if (hasPrevC) 2 * cy - pcy else cy
                    path.quadTo(x1, y1, x, y)
                    pcx = x1; pcy = y1; cx = x; cy = y; hasPrevC = true
                }
                'A' -> {
                    val rx = num(); val ry = num(); num() // rotation ignored (icons use 0)
                    val large = num() != 0f; val sweep = num() != 0f
                    var x = num(); var y = num()
                    if (rel) { x += cx; y += cy }
                    // Endpoint-to-center arc approximation via arcTo on bounding oval
                    val oval = RectF(
                        minOf(cx, x) - kotlin.math.abs(rx - kotlin.math.abs(x - cx) / 2f),
                        minOf(cy, y) - kotlin.math.abs(ry - kotlin.math.abs(y - cy) / 2f),
                        maxOf(cx, x) + kotlin.math.abs(rx - kotlin.math.abs(x - cx) / 2f),
                        maxOf(cy, y) + kotlin.math.abs(ry - kotlin.math.abs(y - cy) / 2f))
                    val startAng = Math.toDegrees(kotlin.math.atan2(
                        (cy - oval.centerY()).toDouble(), (cx - oval.centerX()).toDouble())).toFloat()
                    val endAng = Math.toDegrees(kotlin.math.atan2(
                        (y - oval.centerY()).toDouble(), (x - oval.centerX()).toDouble())).toFloat()
                    var sweepAng = endAng - startAng
                    if (sweep && sweepAng < 0) sweepAng += 360f
                    if (!sweep && sweepAng > 0) sweepAng -= 360f
                    if (large && kotlin.math.abs(sweepAng) < 180f)
                        sweepAng += if (sweep) 360f else -360f
                    path.arcTo(oval, startAng, sweepAng, false)
                    cx = x; cy = y; hasPrevC = false
                }
                'Z' -> { path.close(); cx = sx; cy = sy; hasPrevC = false }
                else -> { i++ }
            }
        }
        return path
    }
}

class IconView(context: Context, private val icon: String, private val color: Int) : View(context) {
    init {
        // Directional glyphs mirror in RTL (back/chevrons are flipped
        // by their holders; undo/redo/wrap flip here, everywhere).
        if (Strings.hebrew && icon in setOf("undo", "redo", "wrap", "external")) scaleX = -1f
    }
    override fun onDraw(canvas: Canvas) {
        // Material glyphs carry their own padding on the 24 grid; draw at
        // full box so every icon shares one optical size.
        Icons.draw(canvas, icon, width / 2f, height / 2f,
            min(width, height).toFloat(), color, 0f)
    }
}

/**
 * Press spring for rows/cards/cells (Tokens.Motion): scale down on
 * touch-down, overshoot spring back on release. Does not consume the
 * touch, so clicks and long-presses keep working.
 */
private val pressOvershoot = OvershootInterpolator(Tokens.Motion.pressOvershoot)

fun View.pressSpring() {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate()
                .scaleX(1f - Tokens.Motion.pressScale)
                .scaleY(1f - Tokens.Motion.pressScale)
                .setDuration(Tokens.Motion.pressInMs).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate()
                .scaleX(1f).scaleY(1f)
                .setDuration(Tokens.Motion.pressOutMs)
                .setInterpolator(pressOvershoot)
                .start()
        }
        false
    }
}
