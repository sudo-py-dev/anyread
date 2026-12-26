package com.sudopydev.anyread

import android.net.Uri
import java.io.ByteArrayOutputStream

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
