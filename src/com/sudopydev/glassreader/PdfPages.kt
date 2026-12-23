package com.sudopydev.glassreader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException

/**
 * An open PDF. The platform renderer is not thread safe: every call
 * here, the constructor included, belongs on the PDF thread.
 */
class PdfPages(private val fd: ParcelFileDescriptor, password: String?) {
    private val pdf = PdfEngine.open(fd, password)

    val count: Int = pdf.count

    /** Page size in points, null when the page is damaged or absurd. */
    fun size(page: Int): Pair<Int, Int>? = pdf.page(page) {
        if (it.width in 1..MAX_POINTS && it.height in 1..MAX_POINTS)
            it.width to it.height else null
    }

    /** Whole page into a [w] x [h] bitmap, on white paper. */
    fun render(page: Int, w: Int, h: Int): Bitmap = draw(page, w, h, null)

    /** The part of a page in [rect] (points), at [scale] px per point. */
    fun renderPart(page: Int, rect: PdfLogic.TileRect, scale: Float): Bitmap {
        val (w, h) = PdfLogic.tileBitmapSize(rect, scale)
        return draw(page, w, h, Matrix().apply {
            postScale(scale, scale)
            postTranslate(-rect.left * scale, -rect.top * scale)
        })
    }

    private fun draw(page: Int, w: Int, h: Int, matrix: Matrix?): Bitmap {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).drawColor(Tokens.pageWhite)
            pdf.page(page) {
                it.draw(bitmap, if (matrix == null) null else Rect(0, 0, w, h), matrix)
            }
            return bitmap
        } catch (e: Throwable) {
            bitmap.recycle()
            throw e
        }
    }

    fun search(page: Int, query: String): List<List<PdfBox>> = pdf.page(page) { it.search(query) }

    fun links(page: Int): List<PdfLink> = pdf.page(page) { it.links() }

    fun close() {
        try { pdf.close() } catch (_: Exception) { }
        try { fd.close() } catch (_: Exception) { }
    }

    companion object {
        private const val MAX_POINTS = 20_000
        /** Whether this phone can unlock, search, and read links. */
        val isModern: Boolean get() = PdfEngine.isModern
    }
}

/**
 * A descriptor the renderer can use. Some cloud and mail apps hand out a
 * pipe, which cannot seek; that content is copied to a private cache file
 * whose name is removed at once, so nothing is left behind.
 */
fun MainActivity.openSeekablePdf(uri: Uri, cancelled: () -> Boolean): ParcelFileDescriptor {
    val source = contentResolver.openFileDescriptor(uri, "r")
        ?: throw IOException("Cannot open PDF")
    val seekable = try {
        Os.lseek(source.fileDescriptor, 0, OsConstants.SEEK_SET); true
    } catch (e: ErrnoException) { false }
    if (seekable) return source
    val copy = File.createTempFile("pdf", null, cacheDir)
    try {
        ParcelFileDescriptor.AutoCloseInputStream(source).use { from ->
            copy.outputStream().use { to ->
                val buffer = ByteArray(LoadPolicy.PDF_COPY_BUFFER)
                var total = 0L
                while (true) {
                    if (cancelled()) throw IOException("Cancelled")
                    val n = from.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > LoadPolicy.PDF_COPY_CAP_BYTES) throw TooLargeException()
                    to.write(buffer, 0, n)
                }
            }
        }
        return ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
    } finally { copy.delete() }
}
