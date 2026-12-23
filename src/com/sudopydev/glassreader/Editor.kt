package com.sudopydev.glassreader

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.Spannable
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import java.nio.charset.Charset

class EditorState(
    var uri: Uri?,
    var name: String,
    val kind: Detect.Kind,
    var charset: String,
    var bom: Boolean
) {
    var dirty = false
    var wrap = true
    val undoStack = ArrayDeque<String>()
    val redoStack = ArrayDeque<String>()
    var lastSnapshot = ""
    var applyingHistory = false
}

fun MainActivity.showEditor(uri: Uri?, name: String, result: Detect.Result, bytes: ByteArray,
                            pending: PendingTextLoad? = null,
                            restoredDirty: Boolean = false,
                            restoredCursor: Int = 0,
                            restoredPreview: Boolean = false,
                            restoredBrandNew: Boolean = false,
                            restoredLossy: Boolean = false,
                            bytesCharset: String? = null) {
    val state = EditorState(uri, name, result.kind, result.charset, result.bom)
    // Encoding conversion (v1.7.0): existing files keep the detected
    // encoding unless the user changed Encoding in Settings while
    // this was the current document; then this open applies the
    // choice to save (dirty below, strict encode, honest dialog).
    var conversionChoice: String? = null
    if (uri != null) {
        lastEditorUri = uri.toString()
        lastEditorCharset = result.charset; lastEditorBom = result.bom
        val pending = pendingConversionChoice
        if (pending != null && pendingConversionUri == uri.toString() &&
            !EncodingChoice.same(pending, state.charset, state.bom)) {
            conversionChoice = pending
            state.charset = EncodingChoice.charsetName(pending)
            state.bom = EncodingChoice.bom(pending)
        }
    }
    state.wrap = wrapDefault
    val previewable = result.kind == Detect.Kind.MARKDOWN ||
        result.kind == Detect.Kind.HTML || result.kind == Detect.Kind.SVG
    var previewMode = false
    var previewZoom = 1f
    var darkReader = pal.dark
    var mdPreview: MdPreview? = null
    var previewPillRef: View? = null
    var findOpen = false
    var webPreview: android.webkit.WebView? = null
    var blockedCount = 0
    var renderPreviewRef: () -> Unit = {}
    // Internal transport is always UTF-8 (restored drafts, shared
    // text): decode those bytes as UTF-8 even when the file will be
    // SAVED in another encoding (state.charset). Decoding transport
    // bytes as windows-1255/UTF-16 garbled them (v1.10.1).
    val decodeCharset = bytesCharset ?: result.charset
    var text = try {
        String(bytes, Charset.forName(decodeCharset)).removePrefix("\uFEFF")
    } catch (e: Exception) {
        String(bytes, Charsets.UTF_8)
    }
    // Self-heal decode: non-empty file must never decode to blank silently.
    if (text.isEmpty() && bytes.isNotEmpty()) {
        text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
    }
    // Bytes this charset can't hold were replaced while decoding, and
    // saving would make that permanent: the original stays copy-only.
    var lossy = restoredLossy || (bytesCharset == null &&
        LossyDecode.isLossy(bytes, decodeCharset, text))
    // Leaked chrome must NEVER become content: loading placeholder
    // (v1.5.3) and percent chip "0%" (v1.7.0) both appeared in New
    // text with dirty + undo on, arriving after creation (autofill/
    // IME/state-restore harvesting an overlay label) or via a
    // poisoned restored buffer. PlaceholderGuard strips sole-content
    // chrome here, in the TextWatcher, and in the self-heal below.
    // New = empty, hint only. Only a brand-new never-saved editor
    // gets stripping; shared/opened files keep genuine content.
    val isBrandNew = uri == null && (result.via == "new" || restoredBrandNew)
    val rawText = text
    text = PlaceholderGuard.sanitizeInitial(isBrandNew, name, text)
    val strippedInitial = text != rawText
    state.lastSnapshot = text
    // Dirty = incremental fingerprint vs saved/loaded baseline.
    val tracker = DirtyTracker()
    tracker.reset(text)
    if (restoredDirty && !strippedInitial) tracker.forceDirty = true
    if (conversionChoice != null) tracker.forceDirty = true
    state.dirty = tracker.isDirty
    carriedHistory?.let { (undo, redo) ->
        state.undoStack.addAll(undo); state.redoStack.addAll(redo)
        carriedHistory = null
    }
    var userEdited = (restoredDirty && !strippedInitial) ||
        conversionChoice != null
    var docVersion = 0 // bumped per edit; stale find/preview dies
    val saveGate = SaveGate()
    var knownSize = -1L
    var knownMtime = 0L
    var saveCompletions = 0
    var queuedSave: Triple<Uri, Boolean, String?>? = null
    // Stream safety (v1.10.1): pending.complete flips on the IO
    // thread before the final chunk reaches the editor, so save/
    // undo/share gate on streamFlushedComplete (UI thread, set only
    // after the final append is in the editor), never on complete.
    // pending != null always means appends are still queued for the
    // UI thread (loader passes null when the first part was EOF).
    var streamFlushedComplete = pending == null
    var streamIncomplete = false
    var snapshotRunnable: Runnable? = null
    var saveWatchdog: Runnable? = null
    fun streamBlocked(): Boolean {
        if (StreamPolicy.blocked(pending != null,
                streamFlushedComplete, streamIncomplete)) {
            toast(Strings["stillLoading"]); return true
        }
        return false
    }
    if (uri != null) io.execute {
        val atOpen = saveCompletions
        val (sz, mt) = fileMeta(uri)
        // A save that already completed owns fresher metadata.
        if (saveCompletions == atOpen) { knownSize = sz; knownMtime = mt }
    }
    // Gutter side follows the FILE's direction, not the UI language
    // (v1.3.2 screenshot: English text, Hebrew UI, numbers on the right).
    var contentRtl = ContentDirection.isRtl(text, Strings.hebrew)
    var gutterVersion = 0

    val edit = EditText(this).apply {
        setText(text)
        textSize = EditorGuard.clampFontSp(fontSizeSp)
        setTextColor(pal.text)
        alpha = 1f
        visibility = View.VISIBLE
        hint = Strings["tapToEdit"] // grey hint only, never content
        // No external insertion into content: autofill and view-state
        // restore are both off (v1.5.3 placeholder leak class).
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false
        freezesText = false
        setHintTextColor(pal.text3)
        typeface = Typeface.MONOSPACE
        setBackgroundColor(Tokens.transparent)
        gravity = Gravity.TOP or Gravity.START
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN
        setPadding(dp(Sizing.editorPaddingDp(screenWidthDp()).toFloat()), dp(Tokens.Space.xl), dp(Sizing.editorPaddingDp(screenWidthDp()).toFloat()), dp(Tokens.Space.xl))
        includeFontPadding = false
        setLineSpacing(dpF(Tokens.Space.micro), 1f)
        highlightColor = pal.selection
        // Natural keyboard (v1.4.0): opening an existing file must not
        // auto-focus, blink a cursor, or raise the keyboard. Focus is
        // granted by showKeyboard() on tap / New text / find only.
        isFocusable = false
        isFocusableInTouchMode = false
        isCursorVisible = true
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        // Per-paragraph direction: each paragraph aligns to its own
        // first-strong side (Hebrew para right, English/code para
        // left) while the gutter follows the document majority.
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        textAlignment = View.TEXT_ALIGNMENT_GRAVITY
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            textCursorDrawable = android.graphics.drawable.GradientDrawable().apply {
                setSize(dp(Tokens.Space.xxs), dp(Tokens.Space.page)); setColor(pal.text)
            }
            val handle = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setSize(dp(Tokens.Icon.top), dp(Tokens.Icon.top)); setColor(pal.text)
            }
            setTextSelectHandle(handle)
            setTextSelectHandleLeft(handle)
            setTextSelectHandleRight(handle)
        }
    }

    // Line-number gutter synced to the editor's own scroll. Number
    // baseline = first visual line baseline of its logical line, taken
    // from TextView.getLineBounds (exact view coordinates: padding,
    // scroll, gravity, line spacing all included) so wrapped lines
    // never drift. Numbers align toward the text on either side.
    // Gutter draws VISIBLE lines only, scanning the Editable in place
    // (no full-text copy). Logical line numbers come from an anchor
    // (offset -> line) so scrolling scans only the distance moved.
    var cachedLineNumbers = lineNumbers
    var anchorOffset = 0
    var anchorLine = 1
    val gutterRect = android.graphics.Rect()
    val gutter = object : View(this) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pal.gutter; typeface = Typeface.MONOSPACE
        }
        override fun onDraw(canvas: Canvas) {
            if (!cachedLineNumbers) return
            paint.textSize = edit.textSize * 0.75f
            paint.textAlign = if (contentRtl) Paint.Align.LEFT else Paint.Align.RIGHT
            val numX = if (contentRtl) dpF(Tokens.Space.lg) else width - dpF(Tokens.Space.lg)
            val layout = edit.layout
            if (layout == null) {
                val baseline = edit.getLineBounds(0, gutterRect)
                canvas.drawText("1", numX, (baseline - edit.scrollY).toFloat(), paint)
                return
            }
            val text = edit.text ?: return
            val firstVisual = layout.getLineForVertical(edit.scrollY)
                .coerceIn(0, layout.lineCount - 1)
            val lastVisual = layout.getLineForVertical(edit.scrollY + height)
                .coerceIn(firstVisual, layout.lineCount - 1)
            // Logical number of firstVisible via anchor scan.
            val firstStart = layout.getLineStart(firstVisual)
            if (anchorOffset > firstStart || anchorOffset > text.length) {
                anchorOffset = 0; anchorLine = 1
            }
            var lineNo = anchorLine
            var i = anchorOffset
            while (i < firstStart && i < text.length) {
                if (text[i] == '\n') lineNo++
                i++
            }
            anchorOffset = firstStart; anchorLine = lineNo
            var visual = firstVisual
            while (visual <= lastVisual) {
                val start = layout.getLineStart(visual)
                val isLogicalStart = start == 0 ||
                    (start - 1 < text.length && text[start - 1] == '\n')
                if (isLogicalStart) {
                    val baseline = edit.getLineBounds(visual, gutterRect) - edit.scrollY
                    if (baseline >= -40 && baseline <= height + 40)
                        canvas.drawText(lineNo.toString(), numX,
                            baseline.toFloat(), paint)
                    lineNo++
                }
                visual++
            }
        }
    }
    gutter.visibility = if (lineNumbers) View.VISIBLE else View.GONE
    edit.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> gutter.invalidate() }

    val editorRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    editorRow.addView(gutter, LinearLayout.LayoutParams(
        dp(GutterMath.gutterWidthDp(edit.lineCount).toFloat()),
        ViewGroup.LayoutParams.MATCH_PARENT))
    // Apply content direction: row flips so the gutter sits on the
    // text-start side; editor padding tight on the gutter side.
    fun applyContentDirection(force: Boolean = false, editStart: Int = 0) {
        // Bounded scan of the Editable in place (first 8000 chars,
        // no full copy); edits past the sample cannot flip direction.
        if (!force && editStart > 8000) {
            val wantW = dp(GutterMath.gutterWidthDp(edit.lineCount).toFloat())
            val lp0 = gutter.layoutParams
            if (lp0 != null && lp0.width != wantW) { lp0.width = wantW; gutter.layoutParams = lp0 }
            gutter.invalidate()
            return
        }
        val rtl = ContentDirection.isRtl(edit.text ?: text, Strings.hebrew)
        if (!force && rtl == contentRtl && editorRow.layoutDirection ==
            if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR) {
            // still refresh gutter width for digit growth
        } else {
            contentRtl = rtl
            val dir = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            editorRow.layoutDirection = dir
            edit.layoutDirection = dir
            val endPad = dp(Sizing.editorPaddingDp(screenWidthDp()).toFloat())
            val startPad = if (cachedLineNumbers) dp(Tokens.Space.md) else endPad
            if (rtl) edit.setPadding(endPad, dp(Tokens.Space.xl), startPad, dp(Tokens.Space.xl))
            else edit.setPadding(startPad, dp(Tokens.Space.xl), endPad, dp(Tokens.Space.xl))
            gutterVersion++
        }
        val wantW = dp(GutterMath.gutterWidthDp(edit.lineCount).toFloat())
        val lp = gutter.layoutParams
        if (lp != null && lp.width != wantW) { lp.width = wantW; gutter.layoutParams = lp }
        gutter.invalidate()
    }
    val hScroll = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
    }
    fun applyWrap() {
        gutterVersion++
        // v1.3.1 root-cause fix: this used to remove editorRow from its
        // parent and nothing re-added it on first open, so the whole editor
        // (text + gutter + hint + cursor) was detached and the screen was
        // blank under the top/bottom bars. Only swap edit/hScroll inside
        // editorRow; never touch editorRow's parent here.
        hScroll.removeAllViews()
        (edit.parent as? ViewGroup)?.removeView(edit)
        (hScroll.parent as? ViewGroup)?.removeView(hScroll)
        if (state.wrap) {
            edit.setHorizontallyScrolling(false)
            editorRow.addView(edit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        } else {
            edit.setHorizontallyScrolling(true)
            hScroll.addView(edit, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            editorRow.addView(hScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
    }

    val container = FrameLayout(this)
    // content padded under floating bars
    val padded = FrameLayout(this).apply {
        // Editor viewport ends above the floating pill: no text under it,
        // last line scrolls fully clear (v1.3.2).
        setPadding(0, topInset() + dp(Tokens.Space.xxs) + if (previewable) dp(Tokens.Size.segmentedOffset) else 0, 0,
            bottomInset())
        addView(editorRow, matchParent())
    }
    applyWrap()
    container.addView(padded, matchParent())
    val previewHost = FrameLayout(this).apply {
        visibility = View.GONE
        setPadding(0, topInset() + dp(Tokens.Size.segmentedOffset), 0, bottomInset())
    }
    container.addView(previewHost, matchParent())
    val blockedNote = tv("", Tokens.Type.small, pal.text2, gravity = Gravity.CENTER).apply {
        visibility = View.GONE
        setPadding(dp(Tokens.Space.page), dp(Tokens.Space.md), dp(Tokens.Space.page), dp(Tokens.Space.md))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.tab); setColor(pal.surface)
        }
    }
    container.addView(blockedNote, FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
        topMargin = topInset() + dp(Tokens.Size.segmentedOffset) + dp(Tokens.Space.md); marginStart = dp(Tokens.Space.page); marginEnd = dp(Tokens.Space.page)
    })

    // Find: clean grey pill + separate X circle; nav in own small pill.
    lateinit var findBar: LinearLayout
    val findInput = EditText(this).apply {
        hint = Strings["find"]; textSize = Tokens.Type.body
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false; freezesText = false
        setTextColor(pal.text); setHintTextColor(pal.text3)
        setBackgroundColor(Tokens.transparent)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN
        maxLines = 1
    }
    val findCount = tv("", Tokens.Type.small, pal.text2, mono = true)
    var keyboardBeforeFind = false
    fun setFindContentPadding(open: Boolean) {
        // Single search line takes the pill's place (same inset);
        // narrow two-row search needs one extra slim row of clearance
        // so no text sits under the controls.
        val extra = if (open && SearchLayout.rows(screenWidthDp()) == 2)
            dp(Tokens.Size.touchMin.toFloat()) + dp(Tokens.Space.md) else 0
        padded.setPadding(0, topInset() + dp(Tokens.Space.xxs) +
            if (previewable) dp(Tokens.Size.segmentedOffset) else 0, 0, bottomInset() + extra)
        previewHost.setPadding(0, topInset() + dp(Tokens.Size.segmentedOffset), 0, bottomInset() + extra)
    }
    fun openFind() {
        keyboardBeforeFind = edit.hasFocus()
        findOpen = true
        findBar.visibility = View.VISIBLE
        bottomBar?.visibility = View.GONE // search replaces the pill
        previewPillRef?.visibility = View.GONE
        setFindContentPadding(true)
        showKeyboard(findInput)
    }
    fun closeFind() {
        findOpen = false
        findBar.visibility = View.GONE
        bottomBar?.visibility = if (previewMode) View.GONE else View.VISIBLE
        previewPillRef?.visibility = if (previewMode) View.VISIBLE else View.GONE
        setFindContentPadding(false)
        clearFindSpans(edit)
        mdPreview?.search("")
        webPreview?.clearMatches()
        if (!previewMode && keyboardBeforeFind) showKeyboard(edit) else hideKeyboard()
    }
    var matches: List<Int> = emptyList()
    var matchIndex = -1
    var findGeneration = 0
    fun applyMatches(found: List<Int>, query: String, jump: Boolean) {
        matches = found
        if (found.isEmpty()) { findCount.text = "0"; matchIndex = -1; return }
        val spannable = edit.text
        for (idx in found) {
            if (idx + query.length <= spannable.length)
                spannable.setSpan(BackgroundColorSpan(withAlpha(pal.selection, 150)),
                    idx, idx + query.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (jump) {
            val cursor = edit.selectionStart
            matchIndex = found.indexOfFirst { it >= cursor }.let { if (it < 0) 0 else it }
            jumpToMatch(edit, found[matchIndex], query.length)
        }
        findCount.text = "${if (matchIndex >= 0) matchIndex + 1 else 0}/${found.size}"
    }
    fun runFind(jump: Boolean) {
        val query = findInput.text.toString()
        if (previewMode) {
            when {
                mdPreview != null -> {
                    val total = mdPreview!!.search(query, jump)
                    findCount.text = if (query.isEmpty()) "" else "$total"
                }
                webPreview != null -> {
                    if (query.isEmpty()) { webPreview!!.clearMatches(); findCount.text = "" }
                    else webPreview!!.findAllAsync(query)
                }
            }
            return
        }
        clearFindSpans(edit)
        if (query.isEmpty()) { matches = emptyList(); matchIndex = -1; findCount.text = ""; return }
        val gen = ++findGeneration
        if (edit.text.length > LoadPolicy.FIND_ASYNC_CHARS) {
            // Big text: scan in background, typing never blocks.
            // Doc-version check: results for edited text are stale.
            val hay = edit.text.toString()
            val versionAtStart = docVersion
            io.execute {
                val found = FindEngine.findAll(hay, query)
                ui.post {
                    if (gen == findGeneration && versionAtStart == docVersion &&
                        findInput.text.toString() == query)
                        applyMatches(found, query, jump)
                }
            }
        } else {
            applyMatches(FindEngine.findAll(edit.text.toString(), query), query, jump)
        }
    }
    var findDebounce: Runnable? = null
    findInput.addTextChangedListener(simpleWatcher {
        findDebounce?.let { ui.removeCallbacks(it) }
        findDebounce = Runnable { runFind(false) }
        ui.postDelayed(findDebounce!!, 250)
    })
    findInput.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == EditorInfo.IME_ACTION_SEARCH) {
            if (previewMode) { mdPreview?.nextHit(); webPreview?.findNext(true) }
            else if (matches.isNotEmpty()) {
                matchIndex = (matchIndex + 1) % matches.size
                jumpToMatch(edit, matches[matchIndex], findInput.text.length)
                findCount.text = "${matchIndex + 1}/${matches.size}"
            }
            true
        } else false
    }
    findBar = searchModeBar(findInput, findCount,
        prev = {
            if (previewMode) { mdPreview?.prevHit(); webPreview?.findNext(false) }
            else if (matches.isNotEmpty()) {
                matchIndex = if (matchIndex <= 0) matches.size - 1 else matchIndex - 1
                jumpToMatch(edit, matches[matchIndex], findInput.text.length)
                findCount.text = "${matchIndex + 1}/${matches.size}"
            }
        },
        next = {
            if (previewMode) { mdPreview?.nextHit(); webPreview?.findNext(true) }
            else if (matches.isNotEmpty()) {
                matchIndex = (matchIndex + 1) % matches.size
                jumpToMatch(edit, matches[matchIndex], findInput.text.length)
                findCount.text = "${matchIndex + 1}/${matches.size}"
            }
        },
        onClose = { closeFind() })
    findBar.visibility = View.GONE
    val findLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
    findLp.setMargins(dp(Tokens.Space.page), 0, dp(Tokens.Space.page),
        dp(Sizing.PILL_BOTTOM_MARGIN_DP.toFloat()))
    container.addView(findBar, findLp)

    // Self-heal: editor must be attached, visible, opaque, correctly
    // colored, and showing the file text (or hint when truly empty).
    fun ensureEditorAttached() {
        if (editorRow.parent == null) padded.addView(editorRow, matchParent())
        if (!previewMode) padded.visibility = View.VISIBLE
        editorRow.visibility = View.VISIBLE; editorRow.alpha = 1f
        edit.visibility = View.VISIBLE; edit.alpha = 1f
        edit.setTextColor(pal.text); edit.setHintTextColor(pal.text3)
        if (edit.textSize <= 0f) edit.textSize = EditorGuard.clampFontSp(fontSizeSp)
        gutter.alpha = 1f
        if (cachedLineNumbers) gutter.visibility = View.VISIBLE
        if (!state.dirty && text.isNotEmpty() && edit.text.isNullOrEmpty()) {
            // Plain fallback: restore raw text, drop any spans.
            state.applyingHistory = true
            edit.setText(text)
            edit.setSelection(0); edit.scrollTo(0, 0)
            state.applyingHistory = false
            tracker.setCurrent(text)
        }
        if (isBrandNew && !userEdited &&
            PlaceholderGuard.isLeakedChrome(edit.text ?: "")) {
            state.applyingHistory = true
            edit.setText(""); edit.setSelection(0)
            state.applyingHistory = false
            tracker.reset("")
            state.dirty = false; state.lastSnapshot = ""
            state.undoStack.clear(); state.redoStack.clear()
        }
        if (edit.text.isNullOrEmpty()) edit.hint = Strings["tapToEdit"]
        gutter.invalidate(); editorRow.requestLayout()
    }

    // Dirty shows as a dot after the filename; counts live in the menu.
    var titleView: android.widget.TextView? = null
    var undoBtn: View? = null
    var redoBtn: View? = null
    fun countsText(): String {
        val t = edit.text.toString()
        val lines = if (t.isEmpty()) 0 else t.count { it == '\n' } + 1
        val words = when {
            t.isBlank() -> 0
            t.length > LoadPolicy.FIND_ASYNC_CHARS -> t.length / 6 // approx, no full split
            else -> t.trim().split(Regex("\\s+")).size
        }
        return "$lines ${Strings["lines"]} · $words ${Strings["words"]} · ${t.length} ${Strings["chars"]}"
    }
    fun updateStatus() {
        titleView?.text = bidi(state.name) + if (state.dirty) "  ●" else ""
        val streamBusy = pending != null && !streamFlushedComplete &&
            !streamIncomplete
        undoBtn?.alpha = if (streamBusy || state.undoStack.isEmpty())
            Tokens.Alpha.disabled else 1f
        redoBtn?.alpha = if (streamBusy || state.redoStack.isEmpty())
            Tokens.Alpha.disabled else 1f
        gutter.invalidate()
    }

    // Syntax tinting, debounced
    var tintRunnable: Runnable? = null
    fun scheduleTint() {
        tintRunnable?.let { ui.removeCallbacks(it) }
        tintRunnable = Runnable { applySyntaxTint(edit, state.kind) }
        ui.postDelayed(tintRunnable!!, 350)
    }

    // Big-file streaming note: parts still arriving in background.
    // v1.7.0: this percent chip existed (hidden, text "0%") even in a
    // brand-new editor and leaked in as content. Now it is not added
    // to the hierarchy at all without a pending stream, starts with
    // the stream's real percent (never a canned "0%"), and can never
    // take focus, be autofilled, or be saved/restored as view state.
    val loadingNote = tv("", Tokens.Type.small, pal.text2, gravity = Gravity.CENTER).apply {
        isFocusable = false; isFocusableInTouchMode = false
        isClickable = false // overlay label, not content
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false; freezesText = false
        visibility = if (pending != null && !pending.complete) View.VISIBLE else View.GONE
        text = if (pending != null && !pending.complete) "${pending.percent()}%" else "" 
        setPadding(dp(Tokens.Space.page), dp(Tokens.Space.md), dp(Tokens.Space.page), dp(Tokens.Space.md))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.tab); setColor(pal.surface)
        }
    }
    if (pending != null) container.addView(loadingNote, FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
        bottomMargin = bottomInset() + dp(Tokens.Space.md)
    })
    fun showLossyNotice() = showDialog(Strings["lossyTitle"],
        Strings["lossyBody"], Strings["ok"], {}, null)
    var streamingAppend = false
    // Forward refs: stream-error dialog (above) calls save functions
    // declared below; assigned right after their definitions.
    var saveToFn: ((Uri, Boolean) -> Unit)? = null
    var doSaveAsFn: (() -> Unit)? = null
    if (pending != null) {
        // Coalesce appends: parts accumulate and flush at most every
        // 120ms (or 256KB), so a fast stream cannot flood the UI
        // thread with layout passes. Final part flushes immediately.
        val appendBuffer = StringBuilder()
        var appendFlush: Runnable? = null
        fun flushAppends(isFinal: Boolean) {
            appendFlush?.let { ui.removeCallbacks(it) }; appendFlush = null
            if (appendBuffer.isNotEmpty()) {
                val chunk = appendBuffer.toString()
                appendBuffer.setLength(0)
                streamingAppend = true
                state.applyingHistory = true
                val sel = edit.selectionStart
                edit.append(chunk)
                if (sel >= 0) edit.setSelection(minOf(sel, edit.text.length))
                state.applyingHistory = false
                streamingAppend = false
                tracker.addSegment(chunk)
                tracker.addBaselineSegment(chunk)
                gutterVersion++
            }
            if (isFinal) {
                pending.complete = true
                // Whole file is now IN the editor: save/undo/share
                // unblock only from here (v1.10.1 tail-drop fix).
                streamFlushedComplete = true
                loadingNote.visibility = View.GONE
                state.dirty = tracker.isDirty
                // History starts from the complete text: any prefix
                // snapshot would truncate the tail on undo.
                snapshotRunnable?.let { ui.removeCallbacks(it) }
                snapshotRunnable = null
                state.undoStack.clear(); state.redoStack.clear()
                state.lastSnapshot = if (edit.text.length <= UndoPolicy.MAX_SNAPSHOT_CHARS)
                    edit.text.toString() else ""
                applyContentDirection(force = true)
                scheduleTint()
                updateStatus()
            }
        }
        pending.onAppend = { chunk, isFinal, pct ->
            if (pending.lossy && !lossy) { lossy = true; showLossyNotice() }
            if (chunk.isNotEmpty()) appendBuffer.append(chunk)
            if (isFinal || appendBuffer.length >= 256 * 1024) {
                flushAppends(isFinal)
            } else {
                loadingNote.visibility = View.VISIBLE
                loadingNote.text = "$pct%"
                if (appendFlush == null) {
                    appendFlush = Runnable { flushAppends(false) }
                    ui.postDelayed(appendFlush!!, 120)
                }
            }
        }
        pending.onError = {
            // Keep editor + edits; mark incomplete, save-over blocked.
            flushAppends(false)
            streamIncomplete = true
            snapshotRunnable?.let { ui.removeCallbacks(it) }
            snapshotRunnable = null
            state.undoStack.clear(); state.redoStack.clear()
            state.lastSnapshot = if (edit.text.length <= UndoPolicy.MAX_SNAPSHOT_CHARS)
                edit.text.toString() else ""
            updateStatus()
            loadingNote.visibility = View.GONE
            showDialog(Strings["incompleteTitle"], Strings["incompleteBody"],
                Strings["saveCopy"], {
                    createFile(state.name, "text/plain") { u -> saveToFn?.invoke(u, true) }
                })
        }
    }


    var stripPlaceholder = false
    var removedSegment: CharSequence = ""
    var editBefore: CharSequence = ""
    var editAfter: CharSequence = ""
    var editWinStart = 0
    var editWinEndOld = 0
    var lastEditStart = 0
    edit.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
            // Capture removed segment + 2 chars context each side
            // (O(removed)) for the order-sensitive dirty fingerprint:
            // a pure reorder must register dirty (v1.10.1).
            removedSegment = if (s != null && b > 0)
                s.subSequence(a, minOf(a + b, s.length)) else ""
            editBefore = if (s != null)
                s.subSequence(maxOf(0, a - 2), minOf(a, s.length)) else ""
            editAfter = if (s != null && a + b < s.length)
                s.subSequence(a + b, minOf(a + b + 2, s.length)) else ""
            lastEditStart = a
            // Chunk range the edit touches (v1.10.2 rolling hash):
            // the new-text window over it re-hashes only those chunks.
            val range = tracker.chunkRangeFor(a, b)
            editWinStart = range.first; editWinEndOld = range.second
        }
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
            // One-shot insertion of the placeholder into an empty
            // brand-new editor = external leak, not typing.
            stripPlaceholder = !state.applyingHistory && s != null &&
                PlaceholderGuard.shouldStrip(isBrandNew, userEdited,
                    (s.length - c).coerceAtLeast(0), c, s)
            if (!state.applyingHistory && s != null &&
                (removedSegment.isNotEmpty() || c > 0)) {
                val inserted = if (c > 0)
                    s.subSequence(a, minOf(a + c, s.length)) else ""
                val newTail = s.subSequence(
                    maxOf(0, s.length - 64), s.length).toString()
                val window = s.subSequence(editWinStart,
                    minOf(editWinEndOld + (c - b), s.length)).toString()
                tracker.edit(removedSegment, inserted,
                    editBefore, editAfter, newTail,
                    window = window, windowStart = editWinStart)
            }
        }
        override fun afterTextChanged(s: Editable?) {
            if (stripPlaceholder) {
                stripPlaceholder = false
                state.applyingHistory = true
                edit.setText(""); edit.setSelection(0)
                state.applyingHistory = false
                tracker.reset("")
                state.dirty = false; state.lastSnapshot = ""
                state.undoStack.clear(); state.redoStack.clear()
                snapshotRunnable?.let { ui.removeCallbacks(it) }
                gutterVersion++; applyContentDirection(force = true); updateStatus()
                return
            }
            if (streamingAppend) {
                // Light path: tracker already updated by the flusher;
                // no direction scan / tint / status per streamed part.
                gutter.invalidate()
                return
            }
            if (!state.applyingHistory) {
                docVersion++
                if (tracker.isDirty) userEdited = true
                state.dirty = tracker.isDirty
                if (lastEditStart < anchorOffset) { anchorOffset = 0; anchorLine = 1 }
                snapshotRunnable?.let { ui.removeCallbacks(it) }
                snapshotRunnable = Runnable {
                    // Never snapshot a streamed prefix: undoing to it
                    // would drop the tail (v1.10.1).
                    if (pending != null && !streamFlushedComplete &&
                        !streamIncomplete) return@Runnable
                    if (edit.text.length <= UndoPolicy.MAX_SNAPSHOT_CHARS) {
                        val now = edit.text.toString()
                        if (now != state.lastSnapshot &&
                            !(isBrandNew && !userEdited &&
                                PlaceholderGuard.isLeakedChrome(now))) {
                            UndoPolicy.push(state.undoStack, state.lastSnapshot)
                            state.redoStack.clear()
                            state.lastSnapshot = now
                            updateStatus()
                        }
                    }
                }
                ui.postDelayed(snapshotRunnable!!, 700)
            }
            gutterVersion++
            applyContentDirection(editStart = lastEditStart)
            updateStatus()
            scheduleTint()
        }
    })
    edit.setOnScrollChangeListener { _, _, _, _, _ -> gutter.invalidate() }

    fun doUndo() {
        if (streamBlocked()) return
        if (state.undoStack.isEmpty()) return
        UndoPolicy.push(state.redoStack, edit.text.toString())
        val prev = state.undoStack.removeLast()
        state.applyingHistory = true
        edit.setText(prev)
        edit.setSelection(minOf(edit.text.length, prev.length))
        state.applyingHistory = false
        state.lastSnapshot = prev
        tracker.setCurrent(prev)
        state.dirty = tracker.isDirty
        docVersion++
        anchorOffset = 0; anchorLine = 1
        updateStatus(); scheduleTint()
    }
    fun doRedo() {
        if (streamBlocked()) return
        if (state.redoStack.isEmpty()) return
        UndoPolicy.push(state.undoStack, edit.text.toString())
        val next = state.redoStack.removeLast()
        state.applyingHistory = true
        edit.setText(next)
        edit.setSelection(minOf(edit.text.length, next.length))
        state.applyingHistory = false
        state.lastSnapshot = next
        tracker.setCurrent(next)
        state.dirty = tracker.isDirty
        docVersion++
        anchorOffset = 0; anchorLine = 1
        updateStatus(); scheduleTint()
    }

    /**
     * Save with every reliability guard:
     * - snapshot captured up front; baseline = THAT snapshot, so edits
     *   made while the write runs stay dirty (never marked saved).
     * - SaveGate: one write in flight, extras queue with latest text.
     * - encode strict + off UI; unmappable chars error, never '?'.
     * - external change (size/mtime) warns before overwrite.
     * - chunked write + flush + size verify; dirty kept on ANY failure,
     *   honest dialog with Retry / Save-a-copy. (SAF has no atomic
     *   temp-file replace generally, so verify is the safety net.)
     */
    fun saveTo(target: Uri, isNew: Boolean, forceOverwrite: Boolean = false,
               charsetOverride: String? = null) {
        // Never snapshot a streamed prefix, whoever the caller is
        // (menu, retry dialog, queued save): that drops the tail.
        if (!StreamPolicy.canSave(pending != null, streamFlushedComplete,
                streamIncomplete, isNew)) {
            toast(Strings[if (streamIncomplete) "incompleteTitle"
                else "stillLoading"])
            return
        }
        if (saveGate.request() == SaveGate.Decision.QUEUED) {
            queuedSave = Triple(target, isNew, charsetOverride)
            toast(Strings["stillSaving"])
            return
        }
        val token = saveGate.token()
        val snapshot = edit.text.toString()
        val charset = charsetOverride ?: state.charset
        val bom = if (charsetOverride != null) false else state.bom
        val screenAtSave = screenGeneration
        // Hung provider write: abandon after the gate timeout so
        // queued/later saves proceed; stale completion is ignored.
        saveWatchdog?.let { ui.removeCallbacks(it) }
        val watchdog = Runnable {
            if (saveGate.abandonStale()) {
                val q = queuedSave; queuedSave = null
                state.dirty = tracker.isDirtyExact(edit.text)
                updateStatus()
                if (q != null) saveTo(q.first, q.second,
                    forceOverwrite = true, charsetOverride = q.third)
                else toast(Strings["saveFailed"])
            }
        }
        saveWatchdog = watchdog
        ui.postDelayed(watchdog, SaveGate.TIMEOUT_MS + 1000)
        try {
        saveExecutor.execute {
            var failure: String? = null
            var unmappable = false
            var verifyFailed = false
            var externalChanged = false
            var newName: String? = null
            var metaAfter: Pair<Long, Long>? = null
            // Serialize ACTUAL writes per URI (v1.10.2): the watchdog
            // may abandon this save at the gate, but the writer lock
            // is held until this IO truly ends, so a newer save to
            // the same URI queues behind it and lands last — a stale
            // write finishing late can never overwrite newer text.
            // Generation checked at write start: superseded before
            // starting = skipped entirely (null, UI ignores stale).
            WriteSerializer.run(target.toString(),
                { saveGate.isCurrent(token) }) {
            try {
                if (!isNew && !forceOverwrite && state.uri == target) {
                    val (sz, mt) = fileMeta(target)
                    if (ExternalChange.changed(knownSize, knownMtime, sz, mt))
                        externalChanged = true
                }
                if (!externalChanged) {
                    val data = try {
                        StrictEncode.encode(snapshot, charset, bom)
                    } catch (e: StrictEncode.UnmappableException) {
                        unmappable = true; throw e
                    }
                    val out = contentResolver.openOutputStream(target, "wt")
                        ?: throw IllegalStateException("No output stream")
                    out.use { stream ->
                        var off = 0
                        while (off < data.size) {
                            val n = minOf(64 * 1024, data.size - off)
                            stream.write(data, off, n)
                            off += n
                        }
                        stream.flush()
                    }
                    // Verify by CONTENT read-back, not provider SIZE:
                    // a just-created SAF document often reports 0/stale
                    // size (v1.7.0 false failure). Retries let the
                    // provider settle; matching bytes always pass.
                    var mt = 0L
                    val verdict = WriteVerify.verifyWithRetries(
                        data.size.toLong(),
                        sleep = { Thread.sleep(it) }) {
                        val (reported, m) = fileMeta(target)
                        mt = m
                        val readBack = try {
                            contentResolver.openInputStream(target)?.use {
                                WriteVerify.compareStream(data, it)
                            } ?: WriteVerify.ReadBack.UNAVAILABLE
                        } catch (e: Exception) {
                            WriteVerify.ReadBack.UNAVAILABLE
                        }
                        reported to readBack
                    }
                    if (verdict == WriteVerify.Result.MISMATCH) {
                        verifyFailed = true
                        throw IllegalStateException(
                            "Saved content doesn't match what was written")
                    }
                    // True size is what we wrote+verified, even if the
                    // provider still reports a stale SIZE.
                    metaAfter = data.size.toLong() to mt
                    if (isNew) newName = displayName(target)
                }
            } catch (e: Exception) {
                failure = e.message
            } catch (e: OutOfMemoryError) {
                failure = "Out of memory"
            }
            }
            ui.post {
                // Abandoned (timed out) save finishing late: it must
                // not mark saved, show dialogs, or release the slot
                // of a newer save.
                if (destroyed || !saveGate.isCurrent(token)) return@post
                ui.removeCallbacks(watchdog)
                // finish() RELEASES the slot (v1.10.1): the queued
                // save started below requests START, not QUEUED.
                val runQueued = saveGate.finish()
                when {
                    externalChanged -> showDialog(
                        Strings["externalTitle"], Strings["externalBody"],
                        Strings["overwrite"], {
                            saveTo(target, isNew, forceOverwrite = true,
                                charsetOverride = charsetOverride)
                        }, secondaryLabel = Strings["saveCopy"],
                        secondaryAction = { doSaveAsFn?.invoke() })
                    failure == null -> {
                        saveCompletions++
                        state.uri = target
                        // Conversion landed: on-disk encoding is now
                        // the choice; clear the pending conversion.
                        lastEditorUri = target.toString()
                        lastEditorCharset = state.charset
                        lastEditorBom = state.bom
                        if (pendingConversionUri == target.toString()) {
                            pendingConversionUri = null
                            pendingConversionChoice = null
                        }
                        tracker.markSaved(snapshot)
                        state.dirty = tracker.isDirty
                        if (newName != null) state.name = newName
                        metaAfter?.let { knownSize = it.first; knownMtime = it.second }
                        addRecent(target, state.name, state.kind)
                        if (screenAtSave == screenGeneration) {
                            updateStatus() // title (SaveAs name) + dirty dot
                            toast(Strings["saved"])
                        }
                    }
                    unmappable -> showDialog(
                        Strings["saveFailed"],
                        Strings["encodeBody"] + "\n\n" +
                            EncodingChoice.label(
                                EncodingChoice.fromDetected(charset, bom)),
                        Strings["saveCopy"], {
                            createFile(state.name, "text/plain") {
                                saveTo(it, true, charsetOverride = "UTF-8")
                            }
                        })
                    verifyFailed -> showDialog(
                        Strings["saveFailed"], Strings["saveVerifyBody"],
                        Strings["retry"], { saveTo(target, isNew, forceOverwrite) },
                        secondaryLabel = Strings["saveCopy"],
                        secondaryAction = { doSaveAsFn?.invoke() })
                    else -> showDialog(
                        Strings["saveFailed"],
                        Strings["saveFailedBody"] +
                            (failure?.let { "\n\n$it" } ?: ""),
                        Strings["retry"], { saveTo(target, isNew, forceOverwrite) },
                        secondaryLabel = Strings["saveCopy"],
                        secondaryAction = { doSaveAsFn?.invoke() })
                }
                // Queued save runs only after a clean save. On
                // failure/external-change the queue is DROPPED and
                // the gate is already released, so the dialog's
                // Retry / Save-a-copy (or any later save) proceeds
                // instead of blocking forever (v1.10.1).
                val q = queuedSave; queuedSave = null
                if (runQueued && failure == null && !externalChanged) {
                    // Queued save: write the LATEST text to ITS target.
                    if (q != null) saveTo(q.first, q.second,
                        forceOverwrite = true, charsetOverride = q.third)
                    else state.uri?.let { saveTo(it, false, forceOverwrite = true) }
                }
            }
        }
        } catch (e: Exception) {
            // Executor rejected (teardown): clear gate+queue so no
            // later save is blocked by a save that never ran.
            ui.removeCallbacks(watchdog)
            saveGate.finish(); queuedSave = null
            toast(Strings["saveFailed"])
        }
    }

    fun doSave() {
        if (streamBlocked()) return
        // A lossy document that already became its own copy is safe.
        if (result.binary || streamIncomplete || (lossy && state.uri == uri)) {
            // Protect the original: copy only.
            val why = when {
                result.binary -> "binary"
                streamIncomplete -> "incomplete"
                else -> "lossy"
            }
            showDialog(Strings[why + "Title"], Strings[why + "Body"],
                Strings["saveCopy"], {
                    createFile(state.name, "text/plain") { saveTo(it, true) }
                })
            return
        }
        val target = state.uri
        if (target == null) {
            createFile(state.name, Detect.mimeForKind(state.kind)) { saveTo(it, true) }
        } else saveTo(target, false)
    }

    fun doSaveAs() {
        if (streamBlocked()) return
        val mime = if (result.binary || streamIncomplete)
            "text/plain" else Detect.mimeForKind(state.kind)
        createFile(state.name, mime) { saveTo(it, true) }
    }

    saveToFn = { u, isNew -> saveTo(u, isNew) }
    doSaveAsFn = { doSaveAs() }

    fun confirmLeave(action: () -> Unit) {
        // Exact compare: a pure reorder must warn (v1.10.1).
        state.dirty = tracker.isDirtyExact(edit.text)
        if (!state.dirty) {
            pending?.cancelled = true
            action(); return
        }
        // Stream cancels ONLY on confirm, never before the dialog:
        // cancelling the dialog keeps loading + edits intact.
        showDialog(Strings["discardTitle"], Strings["discardBody"],
            Strings["discard"], {
                pending?.cancelled = true
                action()
            }, danger = true)
    }

    val subtitle = "${result.kind.label} · " +
        EncodingChoice.label(EncodingChoice.fromDetected(state.charset, state.bom)) +
        if (result.via == "magic" || result.via == "zip") " · ${Strings["detected"]}" else ""
    lateinit var moreBtn: FrameLayout
    moreBtn = iconButton("more", Strings["more"]) {
        state.dirty = tracker.isDirtyExact(edit.text)
        showMenu(moreBtn, listOf(
            MenuItem(subtitle, "file", header = true) {
                showDialog(state.name, subtitle + "\n" + countsText(), Strings["ok"], {}, null)
            },
            MenuItem(Strings["save"], "save", dirty = state.dirty) { doSave() },
            MenuItem(Strings["saveAs"], "file") { doSaveAs() },
            MenuItem(Strings["share"], "share") {
                if (!streamBlocked()) {
                    val u = state.uri
                    if (u != null && !state.dirty && !streamIncomplete)
                        shareUri(u, state.name, state.kind)
                    else shareText(edit.text.toString(), state.name)
                }
            },
            *(if (state.kind == Detect.Kind.HTML || state.kind == Detect.Kind.SVG)
                arrayOf(MenuItem(Strings["darkReader"], "moon", checked = darkReader) {
                    darkReader = !darkReader
                    if (previewMode) renderPreviewRef()
                }) else emptyArray()),
            MenuItem(Strings["wrap"], "wrap", checked = state.wrap) {
                state.wrap = !state.wrap
                applyWrap()
                ensureEditorAttached()
                gutter.invalidate()
            },
            MenuItem(Strings["lineNumbers"], "text", checked = cachedLineNumbers) {
                lineNumbers = !cachedLineNumbers
                cachedLineNumbers = lineNumbers
                gutter.visibility = if (cachedLineNumbers) View.VISIBLE else View.GONE
                applyContentDirection(force = true)
            }
        ))
    }

    val top = makeTopBar(name, subtitle, { confirmLeave { hideKeyboard(); showHome() } }, listOf(moreBtn))
    titleView = top.getChildAt(1) as? android.widget.TextView

    // Save lives in the three-dots menu (user); pill = undo/redo/find.
    val bottom = makeBottomBar(listOf(
        bareIcon("undo", Strings["undo"]) { doUndo() }.also { undoBtn = it },
        bareIcon("redo", Strings["redo"]) { doRedo() }.also { redoBtn = it },
        bareIcon("search", Strings["find"]) { openFind() }
    ))

    // ---- Plain <-> Preview/View ----
    val previewZoomLabel = tv("100%", Tokens.Type.smallPlus, pal.text2, mono = true, gravity = Gravity.CENTER)
    var previewGeneration = 0
    var cachedMdBlocks: List<Markdown.Block>? = null
    var cachedMdVersion = -1
    var cachedMdTruncated = false
    fun renderPreview() {
        val gen = ++previewGeneration
        val versionAtStart = docVersion
        previewZoomLabel.text = "${(previewZoom * 100).toInt()}%"
        blockedNote.visibility = View.GONE
        when (state.kind) {
            Detect.Kind.MARKDOWN -> {
                val cached = cachedMdBlocks
                if (cached != null && cachedMdVersion == versionAtStart) {
                    // Zoom re-render reuses parsed blocks, no re-parse.
                    val md = mdPreview ?: MdPreview(this).also { mdPreview = it }
                    if (md.scroll.parent == null) {
                        previewHost.removeAllViews()
                        previewHost.addView(md.scroll, matchParent())
                    }
                    md.renderBlocks(cached, previewZoom, cachedMdTruncated)
                    return
                }
                val source = edit.text.toString()
                io.execute {
                    try {
                        val capped = PreviewPolicy.cap(source)
                        val blocks = Markdown.parse(capped.text)
                        ui.post {
                            if (gen != previewGeneration || !previewMode) return@post
                            cachedMdBlocks = blocks
                            cachedMdVersion = versionAtStart
                            cachedMdTruncated = capped.truncated
                            val md = mdPreview ?: MdPreview(this).also { mdPreview = it }
                            if (md.scroll.parent == null) {
                                previewHost.removeAllViews()
                                previewHost.addView(md.scroll, matchParent())
                            }
                            md.renderBlocks(blocks, previewZoom, capped.truncated)
                        }
                    } catch (e: OutOfMemoryError) {
                        ui.post {
                            if (gen == previewGeneration)
                                showDialog(Strings["tooLarge"],
                                    Strings["tooLargeBody"], Strings["ok"], {}, null)
                        }
                    } catch (e: StackOverflowError) {
                        ui.post {
                            if (gen == previewGeneration)
                                showDialog(Strings["tooLarge"],
                                    Strings["tooLargeBody"], Strings["ok"], {}, null)
                        }
                    }
                }
            }
            else -> {
                // One WebView per editor, reused across renders/zooms;
                // destroyed in screenTeardown. Sanitize off UI.
                val web = webPreview ?: buildSafeWebView().also { w ->
                    w.setFindListener { _, count, _ ->
                        findCount.text = if (findInput.text.isEmpty()) "" else "$count"
                    }
                    webPreview = w
                }
                configureSafeWebView(web, (previewZoom * 100).toInt())
                if (web.parent == null) {
                    previewHost.removeAllViews()
                    previewHost.addView(web, matchParent())
                }
                val source = edit.text.toString()
                val dark = darkReader
                io.execute {
                    try {
                        val prepared = prepareSafeHtml(source, state.kind, dark)
                        ui.post {
                            if (gen != previewGeneration || !previewMode) return@post
                            blockedCount = prepared.blocked
                            if (prepared.blocked > 0) {
                                blockedNote.text = "🔒 " + Strings["blockedNote"]
                                blockedNote.visibility = View.VISIBLE
                                blockedNote.postDelayed(
                                    { blockedNote.visibility = View.GONE }, 4200)
                            }
                            loadSafeHtml(web, prepared)
                        }
                    } catch (e: OutOfMemoryError) {
                        ui.post {
                            if (gen == previewGeneration)
                                showDialog(Strings["tooLarge"],
                                    Strings["tooLargeBody"], Strings["ok"], {}, null)
                        }
                    } catch (e: StackOverflowError) {
                        ui.post {
                            if (gen == previewGeneration)
                                showDialog(Strings["tooLarge"],
                                    Strings["tooLargeBody"], Strings["ok"], {}, null)
                        }
                    }
                }
            }
        }
    }
    renderPreviewRef = { renderPreview() }
    val previewPill = makeBottomBar(listOf(
        bareIcon("search", Strings["find"]) { openFind() },
        bareIcon("minus", Strings["zoomOut"]) {
            previewZoom = (previewZoom - 0.15f).coerceAtLeast(0.6f); renderPreview()
        },
        previewZoomLabel,
        bareIcon("plus", Strings["zoomIn"]) {
            previewZoom = (previewZoom + 0.15f).coerceAtMost(2.4f); renderPreview()
        }
    ))
    previewPill.visibility = View.GONE
    previewPillRef = previewPill
    container.addView(previewPill, FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
        setMargins(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), dp(Sizing.PILL_BOTTOM_MARGIN_DP.toFloat()))
    })

    var segmentedHost: FrameLayout? = null
    var segmentedShown = false
    fun setPreviewMode(on: Boolean) {
        val prevMode = previewMode
        previewMode = on
        padded.visibility = if (on) View.GONE else View.VISIBLE
        previewHost.visibility = if (on) View.VISIBLE else View.GONE
        bottom.visibility = if (on || findOpen) View.GONE else View.VISIBLE
        previewPill.visibility = if (on && !findOpen) View.VISIBLE else View.GONE
        if (on) { hideKeyboard(); renderPreview() }
        else { blockedNote.visibility = View.GONE }
        // rebuild segmented with new selection
        segmentedHost?.let { container.removeView(it) }
        if (previewable) {
            val seg = segmentedToggle(
                listOf(Strings["plain"],
                    if (state.kind == Detect.Kind.MARKDOWN) Strings["preview"] else Strings["view"]),
                if (on) 1 else 0,
                animateFrom = if (segmentedShown) (if (prevMode) 1 else 0) else null
            ) { pick -> setPreviewMode(pick == 1) }
            segmentedShown = true
            segmentedHost = seg
            container.addView(seg, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = topInset()
            })
        }
    }
    if (previewable) setPreviewMode(false)

    onBackAction = {
        if (previewMode && findBar.visibility != View.VISIBLE) {
            setPreviewMode(false); true
        } else if (findBar.visibility == View.VISIBLE) {
            closeFind(); true
        } else {
            confirmLeave { hideKeyboard(); showHome() }; true
        }
    }

    setScreen("editor", container, top, bottom)
    // Registered AFTER setScreen (which clears the previous screen's):
    leaveGuard = { action -> confirmLeave(action) }
    saveAsHandler = { target -> saveTo(target, true) }
    screenTeardown = {
        pending?.cancelled = true
        previewGeneration++
        snapshotRunnable?.let { ui.removeCallbacks(it) }
        tintRunnable?.let { ui.removeCallbacks(it) }
        findDebounce?.let { ui.removeCallbacks(it) }
        destroySafeWebView(webPreview)
        webPreview = null
    }
    stateProvider = {
        // Never snapshot leaked chrome as a dirty buffer: a restored
        // "0%" would re-poison the next editor (v1.7.0).
        val leakedNow = isBrandNew && !userEdited &&
            PlaceholderGuard.isLeakedChrome(edit.text ?: "")
        val dirtyNow = tracker.isDirtyExact(edit.text) && !leakedNow
        val len = if (leakedNow) 0 else edit.text.length
        // Never snapshot a streamed prefix as the draft: restoring
        // it would truncate the file. Reopen by URI instead, with
        // an honest lost-changes flag when edits exist.
        val canSnapshot = StreamPolicy.canSnapshotText(pending != null,
            streamFlushedComplete, streamIncomplete)
        android.os.Bundle().apply {
            putString("screen", "editor")
            state.uri?.let { putString("uri", it.toString()) }
            putString("name", state.name)
            putString("kind", state.kind.name)
            putString("charset", state.charset)
            putBoolean("bom", state.bom)
            // Draft text is UTF-8 transport, tagged as such; charset
            // above is only the encoding to SAVE the file in.
            putString("textEncoding", DraftTransport.TEXT_ENCODING)
            putBoolean("binary", result.binary)
            putBoolean("dirty", dirtyNow)
            putInt("cursor", edit.selectionStart.coerceAtLeast(0))
            putBoolean("preview", previewMode)
            putBoolean("brandNew", isBrandNew)
            putBoolean("userEdited", userEdited)
            putBoolean("lossy", lossy && state.uri == uri)
            if (!leakedNow && canSnapshot && (snapshotFullText ||
                RestorePolicy.includeText(dirtyNow, len, state.uri != null)))
                putString("text", edit.text.toString())
            if (snapshotFullText && canSnapshot) carriedHistory =
                state.undoStack.toList() to state.redoStack.toList()
            putBoolean("lostChanges",
                (!snapshotFullText && RestorePolicy.lostChanges(dirtyNow, len)) ||
                    (!canSnapshot && dirtyNow))
        }
    }
    if (result.binary) {
        showDialog(Strings["binaryTitle"], Strings["binaryBody"],
            Strings["ok"], {}, null)
    } else if (lossy && !restoredLossy) {
        showLossyNotice()
    } else if (pendingRestoreNotice) {
        pendingRestoreNotice = false
        showDialog(Strings["restoreLostTitle"], Strings["restoreLostBody"],
            Strings["ok"], {}, null)
    }
    applyContentDirection(force = true)
    ensureEditorAttached()
    edit.post { ensureEditorAttached() }
    edit.postDelayed({ ensureEditorAttached() }, 300)
    updateStatus()
    scheduleTint()
    // Tap anywhere focuses and opens the keyboard. Touch (not click) so it
    // fires even where the empty EditText does not consume the gesture, and
    // never consumes, so cursor placement and selection keep working.
    edit.setOnTouchListener { _, e ->
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) showKeyboard(edit)
        false
    }
    gutter.setOnTouchListener { _, e ->
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            edit.setSelection(edit.text.length)
            showKeyboard(edit)
        }
        true
    }
    container.setOnTouchListener { _, e ->
        if (!previewMode && e.actionMasked == android.view.MotionEvent.ACTION_DOWN && !edit.hasFocus())
            showKeyboard(edit)
        false
    }
    // Open at the top, unfocused: no clipped first line, no cursor
    // blink, no keyboard. Only New text (uri == null, intentional
    // creation) raises the keyboard; tap text to edit an opened file.
    edit.setSelection(restoredCursor.coerceIn(0, edit.text.length))
    edit.scrollTo(0, 0)
    // Restored document: back to where the user was, not the top.
    if (restoredCursor > 0) edit.post {
        edit.bringPointIntoView(edit.selectionStart)
    }
    if (restoredPreview && previewable) setPreviewMode(true)
    if (isBrandNew) {
        edit.post { showKeyboard(edit) }
    }
}

fun simpleWatcher(onChange: () -> Unit): TextWatcher = object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun afterTextChanged(s: Editable?) { onChange() }
}

private fun clearFindSpans(edit: EditText) {
    val s = edit.text ?: return
    s.getSpans(0, s.length, BackgroundColorSpan::class.java).forEach { s.removeSpan(it) }
}

private fun jumpToMatch(edit: EditText, index: Int, length: Int) {
    edit.requestFocus()
    edit.setSelection(index, minOf(index + length, edit.text.length))
    val layout = edit.layout ?: return
    val line = layout.getLineForOffset(index)
    val y = layout.getLineTop(line) - edit.height / 3
    edit.scrollTo(0, maxOf(0, y))
}

// Precompiled tint patterns: compiled once, not per debounce tick.
private val TINT_JSON_KEY = Regex("\"(?:\\\\.|[^\"\\\\])*\"\\s*:")
private val TINT_JSON_STR = Regex(":\\s*(\"(?:\\\\.|[^\"\\\\])*\")")
private val TINT_JSON_NUM = Regex("\\b-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?\\b")
private val TINT_JSON_KW = Regex("\\b(?:true|false|null)\\b")
private val TINT_MD_HEAD = Regex("(?m)^#{1,6}\\s.*$")
private val TINT_MD_BOLD = Regex("\\*\\*[^*]+\\*\\*")
private val TINT_MD_CODE = Regex("`[^`\\n]+`")
private val TINT_MD_LINK = Regex("\\[[^\\]]+\\]\\([^)]+\\)")
private val TINT_MD_QUOTE = Regex("(?m)^>.*$")
private val TINT_XML_COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
private val TINT_XML_TAG = Regex("</?[A-Za-z][\\w:.-]*")
private val TINT_XML_ATTR = Regex("\\s[\\w:.-]+(?==)")
private val TINT_XML_STR = Regex("\"[^\"]*\"")
private val TINT_CODE_COMMENT = Regex("//[^\\n]*|#[^\\n]*")
private val TINT_CODE_STR = Regex("\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'")
private val TINT_CODE_NUM = Regex("\\b\\d+(?:\\.\\d+)?\\b")
private val TINT_CODE_KW = Regex(
    "\\b(?:fun|val|var|class|object|interface|return|if|else|when|for|while|import|package|public|private|static|void|int|function|const|let|new|try|catch|throw|def|print|async|await)\\b")

fun MainActivity.applySyntaxTint(edit: EditText, kind: Detect.Kind) {
    val s = edit.text ?: return
    // Bounded window only: big files tint the head/visible range,
    // never a full-text regex scan on the UI thread.
    val limit = minOf(s.length, LoadPolicy.TINT_MAX_CHARS)
    s.getSpans(0, limit, ForegroundColorSpan::class.java).forEach { s.removeSpan(it) }
    val text = s.subSequence(0, limit).toString()
    fun span(start: Int, end: Int, color: Int) {
        if (start < end && end <= s.length) {
            s.setSpan(ForegroundColorSpan(color), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    fun regexSpan(pattern: Regex, color: Int, group: Int = 0) {
        try {
            for (m in pattern.findAll(text)) {
                val g = m.groups[group] ?: continue
                span(g.range.first, g.range.last + 1, color)
            }
        } catch (e: Exception) { }
    }
    when (kind) {
        Detect.Kind.JSON -> {
            regexSpan(TINT_JSON_KEY, pal.codeKey)
            regexSpan(TINT_JSON_STR, pal.codeString, 1)
            regexSpan(TINT_JSON_NUM, pal.codeNumber)
            regexSpan(TINT_JSON_KW, pal.codeKeyword)
        }
        Detect.Kind.MARKDOWN -> {
            regexSpan(TINT_MD_HEAD, pal.codeKey)
            regexSpan(TINT_MD_BOLD, pal.codeKeyword)
            regexSpan(TINT_MD_CODE, pal.codeString)
            regexSpan(TINT_MD_LINK, pal.codeNumber)
            regexSpan(TINT_MD_QUOTE, pal.codeComment)
        }
        Detect.Kind.XML, Detect.Kind.HTML, Detect.Kind.SVG -> {
            regexSpan(TINT_XML_COMMENT, pal.codeComment)
            regexSpan(TINT_XML_TAG, pal.codeKey)
            regexSpan(TINT_XML_ATTR, pal.codeKeyword)
            regexSpan(TINT_XML_STR, pal.codeString)
        }
        Detect.Kind.CODE, Detect.Kind.LOG, Detect.Kind.CSV -> {
            regexSpan(TINT_CODE_COMMENT, pal.codeComment)
            regexSpan(TINT_CODE_STR, pal.codeString)
            regexSpan(TINT_CODE_NUM, pal.codeNumber)
            regexSpan(TINT_CODE_KW, pal.codeKeyword)
        }
        else -> { }
    }
}
