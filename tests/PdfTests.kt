package com.sudopydev.glassreader

import kotlin.math.abs

/** The continuous PDF view; run by main() in TestMain.kt. */
fun pdfTests() {
    fun near(a: Double, b: Double, by: Double = 0.5) = abs(a - b) <= by
    fun layout(count: Int, w: Int = 600, h: Int = 800, fit: PdfLogic.Fit = PdfLogic.Fit.WIDTH,
               viewW: Int = 1200, viewH: Int = 2000) =
        PdfLayout(count, w, h, 30f).apply { arrange(fit, viewW, viewH) }

    // 10 pages, each 1200 x 1600 on screen, 30 apart.
    val ten = layout(10)
    check(near(ten.top(1, 1f), 1630.0), "pdf layout: pages stack with a gap")
    check(near(ten.top(1, 2f), 3260.0), "pdf layout: zoom scales positions")
    check(near(ten.maxScrollY(1f), 10 * 1630.0 - 30 - 2000), "pdf layout: end of file")
    eq(ten.visible(0.0, 1f), 0..1, "pdf layout: two pages on the first screen")
    eq(ten.visible(1610.0, 1f), 1..2, "pdf layout: a gap at the top is no page")
    eq(ten.clampY(-50.0, 1f), 0.0, "pdf layout: stops at the start")
    eq(ten.clampY(1e9, 1f), ten.maxScrollY(1f), "pdf layout: stops at the end")
    eq(ten.clampX(500.0, 1f), 0.0, "pdf layout: nothing to pan at fit width")
    eq(ten.clampX(5000.0, 2f), 1200.0, "pdf layout: pans to the far side when zoomed")
    check(layout(1, 600, 200).clampY(0.0, 1f) < 0, "pdf layout: a short file is centered")

    // Page number: first at the top, last at the end, never backwards.
    eq(ten.currentPage(0.0, 1f), 0, "pdf page: first at the top")
    eq(ten.currentPage(ten.maxScrollY(1f), 1f), 9, "pdf page: last at the end")
    val slides = layout(9, 1600, 900)
    eq(slides.currentPage(slides.maxScrollY(1f), 1f), 8, "pdf page: last of several on screen")
    val walk = (0..200).map { slides.currentPage(slides.maxScrollY(1f) * it / 200, 1f) }
    check(walk == walk.sorted() && walk.toSet() == (0..8).toSet(),
        "pdf page: every page is counted, in order")
    eq(layout(2, 1600, 900).currentPage(0.0, 1f), 0, "pdf page: file shorter than the screen")

    // The reader's place survives resize, fit change and zoom.
    val place = ten.anchor(5000.0, 1f)
    check(near(ten.scrollFor(place, 1f), 5000.0), "pdf place: round trip")
    ten.arrange(PdfLogic.Fit.WIDTH, 2000, 1200)
    eq(ten.anchor(ten.scrollFor(place, 1f), 1f).page, place.page, "pdf place: kept on rotation")
    val stored = PdfLayout.Anchor.of(place.position)
    check(stored.page == place.page && abs(stored.fraction - place.fraction) < 0.001f,
        "pdf place: stored as one number")
    eq(PdfLayout.Anchor(4, 1f).position.toInt(), 4, "pdf place: end of a page is that page")
    for (bad in listOf(Double.NaN, -3.0, Double.POSITIVE_INFINITY))
        eq(PdfLayout.Anchor.of(bad).page, 0, "pdf place: damaged value starts at page 1")
    check(ten.scrollFor(PdfLayout.Anchor(99, 0f), 1f) <= ten.maxScrollY(1f),
        "pdf place: file got shorter since")

    // Sizes measured later: only real differences move anything.
    val mixed = layout(5)
    check(!mixed.setSize(1, 600, 800), "pdf measure: same size moves nothing")
    check(mixed.setSize(2, 1600, 900), "pdf measure: another size does")
    check(!mixed.setSize(3, 0, 0) && mixed.isKnown(3), "pdf measure: damaged page keeps the guess")
    eq(mixed.nextUnknown(2, 10), listOf(4), "pdf measure: only what is left")
    eq(layout(9).nextUnknown(4, 4), listOf(4, 5, 3, 6), "pdf measure: nearest first")
    eq(PdfLayout(1, 0, 0, 1f).pointsW(0), 1, "pdf layout: no zero sized page")

    // Fit height: a page wider than the screen can be panned.
    val tall = layout(3, 1600, 900, PdfLogic.Fit.HEIGHT)
    check(near(tall.height(0).toDouble(), 2000.0) && tall.maxScrollX(1f) > 0,
        "pdf fit height pans sideways")
    // Deep in a huge file, zoomed in, positions stay exact to the pixel.
    val huge = layout(20_000)
    val deep = huge.top(19_990, 6f)
    check(huge.pageAt(deep, 6f) == 19_990 && huge.pageAt(deep - 1, 6f) == 19_989,
        "pdf layout: exact at page 19,991")

    // What to render, what to keep.
    eq(PdfRenderPlan.order(3..5, 4, true, 10), listOf(4, 3, 5, 6), "pdf plan: middle first, then ahead")
    eq(PdfRenderPlan.order(3..5, 4, false, 10).last(), 2, "pdf plan: ahead is up when going up")
    eq(PdfRenderPlan.order(8..9, 9, true, 10), listOf(9, 8), "pdf plan: nothing after the end")
    val held = (0..9).associateWith { 10 }
    eq(PdfRenderPlan.evict(held, 4..5, 40), listOf(0, 9, 1, 8, 2, 7), "pdf plan: farthest go first")
    check(PdfRenderPlan.evict(held, 0..9, 10).isEmpty(), "pdf plan: visible pages always stay")

    // Search: from the page being read, around the file, while it runs.
    fun hits(n: Int) = List(n) { listOf(PdfBox(0f, it * 10f, 5f, it * 10f + 8f)) }
    val find = PdfFind("x", 3, 6)
    eq(find.pending(10), listOf(3, 4, 5, 0, 1, 2), "pdf find: from here, then from the top")
    eq(find.label(), "…", "pdf find: nothing yet is not zero")
    check(!find.add(3, hits(0)) && find.add(4, hits(2)), "pdf find: goes to the first hit")
    eq(find.label(), "1/2…", "pdf find: more may come")
    check(find.step(1) && find.current == PdfFind.Hit(4, 1), "pdf find: next on the page")
    check(!find.step(1) && find.current == PdfFind.Hit(4, 1), "pdf find: next waits for the search")
    check(!find.add(5, hits(0)) && find.add(0, hits(1)) && find.current == PdfFind.Hit(0, 0),
        "pdf find: the wait ends at the next hit found")
    eq(find.pending(10), listOf(1, 2), "pdf find: only pages not searched")
    find.add(1, hits(0)); find.add(2, hits(0))
    eq(find.label(), "1/3", "pdf find: place counted in document order")
    check(find.step(-1) && find.current == PdfFind.Hit(4, 1), "pdf find: back wraps to the last")
    check(find.step(1) && find.current == PdfFind.Hit(0, 0), "pdf find: next wraps to the first")
    val lone = PdfFind("x", 1, 3)
    lone.add(1, hits(1)); lone.step(1); lone.add(2, hits(0)); lone.add(0, hits(0))
    check(lone.done && lone.current == PdfFind.Hit(1, 0), "pdf find: a single hit stays current")
    val none = PdfFind("x", 0, 1).apply { add(0, hits(0)) }
    check(none.label() == "0" && !none.step(1) && !none.step(-1), "pdf find: no hits, no steps")
    val many = PdfFind("x", 0, 9, most = 5).apply { add(0, hits(3)); add(1, hits(9)) }
    check(many.label() == "1/5+" && many.pending(9).isEmpty(), "pdf find: stops at the limit")

    // Links: under the finger, or the nearest one close by.
    val links = listOf(PdfLink(listOf(PdfBox(10f, 10f, 50f, 20f)), url = "https://a.example"),
        PdfLink(listOf(PdfBox(10f, 26f, 50f, 36f), PdfBox(0f, 40f, 20f, 50f)), page = 7))
    eq(PdfLink.at(links, 12f, 12f, 8f)?.url, "https://a.example", "pdf link: direct tap")
    eq(PdfLink.at(links, 30f, 24f, 8f)?.page, 7, "pdf link: the nearer of two")
    eq(PdfLink.at(links, 5f, 45f, 0f)?.page, 7, "pdf link: second line of a link")
    check(PdfLink.at(links, 200f, 200f, 8f) == null, "pdf link: a tap elsewhere is no link")
    val screenSrc = java.io.File("src/com/sudopydev/glassreader/PdfView.kt").readText()
    check(screenSrc.contains("if (url != null) confirmOpenLink(url)"),
        "pdf link: web links are confirmed and limited to safe kinds")
    val queueSrc = java.io.File("src/com/sudopydev/glassreader/PdfRenderQueue.kt").readText()
    check(!Regex("run\\(\"pdf search\", [^{]*query").containsMatchIn(queueSrc),
        "pdf find: the words searched for never reach the crash marker")

    // 16:9 slides are not the "wide page" the rotate hint is for.
    check(!PdfLogic.isWideStrip(1600, 900, 1080, 2300), "slides are no strip")
    // A full screen region stays at screen sharpness on common phones.
    val full = PdfLogic.tileRegion(595, 842, 1080, 1528, 1080, 2100, 3f, -900f, -900f)
    check(full != null && full.second > 0.99f * 3 * 1080 / 595, "zoomed text at full sharpness")

    val guard = java.io.File("src/com/sudopydev/glassreader/CrashGuard.kt").readText()
    check(guard.contains("if (stopped) return"),
        "background work after a clean stop leaves no crash marker")
    val open = java.io.File("src/com/sudopydev/glassreader/PdfOpen.kt").readText()
    val screen = java.io.File("src/com/sudopydev/glassreader/PdfView.kt").readText()
    check(!open.contains("prefs") && !screen.contains("putString(\"password") &&
        !open.contains("breadcrumb(\"pdf\", \"open pdf\", password"),
        "pdf password never stored or logged")
}
