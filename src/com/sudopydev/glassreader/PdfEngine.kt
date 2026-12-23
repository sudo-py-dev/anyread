package com.sudopydev.glassreader

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.graphics.pdf.RenderParams
import android.graphics.pdf.content.PdfPageGotoLinkContent
import android.graphics.pdf.content.PdfPageLinkContent
import android.graphics.pdf.models.PageMatchBounds
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions

/**
 * The platform has three PDF renderers with the same abilities under
 * different types. This is the one shape the app sees.
 */
interface PdfEngine {
    val count: Int
    fun <T> page(index: Int, use: (Page) -> T): T
    fun close()

    interface Page {
        val width: Int
        val height: Int
        fun draw(into: Bitmap, clip: Rect?, matrix: Matrix?)
        /** One list of boxes per match; several boxes when it wraps. */
        fun search(query: String): List<List<PdfBox>>
        fun links(): List<PdfLink>
    }

    companion object {
        /** Android 12 to 14 got the newer renderer in a system update. */
        private const val UPDATE_WITH_PDF = 13

        private val updated: Boolean by lazy {
            Build.VERSION.SDK_INT in 31..34 && try {
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= UPDATE_WITH_PDF
            } catch (e: Throwable) { false }
        }

        /** Passwords, text search and links. */
        val isModern: Boolean get() = Build.VERSION.SDK_INT >= 35 || updated

        fun open(fd: ParcelFileDescriptor, password: String?): PdfEngine = when {
            Build.VERSION.SDK_INT >= 35 -> CurrentEngine(fd, password)
            updated -> UpdatedEngine(fd, password)
            else -> BasicEngine(PdfRenderer(fd))
        }
    }
}

/** Android 8 and up: pages as pictures, nothing else. */
private class BasicEngine(private val pdf: PdfRenderer) : PdfEngine {
    override val count = pdf.pageCount
    override fun close() = pdf.close()
    override fun <T> page(index: Int, use: (PdfEngine.Page) -> T): T =
        pdf.openPage(index).use { page ->
            use(object : PdfEngine.Page {
                override val width = page.width
                override val height = page.height
                override fun draw(into: Bitmap, clip: Rect?, matrix: Matrix?) =
                    page.render(into, clip, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                override fun search(query: String) = emptyList<List<PdfBox>>()
                override fun links() = emptyList<PdfLink>()
            })
        }
}

@SuppressLint("NewApi") // only made on Android 15 and up
private class CurrentEngine(fd: ParcelFileDescriptor, password: String?) : PdfEngine {
    private val pdf = if (password == null) PdfRenderer(fd)
        else PdfRenderer(fd, LoadParams.Builder().setPassword(password).build())
    override val count = pdf.pageCount
    override fun close() = pdf.close()
    override fun <T> page(index: Int, use: (PdfEngine.Page) -> T): T =
        pdf.openPage(index).use { page ->
            use(object : PdfEngine.Page {
                override val width = page.width
                override val height = page.height
                override fun draw(into: Bitmap, clip: Rect?, matrix: Matrix?) =
                    page.render(into, clip, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                override fun search(query: String) = matchBoxes(page.searchText(query))
                override fun links() = linksOf(page.linkContents, page.gotoLinks)
            })
        }
}

@SuppressLint("NewApi") // only made when the update is installed
private class UpdatedEngine(fd: ParcelFileDescriptor, password: String?) : PdfEngine {
    private val pdf = if (password == null) PdfRendererPreV(fd)
        else PdfRendererPreV(fd, LoadParams.Builder().setPassword(password).build())
    private val forDisplay = RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY).build()
    override val count = pdf.pageCount
    override fun close() = pdf.close()
    override fun <T> page(index: Int, use: (PdfEngine.Page) -> T): T =
        pdf.openPage(index).use { page ->
            use(object : PdfEngine.Page {
                override val width = page.width
                override val height = page.height
                override fun draw(into: Bitmap, clip: Rect?, matrix: Matrix?) =
                    page.render(into, clip, matrix, forDisplay)
                override fun search(query: String) = matchBoxes(page.searchText(query))
                override fun links() = linksOf(page.linkContents, page.gotoLinks)
            })
        }
}

private fun boxes(bounds: List<RectF>): List<PdfBox> =
    bounds.map { PdfBox(it.left, it.top, it.right, it.bottom) }

@SuppressLint("NewApi")
private fun matchBoxes(found: List<PageMatchBounds>): List<List<PdfBox>> =
    found.map { boxes(it.bounds) }.filter { it.isNotEmpty() }

@SuppressLint("NewApi")
private fun linksOf(web: List<PdfPageLinkContent>,
                    inside: List<PdfPageGotoLinkContent>): List<PdfLink> =
    web.map { PdfLink(boxes(it.bounds), url = it.uri.toString()) } +
        inside.map { PdfLink(boxes(it.bounds), page = it.destination.pageNumber,
            y = it.destination.yCoordinate) }
