package com.sudopydev.anyread

import android.net.Uri
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import java.text.DateFormat
import java.util.Date

fun MainActivity.showHome() {
    val myHomeGeneration = ++homeGeneration
    onBackAction = null
    hideKeyboard()

    val homeBar = mainHomeBar()
    val plus = mainHomeAddButton()
    if (recents().isEmpty()) { showEmptyHome(homeBar, plus); return }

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
            val all = recents().all { it.uri in picked }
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

    // Build rows in batches as the user scrolls.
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
        shownRows = recents().filter {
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
        if (recents().isEmpty()) showHome() else renderRows(filterText)
    }

    // Stale-recent check off the UI thread: dim rows whose file is
    // gone; never block home render on provider queries.
    fun checkStale() {
        val snapshot = recents()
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

    if (recents().size > 8) {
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
                val next = Runnable { renderRows(text.toString().trim()) }
                debounce = next
                ui.postDelayed(next, Tokens.Motion.recentsSearchDelayMs)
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
    setScreen("home", homeScroll, selection.top, homeBottomActions(plus, selection.action),
        Gravity.BOTTOM or Gravity.END)
    stateProvider = { android.os.Bundle().apply { putString("screen", "home") } }
    checkStale()
}
