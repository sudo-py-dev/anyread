package com.sudopydev.glassreader

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.view.View
import java.io.ByteArrayOutputStream

class TooLargeException : Exception()

fun MainActivity.displayName(uri: Uri): String {
    var name: String? = null
    try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0)
        }
    } catch (e: Exception) { }
    if (name.isNullOrBlank()) {
        name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }
    return name!!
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

/** Determinate progress on the loading screen (big files). UI thread. */
fun MainActivity.showLoadProgress(percent: Int) {
    loadingBar?.visibility = View.VISIBLE
    loadingBar?.progress = percent
    loadingPct?.visibility = View.VISIBLE
    loadingPct?.text = "$percent%"
}

/** Read whole file in parts with progress; io thread only.
 *  Cap enforced WHILE reading (unknown-size providers included). */
fun MainActivity.readAllProgress(uri: Uri, capBytes: Long, total: Long,
                    gen: Int): ByteArray {
    contentResolver.openInputStream(uri)?.use { input ->
        val acc = ByteArrayOutputStream()
        val buf = ByteArray(LoadPolicy.PART_BYTES)
        var lastPct = -1
        while (true) {
            if (gen != openGeneration) throw InterruptedException()
            val n = input.read(buf)
            if (n < 0) break
            acc.write(buf, 0, n)
            if (acc.size() > capBytes) throw TooLargeException()
            if (LoadPolicy.isBig(total)) {
                val pct = LoadPolicy.percent(acc.size().toLong(), total)
                if (pct != lastPct) { lastPct = pct; ui.post { showLoadProgress(pct) } }
            }
        }
        return acc.toByteArray()
    } ?: throw IllegalStateException("Cannot open file")
}

/**
 * Stream a big text file in parts: first part opens the editor
 * immediately, remaining parts append in background. Decode-safe
 * boundaries (Chunker), cancel via generation/pending flag.
 * Runs on io thread; UI updates posted. A failure after the first
 * part keeps the editor (incomplete), never discards edits.
 */
fun MainActivity.streamText(uri: Uri, name: String, result: Detect.Result,
               total: Long, gen: Int) {
    val pending = PendingTextLoad(total)
    activePending = pending
    val charset = java.nio.charset.Charset.forName(result.charset)
    var shown = false
    var carry = ByteArray(0)
    var loaded = 0L
    try {
        contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(LoadPolicy.PART_BYTES)
            while (true) {
                if (gen != openGeneration || pending.cancelled)
                    throw InterruptedException()
                val n = input.read(buf)
                val eof = n < 0
                if (!eof) {
                    loaded += n
                    if (loaded > LoadPolicy.TEXT_CAP_BYTES) throw TooLargeException()
                    carry += buf.copyOf(n)
                }
                pending.loadedBytes = loaded
                val want = if (shown) LoadPolicy.PART_BYTES else LoadPolicy.FIRST_PART_BYTES
                if (carry.size >= want || eof) {
                    val cut = Chunker.safeCut(carry, carry.size, result.charset, eof)
                    if (cut > 0 || eof) {
                        val part = carry.copyOf(cut)
                        carry = carry.copyOfRange(cut, carry.size)
                        val textPart = String(part, charset)
                        if (LossyDecode.isLossy(part, result.charset, textPart))
                            pending.lossy = true
                        if (!shown) {
                            shown = true
                            pending.shown = true
                            if (eof) pending.complete = true
                            ui.post {
                                if (gen == openGeneration && !destroyed) {
                                    // EOF in first part: editor already
                                    // holds the whole file, no pending.
                                    showEditor(uri, name, result, part,
                                        if (eof) null else pending)
                                    addRecent(uri, name, result.kind)
                                    openFallbacks = emptyList()
                                }
                            }
                        } else {
                            val pct = pending.percent()
                            ui.post {
                                if (gen == openGeneration && !pending.cancelled)
                                    pending.onAppend?.invoke(textPart, eof, pct)
                            }
                        }
                    }
                }
                if (eof) break
            }
        } ?: throw IllegalStateException("Cannot open file")
    } catch (e: InterruptedException) {
        throw e
    } catch (e: Exception) {
        if (shown) { markStreamIncomplete(pending, gen, e); return }
        throw e
    } catch (e: OutOfMemoryError) {
        if (shown) { markStreamIncomplete(pending, gen, e); return }
        throw e
    }
    pending.complete = true
    if (!shown) { // empty file streamed: open empty editor
        ui.post {
            if (gen == openGeneration && !destroyed) {
                showEditor(uri, name, result, ByteArray(0), null)
                addRecent(uri, name, result.kind)
                openFallbacks = emptyList()
            }
        }
    }
}

fun MainActivity.markStreamIncomplete(pending: PendingTextLoad, gen: Int, cause: Throwable) {
    pending.incomplete = true
    pending.complete = false
    ui.post {
        if (gen == openGeneration && !destroyed) {
            val handler = pending.onError
            if (handler != null) handler(cause.message ?: "")
            else showDialog(Strings["incompleteTitle"],
                Strings["incompleteBody"], Strings["ok"], {}, null)
        }
    }
}

/** Central open-failure UI: try the next SEND_MULTIPLE file first,
 *  dialog over home only when nothing is left to try. UI thread. */
fun MainActivity.failOpen(gen: Int, title: String, body: String) {
    if (gen != openGeneration || destroyed) return
    val next = openFallbacks.firstOrNull()
    if (next != null) {
        openFallbacks = openFallbacks.drop(1)
        toast(Strings["multipleNotice"])
        openUri(next, openFallbackFlags)
        return
    }
    showHome()
    showDialog(title, body, Strings["ok"], {}, null)
}

fun MainActivity.openUri(uri: Uri, grantFlags: Int = 0) {
    takePersistable(uri, grantFlags)
    activePending?.cancelled = true
    val gen = ++openGeneration
    // Loading screen first; ALL provider queries + IO off main.
    val provisional = uri.lastPathSegment?.substringAfterLast('/') ?: Strings["loadingFile"]
    setScreen("loading", loadingView(provisional),
        makeTopBar(provisional, null, { cancelOpen(gen) }, emptyList()), null)
    onBackAction = { cancelOpen(gen); true }
    io.execute {
        try {
            if (!mayOpen(uri)) {
                ui.post { failOpen(gen, Strings["unsupported"],
                    Strings["unsupportedBody"]) }
                return@execute
            }
            val name = displayName(uri)
            val mime = try { contentResolver.getType(uri) } catch (e: Exception) { null }
            val size = fileSize(uri)
            // 256KB detect sample: full file when small, so charset
            // and binary checks see the tail, not just the head.
            val head = ByteArrayOutputStream()
            contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(65536)
                var read = 0
                while (read < 262144) {
                    if (gen != openGeneration) throw InterruptedException()
                    val n = input.read(buf, 0, minOf(buf.size, 262144 - read))
                    if (n < 0) break
                    head.write(buf, 0, n); read += n
                }
            } ?: throw IllegalStateException("Cannot open")
            val headBytes = head.toByteArray()
            // A PDF is read in place, page by page, whatever its size.
            if (size > LoadPolicy.OFFICE_CAP_BYTES && !Detect.isPdf(headBytes))
                throw TooLargeException()
            if (Detect.isZip(headBytes)) {
                val all = readAllProgress(uri, LoadPolicy.OFFICE_CAP_BYTES, size, gen)
                // ONE unzip pass shared by detection and parsing.
                val parts = Office.unzip(all) { gen != openGeneration }
                val names = parts.keys.toList()
                val odf = parts["mimetype"]?.let {
                    String(it, 0, minOf(it.size, 256), Charsets.UTF_8).trim()
                }
                val result = Detect.detect(name, mime, headBytes, names, odf)
                when {
                    result.kind.editable ->
                        ui.post { if (gen == openGeneration)
                            dispatchOpen(uri, name, result, all) }
                    result.kind == Detect.Kind.PDF ->
                        ui.post { if (gen == openGeneration) showPdf(uri, name, gen) }
                    result.kind == Detect.Kind.UNKNOWN ->
                        ui.post { failOpen(gen, Strings["unsupported"],
                            Strings["unsupportedBody"]) }
                    else -> {
                        val doc = Office.parseParts(parts, result.kind) {
                            gen != openGeneration
                        }
                        ui.post {
                            if (gen == openGeneration && !destroyed) {
                                buildOfficeScreen(uri, name, result, doc)
                                addRecent(uri, name, result.kind)
                                openFallbacks = emptyList()
                            }
                        }
                    }
                }
                return@execute
            }
            val result = Detect.detect(name, mime, headBytes)
            when {
                result.encrypted -> ui.post {
                    failOpen(gen, Strings["encryptedTitle"],
                        Strings["encryptedBody"])
                }
                size == 0L && !result.kind.editable -> ui.post {
                    failOpen(gen, Strings["emptyFile"],
                        Strings["emptyFileBody"])
                }
                result.kind == Detect.Kind.PDF -> ui.post {
                    if (gen == openGeneration) showPdf(uri, name, gen)
                }
                result.kind.editable && LoadPolicy.isChunkedText(size) ->
                    streamText(uri, name, result, size, gen)
                result.kind.editable && size < 0 ->
                    // Unknown size: stream too, cap enforced while reading.
                    streamText(uri, name, result, -1, gen)
                result.kind.editable -> {
                    val all = if (size in 0..262144 && headBytes.size.toLong() == size)
                        headBytes // already read whole small file
                    else readAllProgress(uri, LoadPolicy.TEXT_CAP_BYTES, size, gen)
                    if (all.isEmpty() && size > 0) throw IllegalStateException(
                        "File could not be read (empty read)")
                    // Whole file known now: a charset guessed from the
                    // head is corrected before anything is shown.
                    val checked = Detect.recheckCharset(result, all)
                    ui.post { if (gen == openGeneration)
                        dispatchOpen(uri, name, checked, all) }
                }
                result.kind == Detect.Kind.RTF ||
                    result.kind.name.startsWith("LEGACY") -> {
                    val all = readAllProgress(uri, LoadPolicy.OFFICE_CAP_BYTES, size, gen)
                    val doc = Office.parse(all, result.kind) {
                        gen != openGeneration
                    }
                    ui.post {
                        if (gen == openGeneration && !destroyed) {
                            buildOfficeScreen(uri, name, result, doc)
                            addRecent(uri, name, result.kind)
                            openFallbacks = emptyList()
                        }
                    }
                }
                else -> ui.post {
                    failOpen(gen, Strings["unsupported"],
                        Strings["unsupportedBody"])
                }
            }
        } catch (e: InterruptedException) {
            // Cancelled by back / newer open: no UI update.
        } catch (e: TooLargeException) {
            ui.post { failOpen(gen, Strings["tooLarge"], Strings["tooLargeBody"]) }
        } catch (e: OutOfMemoryError) {
            ui.post { failOpen(gen, Strings["tooLarge"], Strings["tooLargeBody"]) }
        } catch (e: StackOverflowError) {
            ui.post { failOpen(gen, Strings["tooLarge"], Strings["tooLargeBody"]) }
        } catch (e: Exception) {
            ui.post {
                failOpen(gen, Strings["unsupported"],
                    Strings["unsupportedBody"] + "\n\n" + (e.message ?: ""))
            }
        }
    }
}

fun MainActivity.cancelOpen(gen: Int) {
    if (gen == openGeneration) openGeneration++
    activePending?.cancelled = true
    openFallbacks = emptyList()
    showHome()
}

fun MainActivity.dispatchOpen(uri: Uri, name: String, result: Detect.Result, bytes: ByteArray) {
    try {
        when {
            result.kind.editable -> showEditor(uri, name, result, bytes)
            result.kind == Detect.Kind.PDF -> { showPdf(uri, name, openGeneration); return }
            else -> { showOffice(uri, name, result, bytes); return }
        }
        // Recent only after the screen actually opened.
        addRecent(uri, name, result.kind)
        openFallbacks = emptyList()
    } catch (e: OutOfMemoryError) {
        failOpen(openGeneration, Strings["tooLarge"], Strings["tooLargeBody"])
    } catch (e: StackOverflowError) {
        failOpen(openGeneration, Strings["tooLarge"], Strings["tooLargeBody"])
    } catch (e: Exception) {
        failOpen(openGeneration, Strings["unsupported"],
            Strings["unsupportedBody"] + "\n\n" + (e.message ?: ""))
    }
}
