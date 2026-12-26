package com.sudopydev.anyread

import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.SoundEffectConstants
import kotlin.math.abs

/** Turns touch, mouse, and keyboard input into sheet actions. */
internal class SheetInput(private val act: MainActivity, private val host: SheetView,
                          private val layout: SheetLayout, private val geometry: SheetGeometry,
                          private val motion: SheetMotion) {
    private val rtl get() = geometry.rtl
    private val x get() = geometry.x
    private val y get() = geometry.y
    private val zoom get() = geometry.zoom

    private var pinched = false
    /** A mostly straight drag stays on its row or column. */
    private var straight: Boolean? = null
    private var down = false

    private val scaling = ScaleGestureDetector(act,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { pinched = true; return true }
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                motion.zoomTo(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
                return true
            }
        }).apply { isQuickScaleEnabled = false }

    private val gestures = GestureDetector(act,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                pinched = false; straight = null
                motion.stop()
                return true
            }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (straight == null) {
                    down = abs(dy) > abs(dx)
                    straight = maxOf(abs(dx), abs(dy)) > STRAIGHT * minOf(abs(dx), abs(dy))
                }
                val lock = straight == true && e2.pointerCount == 1
                motion.moveTo(x + if (lock && down) 0f else if (rtl) -dx else dx,
                    y + if (lock && !down) 0f else dy)
                if (!lock || down) host.showThumb()
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                // Fingers leave a pinch unevenly; that is not a fling.
                if (pinched || !act.motionEnabled()) return true
                val across = if (straight == true && down) 0f else if (rtl) vx else -vx
                val along = if (straight == true && !down) 0f else -vy
                motion.fling(across, along)
                return true
            }
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val cell = geometry.cellAt(e.x, e.y)
                if (cell != null && host.value(cell.first, cell.second).isNotBlank()) {
                    host.playSoundEffect(SoundEffectConstants.CLICK)
                    host.open(cell)
                } else host.select(cell)
                return true
            }
        })

    fun touch(event: MotionEvent): Boolean {
        scaling.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_SCROLL) return false
        val step = act.dpF(Tokens.Size.touchMin.toFloat())
        val up = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
        val aside = e.getAxisValue(MotionEvent.AXIS_HSCROLL) * if (rtl) -1 else 1
        motion.stop()
        when {
            e.metaState and KeyEvent.META_CTRL_ON != 0 -> motion.zoomTo(zoom * (1 + up * WHEEL_ZOOM), e.x, e.y)
            e.metaState and KeyEvent.META_SHIFT_ON != 0 -> motion.moveTo(x - up * step, y)
            else -> motion.moveTo(x + aside * step, y - up * step)
        }
        return true
    }

    fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val at = host.selected
        val aside = if (rtl) -1 else 1
        val page = maxOf(1, geometry.shownRows().count() - 2)
        fun go(row: Int, column: Int): Boolean {
            val to = if (at == null) geometry.shownRows().first to geometry.shownColumns().first
                else row.coerceIn(0, layout.rows - 1) to column.coerceIn(0, layout.columns - 1)
            // At the edge the key moves on to the next control.
            if (to == at) return false
            host.show(to.first, to.second)
            return true
        }
        val row = at?.first ?: 0; val column = at?.second ?: 0
        val m = if (at == null) null else layout.merge(row, column)
        val done = when (code) {
            KeyEvent.KEYCODE_DPAD_DOWN -> go((m?.bottom ?: row) + 1, column)
            KeyEvent.KEYCODE_DPAD_UP -> go(row - 1, column)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT -> {
                val step = if (code == KeyEvent.KEYCODE_DPAD_RIGHT) aside else -aside
                go(row, (if (step > 0) m?.right ?: column else column) + step)
            }
            KeyEvent.KEYCODE_PAGE_DOWN -> { go(row + page, column); true }
            KeyEvent.KEYCODE_PAGE_UP -> { go(row - page, column); true }
            KeyEvent.KEYCODE_MOVE_HOME -> { go(if (event.isCtrlPressed) 0 else row, 0); true }
            KeyEvent.KEYCODE_MOVE_END -> {
                go(if (event.isCtrlPressed) layout.rows - 1 else row, layout.columns - 1); true
            }
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> {
                if (at == null || host.value(row, column).isBlank()) false
                else { host.open(at); true }
            }
            else -> false
        }
        return done
    }

    private companion object {
        const val STRAIGHT = 1.8f
        const val WHEEL_ZOOM = 0.1f
    }
}
