package com.sudopydev.anyread

import android.net.Uri
import android.provider.OpenableColumns
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/** Is the file behind a recent entry certainly gone? Metadata only:
 *  opening it would make a cloud provider download every recent file.
 *  A provider that can't answer is not evidence. IO thread only. */
fun MainActivity.isGone(uri: Uri): Boolean = try {
    if (uri.scheme == "file") !java.io.File(uri.path ?: "").exists()
    else contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),
        null, null, null)?.use { it.count == 0 } ?: true
} catch (e: UnsupportedOperationException) { false }
catch (e: Exception) { true } // no permission, or the document is gone

/** Horizontal swipe on a list row. Tracks the finger on screen (the row
 *  moves with it), takes over from scrolling and long-press only once
 *  clearly sideways, and removes on release, never on a cancel. */
internal fun MainActivity.swipeToRemove(row: View, allowed: () -> Boolean, onRemove: () -> Unit) {
    val slop = ViewConfiguration.get(this).scaledTouchSlop
    var downX = 0f; var downY = 0f; var swiping = false
    fun settle(v: View) {
        v.animate().translationX(0f).alpha(1f)
            .setDuration(Tokens.Motion.swipeReturnMs).start()
    }
    row.setOnTouchListener { v, e ->
        val dx = e.rawX - downX
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX; downY = e.rawY; swiping = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!swiping && allowed() && abs(dx) > 2 * slop &&
                    abs(dx) > 2 * abs(e.rawY - downY)) {
                    swiping = true
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    // Ends the press: no click, no long-press menu.
                    val cancel = MotionEvent.obtain(e)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    v.onTouchEvent(cancel)
                    cancel.recycle()
                }
                if (swiping) {
                    v.translationX = dx
                    v.alpha = 1f - (abs(dx) / dp(Tokens.Motion.swipeFadeDp)).coerceIn(0f, 0.6f)
                }
            }
            MotionEvent.ACTION_UP -> if (swiping) {
                if (abs(dx) > dp(Tokens.Motion.swipeRemoveDp)) onRemove() else settle(v)
            }
            MotionEvent.ACTION_CANCEL -> if (swiping) settle(v)
        }
        swiping
    }
}
