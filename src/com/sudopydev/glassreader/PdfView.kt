package com.sudopydev.glassreader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.max
import kotlin.math.min

fun MainActivity.showPdf(uri: Uri, name: String, gen: Int = openGeneration,
                         startPage: Int = 0) {
    setScreen("loading", loadingView(name),
        makeTopBar(name, "PDF · ${Strings["readOnly"]}", { showHome() }, emptyList()), null)
    onBackAction = { showHome(); true }

    io.execute {
        var fd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            fd = contentResolver.openFileDescriptor(uri, "r")
                ?: throw IllegalStateException("Cannot open PDF")
            renderer = PdfRenderer(fd)
            if (renderer.pageCount == 0) throw IllegalStateException("Empty PDF")
        } catch (e: SecurityException) {
            try { renderer?.close() } catch (_: Exception) {}
            try { fd?.close() } catch (_: Exception) {}
            ui.post {
                failOpen(gen, Strings["passwordPdf"], Strings["passwordPdfBody"])
            }
            return@execute
        } catch (e: Exception) {
            try { renderer?.close() } catch (_: Exception) {}
            try { fd?.close() } catch (_: Exception) {}
            ui.post {
                failOpen(gen, Strings["unsupported"],
                    Strings["unsupportedBody"] + "\n\n" + (e.message ?: ""))
            }
            return@execute
        }
        val pdf = renderer!!
        val fileDesc = fd!!
        ui.post {
            if (gen == openGeneration) {
                buildPdfScreen(uri, name, pdf, fileDesc, startPage)
                addRecent(uri, name, Detect.Kind.PDF)
                openFallbacks = emptyList()
            } else {
                // Stale open: close what we just opened, show nothing.
                try { pdf.close() } catch (_: Exception) {}
                try { fileDesc.close() } catch (_: Exception) {}
            }
        }
    }
}

private fun MainActivity.buildPdfScreen(
    uri: Uri, name: String, pdf: PdfRenderer, fd: ParcelFileDescriptor,
    startPage: Int = 0
) {
    var pageIndex = startPage.coerceIn(0, maxOf(pdf.pageCount - 1, 0))
    val closed = java.util.concurrent.atomic.AtomicBoolean(false)
    var invert = pal.dark
    var fitWidth = true
    // Render cache bounded by BYTES, not page count (big pages evict).
    val image = ImageView(this).apply {
        scaleType = ImageView.ScaleType.MATRIX
        setBackgroundColor(Tokens.transparent)
    }
    val renderLock = Any()
    val displayed = java.util.concurrent.atomic.AtomicReference<Bitmap?>(null)
    val deferredRecycle = ArrayList<Bitmap>()
    val cache = object : android.util.LruCache<Int, Bitmap>(LoadPolicy.PDF_CACHE_BYTES) {
        override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount
        override fun entryRemoved(evicted: Boolean, key: Int,
                                  oldValue: Bitmap, newValue: Bitmap?) {
            // Recycle evicted pages, but NEVER the bitmap on screen.
            if (oldValue === displayed.get()) {
                synchronized(deferredRecycle) { deferredRecycle.add(oldValue) }
            } else if (!oldValue.isRecycled) oldValue.recycle()
        }
    }
    fun setDisplayed(bmp: Bitmap) {
        displayed.set(bmp)
        image.setImageBitmap(bmp)
        synchronized(deferredRecycle) {
            val it = deferredRecycle.iterator()
            while (it.hasNext()) {
                val b = it.next()
                if (b !== bmp) { if (!b.isRecycled) b.recycle(); it.remove() }
            }
        }
        // prev is either still cached or was deferred above.
    }

    val pageLabel = tv("", Tokens.Type.pageLabel, pal.text2, mono = true, gravity = Gravity.CENTER)
    val matrix = Matrix()
    var baseScale = 1f
    var userScale = 1f
    var transX = 0f
    var transY = 0f

    fun applyMatrix() {
        val bmp = displayed.get() ?: cache.get(pageIndex) ?: return
        if (bmp.isRecycled) return
        val vw = max(image.width, 1).toFloat()
        val vh = max(image.height, 1).toFloat()
        baseScale = if (fitWidth) vw / bmp.width
        else min(vw / bmp.width, vh / bmp.height)
        val s = baseScale * userScale
        val contentW = bmp.width * s
        val contentH = bmp.height * s
        transX = if (contentW <= vw) (vw - contentW) / 2f
        else transX.coerceIn(vw - contentW, 0f)
        transY = if (contentH <= vh) (vh - contentH) / 2f
        else transY.coerceIn(vh - contentH, 0f)
        matrix.reset()
        matrix.postScale(s, s)
        matrix.postTranslate(transX, transY)
        image.imageMatrix = matrix
        image.colorFilter = if (invert) {
            ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f)))
        } else null
    }

    fun renderPage(index: Int, targetWidth: Int): Bitmap? {
        if (closed.get()) return null
        cache.get(index)?.let { return it }
        synchronized(renderLock) {
            if (closed.get()) return null
            cache.get(index)?.let { return it }
            return try {
                pdf.openPage(index).use { page ->
                    val (w, h) = PdfRenderPolicy.size(page.width, page.height, targetWidth)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    canvas.drawColor(Tokens.pageWhite)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    if (!closed.get()) cache.put(index, bmp)
                    bmp
                }
            } catch (e: OutOfMemoryError) { null }
            catch (e: Exception) { null }
        }
    }

    fun closeAll() {
        // Same lock as rendering: close can never race a page render.
        synchronized(renderLock) {
            if (closed.get()) return
            closed.set(true)
            try { pdf.close() } catch (_: Exception) {}
            try { fd.close() } catch (_: Exception) {}
        }
        cache.evictAll()
    }

    fun showPage(index: Int, resetZoom: Boolean = true) {
        pageIndex = index.coerceIn(0, pdf.pageCount - 1)
        if (resetZoom) { userScale = 1f; transX = 0f; transY = 0f }
        pageLabel.text = "${pageIndex + 1} / ${pdf.pageCount}"
        val targetW = (resources.displayMetrics.widthPixels * 1.6f).toInt()
        val cached = cache.get(pageIndex)
        if (cached != null) {
            setDisplayed(cached)
            image.post { applyMatrix() }
        }
        // Capture the wanted page BEFORE rendering: reading pageIndex
        // after the render mislabels a stale bitmap as the new page.
        val wanted = pageIndex
        io.execute {
            val bmp = renderPage(wanted, targetW)
            // prefetch neighbours of the captured page
            if (wanted + 1 < pdf.pageCount) renderPage(wanted + 1, targetW)
            if (wanted - 1 >= 0) renderPage(wanted - 1, targetW)
            ui.post {
                // Stale render never overwrites the current page.
                if (bmp != null && wanted == pageIndex && !closed.get()) {
                    setDisplayed(bmp)
                    applyMatrix()
                    refreshBackdrop?.invoke()
                }
            }
        }
    }

    // Pinch zoom + pan + swipe between pages at 1x
    val scaleDetector = ScaleGestureDetector(this,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val old = userScale
                userScale = (userScale * detector.scaleFactor).coerceIn(1f, 5f)
                val ratio = userScale / old
                transX = detector.focusX - (detector.focusX - transX) * ratio
                transY = detector.focusY - (detector.focusY - transY) * ratio
                applyMatrix()
                return true
            }
        })
    var lastX = 0f; var lastY = 0f; var downX = 0f; var downTime = 0L
    image.setOnTouchListener { _, event ->
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x; lastY = event.y; downX = event.x
                downTime = System.currentTimeMillis()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && userScale > 1.01f) {
                    transX += event.x - lastX
                    transY += event.y - lastY
                    applyMatrix()
                }
                lastX = event.x; lastY = event.y
            }
            MotionEvent.ACTION_UP -> {
                val dx = event.x - downX
                val dt = System.currentTimeMillis() - downTime
                if (userScale <= 1.01f && kotlin.math.abs(dx) > dp(Tokens.Motion.pageSwipeDp) && dt < 450) {
                    val rtl = Strings.hebrew
                    val forward = if (rtl) dx > 0 else dx < 0
                    if (forward && pageIndex < pdf.pageCount - 1) showPage(pageIndex + 1)
                    else if (!forward && pageIndex > 0) showPage(pageIndex - 1)
                } else if (dt < 220 && kotlin.math.abs(dx) < dp(Tokens.Space.xl)) {
                    // tap zones: edges turn page
                    when {
                        event.x < image.width * 0.22f && pageIndex > 0 ->
                            showPage(if (Strings.hebrew) pageIndex + 1 else pageIndex - 1)
                        event.x > image.width * 0.78f && pageIndex < pdf.pageCount - 1 ->
                            showPage(if (Strings.hebrew) pageIndex - 1 else pageIndex + 1)
                    }
                }
            }
        }
        true
    }

    val container = FrameLayout(this).apply {
        setPadding(0, topInset() + dp(Tokens.Space.xxs), 0, bottomInset())
        addView(image, matchParent())
    }

    lateinit var moreBtn: FrameLayout
    moreBtn = iconButton("more", Strings["more"]) {
        showMenu(moreBtn, listOf(
            MenuItem("PDF · ${pdf.pageCount} ${Strings["page"]} · ${Strings["readOnly"]}", "book", header = true) {},
            MenuItem(Strings["goToPage"], "book") {
                val input = EditText(this).apply {
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                    isSaveEnabled = false; freezesText = false
                    hint = "1–${pdf.pageCount}"
                    setText((pageIndex + 1).toString())
                    setSelection(text.length)
                    gravity = android.view.Gravity.CENTER
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    textDirection = View.TEXT_DIRECTION_LTR
                    textSize = Tokens.Type.headline
                    setBackgroundColor(Tokens.transparent)
                }
                showDialog(Strings["goToPage"], "", Strings["ok"], {
                    val target = input.text.toString().toIntOrNull()
                    if (target != null) showPage(target - 1)
                })
                // attach input into the dialog panel (last overlay child)
                val overlay = contentHost.getChildAt(contentHost.childCount - 1) as? FrameLayout
                val panel = overlay?.getChildAt(0) as? LinearLayout
                if (panel != null) {
                    input.setTextColor(pal.text); input.setHintTextColor(pal.text3)
                    input.postDelayed({
                        if (input.isAttachedToWindow) showKeyboard(input)
                    }, 260)
                    panel.addView(input, 1, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            },
            MenuItem(Strings["invert"] + if (invert) "  ✓" else "", "moon") {
                invert = !invert; applyMatrix()
            },
            MenuItem(Strings["fitWidth"] + if (fitWidth) "  ✓" else "", "wrap") {
                fitWidth = !fitWidth; userScale = 1f; transX = 0f; transY = 0f; applyMatrix()
            },
            MenuItem(Strings["share"], "share") { shareUri(uri, name, Detect.Kind.PDF) }
        ))
    }

    val top = makeTopBar(name, "PDF · ${pdf.pageCount} ${Strings["page"]} · ${Strings["readOnly"]}",
        { showHome() }, listOf(moreBtn))

    val bottom = makeBottomBar(listOf(
        bareIcon(if (Strings.hebrew) "chevR" else "chevL", Strings["previous"]) {
            showPage(if (Strings.hebrew) pageIndex + 1 else pageIndex - 1)
        },
        pageLabel,
        bareIcon(if (Strings.hebrew) "chevL" else "chevR", Strings["next"]) {
            showPage(if (Strings.hebrew) pageIndex - 1 else pageIndex + 1)
        }
    ))

    onBackAction = { showHome(); true }
    setScreen("pdf", container, top, bottom)
    // Leaving the screen (back, new intent, destroy) closes the
    // renderer under the render lock — no leak, no race.
    screenTeardown = { closeAll() }
    stateProvider = {
        android.os.Bundle().apply {
            putString("screen", "pdf")
            putString("uri", uri.toString())
            putString("name", name)
            putInt("page", pageIndex)
        }
    }
    image.post { showPage(pageIndex) }
}
