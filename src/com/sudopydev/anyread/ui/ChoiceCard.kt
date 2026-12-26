package com.sudopydev.anyread

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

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
