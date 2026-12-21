package com.sudopydev.glassreader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.LinearLayout
import android.graphics.Color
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
    var shownRows: List<MainActivity.Recent> = emptyList()
    var renderedRows = 0
    var rowGeneration = 0
    val staleUris = HashSet<String>()

    fun buildRow(recent: MainActivity.Recent, index: Int, total: Int): View {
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
        refreshBackdrop?.invoke()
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

fun MainActivity.showSettings() {
    onBackAction = { showHome(); true }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pageMargin(), dp(Tokens.Space.sm), pageMargin(), dp(Tokens.Space.section))
    }

    // Grouped grey cards like the reference: section label outside,
    // rows inside a #2C2C2E card with #38383A hairlines.
    var target: LinearLayout = col
    fun sectionLabel(title: String) {
        col.addView(tv(title.uppercase(), Tokens.Type.small, pal.text2, bold = true).apply {
            setPadding(dp(Tokens.Space.xs), dp(Tokens.Space.section), dp(Tokens.Space.xs), dp(Tokens.Space.md))
            letterSpacing = 0.08f
        })
    }
    fun startCard(pad: Float = Tokens.Space.xxl) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(pad), dp(Tokens.Space.sm), dp(pad), dp(Tokens.Space.sm))
            background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.card); setColor(pal.surface)
            }
        }
        col.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        target = card
    }
    fun endCard() { target = col }

    fun hairline() {
        target.addView(View(this).apply { setBackgroundColor(pal.divider) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Tokens.Space.hairline)))
    }

    // Reference nav row: label at start, current value in grey and a
    // chevron at the end (mirrored in RTL by layout direction).
    fun navRow(label: String, value: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.sm), dp(Tokens.Space.huge), dp(Tokens.Space.xxs), dp(Tokens.Space.huge))
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            m3Button(label); tooltipText = null
        }
        row.addView(tv(label, Tokens.Type.labelPlus, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(tv(bidi(value), Tokens.Type.label, pal.text2).apply { maxLines = 1 })
        row.addView(space(dp(Tokens.Space.md), 1))
        row.addView(IconView(this, if (Strings.hebrew) "chevL" else "chevR", pal.text3),
            LinearLayout.LayoutParams(dp(Tokens.Space.page), dp(Tokens.Space.page)))
        row.setOnClickListener { onClick() }
        row.pressSpring()
        target.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // Crash-guard row (v1.9.1, user: "I dont see the crash guard"):
    // shield icon + label + live status, near the top of Settings,
    // always visible whether or not any crash was recorded.
    fun crashRow() {
        val count = CrashReport.reportCount(crashLog())
        val status = when {
            count == 0 -> Strings["noCrashes"]
            count == 1 -> Strings["crashCountOne"]
            else -> Strings["crashCountMany"].format(count)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.sm), dp(Tokens.Space.xl),
                dp(Tokens.Space.xxs), dp(Tokens.Space.xl))
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            m3Button(Strings["crashReports"] + ": " + status)
            tooltipText = null
        }
        row.addView(IconView(this, "shield", pal.text2),
            LinearLayout.LayoutParams(dp(Tokens.Space.page),
                dp(Tokens.Space.page)))
        row.addView(space(dp(Tokens.Space.xl), 1))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        texts.addView(tv(Strings["crashReports"], Tokens.Type.labelPlus,
            pal.text))
        texts.addView(tv(status, Tokens.Type.small, pal.text2).apply {
            setPadding(0, dp(Tokens.Space.micro), 0, 0); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        row.addView(texts, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(IconView(this,
            if (Strings.hebrew) "chevL" else "chevR", pal.text3),
            LinearLayout.LayoutParams(dp(Tokens.Space.page),
                dp(Tokens.Space.page)))
        row.setOnClickListener { showCrashReport(false, backToSettings = true) }
        row.pressSpring()
        target.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT))
    }


    // Support row (v1.10.2, user reference adapted): label at start,
    // external arrow (What's new / Help Center) or chevron (Send
    // feedback / Legal) at the end, mirrored in RTL.
    fun supportRow(label: String, external: Boolean, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.sm), dp(Tokens.Space.huge), dp(Tokens.Space.xxs), dp(Tokens.Space.huge))
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            m3Button(label); tooltipText = null
        }
        row.addView(tv(label, Tokens.Type.labelPlus, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(IconView(this, when {
            external -> "external"
            Strings.hebrew -> "chevL"
            else -> "chevR"
        }, pal.text3),
            LinearLayout.LayoutParams(dp(Tokens.Space.page), dp(Tokens.Space.page)))
        row.setOnClickListener { onClick() }
        row.pressSpring()
        target.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun toggleRow(label: String, value: Boolean, onToggle: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(Tokens.Space.xxxl), 0, dp(Tokens.Space.xxxl))
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            // Switch semantics: label + on/off state for assistive tech.
            m3Button(label + ": " + Strings[if (value) "on" else "off"])
            tooltipText = null
            isSelected = value
        }
        row.addView(tv(label, Tokens.Type.label, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val track = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.toggle)
                setColor(if (value) pal.toggleOnTrack else pal.toggleOffTrack)
            }
        }
        val knob = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (value) pal.toggleOnKnob else pal.toggleOffKnob)
            }
        }
        val knobLp = FrameLayout.LayoutParams(dp(Tokens.Space.section), dp(Tokens.Space.section),
            Gravity.CENTER_VERTICAL or if (value) Gravity.END else Gravity.START)
        knobLp.setMargins(dp(Tokens.Space.micro), 0, dp(Tokens.Space.micro), 0)
        track.addView(knob, knobLp)
        row.addView(track, LinearLayout.LayoutParams(dp(Tokens.Size.toggleWidth), dp(Tokens.Size.toggleHeight)))
        row.setOnClickListener { onToggle(!value); showSettings() }
        row.pressSpring()
        target.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    sectionLabel(Strings["general"])
    startCard()
    navRow(Strings["appearance"], when (themeMode) {
        "light" -> Strings["light"]
        "dark" -> Strings["dark"]
        else -> Strings["system"]
    }) { showAppearance() }
    hairline()
    navRow(Strings["language"], when (langMode) {
        "en" -> "English"
        "he" -> "עברית"
        else -> Strings["system"]
    }) { showLanguage() }
    hairline()
    crashRow()
    endCard()

    sectionLabel(Strings["editor"])
    startCard()
    navRow(Strings["encoding"], EncodingChoice.label(encodingMode)) {
        showEncoding()
    }
    hairline()
    val fontValue = tv(fontSizeSp.toInt().toString(), Tokens.Type.label, pal.text2)
    val fontLabel = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(Tokens.Space.sm), dp(Tokens.Space.xxxl), dp(Tokens.Space.sm), dp(Tokens.Space.xxs))
    }
    fontLabel.addView(tv(Strings["fontSize"], Tokens.Type.labelPlus, pal.text),
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    fontLabel.addView(fontValue)
    target.addView(fontLabel)
    val fontRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(Tokens.Space.sm), 0, dp(Tokens.Space.sm))
    }
    fontRow.addView(tv("A", Tokens.Type.small, pal.text2))
    fontRow.addView(space(dp(Tokens.Space.xl), 1))
    val slider = android.widget.SeekBar(this).apply {
        layoutDirection = uiLayoutDirection()
        contentDescription = Strings["fontSize"]
        max = 14
        progress = (fontSizeSp - 11f).toInt().coerceIn(0, 14)
        progressTintList = android.content.res.ColorStateList.valueOf(pal.text)
        thumbTintList = android.content.res.ColorStateList.valueOf(pal.text)
        setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) { fontSizeSp = 11f + p; fontValue.text = (11 + p).toString() }
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })
    }
    fontRow.addView(slider, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    fontRow.addView(space(dp(Tokens.Space.xl), 1))
    fontRow.addView(tv("A", Tokens.Type.display, pal.text, bold = true))
    target.addView(fontRow)
    hairline()
    toggleRow(Strings["defaultWrap"], wrapDefault) { wrapDefault = it }
    hairline()
    toggleRow(Strings["lineNumbers"], lineNumbers) { lineNumbers = it }
    endCard()

    // Support (v1.10.2, user reference adapted to ClearRead):
    // grouped card, external arrows for What's new / Help Center,
    // chevrons for Send feedback / Legal. Sampled palette/tokens.
    sectionLabel(Strings["support"])
    startCard()
    supportRow(Strings["whatsNew"], external = true) { showWhatsNew() }
    hairline()
    supportRow(Strings["helpCenter"], external = true) { showHelpCenter() }
    hairline()
    supportRow(Strings["sendFeedback"], external = false) {
        openExternal(SupportLinks.ISSUE_CHOOSER)
    }
    hairline()
    supportRow(Strings["legal"], external = false) { showLegal() }
    endCard()

    // Footer: centered ClearRead icon, name, version (code) in grey.
    val footer = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, dp(Tokens.Space.section), 0, dp(Tokens.Space.xxl))
    }
    val iconRes = resources.getIdentifier("ic_launcher", "mipmap", packageName)
    if (iconRes != 0) {
        footer.addView(android.widget.ImageView(this).apply {
            setImageResource(iconRes)
            contentDescription = Strings["app"]
        }, LinearLayout.LayoutParams(dp(Tokens.Space.hero + Tokens.Space.xxl),
            dp(Tokens.Space.hero + Tokens.Space.xxl)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
    }
    footer.addView(tv(Strings["app"], Tokens.Type.title, pal.text,
        gravity = Gravity.CENTER).apply {
        setPadding(0, dp(Tokens.Space.xxl), 0, 0)
    })
    footer.addView(tv(bidi(appVersionName() + " (" + appVersionCode() + ")"),
        Tokens.Type.label, pal.text2, gravity = Gravity.CENTER).apply {
        setPadding(0, dp(Tokens.Space.md), 0, 0)
        layoutDirection = View.LAYOUT_DIRECTION_LTR
    })
    col.addView(footer)

    val top = makeTopBar(Strings["settings"], null, { showHome() }, emptyList())
    setScreen("settings", scrollable(readingColumn(col), bottomPad = navBarHeight() + dp(Tokens.Space.xxxl)), top, null)
    stateProvider = { android.os.Bundle().apply { putString("screen", "settings") } }
}


// ---------- Support subpages (v1.10.2) ----------
// In-app pages from the Settings Support card: changelog, help and
// legal. Body blocks separated by blank lines; "## " = heading.
// Optional GitHub link row at the end (user tap -> browser).
fun MainActivity.showSupportPage(titleKey: String, bodyKey: String,
                                 githubLink: Boolean) {
    onBackAction = { showSettings(); true }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pageMargin(), dp(Tokens.Space.block), pageMargin(),
            dp(Tokens.Space.section))
    }
    for (block in Strings[bodyKey].split("\n\n")) {
        val lines = block.split("\n")
        var start = 0
        if (lines.firstOrNull()?.startsWith("## ") == true) {
            col.addView(tv(lines[0].removePrefix("## "),
                Tokens.Type.labelPlus, pal.text, bold = true).apply {
                setPadding(0, dp(Tokens.Space.xxl), 0, dp(Tokens.Space.md))
            })
            start = 1
        }
        if (start < lines.size) {
            col.addView(tv(lines.drop(start).joinToString("\n"),
                Tokens.Type.body, pal.text2).apply {
                setLineSpacing(dpF(Tokens.Space.fine), 1f)
            })
        }
    }
    if (githubLink) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.xxl), dp(Tokens.Space.huge),
                dp(Tokens.Space.xxl), dp(Tokens.Space.huge))
            minimumHeight = dp(Tokens.Size.touchMin.toFloat())
            background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.card); setColor(pal.surface)
            }
            m3Button(Strings["openGithub"]); tooltipText = null
        }
        row.addView(tv(Strings["openGithub"], Tokens.Type.labelPlus, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(IconView(this, "external", pal.text3),
            LinearLayout.LayoutParams(dp(Tokens.Space.page), dp(Tokens.Space.page)))
        row.setOnClickListener { openExternal(SupportLinks.REPO) }
        row.pressSpring()
        col.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(Tokens.Space.section)
        })
    }
    val top = makeSubpageTopBar(Strings[titleKey]) { showSettings() }
    setScreen(titleKey,
        scrollable(readingColumn(col),
            bottomPad = navBarHeight() + dp(Tokens.Space.xxxl)), top, null)
    stateProvider = { android.os.Bundle().apply {
        putString("screen", "settings") } }
}

fun MainActivity.showWhatsNew() =
    showSupportPage("whatsNew", "changelogBody", githubLink = false)

fun MainActivity.showHelpCenter() =
    showSupportPage("helpCenter", "helpBody", githubLink = true)

fun MainActivity.showLegal() =
    showSupportPage("legal", "legalBody", githubLink = true)

// ---------- Appearance subpage (v1.4.1, user reference) ----------
// Large rounded option cards: selected = filled sampled grey with white
// icon + label, unselected = transparent with a hairline outline and
// grey icon + label. Row 1: System / Light / Dark. Row 2: Black
// (true-black dark bg, white dot) / Grey (sampled #1E1E1E dark bg,
// color wheel). Picking applies live via rebuild(), staying here.
fun MainActivity.showAppearance() {
    onBackAction = { showSettings(); true }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pageMargin(), dp(Tokens.Space.block), pageMargin(), dp(Tokens.Space.section))
    }

    fun optionColumn(label: String, selected: Boolean, icon: View,
                     onClick: () -> Unit): LinearLayout {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            m3Button(label); tooltipText = null
            isSelected = selected
        }
        val card = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dpF(Tokens.Radius.sheet)
                if (selected) setColor(pal.surface)
                else {
                    setColor(Tokens.transparent)
                    setStroke(dp(Tokens.Space.hairline), pal.divider)
                }
            }
            addView(icon, FrameLayout.LayoutParams(dp(Tokens.Icon.option), dp(Tokens.Icon.option), Gravity.CENTER))
        }
        column.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(Tokens.Size.optionCardHeight)))
        column.addView(tv(label, Tokens.Type.labelPlus, if (selected) pal.text else pal.text2,
            gravity = Gravity.CENTER).apply {
            setPadding(0, dp(Tokens.Space.xl), 0, 0); maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        column.setOnClickListener { if (!selected) onClick() }
        column.pressSpring()
        return column
    }

    fun optionRow(columns: List<LinearLayout>): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        columns.forEachIndexed { i, c ->
            if (i > 0) row.addView(space(dp(Tokens.Space.xl), 1))
            row.addView(c, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    fun pickTheme(mode: String) {
        themeMode = mode; currentScreen = "appearance"; rebuild()
    }
    fun pickDarkStyle(style: String) {
        darkStyle = style; currentScreen = "appearance"; rebuild()
    }
    fun glyph(name: String, selected: Boolean): IconView =
        IconView(this, name, if (selected) pal.text else pal.text2)

    col.addView(optionRow(listOf(
        optionColumn(Strings["system"], themeMode == "system",
            HalfCircleView(this, if (themeMode == "system") pal.text else pal.text2)
        ) { pickTheme("system") },
        optionColumn(Strings["light"], themeMode == "light",
            glyph("sun", themeMode == "light")) { pickTheme("light") },
        optionColumn(Strings["dark"], themeMode == "dark",
            glyph("moon", themeMode == "dark")) { pickTheme("dark") }
    )))

    col.addView(space(1, dp(Tokens.Space.gap)))
    col.addView(optionRow(listOf(
        optionColumn(Strings["black"], darkStyle == "black",
            DotView(this, if (pal.dark) Tokens.white else Tokens.black)
        ) { pickDarkStyle("black") },
        optionColumn(Strings["grey"], darkStyle == "grey",
            WheelView(this)) { pickDarkStyle("grey") }
    )))

    if (!pal.dark) {
        col.addView(tv(Strings["darkStyleNote"], Tokens.Type.smallPlus, pal.text2,
            gravity = Gravity.CENTER).apply { setPadding(0, dp(Tokens.Icon.top), 0, 0) })
    }

    val top = makeSubpageTopBar(Strings["appearance"]) { showSettings() }
    setScreen("appearance",
        scrollable(readingColumn(col), bottomPad = navBarHeight() + dp(Tokens.Space.xxxl)), top, null)
    stateProvider = { android.os.Bundle().apply { putString("screen", "appearance") } }
}

// ---------- Language subpage (v1.4.1, user reference) ----------
// One grouped grey card, tall rows, hairlines inset from the start,
// checkmark at the end of the selected row. System / English / עברית
// (native names). Picking persists and flips RTL live via rebuild().
fun MainActivity.showLanguage() {
    onBackAction = { showSettings(); true }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pageMargin(), dp(Tokens.Space.block), pageMargin(), dp(Tokens.Space.section))
    }
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.sheet); setColor(pal.surface)
        }
        clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dpF(Tokens.Radius.sheet))
            }
        }
    }
    val options = listOf(
        "system" to Strings["system"],
        "en" to "English",
        "he" to "עברית"
    )
    options.forEachIndexed { index, (value, label) ->
        val selected = langMode == value
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.page), dp(Tokens.Space.page), dp(Tokens.Space.page), dp(Tokens.Space.page))
            minimumHeight = dp(Tokens.Size.languageRowMin)
            m3Button(label); tooltipText = null
            isSelected = selected
        }
        row.addView(tv(bidi(label), Tokens.Type.titlePlus, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (selected) {
            row.addView(IconView(this, "check", pal.text),
                LinearLayout.LayoutParams(dp(Tokens.Icon.top), dp(Tokens.Icon.top)))
        } else {
            row.addView(space(dp(Tokens.Icon.top), 1))
        }
        row.setOnClickListener {
            if (!selected) {
                langMode = value; currentScreen = "language"; rebuild()
            }
        }
        row.pressSpring()
        card.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (index < options.size - 1) {
            card.addView(View(this).apply { setBackgroundColor(pal.divider) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Tokens.Space.hairline)).apply {
                    marginStart = dp(Tokens.Space.page)
                })
        }
    }
    col.addView(card, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    val top = makeSubpageTopBar(Strings["language"]) { showSettings() }
    setScreen("language",
        scrollable(readingColumn(col), bottomPad = navBarHeight() + dp(Tokens.Space.xxxl)), top, null)
    stateProvider = { android.os.Bundle().apply { putString("screen", "language") } }
}

// ---------- Encoding subpage (v1.7.0, Settings only) ----------
// Same grouped-card/checkmark/RTL pattern as Language. The choice is
// the default for new files; changing it queues conversion of the
// current document on save (see MainActivity.encodingMode). There is
// deliberately no encoding selector in the editor three-dots menu.
fun MainActivity.showEncoding() {
    onBackAction = { showSettings(); true }
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pageMargin(), dp(Tokens.Space.block), pageMargin(), dp(Tokens.Space.section))
    }
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.sheet); setColor(pal.surface)
        }
        clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dpF(Tokens.Radius.sheet))
            }
        }
    }
    EncodingChoice.ids.forEachIndexed { index, id ->
        val label = EncodingChoice.label(id)
        val selected = encodingMode == id
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(Tokens.Space.page), dp(Tokens.Space.page), dp(Tokens.Space.page), dp(Tokens.Space.page))
            minimumHeight = dp(Tokens.Size.languageRowMin)
            m3Button(label); tooltipText = null
            isSelected = selected
        }
        row.addView(tv(bidi(label), Tokens.Type.titlePlus, pal.text),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (selected) {
            row.addView(IconView(this, "check", pal.text),
                LinearLayout.LayoutParams(dp(Tokens.Icon.top), dp(Tokens.Icon.top)))
        } else {
            row.addView(space(dp(Tokens.Icon.top), 1))
        }
        row.setOnClickListener {
            if (!selected) { encodingMode = id; showEncoding() }
        }
        row.pressSpring()
        card.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (index < EncodingChoice.ids.size - 1) {
            card.addView(View(this).apply { setBackgroundColor(pal.divider) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Tokens.Space.hairline)).apply {
                    marginStart = dp(Tokens.Space.page)
                })
        }
    }
    col.addView(card, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    col.addView(tv(Strings["encodingNote"], Tokens.Type.smallPlus, pal.text2).apply {
        setPadding(dp(Tokens.Space.xs), dp(Tokens.Space.xxl), dp(Tokens.Space.xs), 0)
        setLineSpacing(dpF(Tokens.Space.fine), 1f)
    })

    val top = makeSubpageTopBar(Strings["encoding"]) { showSettings() }
    setScreen("encoding",
        scrollable(readingColumn(col), bottomPad = navBarHeight() + dp(Tokens.Space.xxxl)), top, null)
    stateProvider = { android.os.Bundle().apply { putString("screen", "encoding") } }
}

// Half-filled circle for the System appearance option (reference icon):
// outline ring with the right half filled, one color.
class HalfCircleView(context: Context, private val color: Int) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.FILL
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.STROKE
    }
    override fun onDraw(canvas: Canvas) {
        val r = minOf(width, height) / 2f
        stroke.strokeWidth = r * 0.14f
        val inset = stroke.strokeWidth / 2f + 1f
        val rect = RectF(width / 2f - r + inset, height / 2f - r + inset,
            width / 2f + r - inset, height / 2f + r - inset)
        canvas.drawArc(rect, -90f, 180f, true, fill) // right half
        canvas.drawOval(rect, stroke)
    }
}

// Plain filled dot for the Black dark-style option (reference icon).
class DotView(context: Context, private val color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.FILL
    }
    override fun onDraw(canvas: Canvas) {
        canvas.drawCircle(width / 2f, height / 2f,
            minOf(width, height) / 2f * 0.92f, paint)
    }
}

// Muted color wheel for the Grey dark-style option (reference icon).
class WheelView(context: Context) : View(context) {
    private val colors = Tokens.wheel
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    override fun onDraw(canvas: Canvas) {
        val r = minOf(width, height) / 2f * 0.92f
        val rect = RectF(width / 2f - r, height / 2f - r, width / 2f + r, height / 2f + r)
        for (i in colors.indices) {
            paint.color = colors[i]
            canvas.drawArc(rect, -90f + i * 60f, 60f, true, paint)
        }
    }
}
