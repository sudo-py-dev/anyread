package com.sudopydev.anyread

import android.widget.EditText
import android.widget.ScrollView
import kotlin.math.abs

/** Keeps the reader at the same fraction when switching between text and preview. */
internal class PreviewPosition(private val act: MainActivity, private val edit: EditText) {
    private var arrivedAt = -1

    fun reset() { arrivedAt = -1 }

    fun arrive(scroll: ScrollView?, truncated: Boolean, active: () -> Boolean) {
        if (scroll == null || arrivedAt >= 0 || truncated) return
        arrivedAt = 0
        val part = part(edit.scrollY, textRange())
        scroll.post {
            if (!active()) return@post
            scroll.scrollTo(0, (part * previewRange(scroll)).toInt())
            arrivedAt = scroll.scrollY
        }
    }

    fun followToPlain(scroll: ScrollView?) {
        if (scroll == null || arrivedAt < 0 || stationary(scroll)) return
        val part = part(scroll.scrollY, previewRange(scroll))
        edit.post { edit.scrollTo(0, (part * maxOf(0, textRange())).toInt()) }
    }

    fun renderAtSamePlace(scroll: ScrollView, render: () -> Unit) {
        val part = if (arrivedAt >= 0) part(scroll.scrollY, previewRange(scroll)) else 0f
        render()
        if (part > 0f) scroll.post {
            val still = stationary(scroll)
            scroll.scrollTo(0, (part * previewRange(scroll)).toInt())
            if (still) arrivedAt = scroll.scrollY
        }
    }

    private fun stationary(scroll: ScrollView) =
        abs(scroll.scrollY - arrivedAt) < act.dp(Tokens.Space.section)

    private fun part(at: Int, range: Int): Float =
        if (range <= 0) 0f else (at.toFloat() / range).coerceIn(0f, 1f)

    private fun textRange(): Int =
        (edit.layout?.height ?: 0) - (edit.height - edit.totalPaddingTop - edit.totalPaddingBottom)

    private fun previewRange(scroll: ScrollView): Int = with(scroll) {
        maxOf(0, (getChildAt(0)?.height ?: 0) - height + paddingTop + paddingBottom)
    }
}
