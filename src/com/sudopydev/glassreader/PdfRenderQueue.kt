package com.sudopydev.glassreader

import android.graphics.Bitmap
import android.os.Handler
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/**
 * Turns "this is on screen" into bitmaps. One native call runs at a time
 * and the next job is chosen only when it returns, from what is on screen
 * by then: pages flung past are never rendered. All state lives on the UI
 * thread, so a bitmap is recycled only when nothing can be drawing it.
 */
class PdfRenderQueue(private val pages: PdfPages, private val layout: PdfLayout,
                     private val worker: Executor, private val ui: Handler,
                     private val crumb: (action: String, detail: String) -> Unit,
                     private val changed: () -> Unit,
                     private val measured: (List<Pair<Int, Pair<Int, Int>?>>) -> Unit,
                     /** Search went on; true when the current hit moved. */
                     private val searched: (Boolean) -> Unit) {
    class Tile(val bitmap: Bitmap, val rect: PdfLogic.TileRect, val scale: Float)

    /** The part of a page on screen, drawn sharper than its base. */
    class TileWish(val page: Int, val rect: PdfLogic.TileRect, val scale: Float)

    private val bases = HashMap<Int, Bitmap>()
    private val tiles = HashMap<Int, Tile>()
    private val failed = HashSet<Int>()
    /** Rendered below full size for lack of memory: not tried again. */
    private val softened = HashSet<Int>()
    private val noTile = HashSet<Int>()
    private var visible = IntRange.EMPTY
    private var wanted: List<Int> = emptyList()
    private var wishes: List<TileWish> = emptyList()
    private val links = HashMap<Int, List<PdfLink>>()
    private var running = false
    private var closed = false

    fun base(page: Int): Bitmap? = bases[page]
    fun tile(page: Int): Tile? = tiles[page]
    fun hasFailed(page: Int) = page in failed
    fun links(page: Int): List<PdfLink> = links[page] ?: emptyList()

    /** The search in progress; null when there is none. */
    var find: PdfFind? = null
        set(value) { field = value; next() }

    /** What the screen shows now. [wanted] is in order of importance. */
    fun request(visible: IntRange, wanted: List<Int>, wishes: List<TileWish>) {
        this.visible = visible; this.wanted = wanted; this.wishes = wishes
        next()
    }

    /** Sharp parts of pages no longer shown enlarged. */
    fun keepTiles(needed: (Int) -> Boolean) {
        for (page in tiles.keys.filter { !needed(it) }) tiles.remove(page)?.bitmap?.recycle()
    }

    fun retry(page: Int) { failed.remove(page); next() }

    private fun sizeFor(page: Int): Pair<Int, Int> = PdfRenderPolicy.size(
        layout.pointsW(page), layout.pointsH(page), layout.width(page).toInt())

    private fun missing(page: Int): Boolean {
        if (page in failed) return false
        val have = bases[page] ?: return true
        if (page in softened) return false
        // Rounding and small resizes are not worth a new render.
        return PdfRenderPlan.needsTile(have.width, sizeFor(page).first.toFloat())
    }

    /** A page off screen is fetched only into memory nobody else needs. */
    private fun fits(page: Int): Boolean {
        if (page in visible) return true
        val (w, h) = sizeFor(page)
        val held = visible.sumOf { (bases[it]?.byteCount ?: 0).toLong() }
        return held + w.toLong() * h * 4 <= LoadPolicy.PDF_CACHE_BYTES
    }

    private fun next() {
        if (closed || running) return
        val page = wanted.firstOrNull { missing(it) && fits(it) }
        val wish = wishes.firstOrNull { it.page !in noTile && !alreadySharp(it) }
        val unread = if (PdfPages.isModern) visible.firstOrNull {
            it !in links && it !in failed } else null
        val search = find?.takeIf { !it.done }
        when {
            page != null && page in visible -> renderBase(page)
            wish != null -> renderTile(wish)
            unread != null -> readLinks(unread)
            page != null -> renderBase(page)
            search != null -> searchOn(search)
            else -> measure()
        }
    }

    private fun alreadySharp(wish: TileWish): Boolean {
        val have = tiles[wish.page] ?: return false
        return have.rect == wish.rect && have.scale == wish.scale
    }

    private fun renderBase(page: Int) {
        val (w, h) = sizeFor(page)
        run("pdf render", "page ${page + 1} of ${layout.count} bmp ${w}x$h",
            { renderOrShrink(page, w, h) }) { bitmap ->
            if (bitmap == null) failed.add(page)
            else {
                if (bitmap.width < w) softened.add(page) else softened.remove(page)
                bases.put(page, bitmap)?.recycle()
                for (old in PdfRenderPlan.evict(bases.mapValues { it.value.byteCount },
                    visible, LoadPolicy.PDF_CACHE_BYTES))
                    if (old != page) bases.remove(old)?.recycle()
            }
            changed()
        }
    }

    /** Out of memory: a softer page beats none. */
    private fun renderOrShrink(page: Int, w: Int, h: Int): Bitmap? = try {
        pages.render(page, w, h)
    } catch (e: OutOfMemoryError) {
        pages.render(page, maxOf(1, w / 2), maxOf(1, h / 2))
    }

    private fun renderTile(wish: TileWish) {
        run("pdf tile render", "page ${wish.page + 1} of ${layout.count} rect " +
            "${wish.rect.width}x${wish.rect.height}pt scale ${wish.scale}",
            { pages.renderPart(wish.page, wish.rect, wish.scale) }) { bitmap ->
            // Without the sharp part the base still shows the page.
            if (bitmap == null) noTile.add(wish.page)
            else if (wishes.none { it.page == wish.page }) bitmap.recycle()
            else tiles.put(wish.page, Tile(bitmap, wish.rect, wish.scale))?.bitmap?.recycle()
            changed()
        }
    }

    private fun readLinks(page: Int) {
        run("pdf links", "page ${page + 1} of ${layout.count}", { pages.links(page) }) {
            links[page] = it ?: emptyList()
        }
    }

    /** A slice of the search, then the screen gets its turn again. */
    private fun searchOn(search: PdfFind) {
        val batch = search.pending(LoadPolicy.PDF_SEARCH_BATCH)
        run("pdf search", "from page ${batch.first() + 1} of ${layout.count}", {
            val until = System.nanoTime() + LoadPolicy.PDF_SEARCH_SLICE_MS * 1_000_000
            val out = ArrayList<Pair<Int, List<List<PdfBox>>>>()
            for (page in batch) {
                // A page that cannot be read has no matches; go on.
                out.add(page to try { pages.search(page, search.query) }
                    catch (e: Exception) { emptyList() })
                if (System.nanoTime() > until) break
            }
            out
        }) { results ->
            if (search !== find) return@run
            val pagesRead = results ?: batch.map { it to emptyList<List<PdfBox>>() }
            // Every page is added, whether or not an earlier one moved the hit.
            searched(pagesRead.count { (page, hits) -> search.add(page, hits) } > 0)
        }
    }

    private fun measure() {
        val from = if (visible.isEmpty()) 0 else visible.first
        val batch = layout.nextUnknown(from, PdfRenderPlan.MEASURE_BATCH)
        if (batch.isEmpty()) return
        run("pdf measure", "from page ${batch.first() + 1} of ${layout.count}", {
            batch.map { page ->
                page to try { pages.size(page) } catch (e: Exception) { null }
            }
        }) { sizes ->
            measured(sizes ?: batch.map { it to null })
        }
    }

    private fun <T> run(action: String, detail: String, job: () -> T?, done: (T?) -> Unit) {
        running = true
        try {
            worker.execute {
                crumb(action, detail)
                val result = try { job() } catch (e: Throwable) { null }
                ui.post {
                    running = false
                    if (closed) (result as? Bitmap)?.recycle()
                    else { done(result); next() }
                }
            }
        } catch (e: RejectedExecutionException) { running = false }
    }

    /** The outgoing screen may still be sliding away, so its bitmaps are
     *  left to the garbage collector instead of being recycled here. */
    fun close() {
        if (closed) return
        closed = true
        try {
            worker.execute { crumb("close pdf", "pages ${layout.count}"); pages.close() }
        } catch (e: RejectedExecutionException) { }
    }
}
