package com.sudopydev.anyread

import android.view.GestureDetector
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.SoundEffectConstants
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs
import kotlin.math.roundToInt

/** Touch, mouse, keyboard, and accessibility actions on PDF pages. */
internal class PdfPageInput(private val act: MainActivity, private val host: PdfPagesView,
                            private val layout: PdfLayout, private val motion: PdfPageMotion) {
    private val queue get() = host.queue
    private val page get() = host.page
    private val x get() = host.x
    private val y get() = host.y
    private val zoom get() = host.zoom
    private val width get() = host.width
    private val height get() = host.height
    private fun moveTo(x: Double, y: Double) = host.moveTo(x, y)

    private var pinched = false
    private var straight: Boolean? = null

    private val scaling = ScaleGestureDetector(act,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                pinched = true
                return true
            }
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                motion.zoomTo(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
                return true
            }
        })

    private val gestures = GestureDetector(act,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                pinched = false; straight = null
                motion.stop()
                return true
            }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent,
                                  dx: Float, dy: Float): Boolean {
                // A mostly vertical drag on a zoomed page keeps its column.
                val column = straight ?: (abs(dy) > abs(dx) * STRAIGHT).also { straight = it }
                val lockX = column && e2.pointerCount == 1
                moveTo(x + if (lockX) 0f else dx, y + dy)
                host.showThumb()
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent,
                                 vx: Float, vy: Float): Boolean {
                // Fingers leave a pinch unevenly; that is not a fling.
                if (pinched || !act.motionEnabled()) return true
                motion.fling(if (straight == true) 0 else -vx.roundToInt(), -vy.roundToInt())
                return true
            }
            override fun onDoubleTapEvent(e: MotionEvent): Boolean {
                // On release: a double tap that drags is a one-finger zoom.
                if (e.actionMasked == MotionEvent.ACTION_UP && !pinched)
                    motion.animateZoom(PdfLogic.doubleTapTarget(zoom), e.x, e.y)
                return true
            }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val p = layout.pageAt(y + e.y, zoom)
                if (queue.hasFailed(p)) { queue.retry(p); host.refresh() }
                else motion.linkAt(p, e.x, e.y)?.let { host.playSoundEffect(SoundEffectConstants.CLICK); host.onLink(it) }
                return true
            }
        })

    fun touch(event: MotionEvent): Boolean {
        scaling.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val line = height * LINE_STEP
        if (code == KeyEvent.KEYCODE_F && event.isCtrlPressed) { host.onFind(); return true }
        when (code) {
            KeyEvent.KEYCODE_PAGE_DOWN -> motion.screenful(1)
            KeyEvent.KEYCODE_PAGE_UP -> motion.screenful(-1)
            KeyEvent.KEYCODE_SPACE -> motion.screenful(if (event.isShiftPressed) -1 else 1)
            KeyEvent.KEYCODE_MOVE_HOME -> motion.showPage(0)
            KeyEvent.KEYCODE_MOVE_END -> motion.glideTo(layout.maxScrollY(zoom))
            KeyEvent.KEYCODE_DPAD_DOWN ->
                if (canMove(1)) motion.glideTo(y + line) else return false
            KeyEvent.KEYCODE_DPAD_UP ->
                if (canMove(-1)) motion.glideTo(y - line) else return false
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_ZOOM_IN ->
                motion.animateZoom(zoom * KEY_ZOOM, width / 2f, height / 2f)
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_ZOOM_OUT ->
                motion.animateZoom(PdfLogic.clampUserScale(zoom / KEY_ZOOM), width / 2f, height / 2f)
            else -> return false
        }
        host.showThumb()
        return true
    }

    fun canMove(direction: Int) =
        if (direction > 0) y < layout.maxScrollY(zoom) - 1 else y > 1

    fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_SCROLL ||
            !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER))
            return false
        motion.stop()
        val wheel = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        if (event.metaState and KeyEvent.META_CTRL_ON != 0)
            motion.zoomTo(zoom * (1 + wheel * WHEEL_ZOOM), event.x, event.y)
        else moveTo(x + event.getAxisValue(MotionEvent.AXIS_HSCROLL) * height * LINE_STEP,
            y - wheel * height * LINE_STEP)
        host.showThumb()
        return true
    }

    fun describeAccessibility(info: AccessibilityNodeInfo) {
        info.className = "android.widget.ScrollView"
        info.isScrollable = canMove(1) || canMove(-1)
        if (canMove(1)) info.addAction(
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (canMove(-1)) info.addAction(
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        // Links are drawn, not views: offer them as actions of the page.
        queue.links(page).take(MAX_LINK_ACTIONS).forEachIndexed { i, link ->
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(LINK_ACTION + i,
                link.url?.let { Strings["openLinkTo"].format(it.take(MAX_LINK_CHARS)) }
                    ?: Strings["linkToPage"].format(link.page + 1)))
        }
    }

    fun accessibilityAction(action: Int): Boolean? {
        if (action in LINK_ACTION until LINK_ACTION + MAX_LINK_ACTIONS) {
            host.onLink(queue.links(page).getOrNull(action - LINK_ACTION) ?: return false)
            return true
        }
        val direction = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1
            else -> return null
        }
        if (!canMove(direction)) return false
        motion.screenful(direction)
        return true
    }

    private companion object {
        const val LINE_STEP = 0.12f
        const val KEY_ZOOM = 1.25f
        const val WHEEL_ZOOM = 0.1f
        const val STRAIGHT = 2.5f
        const val LINK_ACTION = 1 shl 28 // own action ids start above the platform's
        const val MAX_LINK_ACTIONS = 12
        const val MAX_LINK_CHARS = 60
    }
}
