package com.sudopydev.anyread

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ClickableSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.View

/** Confirm-then-browser for external links; never opens silently. */
fun MainActivity.confirmOpenLink(url: String) {
    val scheme = Uri.parse(url).scheme?.lowercase()
    if (scheme != "http" && scheme != "https" && scheme != "mailto" && scheme != "tel") {
        toast(Strings["linkBlocked"]); return
    }
    showDialog(Strings["openLink"], url + "\n\n" + Strings["openLinkBody"],
        Strings["openNow"], {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { toast(Strings["linkBlocked"]) }
        })
}

internal fun MainActivity.runsText(runs: List<Markdown.Run>): CharSequence {
    val sb = SpannableStringBuilder()
    for (run in runs) {
        val start = sb.length
        // Code/URLs stay LTR inside Hebrew text (LRI..PDI isolate);
        // Hebrew inside code keeps its own order within the isolate.
        if (run.code || run.link != null)
            sb.append("\u2066").append(run.text).append("\u2069")
        else sb.append(run.text)
        val style = when {
            run.bold && run.italic -> Typeface.BOLD_ITALIC
            run.bold -> Typeface.BOLD
            run.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        if (style != Typeface.NORMAL)
            sb.setSpan(StyleSpan(style), start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (run.strike)
            sb.setSpan(StrikethroughSpan(), start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (run.code)
            sb.setSpan(android.text.style.ForegroundColorSpan(pal.codeString),
                start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (run.link != null) {
            val url = run.link
            sb.setSpan(object : ClickableSpan() {
                override fun onClick(w: View) { this@runsText.confirmOpenLink(url) }
                override fun updateDrawState(ds: android.text.TextPaint) {
                    ds.color = pal.codeKey; ds.isUnderlineText = true
                }
            }, start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(UnderlineSpan(), start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    return sb
}
