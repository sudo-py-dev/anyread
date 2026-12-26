package com.sudopydev.anyread

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout

fun withAlpha(color: Int, alpha: Int): Int =
    Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

/**
 * Floating bar: flat sampled token fill+stroke, identical to
 * circles/menu/search/dialog buttons.
 */
class SurfaceBar(context: Context, private val pal: Palette, radiusDp: Float = 28f) : FrameLayout(context) {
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
}

/** Flat true-black / true-white background. Clean means empty. */
class BackgroundView(context: Context, private val pal: Palette) : View(context) {
    override fun onDraw(canvas: Canvas) { canvas.drawColor(pal.bg) }
}
