package com.sudopydev.glassreader

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.ByteArrayInputStream

/**
 * Quiet segmented Plain | Preview/View toggle, reference-clean.
 * The selected pill SLIDES between cells (Tokens.Motion.segmentedMs,
 * standard easing) when [animateFrom] is the previous selection;
 * first show places it directly. Equal-width cells, indicator behind
 * the labels, RTL-safe (positions read from laid-out cell bounds).
 */
fun MainActivity.segmentedToggle(
    labels: List<String>, selected: Int, animateFrom: Int? = null,
    onPick: (Int) -> Unit
): FrameLayout {
    val host = FrameLayout(this).apply {
        // Physical: indicator uses target.left + translationX; an RTL
        // host would pin it to the right edge (same trap as menus).
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.segmented); setColor(pal.surface)
        }
        elevation = dpF(Tokens.Elevation.segmented)
    }
    val indicator = View(this).apply {
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.segmentedCell); setColor(pal.selectedFill)
        }
    }
    host.addView(indicator, FrameLayout.LayoutParams(0, 0, Gravity.TOP or Gravity.LEFT))
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.xs), dp(Tokens.Space.xs),
            dp(Tokens.Space.xs), dp(Tokens.Space.xs))
    }
    val cells = ArrayList<TextView>()
    labels.forEachIndexed { i, label ->
        val isSel = i == selected
        val cell = tv(label, Tokens.Type.bodySmall, if (isSel) pal.text else pal.text2,
            bold = isSel, gravity = Gravity.CENTER).apply {
            setPadding(dp(Tokens.Space.page), dp(Tokens.Space.lg),
                dp(Tokens.Space.page), dp(Tokens.Space.lg))
            minHeight = dp(Tokens.Size.touchMin.toFloat()); minWidth = dp(Tokens.Size.sheetTabMinWidth)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            m3Button(label); tooltipText = null
            isSelected = isSel
            setOnClickListener { if (!isSel) onPick(i) }
        }
        cells.add(cell)
        row.addView(cell, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    host.addView(row, FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    host.post {
        val target = cells.getOrNull(selected) ?: return@post
        val lp = indicator.layoutParams as FrameLayout.LayoutParams
        lp.width = target.width; lp.height = target.height
        lp.topMargin = target.top
        indicator.layoutParams = lp
        val from = animateFrom?.let { cells.getOrNull(it) }
        if (from != null && from !== target && motionEnabled()) {
            indicator.translationX = from.left.toFloat()
            indicator.animate().translationX(target.left.toFloat())
                .setDuration(Tokens.Motion.segmentedMs)
                .setInterpolator(enterInterpolator()).start()
        } else {
            indicator.translationX = target.left.toFloat()
        }
    }
    return host
}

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

// ---------------- Markdown preview (native, read-only) ----------------

class MdPreview(private val act: MainActivity) {
    val scroll: ScrollView
    private val col: LinearLayout
    private val textViews = ArrayList<TextView>()
    private var hitViews: List<TextView> = emptyList()
    private var hitIndex = -1

    init {
        col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.pageMargin(), act.dp(Tokens.Space.md), act.pageMargin(), act.dp(Tokens.Space.section))
        }
        // Host (previewHost) already pads below segmented + above
        // pill; viewport clip here is just a small gap.
        scroll = act.scrollable(act.readingColumn(col),
            topPad = act.dp(Tokens.Space.md), bottomPad = act.dp(Tokens.Space.md))
    }

    private fun runsText(runs: List<Markdown.Run>): CharSequence {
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
                sb.setSpan(android.text.style.ForegroundColorSpan(act.pal.codeString),
                    start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (run.link != null) {
                val url = run.link
                sb.setSpan(object : ClickableSpan() {
                    override fun onClick(w: View) { act.confirmOpenLink(url) }
                    override fun updateDrawState(ds: android.text.TextPaint) {
                        ds.color = act.pal.codeKey; ds.isUnderlineText = true
                    }
                }, start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(UnderlineSpan(), start, sb.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return sb
    }

    private fun addText(text: CharSequence, size: Float, color: Int, bold: Boolean = false,
                        topPad: Float = 6f, mono: Boolean = false,
                        indentDp: Float = 0f): TextView {
        val v = act.tv("", size, color, bold, mono).apply {
            this.text = text
            // Content paragraph owns its side; list indent is at its start.
            layoutDirection = if (ContentDirection.isRtl(text, Strings.hebrew))
                View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPaddingRelative(act.dp(indentDp), act.dp(topPad), 0, act.dp(Tokens.Space.xxs))
            setLineSpacing(act.dpF(Tokens.Space.fine), 1.12f)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setTextIsSelectable(true)
            highlightColor = act.pal.selection
            movementMethod = LinkMovementMethod.getInstance()
        }
        textViews.add(v)
        col.addView(v, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return v
    }

    /** Blocks are parsed OFF the UI thread by the caller (capped
     *  input); this only builds views, block count capped too. */
    fun renderBlocks(blocks: List<Markdown.Block>, zoom: Float,
                     truncated: Boolean = false) {
        var cutTable = false
        col.removeAllViews(); textViews.clear(); hitViews = emptyList(); hitIndex = -1
        val base = act.fontSizeSp
        for (block in blocks.take(PreviewPolicy.MAX_BLOCKS)) {
            when (block) {
                is Markdown.Block.Heading -> {
                    val size = when (block.level) {
                        1 -> 27f; 2 -> 22f; 3 -> 19f; 4 -> 17f; else -> 15.5f
                    }
                    addText(runsText(block.runs), size * zoom, act.pal.text, bold = true,
                        topPad = if (block.level <= 2) 22f else 14f)
                }
                is Markdown.Block.Para ->
                    addText(runsText(block.runs), (base + 1f) * zoom, act.pal.text, topPad = 8f)
                is Markdown.Block.Quote -> {
                    val row = LinearLayout(act).apply {
                        orientation = LinearLayout.HORIZONTAL
                        // Quote bar on the content-start side, not UI side.
                        layoutDirection = if (ContentDirection.isRtl(
                                block.runs.joinToString("") { it.text }, Strings.hebrew))
                            View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                    }
                    row.addView(View(act).apply { setBackgroundColor(act.pal.text3) },
                        LinearLayout.LayoutParams(act.dp(Tokens.Space.micro), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                            topMargin = act.dp(Tokens.Space.lg); bottomMargin = act.dp(Tokens.Space.xs); marginEnd = act.dp(Tokens.Space.xxl)
                        })
                    val q = act.tv("", (base + 1f) * zoom, act.pal.text2).apply {
                        text = runsText(block.runs)
                        setPadding(0, act.dp(Tokens.Space.md), 0, act.dp(Tokens.Space.xxs))
                        setLineSpacing(act.dpF(Tokens.Space.fine), 1.12f)
                        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                        setTextIsSelectable(true)
                        movementMethod = LinkMovementMethod.getInstance()
                    }
                    textViews.add(q)
                    row.addView(q, LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    col.addView(row, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                is Markdown.Block.CodeBlock -> {
                    val code = act.tv("", (base - 1f) * zoom, act.pal.text, mono = true).apply {
                        text = block.text
                        setPadding(act.dp(Tokens.Space.xxxl), act.dp(Tokens.Space.xxl), act.dp(Tokens.Space.xxxl), act.dp(Tokens.Space.xxl))
                        setLineSpacing(act.dpF(Tokens.Space.xs), 1.05f)
                        background = GradientDrawable().apply {
                            cornerRadius = act.dpF(Tokens.Radius.chip); setColor(act.pal.surface)
                        }
                        setTextIsSelectable(true)
                        textDirection = View.TEXT_DIRECTION_LTR
                    }
                    textViews.add(code)
                    val hs = HorizontalScrollView(act).apply {
                        isHorizontalScrollBarEnabled = false
                        overScrollMode = View.OVER_SCROLL_NEVER
                        addView(code)
                    }
                    col.addView(hs, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = act.dp(Tokens.Space.xl); bottomMargin = act.dp(Tokens.Space.sm)
                    })
                }
                is Markdown.Block.ListBlock -> {
                    block.items.forEachIndexed { idx, item ->
                        val marker = when {
                            item.checked == true -> "☑  "
                            item.checked == false -> "☐  "
                            block.ordered -> "${idx + 1}.  "
                            else -> "•  "
                        }
                        val full = SpannableStringBuilder(marker).append(runsText(item.runs))
                        addText(full, (base + 1f) * zoom, act.pal.text, topPad = 5f,
                            indentDp = 8f + item.depth * 20f)
                    }
                }
                is Markdown.Block.Table -> {
                    val rows = block.rows.map { row ->
                        row.map { cell -> cell.joinToString("") { it.text } }
                    }
                    val columns = OfficeLogic.columnCount(rows)
                    val shown = minOf(rows.size, OfficeLogic.INLINE_CELLS / maxOf(columns, 1))
                    if (shown < rows.size) cutTable = true
                    val table = act.inlineTable(rows, 0 until shown,
                        act.columnWidths(rows, columns), zoom) { cell, _, _ -> textViews.add(cell) }
                    val grid = TablePiece(act, TableScroll()).apply {
                        layoutDirection = table.layoutDirection
                        addView(table)
                    }
                    col.addView(grid, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = act.dp(Tokens.Space.xl); bottomMargin = act.dp(Tokens.Space.md)
                    })
                }
                Markdown.Block.Hr -> col.addView(
                    View(act).apply { setBackgroundColor(act.pal.divider) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, act.dp(Tokens.Space.hairline)).apply {
                        topMargin = act.dp(Tokens.Space.huge); bottomMargin = act.dp(Tokens.Space.lg)
                    })
            }
        }
        if (col.childCount == 0) {
            addText(Strings["noResults"], 15f * zoom, act.pal.text2,
                topPad = 30f)
        }
        if (truncated || cutTable || blocks.size > PreviewPolicy.MAX_BLOCKS) {
            addText(Strings["previewTruncated"], 13f * zoom, act.pal.text2,
                topPad = 18f)
        }
    }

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
            var from = 0; var found = false
            while (total < LoadPolicy.FIND_MAX_MATCHES) {
                val idx = hay.indexOf(query, from, ignoreCase = true)
                if (idx < 0) break
                spannable.setSpan(BackgroundColorSpan(withAlpha(act.pal.selection, 170)),
                    idx, idx + query.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                total++; found = true
                from = idx + maxOf(query.length, 1)
            }
            if (found) hits.add(v)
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

fun scrollToViewPublic(scroll: ScrollView, target: View) {
    scroll.post {
        var y = 0
        var v: View? = target
        while (v != null && v != scroll) { y += v.top; v = v.parent as? View }
        scroll.smoothScrollTo(0, maxOf(0, y - 160))
    }
}

// ---------------- Safe HTML / SVG viewer ----------------

/**
 * Locked-down WebView: no JavaScript, no storage, no file/content access,
 * no network (every request intercepted), CSP + sanitizer upstream.
 * The only way out is a confirmed external-link tap to the browser.
 */
/** Sanitize off the UI thread (caller), load into a reused WebView. */
fun prepareSafeHtml(source: String, kind: Detect.Kind,
                    darkReader: Boolean): HtmlSafe.Result {
    val capped = PreviewPolicy.cap(source)
    return if (kind == Detect.Kind.SVG)
        HtmlSafe.sanitizeSvg(capped.text, darkReader)
    else HtmlSafe.sanitize(capped.text, darkReader)
}

fun MainActivity.buildSafeWebView(): WebView {
    val web = WebView(this)
    configureSafeWebView(web, 100)
    return web
}

fun MainActivity.configureSafeWebView(web: WebView, zoomPercent: Int) {
    with(web.settings) {
        javaScriptEnabled = false
        domStorageEnabled = false
        databaseEnabled = false
        @Suppress("DEPRECATION") saveFormData = false
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION") allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION") allowUniversalAccessFromFileURLs = false
        setGeolocationEnabled(false)
        mediaPlaybackRequiresUserGesture = true
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        safeBrowsingEnabled = true
        builtInZoomControls = true
        displayZoomControls = false
        setSupportZoom(true)
        loadWithOverviewMode = true
        useWideViewPort = true
        textZoom = zoomPercent
        defaultTextEncodingName = "UTF-8"
        cacheMode = WebSettings.LOAD_NO_CACHE
    }
    web.setBackgroundColor(pal.bg)
    web.isVerticalScrollBarEnabled = false
    web.isHorizontalScrollBarEnabled = false
    web.overScrollMode = View.OVER_SCROLL_NEVER
    web.setDownloadListener { _, _, _, _, _ -> toast(Strings["downloadBlocked"]) }
    web.webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(
            view: WebView, request: WebResourceRequest
        ): WebResourceResponse? {
            val url = request.url?.toString() ?: return emptyResponse()
            return if (url.startsWith("data:") || url == "about:blank") null
            else emptyResponse()
        }

        @Deprecated("deprecated")
        override fun shouldInterceptRequest(view: WebView, url: String): WebResourceResponse? =
            if (url.startsWith("data:") || url == "about:blank") null else emptyResponse()

        override fun shouldOverrideUrlLoading(
            view: WebView, request: WebResourceRequest
        ): Boolean {
            val url = request.url?.toString() ?: return true
            return handleNav(url)
        }

        @Deprecated("deprecated")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
            handleNav(url)

        private fun handleNav(url: String): Boolean {
            val lower = url.lowercase()
            return when {
                lower.startsWith("about:blank#") || lower.startsWith("#") -> false // anchor scroll
                lower.startsWith("http://") || lower.startsWith("https://") ||
                    lower.startsWith("mailto:") || lower.startsWith("tel:") -> {
                    confirmOpenLink(url); true
                }
                else -> { toast(Strings["linkBlocked"]); true }
            }
        }

        private fun emptyResponse() = WebResourceResponse(
            "text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
    }
}

fun loadSafeHtml(web: WebView, prepared: HtmlSafe.Result) {
    web.loadDataWithBaseURL("about:blank", prepared.html, "text/html", "UTF-8", null)
}

/** Full teardown: stop, detach, destroy (leaving the editor). */
fun destroySafeWebView(web: WebView?) {
    if (web == null) return
    try {
        web.stopLoading()
        web.webViewClient = WebViewClient()
        (web.parent as? ViewGroup)?.removeView(web)
        web.removeAllViews()
        web.destroy()
    } catch (e: Exception) { }
}
