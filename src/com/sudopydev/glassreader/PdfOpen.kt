package com.sudopydev.glassreader

import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout

/** A password on its way to [showPdf]: just typed, or carried over a
 *  theme change. Memory only: never stored, logged, or in saved state. */
class PdfUnlock(val uri: Uri, val password: String)

/** Where the reader was in a PDF; null fields mean "as usual". */
class PdfPlace(val anchor: PdfLayout.Anchor, val zoom: Float? = null,
               val sideways: Float? = null)

private sealed class PdfOpened {
    class Ready(val pages: PdfPages, val firstW: Int, val firstH: Int) : PdfOpened()
    object Locked : PdfOpened()
    class Failed(val title: String, val body: String) : PdfOpened()
}

/** Open a PDF at [place], or where it was left last time. */
fun MainActivity.showPdf(uri: Uri, name: String, gen: Int = openGeneration,
                         place: PdfPlace? = null) {
    val subtitle = "PDF · ${Strings["readOnly"]}"
    setScreen("loading", loadingView(name),
        makeTopBar(name, subtitle, { cancelOpen(gen) }, emptyList()), null)
    onBackAction = { cancelOpen(gen); true }
    val password = carriedPdfUnlock?.takeIf { it.uri == uri }?.password
    carriedPdfUnlock = null
    pdfExecutor.execute {
        if (gen != openGeneration || destroyed) return@execute
        breadcrumb("pdf", "open pdf", "renderer create")
        val opened = openPages(uri, password) { gen != openGeneration || destroyed }
        ui.post {
            if (gen != openGeneration || destroyed) {
                if (opened is PdfOpened.Ready) closePages(opened.pages)
                return@post
            }
            when (opened) {
                is PdfOpened.Failed -> failOpen(gen, opened.title, opened.body)
                is PdfOpened.Locked ->
                    if (PdfPages.canUnlock)
                        askPassword(uri, name, gen, place, wrong = password != null)
                    else failOpen(gen, Strings["passwordPdf"], Strings["passwordPdfBody"])
                is PdfOpened.Ready -> {
                    val at = place ?: PdfPlace(PdfLayout.Anchor.of(recentPosition(uri)))
                    val built = guard("build pdf screen") {
                        buildPdfScreen(uri, name, opened.pages,
                            opened.firstW, opened.firstH, at, password); true
                    }
                    if (built != true) { closePages(opened.pages); return@post }
                    addRecent(uri, name, Detect.Kind.PDF)
                    openFallbacks = emptyList()
                }
            }
        }
    }
}

private fun MainActivity.closePages(pages: PdfPages) {
    try { pdfExecutor.execute { pages.close() } }
    catch (_: java.util.concurrent.RejectedExecutionException) { }
}

/** On the PDF thread. A failure closes whatever was opened. */
private fun MainActivity.openPages(uri: Uri, password: String?,
                                   cancelled: () -> Boolean): PdfOpened {
    val fd = try {
        openSeekablePdf(uri, cancelled)
    } catch (e: SecurityException) {
        return PdfOpened.Failed(Strings["fileGone"], Strings["unsupportedBody"])
    } catch (e: TooLargeException) {
        return PdfOpened.Failed(Strings["tooLarge"], Strings["tooLargeBody"])
    } catch (e: Exception) {
        return PdfOpened.Failed(Strings["unsupported"], Strings["unsupportedBody"])
    }
    var pages: PdfPages? = null
    try {
        pages = PdfPages(fd, password)
        breadcrumb("pdf", "open pdf", "pages " + pages.count)
        if (pages.count > 0) {
            // A damaged first page must not hide the rest of the file.
            val (w, h) = try { pages.size(0) } catch (e: Exception) { null }
                ?: (PdfLogic.A4_W to PdfLogic.A4_H)
            return PdfOpened.Ready(pages, w, h)
        }
    } catch (e: SecurityException) {
        fd.closeQuietly()
        return PdfOpened.Locked
    } catch (e: OutOfMemoryError) {
        pages?.close(); fd.closeQuietly()
        return PdfOpened.Failed(Strings["tooLarge"], Strings["tooLargeBody"])
    } catch (e: Throwable) { }
    pages?.close(); fd.closeQuietly()
    return PdfOpened.Failed(Strings["unsupported"], Strings["pdfDamaged"])
}

private fun android.os.ParcelFileDescriptor.closeQuietly() =
    try { close() } catch (_: Exception) { }

/** A screen, not a dialog: rotation and a stray tap keep it open. */
private fun MainActivity.askPassword(uri: Uri, name: String, gen: Int,
                                     place: PdfPlace?, wrong: Boolean) {
    val input = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false; freezesText = false
        typeface = android.graphics.Typeface.DEFAULT // password fields default to mono
        hint = Strings["password"]
        textSize = Tokens.Type.label
        setTextColor(pal.text); setHintTextColor(pal.text3)
        textDirection = View.TEXT_DIRECTION_LTR
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        layoutDirection = uiLayoutDirection()
        minimumHeight = dp(Tokens.Size.touchMin.toFloat())
        setPadding(dp(Tokens.Space.page), 0, dp(Tokens.Space.page), 0)
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.pill); setColor(pal.surface)
            setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
        }
    }
    val open = {
        val typed = input.text.toString()
        if (typed.isNotEmpty() && gen == openGeneration) {
            hideKeyboard()
            carriedPdfUnlock = PdfUnlock(uri, typed)
            showPdf(uri, name, gen, place)
        }
    }
    input.setOnEditorActionListener { _, _, _ -> open(); true }
    val button = tv(Strings["open"], Tokens.Type.label, pal.onAccent, bold = true,
        gravity = Gravity.CENTER).apply {
        minimumHeight = dp(Tokens.Size.touchMin.toFloat())
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.pill); setColor(pal.accent)
        }
        foreground = stateLayerBg(Tokens.Radius.pill)
        m3Button(Strings["open"]); tooltipText = null
        setOnClickListener { open() }
    }
    fun full(top: Float) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }
    val form = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.section), dp(Tokens.Space.hero),
            dp(Tokens.Space.section), dp(Tokens.Space.section))
        addView(IconView(this@askPassword, "lock", pal.text2),
            LinearLayout.LayoutParams(dp(Tokens.Icon.hero), dp(Tokens.Icon.hero)).apply {
                gravity = Gravity.CENTER_HORIZONTAL })
        addView(tv(Strings["passwordPdf"], Tokens.Type.dialogTitle, pal.text, bold = true,
            gravity = Gravity.CENTER).apply { a11yHeading() }, full(Tokens.Space.xxxl))
        addView(tv(if (wrong) Strings["passwordWrong"] else Strings["passwordAsk"],
            Tokens.Type.body, if (wrong) pal.danger else pal.text2, gravity = Gravity.CENTER)
            .apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE },
            full(Tokens.Space.md))
        addView(input, full(Tokens.Space.section))
        addView(button, full(Tokens.Space.xl))
    }
    setScreen("pdfPassword", scrollable(readingColumn(form), bottomPad = 0),
        makeTopBar(name, "PDF", { cancelOpen(gen) }, emptyList()), null)
    onBackAction = { cancelOpen(gen); true }
    ui.postDelayed({ if (input.isAttachedToWindow) showKeyboard(input) },
        Tokens.Motion.screenMs)
}
