package com.sudopydev.glassreader

import android.net.Uri
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.LinearLayout
import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs

/** One distinct icon per file type (FileIcons, unit-tested). */
fun MainActivity.kindIcon(kind: Detect.Kind): String = FileIcons.iconFor(kind)

fun MainActivity.showHome() {
    val myHomeGeneration = ++homeGeneration
    onBackAction = null
    hideKeyboard()
    var recents = recents()

    // M3: New text lives once, as the labeled tonal button below;
    // the top bar keeps one tonal icon button (settings). No
    // duplicated action, no ambiguous pencil icon.
    val homeBar = makeTopBarCustom(
        Strings["app"],
        null,
        iconButton("settings", Strings["settings"]) { showSettings() }
    )

    // ONE action button: grey circle + (user example) opening a
    // slide-up menu with Open file / New text (icon+label).
    lateinit var plus: FrameLayout
    plus = FrameLayout(this).apply {
        background = circleBg() // identical to settings/top circles
        m3Button(Strings["open"] + " / " + Strings["new"])
        addView(IconView(this@showHome, "plus", pal.text),
            FrameLayout.LayoutParams(dp(Tokens.Icon.pill), dp(Tokens.Icon.pill), Gravity.CENTER))
        pressSpring()
        setOnClickListener {
            showMenu(plus, listOf(
                MenuItem(Strings["open"], "file") { pickFile() },
                MenuItem(Strings["new"], "edit") { newTextFile() }
            ))
        }
    }
    fun bottomActions(vararg circles: View) = GlassBar(this, pal, 30f).apply {
        plain()
        for (circle in circles) addView(circle, FrameLayout.LayoutParams(
            dp(Sizing.PILL_HEIGHT_DP.toFloat()), dp(Sizing.PILL_HEIGHT_DP.toFloat()), Gravity.CENTER))
    }

    if (recents.isEmpty()) {
        // Empty state stays reference-clean: centered icon, title, grey
        // body; actions in the same bottom bar as recents home.
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(Tokens.Space.hero), 0, dp(Tokens.Space.hero), 0)
        }
        col.addView(IconView(this, "book", pal.text),
            LinearLayout.LayoutParams(dp(Tokens.Space.hero), dp(Tokens.Space.hero)))
        col.addView(tv(Strings["emptyTitle"], Tokens.Type.headline, pal.text, bold = true,
            gravity = Gravity.CENTER).apply { setPadding(0, dp(Tokens.Icon.top), 0, 0) })
        col.addView(tv(Strings["emptyBody"], Tokens.Type.bodyPlus, pal.text2,
            gravity = Gravity.CENTER).apply {
            setPadding(0, dp(Tokens.Space.lg), 0, 0); setLineSpacing(dpF(Tokens.Space.fine), 1f)
        })
        val centered = FrameLayout(this).apply {
            addView(col, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER))
        }
        setScreen("home", centered, homeBar, bottomActions(plus),
            Gravity.BOTTOM or Gravity.END)
        stateProvider = { android.os.Bundle().apply { putString("screen", "home") } }
        return
    }

    // Recents as one grouped grey card: ONE bare file-type icon at
    // start (no tile, no chevron), name + type/date, hairlines.
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pageMargin(), dp(Tokens.Space.sm), pageMargin(), dp(Tokens.Space.xxxl))
    }
    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(Tokens.Space.xs), dp(Tokens.Space.lg), dp(Tokens.Space.xs), dp(Tokens.Space.lg))
    }
    header.addView(tv(Strings["recents"], Tokens.Type.small, pal.text2, bold = true).apply {
        letterSpacing = 0.08f
    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    var shownRows: List<Recent> = emptyList()
    lateinit var removeRows: (Set<String>) -> Unit
    lateinit var selection: HomeSelection
    selection = HomeSelection(this, homeBar, plus, { shownRows.map { it.uri } }) { picked ->
        // Files that arrived in the list meanwhile are not in "all".
        val all = recents.all { it.uri in picked }
        val label = Strings[if (all) "clearRecents" else "remove"]
        showDialog(when {
            all -> label
            picked.size == 1 -> Strings["removeOne"]
            else -> Strings["removeMany"].format(picked.size)
        }, Strings[if (all) "clearRecentsBody" else "removeBody"], label, {
            selection.leave(); removeRows(picked)
        }, danger = true)
    }
    header.addView(selection.button)
    col.addView(header)

    val card = groupCard(clip = true)

    // Rows render in batches: first batch instant, more appended as
    // the user scrolls near the bottom. One icon per row (by file
    // type), no tile behind it, no chevron, shared date format.
    val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
    var renderedRows = 0
    var filterText = ""
    val staleUris = HashSet<String>()

    fun buildRow(recent: Recent, index: Int, total: Int): View {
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

    fun appendBatch(count: Int = LoadPolicy.HOME_BATCH) {
        val end = minOf(renderedRows + count, shownRows.size)
        while (renderedRows < end) {
            card.addView(buildRow(shownRows[renderedRows], renderedRows, shownRows.size))
            renderedRows++
        }
    }

    fun renderRows(filter: String) {
        // Same list again (a row left, a file went missing): keep as many
        // rows as were there, or the page would jump back up.
        val keep = if (filter == filterText) renderedRows else 0
        filterText = filter
        card.removeAllViews()
        selection.forgetRows()
        shownRows = recents.filter {
            filter.isBlank() || it.name.contains(filter, ignoreCase = true)
        }
        renderedRows = 0
        selection.refresh()
        if (shownRows.isEmpty()) {
            card.addView(tv(Strings["noResults"], Tokens.Type.body, pal.text2, gravity = Gravity.CENTER).apply {
                setPadding(dp(Tokens.Space.page), dp(Tokens.Space.section), dp(Tokens.Space.page), dp(Tokens.Space.section))
            })
            return
        }
        appendBatch(maxOf(keep, LoadPolicy.HOME_BATCH))
    }
    removeRows = { uris ->
        removeRecents(uris)
        recents = recents()
        if (recents.isEmpty()) showHome() else renderRows(filterText)
    }

    // Stale-recent check off the UI thread: dim rows whose file is
    // gone; never block home render on provider queries.
    fun checkStale() {
        val snapshot = recents
        io.execute {
            val gone = snapshot.map { it.uri }.filter { isGone(Uri.parse(it)) }
            if (gone.isNotEmpty()) ui.post {
                if (currentScreen == "home" && myHomeGeneration == homeGeneration) {
                    staleUris.addAll(gone)
                    renderRows(filterText)
                }
            }
        }
    }

    if (recents.size > 8) {
        val input = EditText(this).apply {
            hint = Strings["searchRecents"]; textSize = Tokens.Type.body
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            isSaveEnabled = false; freezesText = false
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN
            maxLines = 1
            var debounce: Runnable? = null
            addTextChangedListener(simpleWatcher {
                debounce?.let { ui.removeCallbacks(it) }
                debounce = Runnable { renderRows(text.toString().trim()) }
                ui.postDelayed(debounce!!, 150)
            })
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) { hideKeyboard(); true }
                else false
            }
        }
        col.addView(searchPillRow(input) { input.setText("") },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(Tokens.Space.xl)
            })
    }
    renderRows("")
    col.addView(card, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    val homeScroll = scrollable(readingColumn(col))
    homeScroll.setOnScrollChangeListener { v, _, scrollY, _, _ ->
        val sv = v as android.widget.ScrollView
        val child = sv.getChildAt(0)
        if (child != null && renderedRows < shownRows.size &&
            scrollY + sv.height >= child.height - dp(Tokens.Space.hero)) appendBatch()
    }
    setScreen("home", homeScroll, selection.top, bottomActions(plus, selection.action),
        Gravity.BOTTOM or Gravity.END)
    stateProvider = { android.os.Bundle().apply { putString("screen", "home") } }
    checkStale()
}

/** Is the file behind a recent entry certainly gone? Metadata only:
 *  opening it would make a cloud provider download every recent file.
 *  A provider that can't answer is not evidence. IO thread only. */
fun MainActivity.isGone(uri: Uri): Boolean = try {
    if (uri.scheme == "file") !java.io.File(uri.path ?: "").exists()
    else contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),
        null, null, null)?.use { it.count == 0 } ?: true
} catch (e: UnsupportedOperationException) { false }
catch (e: Exception) { true } // no permission, or the document is gone

/** Horizontal swipe on a list row. Tracks the finger on screen (the row
 *  moves with it), takes over from scrolling and long-press only once
 *  clearly sideways, and removes on release, never on a cancel. */
private fun MainActivity.swipeToRemove(row: View, allowed: () -> Boolean, onRemove: () -> Unit) {
    val slop = ViewConfiguration.get(this).scaledTouchSlop
    var downX = 0f; var downY = 0f; var swiping = false
    fun settle(v: View) {
        v.animate().translationX(0f).alpha(1f)
            .setDuration(Tokens.Motion.swipeReturnMs).start()
    }
    row.setOnTouchListener { v, e ->
        val dx = e.rawX - downX
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX; downY = e.rawY; swiping = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!swiping && allowed() && abs(dx) > 2 * slop &&
                    abs(dx) > 2 * abs(e.rawY - downY)) {
                    swiping = true
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    // Ends the press: no click, no long-press menu.
                    val cancel = MotionEvent.obtain(e)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    v.onTouchEvent(cancel)
                    cancel.recycle()
                }
                if (swiping) {
                    v.translationX = dx
                    v.alpha = 1f - (abs(dx) / dp(Tokens.Motion.swipeFadeDp)).coerceIn(0f, 0.6f)
                }
            }
            MotionEvent.ACTION_UP -> if (swiping) {
                if (abs(dx) > dp(Tokens.Motion.swipeRemoveDp)) onRemove() else settle(v)
            }
            MotionEvent.ACTION_CANCEL -> if (swiping) settle(v)
        }
        swiping
    }
}

fun MainActivity.newTextFile() {
    // New files use the Settings encoding choice (v1.7.0).
    showEditor(null, Strings["untitled"],
        Detect.Result(Detect.Kind.TEXT,
            EncodingChoice.charsetName(encodingMode),
            EncodingChoice.bom(encodingMode), "new"), ByteArray(0))
}
