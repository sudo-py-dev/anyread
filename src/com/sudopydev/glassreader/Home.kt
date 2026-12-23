package com.sudopydev.glassreader

import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.LinearLayout
import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.text.DateFormat
import java.util.Date

/** One distinct icon per file type (FileIcons, unit-tested). */
fun MainActivity.kindIcon(kind: Detect.Kind): String = FileIcons.iconFor(kind)

fun MainActivity.showHome() {
    val myHomeGeneration = ++homeGeneration
    onBackAction = null
    hideKeyboard()
    val recents = recents()

    // M3: New text lives once, as the labeled tonal button below;
    // the top bar keeps one tonal icon button (settings). No
    // duplicated action, no ambiguous pencil icon.
    val top = makeTopBarCustom(
        Strings["app"],
        null,
        iconButton("settings", Strings["settings"]) { showSettings() }
    )

    // ONE action button: grey circle + (user example) opening a
    // slide-up menu with Open file / New text (icon+label).
    fun bottomActions(): GlassBar {
        val bottom = GlassBar(this, pal, 30f).apply { plain() }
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
        bottom.addView(plus, FrameLayout.LayoutParams(
            dp(Sizing.PILL_HEIGHT_DP.toFloat()), dp(Sizing.PILL_HEIGHT_DP.toFloat()), Gravity.CENTER))
        return bottom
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
        setScreen("home", centered, top, bottomActions(),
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
    // Text button (M3 low emphasis): labeled, 48dp target, state layer.
    header.addView(tv(Strings["clearRecents"], Tokens.Type.small, pal.text2,
        gravity = Gravity.CENTER).apply {
        setPadding(dp(Tokens.Space.lg), dp(Tokens.Space.md), dp(Tokens.Space.lg), dp(Tokens.Space.md))
        minimumHeight = dp(Tokens.Size.touchMin.toFloat())
        background = stateLayerBg(Tokens.Radius.chip)
        m3Button(Strings["clearRecents"]); tooltipText = null
        setOnClickListener {
            showDialog(Strings["clearRecents"], Strings["clearRecentsBody"], Strings["clearRecents"], {
                clearRecents(); showHome()
            }, danger = true)
        }
    })
    col.addView(header)

    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.card); setColor(pal.surface)
        }
        clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dpF(Tokens.Radius.card))
            }
        }
    }

    // Rows render in batches: first batch instant, more appended as
    // the user scrolls near the bottom. One icon per row (by file
    // type), no tile behind it, no chevron, shared date format.
    val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
    var shownRows: List<Recent> = emptyList()
    var renderedRows = 0
    var rowGeneration = 0
    val staleUris = HashSet<String>()

    fun buildRow(recent: Recent, index: Int, total: Int): View {
        val kind = try { Detect.Kind.valueOf(recent.kind) } catch (e: Exception) { Detect.Kind.TEXT }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.xxl), dp(Tokens.Space.xl), dp(Tokens.Space.xxl), dp(Tokens.Space.xl))
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            background = stateLayerBg(Tokens.Space.hairline)
            m3Button(recent.name); tooltipText = null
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
        val meta = kind.label + "  ·  " + dateFormat.format(Date(recent.time)) +
            if (!kind.editable) "  ·  " + Strings["readOnly"] else ""
        texts.addView(tv(meta, Tokens.Type.small, pal.text2).apply {
            setPadding(0, dp(Tokens.Space.micro), 0, 0); maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.setOnClickListener {
            if (recent.uri in staleUris) {
                showDialog(Strings["unsupported"], Strings["fileGone"],
                    Strings["remove"], { removeRecent(recent.uri); showHome() },
                    danger = true)
            } else openUri(Uri.parse(recent.uri))
        }
        row.setOnLongClickListener {
            showMenu(row, listOf(
                MenuItem(Strings["open"], "file") { openUri(Uri.parse(recent.uri)) },
                MenuItem(Strings["remove"], "trash", danger = true) {
                    removeRecent(recent.uri); showHome()
                }
            ))
            true
        }
        var downX = 0f; var swiped = false
        row.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { downX = e.x; swiped = false; false }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - downX
                    if (kotlin.math.abs(dx) > dp(Tokens.Space.section)) {
                        swiped = true
                        v.translationX = dx
                        v.alpha = 1f - (kotlin.math.abs(dx) / dp(Tokens.Motion.swipeFadeDp)).coerceIn(0f, 0.6f)
                        true
                    } else false
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (swiped && kotlin.math.abs(e.x - downX) > dp(Tokens.Motion.swipeRemoveDp)) {
                        removeRecent(recent.uri); showHome()
                    } else if (swiped) {
                        v.animate().translationX(0f).alpha(1f).setDuration(Tokens.Motion.swipeReturnMs).start()
                    }
                    swiped
                }
                else -> false
            }
        }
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

    fun appendBatch() {
        val end = minOf(renderedRows + LoadPolicy.HOME_BATCH, shownRows.size)
        while (renderedRows < end) {
            card.addView(buildRow(shownRows[renderedRows], renderedRows, shownRows.size))
            renderedRows++
        }
    }

    fun renderRows(filter: String) {
        rowGeneration++
        card.removeAllViews()
        shownRows = recents.filter {
            filter.isBlank() || it.name.contains(filter, ignoreCase = true)
        }
        renderedRows = 0
        if (shownRows.isEmpty()) {
            card.addView(tv(Strings["noResults"], Tokens.Type.body, pal.text2, gravity = Gravity.CENTER).apply {
                setPadding(dp(Tokens.Space.page), dp(Tokens.Space.section), dp(Tokens.Space.page), dp(Tokens.Space.section))
            })
            return
        }
        appendBatch()
    }

    // Stale-recent check off the UI thread: dim rows whose file is
    // gone; never block home render on provider queries.
    fun checkStale() {
        val gen = rowGeneration
        val homeGen = myHomeGeneration
        val snapshot = recents
        io.execute {
            val gone = HashSet<String>()
            for (r in snapshot) {
                val ok = try {
                    contentResolver.openFileDescriptor(Uri.parse(r.uri), "r")?.use { true } ?: false
                } catch (e: Exception) { false }
                if (!ok) gone.add(r.uri)
            }
            if (gone.isNotEmpty()) ui.post {
                if (currentScreen == "home" && gen == rowGeneration &&
                    homeGen == homeGeneration) {
                    staleUris.clear(); staleUris.addAll(gone)
                    renderRows("")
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
                debounce = Runnable { renderRows(text.toString()) }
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
    setScreen("home", homeScroll, top, bottomActions(),
        Gravity.BOTTOM or Gravity.END)
    stateProvider = { android.os.Bundle().apply { putString("screen", "home") } }
    checkStale()
}

fun MainActivity.newTextFile() {
    // New files use the Settings encoding choice (v1.7.0).
    showEditor(null, Strings["untitled"],
        Detect.Result(Detect.Kind.TEXT,
            EncodingChoice.charsetName(encodingMode),
            EncodingChoice.bom(encodingMode), "new"), ByteArray(0))
}
