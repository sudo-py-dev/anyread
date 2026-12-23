package com.sudopydev.glassreader

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Page column every settings-style screen starts from. */
fun MainActivity.pageColumn(topPadDp: Float): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(pageMargin(), dp(topPadDp), pageMargin(), dp(Tokens.Space.section))
}

/** Grey grouped card. [clip] rounds the rows' press state too. */
fun MainActivity.groupCard(radiusDp: Float = Tokens.Radius.card,
                           clip: Boolean = false): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dpF(radiusDp); setColor(pal.surface)
        }
        clipToOutline = clip // the background shape is the outline
    }

/** Settings-style page without a bottom bar. */
fun MainActivity.showPage(screen: String, col: View, top: View) {
    setScreen(screen, scrollable(readingColumn(col),
        bottomPad = dp(Tokens.Space.xxxl)), top, null)
    stateProvider = { android.os.Bundle().apply { putString("screen", screen) } }
}

private fun wide() = LinearLayout.LayoutParams(
    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

private fun fill() = LinearLayout.LayoutParams(
    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

/** Builder for grouped rows (reference settings): section label
 *  outside, rows with hairlines inside one card. */
class GroupedList(private val act: MainActivity, val col: LinearLayout) {
    private val pal = act.pal
    private var card: LinearLayout = col

    fun sectionLabel(title: String) {
        col.addView(act.tv(title.uppercase(), Tokens.Type.small, pal.text2, bold = true).apply {
            setPadding(act.dp(Tokens.Space.xs), act.dp(Tokens.Space.section),
                act.dp(Tokens.Space.xs), act.dp(Tokens.Space.md))
            letterSpacing = 0.08f
            contentDescription = title // not the spelled-out capitals
            a11yHeading()
        })
    }

    fun startCard() {
        card = act.groupCard().apply {
            setPadding(act.dp(Tokens.Space.xxl), act.dp(Tokens.Space.sm),
                act.dp(Tokens.Space.xxl), act.dp(Tokens.Space.sm))
        }
        col.addView(card, wide())
    }

    fun add(view: View) = card.addView(view, wide())

    fun hairline() = card.addView(View(act).apply { setBackgroundColor(pal.divider) },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            act.dp(Tokens.Space.hairline)))

    private fun row(description: String, padDp: Float, onClick: () -> Unit): LinearLayout =
        LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(act.dp(Tokens.Space.sm), act.dp(padDp),
                act.dp(Tokens.Space.xxs), act.dp(padDp))
            minimumHeight = act.dp(Tokens.Size.touchMin.toFloat())
            foreground = act.stateLayerBg(Tokens.Radius.chip)
            m3Button(description); tooltipText = null
            setOnClickListener { onClick() }
            pressSpring()
        }

    private fun endGlyph(row: LinearLayout, external: Boolean = false) =
        row.addView(IconView(act, when {
            external -> "external"
            Strings.hebrew -> "chevL"
            else -> "chevR"
        }, pal.glyphDim), LinearLayout.LayoutParams(
            act.dp(Tokens.Space.page), act.dp(Tokens.Space.page)))

    /** Label at start, current value in grey and a chevron at the end. */
    fun navRow(label: String, value: String, onClick: () -> Unit) {
        val row = row("$label, $value", Tokens.Space.huge, onClick)
        row.addView(act.tv(label, Tokens.Type.labelPlus, pal.text), fill())
        row.addView(act.tv(act.bidi(value), Tokens.Type.label, pal.text2).apply { maxLines = 1 })
        row.addView(act.space(act.dp(Tokens.Space.md), 1))
        endGlyph(row)
        add(row)
    }

    /** Icon, label and a status line under it. */
    fun statusRow(icon: String, label: String, status: String, onClick: () -> Unit) {
        val row = row("$label: $status", Tokens.Space.xl, onClick)
        row.addView(IconView(act, icon, pal.text2), LinearLayout.LayoutParams(
            act.dp(Tokens.Space.page), act.dp(Tokens.Space.page)))
        row.addView(act.space(act.dp(Tokens.Space.xl), 1))
        val texts = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(act.tv(label, Tokens.Type.labelPlus, pal.text))
        texts.addView(act.tv(status, Tokens.Type.small, pal.text2).apply {
            setPadding(0, act.dp(Tokens.Space.micro), 0, 0); maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(texts, fill())
        endGlyph(row)
        add(row)
    }

    /** Support row: external arrow or chevron at the end. */
    fun supportRow(label: String, external: Boolean, onClick: () -> Unit) {
        val row = row(label, Tokens.Space.huge, onClick)
        row.addView(act.tv(label, Tokens.Type.labelPlus, pal.text), fill())
        endGlyph(row, external)
        add(row)
    }

    /** Switch row. Flips in place: the page is not rebuilt, so scroll
     *  position and screen-reader focus stay where they are. */
    fun toggleRow(label: String, initial: Boolean, onToggle: (Boolean) -> Unit) {
        var value = initial
        val trackBg = GradientDrawable().apply { cornerRadius = act.dpF(Tokens.Radius.toggle) }
        val knobBg = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        val knob = View(act).apply { background = knobBg }
        val track = FrameLayout(act).apply { background = trackBg }
        val size = act.dp(Tokens.Space.section)
        val inset = act.dp(Tokens.Space.micro)
        track.addView(knob, FrameLayout.LayoutParams(size, size,
            Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = inset })
        val travel = (act.dp(Tokens.Size.toggleWidth) - size - 2 * inset).toFloat() *
            if (Strings.hebrew) -1f else 1f
        lateinit var row: LinearLayout
        fun apply(animate: Boolean) {
            trackBg.setColor(if (value) pal.toggleOnTrack else pal.toggleOffTrack)
            knobBg.setColor(if (value) pal.toggleOnKnob else pal.toggleOffKnob)
            val x = if (value) travel else 0f
            if (animate && act.motionEnabled()) knob.animate().translationX(x)
                .setDuration(Tokens.Motion.swipeReturnMs)
                .setInterpolator(act.enterInterpolator()).start()
            else knob.translationX = x
            row.contentDescription = label
            if (android.os.Build.VERSION.SDK_INT >= 30)
                row.stateDescription = Strings[if (value) "on" else "off"]
        }
        row = row(label, Tokens.Space.xxxl) {
            value = !value
            onToggle(value)
            apply(animate = true)
        }
        row.a11yRole(A11yRole.SWITCH) { value }
        row.addView(act.tv(label, Tokens.Type.labelPlus, pal.text), fill())
        row.addView(track, LinearLayout.LayoutParams(
            act.dp(Tokens.Size.toggleWidth), act.dp(Tokens.Size.toggleHeight)))
        apply(animate = false)
        add(row)
    }
}

/** Single-choice list (language, encoding): tall rows in one card, a
 *  checkmark at the end of the chosen one, moved in place on a pick. */
fun MainActivity.choiceCard(options: List<Pair<String, String>>, selected: String,
                            onPick: (String) -> Unit): LinearLayout {
    var current = selected
    val card = groupCard(Tokens.Radius.sheet, clip = true)
    val marks = HashMap<String, View>()
    options.forEachIndexed { index, (value, label) ->
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.page), dp(Tokens.Space.page), dp(Tokens.Space.page), dp(Tokens.Space.page))
            minimumHeight = dp(Tokens.Size.languageRowMin)
            foreground = stateLayerBg(Tokens.Space.hairline)
            m3Button(label); tooltipText = null
            a11yRole(A11yRole.RADIO) { current == value }
        }
        row.addView(tv(bidi(label), Tokens.Type.titlePlus, pal.text), fill())
        val mark = IconView(this, "check", pal.text).apply {
            visibility = if (value == current) View.VISIBLE else View.INVISIBLE
        }
        marks[value] = mark
        row.addView(mark, LinearLayout.LayoutParams(dp(Tokens.Icon.top), dp(Tokens.Icon.top)))
        row.setOnClickListener {
            if (value != current) {
                marks[current]?.visibility = View.INVISIBLE
                current = value
                mark.visibility = View.VISIBLE
                onPick(value)
            }
        }
        row.pressSpring()
        card.addView(row, wide())
        if (index < options.size - 1) {
            card.addView(View(this).apply { setBackgroundColor(pal.divider) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(Tokens.Space.hairline)).apply { marginStart = dp(Tokens.Space.page) })
        }
    }
    return card
}
