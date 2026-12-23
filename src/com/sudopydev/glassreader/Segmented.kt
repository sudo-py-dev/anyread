package com.sudopydev.glassreader

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A few choices in one pill, the chosen one marked by a fill that
 * slides: Plain | Preview, and the sheets of a workbook. Same height,
 * edge and shape as the bar at the bottom.
 */
@SuppressLint("ViewConstructor")
class Segmented(private val act: MainActivity, labels: List<String>, selected: Int,
                private val onPick: (Int) -> Unit) : LinearLayout(act) {
    var selected = selected
        private set
    private val cells = ArrayList<TextView>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = act.pal.selectedFill }
    private val box = RectF()
    private var from = 0f to 0f
    private var progress = 1f
    private var animator: ValueAnimator? = null

    init {
        orientation = HORIZONTAL
        layoutDirection = act.uiLayoutDirection()
        val pad = act.dp(Tokens.Space.xs)
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply {
            cornerRadius = act.dpF(Tokens.Radius.pill); setColor(act.pal.surface)
            setStroke(act.dp(Tokens.Space.hairline), act.pal.searchStroke)
        }
        val heavy = Paint().apply { typeface = act.cachedTypeface(mono = false, bold = true) }
        labels.forEachIndexed { i, label ->
            val cell = act.tv(act.bidi(label), Tokens.Type.bodySmall, act.pal.text2,
                gravity = Gravity.CENTER).apply {
                setPadding(act.dp(Tokens.Space.page), 0, act.dp(Tokens.Space.page), 0)
                minHeight = act.dp(Tokens.Size.touchMin.toFloat())
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                maxWidth = act.dp(Tokens.Size.cellMaxWidth)
                // As wide as it is in bold, so choosing moves nothing.
                heavy.textSize = textSize
                minWidth = (heavy.measureText(text.toString()) + 2 * act.dp(Tokens.Space.page) + 1).toInt()
                    .coerceIn(act.dp(Tokens.Size.sheetTabMinWidth), act.dp(Tokens.Size.cellMaxWidth))
                m3Button(label); tooltipText = null
                background = act.stateLayerBg(Tokens.Radius.segmentedCell)
                a11yRole(A11yRole.RADIO) { i == this@Segmented.selected }
                setOnClickListener { if (i != this@Segmented.selected) { select(i); onPick(i) } }
            }
            cells.add(cell)
            addView(cell, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        paintLabels()
    }

    private fun paintLabels() = cells.forEachIndexed { i, cell ->
        val on = i == selected
        cell.setTextColor(if (on) act.pal.text else act.pal.text2)
        cell.typeface = act.cachedTypeface(mono = false, bold = on)
        cell.isSelected = on
    }

    fun select(index: Int) {
        if (index == selected) return
        from = shown()
        selected = index
        paintLabels()
        reveal(true)
        animator?.cancel()
        if (!act.motionEnabled() || width == 0) { progress = 1f; invalidate(); return }
        progress = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Tokens.Motion.segmentedMs
            interpolator = act.enterInterpolator()
            addUpdateListener { progress = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    /** Left and right of the fill at this moment. */
    private fun shown(): Pair<Float, Float> {
        val to = cells[selected]
        return from.first + (to.left - from.first) * progress to
            from.second + (to.right - from.second) * progress
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed) post { reveal(false) }
    }

    /** With many sheets: scroll the chosen one to the middle. */
    private fun reveal(smooth: Boolean) {
        val strip = parent as? HorizontalScrollView ?: return
        val cell = cells[selected]
        val to = left + (cell.left + cell.right - strip.width) / 2
        if (smooth && act.motionEnabled()) strip.smoothScrollTo(to, 0) else strip.scrollTo(to, 0)
    }

    override fun dispatchDraw(c: Canvas) {
        val (l, r) = shown()
        box.set(l, paddingTop.toFloat(), r, (height - paddingBottom).toFloat())
        c.drawRoundRect(box, box.height() / 2, box.height() / 2, fill)
        super.dispatchDraw(c)
    }
}

/** The control, scrolling sideways when it is wider than the screen. */
fun MainActivity.segmentedStrip(control: Segmented): View = HorizontalScrollView(this).apply {
    isHorizontalScrollBarEnabled = false
    overScrollMode = View.OVER_SCROLL_NEVER
    clipToPadding = false
    setPadding(dp(Tokens.Space.xxxl), 0, dp(Tokens.Space.xxxl), 0)
    layoutDirection = uiLayoutDirection()
    addView(control)
}
