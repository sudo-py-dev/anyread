package com.sudopydev.glassreader

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout

/** Plain <-> Preview (Markdown) / View (HTML, SVG). */
class EditorPreview(private val screen: EditorScreen) {
    private val act = screen.act
    private val pal = act.pal
    private val kind = screen.doc.state.kind
    private val container = screen.container
    val available = kind == Detect.Kind.MARKDOWN ||
        kind == Detect.Kind.HTML || kind == Detect.Kind.SVG
    val isWebPage = available && kind != Detect.Kind.MARKDOWN
    var isOn = false
        private set
    var darkReader = pal.dark
        private set
    private var zoom = 1f
    private var markdown: MdPreview? = null
    private var webPreview: WebView? = null
    private var generation = 0
    private var cachedMdBlocks: List<Markdown.Block>? = null
    private var cachedVersion = -1
    private var cachedTruncated = false
    private var segmented: View? = null

    val host = FrameLayout(act).apply { visibility = View.GONE }
    private val blockedNote = act.floatingNote()
    private val hideNote = Runnable { blockedNote.visibility = View.GONE }
    private val zoomLabel = act.tv("100%", Tokens.Type.smallPlus, pal.text2,
        mono = true, gravity = Gravity.CENTER)
    val pill: View = act.makeBottomBar(listOf(
        act.bareIcon("search", Strings["find"]) { screen.find.open() },
        act.bareIcon("minus", Strings["zoomOut"]) { zoomBy(-0.15f) },
        zoomLabel,
        act.bareIcon("plus", Strings["zoomIn"]) { zoomBy(0.15f) }
    )).apply { visibility = View.GONE }

    /** Adds the preview's layers over the text. */
    fun attach() {
        container.addView(host, act.matchParent())
        container.addView(blockedNote, wrap(Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = act.topInset() + act.dp(Tokens.Size.segmentedOffset) + act.dp(Tokens.Space.md)
            marginStart = act.dp(Tokens.Space.page); marginEnd = act.dp(Tokens.Space.page)
        })
        container.addView(pill, wrap(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(act.dp(Tokens.Space.page), 0, act.dp(Tokens.Space.page),
                act.dp(Sizing.PILL_BOTTOM_MARGIN_DP.toFloat()))
        })
        if (available) showSegmented(null)
    }

    private fun wrap(gravity: Int) = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, gravity)

    private fun showSegmented(animateFrom: Int?) {
        segmented?.let { container.removeView(it) }
        val next = act.segmentedToggle(listOf(Strings["plain"],
            Strings[if (kind == Detect.Kind.MARKDOWN) "preview" else "view"]),
            if (isOn) 1 else 0, animateFrom = animateFrom) { pick -> setMode(pick == 1) }
        segmented = next
        container.addView(next, wrap(Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = act.topInset()
        })
    }

    fun setMode(on: Boolean) {
        if (on == isOn || !available) return
        isOn = on
        screen.padded.visibility = if (on) View.GONE else View.VISIBLE
        host.visibility = if (on) View.VISIBLE else View.GONE
        val searching = screen.find.isOpen
        screen.bottomPill.visibility = if (on || searching) View.GONE else View.VISIBLE
        pill.visibility = if (on && !searching) View.VISIBLE else View.GONE
        if (on) { if (!searching) act.hideKeyboard(); render() }
        else blockedNote.visibility = View.GONE
        showSegmented(if (on) 0 else 1)
        screen.find.modeChanged()
    }

    fun toggleDarkReader() { darkReader = !darkReader; if (isOn) render() }

    private fun zoomBy(delta: Float) {
        val next = (zoom + delta).coerceIn(0.6f, 2.4f)
        if (next == zoom) return
        zoom = next
        render()
    }

    private fun render() {
        val gen = ++generation
        zoomLabel.text = "${Math.round(zoom * 100)}%"
        blockedNote.visibility = View.GONE
        if (kind == Detect.Kind.MARKDOWN) renderMarkdown(gen) else renderWebPage(gen)
    }

    private fun renderMarkdown(gen: Int) {
        val version = screen.doc.version
        cachedMdBlocks?.takeIf { cachedVersion == version }?.let {
            showBlocks(it, cachedTruncated); return // zoom: no re-parse
        }
        val source = screen.area.edit.text.toString()
        inBackground(gen, {
            val capped = PreviewPolicy.cap(source)
            Markdown.parse(capped.text) to capped.truncated
        }) { (blocks, truncated) ->
            cachedMdBlocks = blocks; cachedVersion = version; cachedTruncated = truncated
            showBlocks(blocks, truncated)
        }
    }

    private fun showBlocks(blocks: List<Markdown.Block>, truncated: Boolean) {
        val view = markdown ?: MdPreview(act).also { markdown = it }
        show(view.scroll)
        view.renderBlocks(blocks, zoom, truncated)
    }

    /** One WebView per editor, reused across renders and zooms. */
    private fun renderWebPage(gen: Int) {
        val web = webPreview ?: act.buildSafeWebView().also { w ->
            w.setFindListener { _, count, _ -> screen.find.showPreviewCount(count) }
            webPreview = w
        }
        act.configureSafeWebView(web, Math.round(zoom * 100))
        show(web)
        val source = screen.area.edit.text.toString()
        val dark = darkReader
        inBackground(gen, { prepareSafeHtml(source, kind, dark) }) { prepared ->
            if (prepared.blocked > 0) {
                blockedNote.text = "🔒 " + Strings["blockedNote"]
                blockedNote.visibility = View.VISIBLE
                blockedNote.removeCallbacks(hideNote)
                blockedNote.postDelayed(hideNote, 4200)
            }
            loadSafeHtml(web, prepared)
        }
    }

    private fun show(view: View) {
        if (view.parent != null) return
        host.removeAllViews()
        host.addView(view, act.matchParent())
    }

    /** Parse or sanitize off the UI thread; a newer render wins. */
    private fun <T> inBackground(gen: Int, work: () -> T, done: (T) -> Unit) {
        fun post(action: () -> Unit) = act.ui.post {
            if (gen == generation && isOn) action()
        }
        fun tooLarge() = post {
            act.showDialog(Strings["tooLarge"], Strings["tooLargeBody"],
                Strings["ok"], {}, null)
        }
        act.io.execute {
            try {
                val value = work()
                post { done(value) }
            } catch (e: OutOfMemoryError) { tooLarge() }
            catch (e: StackOverflowError) { tooLarge() }
        }
    }

    fun search(query: String) {
        markdown?.let { screen.find.showPreviewCount(it.search(query)) }
        webPreview?.let {
            if (query.isEmpty()) { it.clearMatches(); screen.find.showPreviewCount(0) }
            else it.findAllAsync(query)
        }
    }

    fun stepSearch(forward: Boolean) {
        markdown?.let { if (forward) it.nextHit() else it.prevHit() }
        webPreview?.findNext(forward)
    }

    fun clearSearch() { markdown?.search(""); webPreview?.clearMatches() }

    fun destroy() {
        generation++
        destroySafeWebView(webPreview)
        webPreview = null
    }
}
