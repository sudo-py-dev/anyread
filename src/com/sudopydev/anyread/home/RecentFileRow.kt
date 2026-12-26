package com.sudopydev.anyread

import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import java.text.DateFormat
import java.util.Date

internal fun MainActivity.recentFileRow(recent: Recent, index: Int, total: Int,
                                        dateFormat: DateFormat, selection: HomeSelection,
                                        staleUris: Set<String>, removeRows: (Set<String>) -> Unit): View {
    val kind = try { Detect.Kind.valueOf(recent.kind) } catch (e: Exception) { Detect.Kind.TEXT }
    val meta = kind.label + "  ·  " + dateFormat.format(Date(recent.time)) +
        if (!kind.editable) "  ·  " + Strings["readOnly"] else ""
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(Tokens.Space.xxl), dp(Tokens.Space.xl), dp(Tokens.Space.xxl), dp(Tokens.Space.xl))
        minimumHeight = dp(Tokens.Size.touchMin.toFloat())
        background = stateLayerBg(Tokens.Space.hairline)
        // Type, date and read-only state are part of what is read.
        m3Button(recent.name + ", " + meta +
            if (recent.uri in staleUris) ", " + Strings["missing"] else "")
        tooltipText = null
        if (recent.uri in staleUris) alpha = Tokens.Alpha.disabled + 0.18f
    }
    // The ONE icon: bare glyph, no square tile behind it.
    row.addView(IconView(this, kindIcon(kind), pal.text2),
        LinearLayout.LayoutParams(dp(Tokens.Icon.fileRow), dp(Tokens.Icon.fileRow)))
    row.addView(space(dp(Tokens.Space.xxl), 1))
    val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    texts.addView(tv(bidi(recent.name), Tokens.Type.label, pal.text).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE
    })
    texts.addView(tv(meta, Tokens.Type.small, pal.text2).apply {
        setPadding(0, dp(Tokens.Space.micro), 0, 0); maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    })
    row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    row.setOnClickListener {
        if (selection.isActive) selection.toggle(recent.uri)
        else if (recent.uri in staleUris) {
            showDialog(Strings["unsupported"], Strings["fileGone"],
                Strings["remove"], { removeRows(setOf(recent.uri)) },
                danger = true)
        } else openUri(Uri.parse(recent.uri))
    }
    row.setOnLongClickListener {
        if (selection.isActive) selection.toggle(recent.uri)
        else selection.enter(recent.uri)
        true
    }
    selection.attach(recent.uri, row)
    swipeToRemove(row, { !selection.isActive }) { removeRows(setOf(recent.uri)) }
    val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    holder.addView(row, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    if (index < total - 1) {
        holder.addView(View(this).apply { setBackgroundColor(pal.divider) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Tokens.Space.hairline)).apply {
                marginStart = dp(Tokens.Size.rowIndent); marginEnd = dp(Tokens.Space.xxl)
            })
    }
    return holder
}
