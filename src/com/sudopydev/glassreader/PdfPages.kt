package com.sudopydev.glassreader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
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
    private val pdf: PdfRenderer =
        if (password != null && canUnlock)
            PdfRenderer(fd, LoadParams.Builder().setPassword(password).build())
        else PdfRenderer(fd)

    val count: Int = pdf.pageCount

    /** Page size in points, null when the page is damaged or absurd. */
    fun size(page: Int): Pair<Int, Int>? = pdf.openPage(page).use {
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
            pdf.openPage(page).use {
                it.render(bitmap, if (matrix == null) null else Rect(0, 0, w, h),
                    matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
            return bitmap
        } catch (e: Throwable) {
            bitmap.recycle()
            throw e
        }
    }

    fun close() {
        try { pdf.close() } catch (_: Exception) { }
        try { fd.close() } catch (_: Exception) { }
    }

    companion object {
        private const val MAX_POINTS = 20_000
        /** The platform takes a PDF password from Android 15 on. */
        val canUnlock: Boolean get() = Build.VERSION.SDK_INT >= 35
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
