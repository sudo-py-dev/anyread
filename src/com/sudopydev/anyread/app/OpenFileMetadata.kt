package com.sudopydev.anyread

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns

class TooLargeException : Exception()

fun MainActivity.displayName(uri: Uri): String {
    val name = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) { null }
    return if (!name.isNullOrBlank()) name
        else uri.lastPathSegment?.substringAfterLast('/') ?: "file"
}

fun MainActivity.fileSize(uri: Uri): Long {
    try {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) return c.getLong(0)
        }
    } catch (e: Exception) { }
    return -1
}

/** (size, lastModified) for external-change + write-verify checks.
 *  -1/0 when the provider won't say. IO thread only. */
fun MainActivity.fileMeta(uri: Uri): Pair<Long, Long> {
    var size = -1L; var mtime = 0L
    try {
        contentResolver.query(uri,
            arrayOf(OpenableColumns.SIZE,
                android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED),
            null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                if (!c.isNull(0)) size = c.getLong(0)
                if (c.columnCount > 1 && !c.isNull(1)) mtime = c.getLong(1)
            }
        }
    } catch (e: Exception) {
        size = fileSize(uri)
    }
    return size to mtime
}

/** The exported activity opens with our identity, so a file path into
 *  our own storage from another app is refused (UriPolicy). */
fun MainActivity.mayOpen(uri: Uri): Boolean {
    if (uri.scheme != "file") return UriPolicy.allowed(uri.scheme, null, emptyList())
    return try {
        val privateDirs = listOf(dataDir,
            createDeviceProtectedStorageContext().dataDir).map { it.canonicalPath }
        UriPolicy.allowed("file", java.io.File(uri.path ?: "").canonicalPath,
            privateDirs)
    } catch (e: Exception) { false }
}

/** Persistable grant, off the UI thread (provider IPC). */
fun MainActivity.takePersistable(uri: Uri, flags: Int) {
    val take = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or
        Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    if (take == 0) return
    io.execute {
        try { contentResolver.takePersistableUriPermission(uri, take) }
        catch (e: Exception) { }
    }
}
