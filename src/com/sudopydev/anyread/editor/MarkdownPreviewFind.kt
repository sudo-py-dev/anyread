package com.sudopydev.anyread

import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.BackgroundColorSpan
import android.view.View
import android.widget.ScrollView
import android.widget.TextView

internal class MarkdownPreviewFind(private val act: MainActivity, private val scroll: ScrollView,
                                   private val textViews: List<TextView>) {
    private var hitViews: List<TextView> = emptyList()
    private var hitIndex = -1

    fun reset() { hitViews = emptyList(); hitIndex = -1 }

    /** Highlight + jump; returns total match count. */
    fun search(query: String, jumpNext: Boolean = false): Int {
        for (v in textViews) {
            val s = v.text
            if (s is Spannable) s.getSpans(0, s.length, BackgroundColorSpan::class.java)
                .forEach { s.removeSpan(it) }
        }
        if (query.isEmpty()) { hitViews = emptyList(); hitIndex = -1; return 0 }
        var total = 0
        val hits = ArrayList<TextView>()
        for (v in textViews) {
            if (total >= LoadPolicy.FIND_MAX_MATCHES) break
            val original = v.text
            val hay = original.toString()
            val spannable = if (original is Spannable) original
            else SpannableStringBuilder(original).also { v.text = it }
            val before = total
            var from = 0
            while (total < LoadPolicy.FIND_MAX_MATCHES) {
                val idx = hay.indexOf(query, from, ignoreCase = true)
                if (idx < 0) break
                spannable.setSpan(BackgroundColorSpan(withAlpha(act.pal.selection, 170)),
                    idx, idx + query.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                total++
                from = idx + maxOf(query.length, 1)
            }
            if (total > before) hits.add(v)
        }
        hitViews = hits
        if (hits.isEmpty()) { hitIndex = -1; return 0 }
        hitIndex = if (jumpNext) (hitIndex + 1) % hits.size else 0
        scrollToViewPublic(scroll, hits[hitIndex])
        return total
    }

    fun nextHit() {
        if (hitViews.isEmpty()) return
        hitIndex = (hitIndex + 1) % hitViews.size
        scrollToViewPublic(scroll, hitViews[hitIndex])
    }

    fun prevHit() {
        if (hitViews.isEmpty()) return
        hitIndex = if (hitIndex <= 0) hitViews.size - 1 else hitIndex - 1
        scrollToViewPublic(scroll, hitViews[hitIndex])
    }
}

/** How far down this view starts inside [ancestor]. */
fun View.topInside(ancestor: View): Int =
    generateSequence(this) { it.parent as? View }
        .takeWhile { it !== ancestor }.sumOf { it.top }

fun scrollToViewPublic(scroll: ScrollView, target: View) {
    scroll.post {
        val y = target.topInside(scroll)
        scroll.smoothScrollTo(0, maxOf(0, y - 160))
    }
}
