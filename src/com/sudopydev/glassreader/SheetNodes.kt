package com.sudopydev.glassreader

import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider

/** Tells TalkBack and others about cells that are drawn, not views. */
class SheetNodes(private val view: View, private val cells: Cells) : AccessibilityNodeProvider() {
    interface Cells {
        val rows: Int
        val columns: Int
        fun shown(): List<Pair<Int, Int>>
        fun label(row: Int, column: Int): String
        fun bounds(row: Int, column: Int, out: RectF): RectF
        fun at(x: Float, y: Float): Pair<Int, Int>?
        fun open(row: Int, column: Int)
        fun reveal(row: Int, column: Int)
        fun canScroll(direction: Int): Boolean
        fun scroll(direction: Int)
    }

    private val manager = view.context.getSystemService(AccessibilityManager::class.java)
    private var focused = NONE
    private var hovered = NONE
    private val area = RectF()

    private fun id(cell: Pair<Int, Int>) = cell.first * cells.columns + cell.second

    override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
        if (id == HOST) return host()
        val row = id / cells.columns; val column = id % cells.columns
        if (id < 0 || row >= cells.rows) return null
        val bounds = Rect().also { cells.bounds(row, column, area).roundOut(it) }
        val onScreen = IntArray(2).also { view.getLocationOnScreen(it) }
        @Suppress("DEPRECATION") // the replacement needs Android 11
        return AccessibilityNodeInfo.obtain(view, id).apply {
            packageName = view.context.packageName
            className = "android.widget.TextView"
            setParent(view)
            contentDescription = cells.label(row, column)
            val seen = bounds.intersect(0, 0, view.width, view.height)
            setBoundsInParent(bounds)
            bounds.offset(onScreen[0], onScreen[1])
            setBoundsInScreen(bounds)
            isVisibleToUser = seen && view.isShown
            isEnabled = true; isClickable = true; isFocusable = true
            isAccessibilityFocused = id == focused
            setCollectionItemInfo(AccessibilityNodeInfo.CollectionItemInfo.obtain(row, 1, column, 1, false))
            addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN)
            addAction(if (id == focused) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
        }
    }

    private fun host(): AccessibilityNodeInfo {
        @Suppress("DEPRECATION")
        val info = AccessibilityNodeInfo.obtain(view)
        view.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.GridView"
        @Suppress("DEPRECATION")
        info.setCollectionInfo(AccessibilityNodeInfo.CollectionInfo.obtain(cells.rows, cells.columns, false))
        for (cell in cells.shown()) info.addChild(view, id(cell))
        info.isScrollable = cells.canScroll(1) || cells.canScroll(-1)
        if (cells.canScroll(1)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (cells.canScroll(-1)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        return info
    }

    override fun performAction(id: Int, action: Int, arguments: Bundle?): Boolean {
        if (id == HOST) {
            val direction = when (action) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1
                else -> return view.performAccessibilityAction(action, arguments)
            }
            if (!cells.canScroll(direction)) return false
            cells.scroll(direction)
            view.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED)
            return true
        }
        val row = id / cells.columns; val column = id % cells.columns
        if (id < 0 || row >= cells.rows) return false
        when (action) {
            AccessibilityNodeInfo.ACTION_CLICK -> cells.open(row, column)
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id -> cells.reveal(row, column)
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                if (id == focused) return false
                if (focused != NONE) send(focused, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                focused = id
                view.invalidate()
                send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            }
            AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                if (id != focused) return false
                focused = NONE
                view.invalidate()
                send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
            }
            else -> return false
        }
        return true
    }

    /** Exploring by touch: the cell under the finger speaks. */
    fun onHover(e: MotionEvent): Boolean {
        if (manager?.isTouchExplorationEnabled != true) return false
        val now = if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) NONE
            else cells.at(e.x, e.y)?.let { id(it) } ?: NONE
        if (now != hovered) {
            val before = hovered
            hovered = now
            if (now != NONE) send(now, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
            if (before != NONE) send(before, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
        }
        return now != NONE
    }

    private fun send(id: Int, type: Int) {
        if (manager?.isEnabled != true) return
        @Suppress("DEPRECATION")
        val event = AccessibilityEvent.obtain(type)
        event.packageName = view.context.packageName
        event.className = "android.widget.TextView"
        event.contentDescription = cells.label(id / cells.columns, id % cells.columns)
        event.setSource(view, id)
        view.parent?.requestSendAccessibilityEvent(view, event)
    }

    private companion object {
        const val HOST = View.NO_ID
        const val NONE = Int.MIN_VALUE
    }
}
