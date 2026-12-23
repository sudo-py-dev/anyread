package com.sudopydev.glassreader

import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Picking several recent files at once. Entering, ticking and leaving
 * change the views already on screen, so the list never jumps.
 */
class HomeSelection(private val act: MainActivity, private val homeBar: View,
                    private val homeAction: View,
                    /** Files in the list now, after any search. */
                    private val listed: () -> List<String>,
                    private val onRemove: (Set<String>) -> Unit) {
    private class Row(val view: View, val mark: PickMark)

    private val picked = LinkedHashSet<String>()
    private val rows = HashMap<String, Row>()
    var isActive = false
        private set

    private val bar = act.makeTopBarCustom("",
        act.iconButton("close", Strings["cancel"]) { leave() }, null).apply {
        visibility = View.GONE
    }
    private val count = (bar.getChildAt(1) as TextView).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val remove = FrameLayout(act).apply {
        background = act.circleBg()
        m3Button(Strings["remove"])
        addView(IconView(act, "trash", act.pal.danger), FrameLayout.LayoutParams(
            act.dp(Tokens.Icon.pill), act.dp(Tokens.Icon.pill), Gravity.CENTER))
        pressSpring()
        setOnClickListener { onRemove(picked.toSet()) }
        visibility = View.GONE
    }

    /** Both bars in one place; one of them shows. */
    val top = FrameLayout(act).apply {
        addView(homeBar, matchParent()); addView(bar, matchParent())
    }

    /** Takes the place of the home button while picking. */
    val action: View get() = remove

    /** "Select", then "Select all" or "Select none", above the list. */
    val button = act.tv(Strings["select"], Tokens.Type.small, act.pal.text2,
        gravity = Gravity.CENTER).apply {
        setPadding(act.dp(Tokens.Space.lg), act.dp(Tokens.Space.md),
            act.dp(Tokens.Space.lg), act.dp(Tokens.Space.md))
        minimumHeight = act.dp(Tokens.Size.touchMin.toFloat())
        background = act.stateLayerBg(Tokens.Radius.chip)
        m3Button(Strings["select"]); tooltipText = null
        setOnClickListener {
            when {
                !isActive -> enter(null)
                allPicked() -> { picked.clear(); refresh() }
                else -> { picked.addAll(listed()); refresh() }
            }
        }
    }

    /** Adds the tick to a list row. Call for every row built. */
    fun attach(uri: String, view: LinearLayout) {
        val mark = PickMark(act)
        view.addView(mark, LinearLayout.LayoutParams(act.dp(Tokens.Icon.pill),
            act.dp(Tokens.Icon.pill)).apply { marginStart = act.dp(Tokens.Space.xl) })
        rows[uri] = Row(view, mark)
        show(uri, rows.getValue(uri))
    }

    /** The rows are about to be built again. */
    fun forgetRows() = rows.clear()

    fun enter(first: String?) {
        if (isActive) return
        isActive = true
        act.hideKeyboard()
        first?.let { picked.add(it) }
        act.onBackAction = { leave(); true }
        switchBars()
    }

    fun leave() {
        if (!isActive) return
        isActive = false
        picked.clear()
        act.onBackAction = null
        switchBars()
    }

    fun toggle(uri: String) {
        if (!picked.remove(uri)) picked.add(uri)
        refresh()
    }

    /** The search changed what "all" means. */
    fun refresh() {
        for ((uri, row) in rows) show(uri, row)
        count.text = Strings["selectedCount"].format(picked.size)
        remove.isEnabled = picked.isNotEmpty()
        remove.alpha = if (picked.isEmpty()) Tokens.Alpha.disabled else 1f
        val label = Strings[when {
            !isActive -> "select"
            allPicked() -> "selectNone"
            else -> "selectAll"
        }]
        button.text = label
        button.contentDescription = label
    }

    private fun allPicked() = listed().let { it.isNotEmpty() && picked.containsAll(it) }

    private fun show(uri: String, row: Row) {
        row.mark.visibility = if (isActive) View.VISIBLE else View.GONE
        row.mark.on = uri in picked
        if (isActive) row.view.a11yRole(A11yRole.CHECKBOX) { uri in picked }
        else row.view.a11yRole(A11yRole.BUTTON)
    }

    private fun switchBars() {
        refresh()
        for ((view, shown) in listOf(homeBar to !isActive, bar to isActive)) {
            view.visibility = if (shown) View.VISIBLE else View.GONE
            if (shown) act.fadeIn(view)
        }
        homeAction.visibility = if (isActive) View.GONE else View.VISIBLE
        remove.visibility = if (isActive) View.VISIBLE else View.GONE
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
}

/** Empty ring, or a filled circle with a check. */
private class PickMark(private val act: MainActivity) : View(act) {
    var on = false
        set(value) { if (field != value) { field = value; invalidate() } }

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = act.pal.text2
        strokeWidth = act.dpF(Tokens.Space.xxs)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = act.pal.accent }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f; val y = height / 2f
        val radius = minOf(x, y) - ring.strokeWidth
        if (on) {
            canvas.drawCircle(x, y, radius + ring.strokeWidth / 2, fill)
            Icons.draw(canvas, "check", x, y, radius * CHECK_SIZE, act.pal.onAccent, 0f)
        } else canvas.drawCircle(x, y, radius, ring)
    }

    private companion object { const val CHECK_SIZE = 1.5f }
}
