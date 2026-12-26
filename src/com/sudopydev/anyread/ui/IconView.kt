package com.sudopydev.anyread

import android.content.Context
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.min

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
