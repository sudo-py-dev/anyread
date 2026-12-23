package com.sudopydev.glassreader

import android.animation.ValueAnimator
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import kotlin.math.abs
import kotlin.math.max

/**
 * PDF viewer (v1.9.0 overhaul from user screenshot: wide landscape
 * table page as a tiny inverted strip, invisible top bar, reversed
 * "5 / 1" indicator).
 *
 * - White paper by default; invert is opt-in + remembered.
 * - Page centered, recomputed on every size change (rotation/resize).
 * - Fit width default; wide strip pages start at a readable zoom
 *   anchored to the start side, pan horizontally, hint chip offers
 *   rotate. Fit page / fit height in the menu, remembered.
 * - Pinch + double-tap zoom; sharp visible-region tile re-render
 *   after the gesture settles (bounded pixels), base bitmap below.
 * - Smooth page swipe at fit (drag follows finger), tap edge zones,
 *   prev/next pill, tap indicator / menu = go to page.
 * - Loading pill, never blank/black; render failure = clean dialog.
 */
fun MainActivity.showPdf(uri: Uri, name: String, gen: Int = openGeneration,
                         startPage: Int = 0) {
    setScreen("loading", loadingView(name),
        makeTopBar(name, "PDF · ${Strings["readOnly"]}", { cancelOpen(gen) }, emptyList()), null)
    onBackAction = { cancelOpen(gen); true }

    // All renderer work on the single PDF thread (v1.10.0).
    pdfExecutor.execute {
        breadcrumb("pdf", "open pdf", "renderer create")
        var fd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            fd = try {
                contentResolver.openFileDescriptor(uri, "r")
            } catch (e: SecurityException) {
                ui.post { failOpen(gen, Strings["fileGone"],
                    Strings["unsupportedBody"]) }
                return@execute
            } ?: throw IllegalStateException("Cannot open PDF")
            renderer = PdfRenderer(fd)
            if (renderer.pageCount == 0) throw IllegalStateException("Empty PDF")
            breadcrumb("pdf", "open pdf",
                "pages " + renderer.pageCount)
        } catch (e: SecurityException) {
            try { renderer?.close() } catch (_: Exception) {}
            try { fd?.close() } catch (_: Exception) {}
            ui.post {
                failOpen(gen, Strings["passwordPdf"], Strings["passwordPdfBody"])
            }
            return@execute
        } catch (e: OutOfMemoryError) {
            try { renderer?.close() } catch (_: Exception) {}
            try { fd?.close() } catch (_: Exception) {}
            ui.post { failOpen(gen, Strings["tooLarge"],
                Strings["tooLargeBody"]) }
            return@execute
        } catch (e: Throwable) {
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
        val pages = pdf.pageCount // read on PDF thread only
        ui.post {
            fun closeOnPdfThread() {
                try { pdfExecutor.execute {
                    breadcrumb("pdf", "close pdf", "pages " + pages)
                    try { pdf.close() } catch (_: Exception) {}
                    try { fileDesc.close() } catch (_: Exception) {}
                } } catch (_: java.util.concurrent.RejectedExecutionException) {
                    // Activity gone: the finalizer closes both.
                }
            }
            if (gen == openGeneration && !destroyed) {
                val built = guard("build pdf screen") {
                    buildPdfScreen(uri, name, pdf, fileDesc, pages,
                        startPage); true }
                if (built != true) { closeOnPdfThread(); return@post }
                addRecent(uri, name, Detect.Kind.PDF)
                openFallbacks = emptyList()
            } else closeOnPdfThread()
        }
    }
}

private data class RenderedPage(val bmp: Bitmap, val ptW: Int, val ptH: Int)

private fun MainActivity.buildPdfScreen(
    uri: Uri, name: String, pdf: PdfRenderer, fd: ParcelFileDescriptor,
    pageCount: Int, startPage: Int = 0
) {
    var pageIndex = startPage.coerceIn(0, maxOf(pageCount - 1, 0))
    val closed = java.util.concurrent.atomic.AtomicBoolean(false)
    // v1.9.0: NO invert by default (was pal.dark -> black void).
    var invert = PdfLogic.invertDefault(
        if (prefs.contains("pdfInvert")) prefs.getBoolean("pdfInvert", false)
        else null)
    var fit = PdfLogic.fitFromPref(prefs.getString("pdfFit", null))
    val renderLock = Any()
    val displayed = java.util.concurrent.atomic.AtomicReference<RenderedPage?>(null)
    var displayedPage = -1
    val deferredRecycle = ArrayList<Bitmap>()
    val cache = object : android.util.LruCache<Int, RenderedPage>(
        LoadPolicy.PDF_CACHE_BYTES) {
        override fun sizeOf(key: Int, value: RenderedPage): Int =
            value.bmp.byteCount
        override fun entryRemoved(evicted: Boolean, key: Int,
                                  oldValue: RenderedPage,
                                  newValue: RenderedPage?) {
            // Never recycle here (IO thread; may be displayed).
            synchronized(deferredRecycle) { deferredRecycle.add(oldValue.bmp) }
        }
    }

    var userScale = 1f
    var initialScale = 1f
    var transX = 0f
    var transY = 0f
    var swipeOffset = 0f
    var pendingInitial = true
    var tileBmp: Bitmap? = null
    var tilePage = -1
    var tileRect: PdfLogic.TileRect? = null
    var tileGen = 0
    var zoomAnimator: ValueAnimator? = null
    var flingAnimator: ValueAnimator? = null
    var pageAnimator: ValueAnimator? = null

    val invertFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f)))

    lateinit var canvas: View
    fun displayScale(): Float {
        val page = displayed.get() ?: return 1f
        val base = PdfLogic.baseScale(fit, page.bmp.width, page.bmp.height,
            max(canvas.width, 1), max(canvas.height, 1))
        return base * userScale
    }
    fun contentW(): Float = (displayed.get()?.bmp?.width ?: 0) * displayScale()
    fun contentH(): Float = (displayed.get()?.bmp?.height ?: 0) * displayScale()

    fun clampPan() {
        if (canvas.width <= 0 || canvas.height <= 0) return
        transX = PdfLogic.clampTrans(transX, contentW(), canvas.width.toFloat())
        transY = PdfLogic.clampTrans(transY, contentH(), canvas.height.toFloat())
    }

    /** Fresh page / fit change: smart start position. */
    fun positionInitial() {
        val page = displayed.get() ?: return
        if (canvas.width <= 0 || canvas.height <= 0) {
            pendingInitial = true; return
        }
        pendingInitial = false
        initialScale = PdfLogic.initialUserScale(fit, page.bmp.width,
            page.bmp.height, canvas.width, canvas.height)
        userScale = initialScale
        swipeOffset = 0f
        val cw = contentW(); val ch = contentH()
        transX = if (initialScale > 1f)
            PdfLogic.startTrans(cw, canvas.width.toFloat(), Strings.hebrew)
        else PdfLogic.clampTrans(0f, cw, canvas.width.toFloat())
        transY = PdfLogic.topTrans(ch, canvas.height.toFloat())
        canvas.invalidate()
    }

    fun clearTile() {
        tileGen++
        val old = tileBmp
        tileBmp = null; tilePage = -1; tileRect = null
        if (old != null && !old.isRecycled) old.recycle()
    }

    // ---- sharp tile re-render at zoom (bounded, debounced) ----
    var tileRunnable: Runnable? = null
    fun scheduleTile() {
        tileRunnable?.let { ui.removeCallbacks(it) }
        if (!PdfLogic.tileWorthIt(userScale)) return
        val r = Runnable {
            val page = displayed.get() ?: return@Runnable
            if (closed.get() || displayedPage != pageIndex) return@Runnable
            if (canvas.width <= 0 || canvas.height <= 0) return@Runnable
            val region = PdfLogic.tileRegion(page.ptW, page.ptH,
                page.bmp.width, page.bmp.height, canvas.width, canvas.height,
                displayScale(), transX, transY) ?: return@Runnable
            val (rect, scale) = region
            // Already sharp for (nearly) this region?
            if (tilePage == pageIndex && tileRect == rect &&
                tileBmp != null && !tileBmp!!.isRecycled) return@Runnable
            val gen = ++tileGen
            val wanted = pageIndex
            pdfExecutor.execute {
                breadcrumb("pdf", "pdf tile render",
                    "page " + (wanted + 1) + " of " + pageCount +
                    " rect " + rect.width + "x" + rect.height +
                    "pt scale " + scale)
                var bmp: Bitmap? = null
                synchronized(renderLock) {
                    if (!closed.get()) {
                        bmp = try {
                            pdf.openPage(wanted).use { p ->
                                val (tw, th) = PdfLogic.tileBitmapSize(rect, scale)
                                val b = Bitmap.createBitmap(tw, th,
                                    Bitmap.Config.ARGB_8888)
                                Canvas(b).drawColor(Tokens.pageWhite)
                                val m = Matrix()
                                m.postScale(scale, scale)
                                m.postTranslate(-rect.left * scale,
                                    -rect.top * scale)
                                p.render(b, Rect(0, 0, tw, th), m,
                                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                b
                            }
                        } catch (e: Throwable) { null }
                    }
                }
                ui.post {
                    if (closed.get() || gen != tileGen ||
                        wanted != pageIndex || bmp == null ||
                        bmp!!.isRecycled) {
                        if (bmp != null && !bmp!!.isRecycled) bmp!!.recycle()
                        return@post
                    }
                    val old = tileBmp
                    tileBmp = bmp; tilePage = wanted; tileRect = rect
                    if (old != null && old !== bmp && !old.isRecycled)
                        old.recycle()
                    canvas.invalidate()
                }
            }
        }
        tileRunnable = r
        ui.postDelayed(r, 180)
    }

    // ---- canvas ----
    val pagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pal.shadow; style = Paint.Style.FILL
    }
    val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pal.divider; style = Paint.Style.STROKE
        strokeWidth = dpF(Tokens.Space.hairline)
    }
    canvas = object : View(this) {
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            // Rotation/resize/insets: page re-centers, never a stale
            // matrix strip in a corner (v1.9.0 screenshot).
            if (pendingInitial) positionInitial()
            else { clampPan(); invalidate(); scheduleTile() }
        }
        override fun onDraw(c: Canvas) {
            val page = displayed.get() ?: return
            val bmp = page.bmp
            if (bmp.isRecycled) return
            val s = displayScale()
            val left = transX + swipeOffset
            val top = transY
            val dest = RectF(left, top, left + bmp.width * s,
                top + bmp.height * s)
            // Paper shadow + edge so page bounds read on the grey bg.
            val sh = dpF(Tokens.Space.sm)
            c.drawRect(dest.left, dest.top + sh, dest.right,
                dest.bottom + sh, shadowPaint)
            pagePaint.colorFilter = if (invert) invertFilter else null
            c.drawBitmap(bmp, null, dest, pagePaint)
            // Sharp tile over the base, aligned by current transform
            // (stays correct through pan/zoom, only resolution ages).
            val tb = tileBmp; val tr = tileRect
            if (tb != null && tr != null && tilePage == displayedPage &&
                !tb.isRecycled && page.ptW > 0) {
                val pxPerPt = bmp.width.toFloat() / page.ptW
                val tl = left + tr.left * pxPerPt * s
                val tt = top + tr.top * pxPerPt * s
                val td = RectF(tl, tt,
                    tl + tr.width * pxPerPt * s,
                    tt + tr.height * pxPerPt * s)
                c.save()
                c.clipRect(dest)
                c.drawBitmap(tb, null, td, pagePaint)
                c.restore()
            }
            c.drawRect(dest, edgePaint)
        }
    }
    canvas.contentDescription = name

    // ---- loading pill + wide hint ----
    val spinner = ProgressBar(this).apply {
        indeterminateTintList =
            android.content.res.ColorStateList.valueOf(pal.text)
    }
    val loadingPill = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.xl), dp(Tokens.Space.lg),
            dp(Tokens.Space.xl), dp(Tokens.Space.lg))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.pill); setColor(pal.surface)
            setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
        }
        addView(spinner, LinearLayout.LayoutParams(
            dp(Tokens.Icon.pill), dp(Tokens.Icon.pill)))
        addView(space(dp(Tokens.Space.lg), 1))
        addView(tv(Strings["loadingPage"], Tokens.Type.body, pal.text))
        visibility = View.GONE
    }
    var hintDismissed = prefs.getBoolean("pdfWideHintSeen", false)
    lateinit var hintChip: LinearLayout
    fun rotateView() {
        val landscape = resources.configuration.orientation ==
            Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (landscape)
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }
    hintChip = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = uiLayoutDirection()
        setPadding(dp(Tokens.Space.xl), dp(Tokens.Space.md),
            dp(Tokens.Space.md), dp(Tokens.Space.md))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.pill); setColor(pal.surface)
            setStroke(dp(Tokens.Space.hairline), pal.searchStroke)
        }
        addView(IconView(this@buildPdfScreen, "rotate", pal.text),
            LinearLayout.LayoutParams(dp(Tokens.Icon.small),
                dp(Tokens.Icon.small)))
        addView(space(dp(Tokens.Space.md), 1))
        addView(tv(Strings["widePageHint"], Tokens.Type.small, pal.text))
        val close = FrameLayout(this@buildPdfScreen).apply {
            m3Button(Strings["cancel"])
            addView(IconView(this@buildPdfScreen, "close", pal.text2),
                FrameLayout.LayoutParams(dp(Tokens.Icon.small),
                    dp(Tokens.Icon.small), Gravity.CENTER))
            setOnClickListener {
                hintDismissed = true
                prefs.edit().putBoolean("pdfWideHintSeen", true).apply()
                hintChip.visibility = View.GONE
            }
        }
        addView(close, LinearLayout.LayoutParams(
            dp(Tokens.Size.touchMin.toFloat()),
            dp(Tokens.Size.touchMin.toFloat())))
        visibility = View.GONE
        m3Button(Strings["rotateView"])
        setOnClickListener { rotateView() }
    }
    fun refreshHint() {
        val page = displayed.get()
        val show = !hintDismissed && page != null && canvas.width > 0 &&
            PdfLogic.isWideStrip(page.bmp.width, page.bmp.height,
                canvas.width, canvas.height)
        hintChip.visibility = if (show) View.VISIBLE else View.GONE
    }

    val pageLabel = tv("", Tokens.Type.pageLabel, pal.text2, mono = true,
        gravity = Gravity.CENTER).apply {
        // Indicator is always LTR "1 / 5", even in Hebrew UI.
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        textDirection = View.TEXT_DIRECTION_LTR
    }

    fun setDisplayed(page: RenderedPage, index: Int) {
        if (page.bmp.isRecycled) return
        displayed.set(page)
        displayedPage = index
        synchronized(deferredRecycle) {
            val it = deferredRecycle.iterator()
            while (it.hasNext()) {
                val b = it.next()
                if (b !== page.bmp) {
                    if (!b.isRecycled) b.recycle(); it.remove()
                }
            }
        }
        loadingPill.visibility = View.GONE
        positionInitial()
        refreshHint()
        scheduleTile()
    }

    fun renderPage(index: Int, targetWidth: Int): RenderedPage? {
        if (closed.get()) return null
        cache.get(index)?.let { return it }
        synchronized(renderLock) {
            if (closed.get()) return null
            cache.get(index)?.let { return it }
            return try {
                pdf.openPage(index).use { page ->
                    if (page.width <= 0 || page.height <= 0 ||
                        page.width > 20000 || page.height > 20000)
                        return@use null
                    val (w, h) = PdfRenderPolicy.size(page.width,
                        page.height, targetWidth)
                    breadcrumb("pdf", "pdf render",
                        "page " + (index + 1) + " of " + pageCount +
                        " pt " + page.width + "x" + page.height +
                        " bmp " + w + "x" + h)
                    val bmp = Bitmap.createBitmap(w, h,
                        Bitmap.Config.ARGB_8888)
                    Canvas(bmp).drawColor(Tokens.pageWhite)
                    page.render(bmp, null, null,
                        PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val rendered = RenderedPage(bmp, page.width, page.height)
                    if (!closed.get() &&
                        bmp.byteCount < LoadPolicy.PDF_CACHE_BYTES)
                        cache.put(index, rendered)
                    rendered
                }
            } catch (e: OutOfMemoryError) { null }
            catch (e: Throwable) { null }
        }
    }

    fun closeAll() {
        zoomAnimator?.cancel(); flingAnimator?.cancel()
        tileRunnable?.let { ui.removeCallbacks(it) }
        if (!closed.compareAndSet(false, true)) return
        pageAnimator?.cancel()
        // Close queued on the PDF thread: serialized after any
        // in-flight native render, never blocks the UI thread.
        try {
            pdfExecutor.execute {
                breadcrumb("pdf", "close pdf", "pages " + pageCount)
                try { pdf.close() } catch (_: Exception) {}
                try { fd.close() } catch (_: Exception) {}
            }
        } catch (_: Exception) { }
        cache.evictAll()
        clearTile()
        // Undo any rotate-view lock when leaving the PDF.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    fun updatePageLabel() {
        pageLabel.text = PdfLogic.indicator(pageIndex, pageCount)
        // The label is also the go-to-page button: say both.
        pageLabel.contentDescription = Strings["pageOf"]
            .format(pageIndex + 1, pageCount) + ", " + Strings["goToPage"]
    }

    var renderFailedShown = false
    fun showPage(index: Int) {
        if (closed.get()) return
        lastAction = "pdf page"
        pageIndex = index.coerceIn(0, pageCount - 1)
        swipeOffset = 0f
        clearTile()
        updatePageLabel()
        val targetW = minOf(
            (resources.displayMetrics.widthPixels * 1.6f).toInt(), 1600)
        val cached = cache.get(pageIndex)
        if (cached != null) {
            setDisplayed(cached, pageIndex)
            return
        }
        // Keep the old page visible under a loading pill; first page
        // shows the pill over the clean background. Never blank.
        loadingPill.visibility = View.VISIBLE
        val wanted = pageIndex
        pdfExecutor.execute {
            // No neighbour prefetch (v1.10.0): one native render at
            // a time, minimum memory; page turn renders on demand.
            val rendered = renderPage(wanted, targetW)
            ui.post {
                if (closed.get() || wanted != pageIndex) return@post
                if (rendered != null && !rendered.bmp.isRecycled) {
                    setDisplayed(rendered, wanted)
                } else if (displayed.get() == null && !renderFailedShown) {
                    renderFailedShown = true
                    loadingPill.visibility = View.GONE
                    showHome()
                    showDialog(Strings["unsupported"],
                        Strings["pdfRenderFailed"], Strings["ok"], {}, null)
                } else {
                    // Keep indicator honest: old page still shown.
                    loadingPill.visibility = View.GONE
                    if (displayedPage >= 0) {
                        pageIndex = displayedPage
                        updatePageLabel()
                    }
                }
            }
        }
    }

    fun animateZoomTo(targetScale: Float, focusX: Float, focusY: Float) {
        val fromScale = userScale
        val fromX = transX; val fromY = transY
        val ratio = targetScale / max(fromScale, 0.01f)
        var toX = focusX - (focusX - fromX) * ratio
        var toY = focusY - (focusY - fromY) * ratio
        if (!motionEnabled()) {
            userScale = targetScale; transX = toX; transY = toY
            clampPan(); canvas.invalidate(); scheduleTile(); return
        }
        zoomAnimator?.cancel()
        zoomAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Tokens.Motion.menuMs
            interpolator = enterInterpolator()
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                userScale = fromScale + (targetScale - fromScale) * t
                transX = fromX + (toX - fromX) * t
                transY = fromY + (toY - fromY) * t
                clampPan(); canvas.invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    scheduleTile()
                }
            })
            start()
        }
    }

    fun animateSwipeBack() {
        if (!motionEnabled()) { swipeOffset = 0f; canvas.invalidate(); return }
        val from = swipeOffset
        ValueAnimator.ofFloat(from, 0f).apply {
            duration = Tokens.Motion.swipeReturnMs
            interpolator = enterInterpolator()
            addUpdateListener { a ->
                swipeOffset = a.animatedValue as Float
                canvas.invalidate()
            }
            start()
        }
    }

    fun animateSwipeToPage(dir: Int) {
        // Tapping "next" faster than the slide: land on that page first,
        // so every tap counts.
        pageAnimator?.end()
        val target = pageIndex + dir
        if (target !in 0 until pageCount) { animateSwipeBack(); return }
        if (!motionEnabled()) { swipeOffset = 0f; showPage(target); return }
        val from = swipeOffset
        val to = if (dir > 0) {
            if (Strings.hebrew) canvas.width.toFloat()
            else -canvas.width.toFloat()
        } else {
            if (Strings.hebrew) -canvas.width.toFloat()
            else canvas.width.toFloat()
        }
        pageAnimator = ValueAnimator.ofFloat(from, to).apply {
            duration = Tokens.Motion.exitMs
            interpolator = exitInterpolator()
            addUpdateListener { a ->
                swipeOffset = a.animatedValue as Float
                canvas.invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    pageAnimator = null
                    swipeOffset = 0f
                    showPage(target)
                }
            })
            start()
        }
    }

    // ---- gestures: pinch, double-tap, pan, swipe, tap zones ----
    val scaleDetector = ScaleGestureDetector(this,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val old = userScale
                userScale = PdfLogic.clampUserScale(
                    userScale * detector.scaleFactor)
                val ratio = userScale / max(old, 0.01f)
                transX = detector.focusX - (detector.focusX - transX) * ratio
                transY = detector.focusY - (detector.focusY - transY) * ratio
                clampPan(); canvas.invalidate()
                return true
            }
            override fun onScaleEnd(detector: ScaleGestureDetector) {
                scheduleTile()
            }
        })
    val gestureDetector = GestureDetector(this,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                when {
                    // Zoomed past start: back to start position.
                    userScale > initialScale + 0.05f -> {
                        animateZoomTo(initialScale, e.x, e.y)
                        canvas.postDelayed({ positionInitial() },
                            Tokens.Motion.menuMs + 20)
                    }
                    // Smart-wide start: double-tap shows full width.
                    initialScale > 1.05f && userScale > 1.05f ->
                        animateZoomTo(1f, e.x, e.y)
                    // At fit: zoom in at the tap point.
                    else -> animateZoomTo(
                        PdfLogic.doubleTapTarget(userScale), e.x, e.y)
                }
                return true
            }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (userScale > initialScale + 0.05f) return true
                val rtl = Strings.hebrew
                when {
                    e.x < canvas.width * 0.22f ->
                        animateSwipeToPage(if (rtl) 1 else -1)
                    e.x > canvas.width * 0.78f ->
                        animateSwipeToPage(if (rtl) -1 else 1)
                }
                return true
            }
        })

    var lastX = 0f; var lastY = 0f; var downX = 0f; var downY = 0f
    var mode = 0 // 0 undecided, 1 pan, 2 swipe
    var tracker: VelocityTracker? = null
    canvas.setOnTouchListener { _, event ->
        if (closed.get()) return@setOnTouchListener true
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                flingAnimator?.cancel()
                pageAnimator?.end()
                lastX = event.x; lastY = event.y
                downX = event.x; downY = event.y; mode = 0
                tracker?.recycle()
                tracker = VelocityTracker.obtain()
                tracker?.addMovement(event)
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(event)
                if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                    val dx = event.x - downX; val dy = event.y - downY
                    if (mode == 0 && (abs(dx) > dp(Tokens.Space.lg) ||
                            abs(dy) > dp(Tokens.Space.lg))) {
                        val canPanX = contentW() > canvas.width + 2
                        mode = if (abs(dx) > abs(dy) && !canPanX &&
                            userScale <= initialScale + 0.05f) 2 else 1
                    }
                    when (mode) {
                        1 -> {
                            transX += event.x - lastX
                            transY += event.y - lastY
                            clampPan(); canvas.invalidate()
                        }
                        2 -> {
                            var off = dx
                            val atStart = pageIndex == 0
                            val atEnd = pageIndex == pageCount - 1
                            val rtl = Strings.hebrew
                            // Resistance past first/last page.
                            if ((atStart && ((rtl && off < 0) || (!rtl && off > 0))) ||
                                (atEnd && ((rtl && off > 0) || (!rtl && off < 0))))
                                off *= 0.35f
                            swipeOffset = off
                            canvas.invalidate()
                        }
                    }
                }
                lastX = event.x; lastY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracker?.addMovement(event)
                tracker?.computeCurrentVelocity(1000)
                val vx = tracker?.xVelocity ?: 0f
                val vy = tracker?.yVelocity ?: 0f
                when (mode) {
                    2 -> {
                        val dir = PdfLogic.swipePage(swipeOffset, vx,
                            dpF(Tokens.Motion.pageSwipeDp), Strings.hebrew)
                        if (dir != 0 &&
                            event.actionMasked == MotionEvent.ACTION_UP &&
                            pageIndex + dir in 0 until pageCount)
                            animateSwipeToPage(dir)
                        else animateSwipeBack()
                    }
                    1 -> {
                        // Momentum fling, clamped to pan bounds.
                        if (abs(vx) > 350f || abs(vy) > 350f) {
                            val startX = transX; val startY = transY
                            flingAnimator?.cancel()
                            flingAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                                duration = Tokens.Motion.screenMs
                                interpolator = enterInterpolator()
                                addUpdateListener { a ->
                                    val t = a.animatedValue as Float
                                    val decay = t * (2f - t)
                                    transX = startX + vx * 0.22f * decay
                                    transY = startY + vy * 0.22f * decay
                                    clampPan(); canvas.invalidate()
                                }
                                addListener(object :
                                    android.animation.AnimatorListenerAdapter() {
                                    override fun onAnimationEnd(
                                        animation: android.animation.Animator) {
                                        scheduleTile()
                                    }
                                })
                                start()
                            }
                        } else scheduleTile()
                    }
                }
                mode = 0
                tracker?.recycle(); tracker = null
            }
        }
        true
    }

    val container = FrameLayout(this).apply {
        setBackgroundColor(pal.bg)
        setPadding(0, topInset() + dp(Tokens.Space.xxs), 0, bottomInset())
        addView(canvas, matchParent())
        addView(loadingPill, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(hintChip, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(Tokens.Space.md)
        })
    }

    container.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        refreshHint()
    }

    fun goToPageDialog() {
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            importantForAutofill =
                View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            isSaveEnabled = false; freezesText = false
            hint = "1–${pageCount}"
            setText((pageIndex + 1).toString())
            setSelection(text.length)
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            textDirection = View.TEXT_DIRECTION_LTR
            textSize = Tokens.Type.headline
            setBackgroundColor(Tokens.transparent)
        }
        input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        input.minimumHeight = dp(Tokens.Size.touchMin.toFloat())
        input.setTextColor(pal.text); input.setHintTextColor(pal.text3)
        showDialog(Strings["goToPage"], "", Strings["ok"], {
            val target = input.text.toString().toIntOrNull()
            if (target != null) showPage(target - 1)
        }, content = input)
        input.postDelayed({
            if (input.isAttachedToWindow) { input.selectAll(); showKeyboard(input) }
        }, Tokens.Motion.dialogMs)
    }
    pageLabel.m3Button(Strings["goToPage"])
    pageLabel.tooltipText = null
    pageLabel.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    pageLabel.setOnClickListener { goToPageDialog() }

    fun setFit(next: PdfLogic.Fit) {
        fit = next
        prefs.edit().putString("pdfFit", PdfLogic.fitToPref(next)).apply()
        clearTile()
        positionInitial()
        refreshHint()
        scheduleTile()
    }

    lateinit var moreBtn: FrameLayout
    moreBtn = iconButton("more", Strings["more"]) {
        showMenu(moreBtn, listOf(
            MenuItem("PDF · ${pageCount} ${Strings["page"]} · " +
                Strings["readOnly"], "book", header = true) {},
            MenuItem(Strings["goToPage"], "book") { goToPageDialog() },
            MenuItem(Strings["fitWidth"], "wrap",
                checked = fit == PdfLogic.Fit.WIDTH) {
                setFit(PdfLogic.Fit.WIDTH)
            },
            MenuItem(Strings["fitPage"], "fit",
                checked = fit == PdfLogic.Fit.PAGE) {
                setFit(PdfLogic.Fit.PAGE)
            },
            MenuItem(Strings["fitHeight"], "slides",
                checked = fit == PdfLogic.Fit.HEIGHT) {
                setFit(PdfLogic.Fit.HEIGHT)
            },
            MenuItem(Strings["rotateView"], "rotate") { rotateView() },
            MenuItem(Strings["invert"], "moon", checked = invert) {
                invert = !invert
                prefs.edit().putBoolean("pdfInvert", invert).apply()
                canvas.invalidate()
            },
            MenuItem(Strings["share"], "share") {
                shareUri(uri, name, Detect.Kind.PDF)
            }
        ))
    }

    val top = makeTopBar(name,
        "PDF · ${pageCount} ${Strings["page"]} · ${Strings["readOnly"]}",
        { showHome() }, listOf(moreBtn)).apply {
        // Always-visible top bar over a solid strip (v1.9.0): back,
        // title and menu can never vanish into the page/background.
        setBackgroundColor(pal.bg)
        elevation = dpF(Tokens.Elevation.segmented)
    }

    val bottom = makeBottomBar(listOf(
        bareIcon(if (Strings.hebrew) "chevR" else "chevL",
            Strings["previous"]) {
            animateSwipeToPage(-1)
        },
        pageLabel,
        bareIcon(if (Strings.hebrew) "chevL" else "chevR",
            Strings["next"]) {
            animateSwipeToPage(1)
        }
    ))

    onBackAction = { showHome(); true }
    setScreen("pdf", container, top, bottom)
    screenTeardown = { closeAll() }
    stateProvider = {
        android.os.Bundle().apply {
            putString("screen", "pdf")
            putString("uri", uri.toString())
            putString("name", name)
            putInt("page", pageIndex)
        }
    }
    canvas.post { showPage(pageIndex) }
}
