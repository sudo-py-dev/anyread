package com.sudopydev.anyread

import android.net.Uri
import android.view.View
import java.io.ByteArrayOutputStream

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
