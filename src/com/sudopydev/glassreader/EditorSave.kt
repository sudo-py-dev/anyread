package com.sudopydev.glassreader

import android.net.Uri

/**
 * Saves the document with every reliability guard:
 * - snapshot captured up front; baseline = THAT snapshot, so edits
 *   made while the write runs stay dirty (never marked saved).
 * - SaveGate: one write in flight, extras queue with latest text.
 * - encode strict + off UI; unmappable chars error, never '?'.
 * - external change (size/mtime) warns before overwrite.
 * - chunked write + flush + read-back; dirty kept on ANY failure,
 *   honest dialog with Retry / Save-a-copy. (SAF has no atomic
 *   temp-file replace generally, so verify is the safety net.)
 */
class EditorSave(private val screen: EditorScreen) {
    private class Job(val target: Uri, val isNew: Boolean, val force: Boolean,
                      val charsetOverride: String?)
    private class Written(val size: Long, val modified: Long, val name: String?)
    private sealed class Outcome {
        class Saved(val file: Written) : Outcome()
        object ChangedOutside : Outcome()
        object Unmappable : Outcome()
        object NotVerified : Outcome()
        class Failed(val message: String?) : Outcome()
    }

    private val act = screen.act
    private val doc = screen.doc
    private val state = doc.state
    private val edit = screen.area.edit
    private val saveGate = SaveGate()
    private var queued: Job? = null
    private var watchdog: Runnable? = null
    private var completions = 0
    @Volatile private var knownSize = -1L
    @Volatile private var knownMtime = 0L

    init {
        doc.uri?.let { uri ->
            act.io.execute {
                val (size, modified) = act.fileMeta(uri)
                // A save that already completed owns fresher metadata.
                act.ui.post {
                    if (completions == 0) { knownSize = size; knownMtime = modified }
                }
            }
        }
    }

    fun save() {
        if (screen.streamBlocked()) return
        val copyOnly = doc.copyOnlyReason
        val target = state.uri
        when {
            // Protect the original: copy only.
            copyOnly != null -> act.showDialog(Strings[copyOnly + "Title"],
                Strings[copyOnly + "Body"], Strings["saveCopy"], { saveCopy() })
            target == null -> act.createFile(state.name,
                Detect.mimeForKind(state.kind)) { saveTo(it, true) }
            else -> saveTo(target, false)
        }
    }

    fun doSaveAs() {
        if (screen.streamBlocked()) return
        if (doc.result.binary || doc.streamIncomplete) saveCopy()
        else act.createFile(state.name, Detect.mimeForKind(state.kind)) { saveTo(it, true) }
    }

    fun saveCopy(charset: String? = null) =
        act.createFile(state.name, "text/plain") {
            saveTo(it, true, charsetOverride = charset)
        }

    fun saveTo(target: Uri, isNew: Boolean, force: Boolean = false,
               charsetOverride: String? = null) {
        // Never snapshot a streamed prefix, whoever the caller is
        // (menu, retry dialog, queued save): that drops the tail.
        if (!StreamPolicy.canSave(doc.pending != null, doc.streamFlushedComplete,
                doc.streamIncomplete, isNew)) {
            act.toast(Strings[if (doc.streamIncomplete) "incompleteTitle"
                else "stillLoading"])
            return
        }
        val job = Job(target, isNew, force, charsetOverride)
        if (saveGate.request() == SaveGate.Decision.QUEUED) {
            queued = job
            act.toast(Strings["stillSaving"])
            return
        }
        val token = saveGate.token()
        val snapshot = edit.text.toString()
        val charset = charsetOverride ?: state.charset
        val bom = charsetOverride == null && state.bom
        val screenAtSave = act.screenGeneration
        startWatchdog()
        try {
            act.saveExecutor.execute {
                // Serialize ACTUAL writes per URI (v1.10.2): the watchdog
                // may abandon this save at the gate, but the writer lock
                // is held until this IO truly ends, so a newer save to
                // the same URI queues behind it and lands last: a stale
                // write finishing late can never overwrite newer text.
                // Generation checked at write start: superseded before
                // starting = skipped entirely (null, UI ignores stale).
                val outcome = WriteSerializer.run(target.toString(),
                    { saveGate.isCurrent(token) }) { write(job, snapshot, charset, bom) }
                act.ui.post {
                    // Abandoned (timed out) save finishing late: it must
                    // not mark saved, show dialogs, or release the slot
                    // of a newer save.
                    if (outcome != null && !act.destroyed && saveGate.isCurrent(token))
                        finished(job, outcome, snapshot, charset, bom, screenAtSave)
                }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            // Teardown: clear gate+queue so no later save is blocked by
            // a save that never ran.
            stopWatchdog()
            saveGate.finish(); queued = null
            act.toast(Strings["saveFailed"])
        }
    }

    /** Hung provider write: abandon after the gate timeout so queued
     *  and later saves proceed; stale completion is ignored. */
    private fun startWatchdog() {
        stopWatchdog()
        val next = Runnable {
            if (!saveGate.abandonStale()) return@Runnable
            val waiting = queued; queued = null
            state.dirty = doc.tracker.isDirtyExact(edit.text)
            screen.updateStatus()
            if (waiting != null) saveTo(waiting.target, waiting.isNew,
                force = true, charsetOverride = waiting.charsetOverride)
            else act.toast(Strings["saveFailed"])
        }
        watchdog = next
        act.ui.postDelayed(next, SaveGate.TIMEOUT_MS + 1000)
    }

    private fun stopWatchdog() { watchdog?.let { act.ui.removeCallbacks(it) } }

    /** The write itself, off the UI thread. */
    private fun write(job: Job, snapshot: String, charset: String, bom: Boolean): Outcome {
        val target = job.target
        return try {
            if (!job.isNew && !job.force) {
                val (size, modified) = act.fileMeta(target)
                if (ExternalChange.changed(knownSize, knownMtime, size, modified))
                    return Outcome.ChangedOutside
            }
            val data = StrictEncode.encode(snapshot, charset, bom)
            val out = act.contentResolver.openOutputStream(target, "wt")
                ?: throw IllegalStateException("No output stream")
            out.use { stream ->
                var off = 0
                while (off < data.size) {
                    val n = minOf(64 * 1024, data.size - off)
                    stream.write(data, off, n)
                    off += n
                }
                stream.flush()
            }
            // Verify by CONTENT read-back, not provider SIZE: a just-
            // created SAF document often reports 0/stale size (v1.7.0
            // false failure). Retries let the provider settle; matching
            // bytes always pass.
            var modified = 0L
            val verdict = WriteVerify.verifyWithRetries(data.size.toLong(),
                sleep = { Thread.sleep(it) }) {
                val (reported, m) = act.fileMeta(target)
                modified = m
                reported to readBack(target, data)
            }
            if (verdict == WriteVerify.Result.MISMATCH) Outcome.NotVerified
            // True size is what we wrote+verified, even if the
            // provider still reports a stale SIZE.
            else Outcome.Saved(Written(data.size.toLong(), modified,
                if (job.isNew) act.displayName(target) else null))
        } catch (e: StrictEncode.UnmappableException) {
            Outcome.Unmappable
        } catch (e: Exception) {
            Outcome.Failed(e.message)
        } catch (e: OutOfMemoryError) {
            Outcome.Failed("Out of memory")
        }
    }

    private fun readBack(target: Uri, data: ByteArray): WriteVerify.ReadBack = try {
        act.contentResolver.openInputStream(target)?.use {
            WriteVerify.compareStream(data, it)
        } ?: WriteVerify.ReadBack.UNAVAILABLE
    } catch (e: Exception) { WriteVerify.ReadBack.UNAVAILABLE }

    private fun finished(job: Job, outcome: Outcome, snapshot: String,
                         charset: String, bom: Boolean, screenAtSave: Int) {
        stopWatchdog()
        // finish() RELEASES the slot (v1.10.1): the queued save started
        // below requests START, not QUEUED.
        val runQueued = saveGate.finish()
        val waiting = queued; queued = null
        when (outcome) {
            is Outcome.Saved -> {
                saved(job, outcome.file, snapshot, screenAtSave)
                // Queued save: write the LATEST text to ITS target.
                if (runQueued && waiting != null) saveTo(waiting.target, waiting.isNew,
                    force = true, charsetOverride = waiting.charsetOverride)
            }
            // Not saved: the queue is DROPPED and the gate released, so
            // the dialog's choices proceed instead of blocking (v1.10.1).
            Outcome.ChangedOutside -> act.showDialog(
                Strings["externalTitle"], Strings["externalBody"],
                Strings["overwrite"], {
                    saveTo(job.target, job.isNew, force = true,
                        charsetOverride = job.charsetOverride)
                }, secondaryLabel = Strings["saveCopy"],
                secondaryAction = { doSaveAs() })
            Outcome.Unmappable -> act.showDialog(Strings["saveFailed"],
                Strings["encodeBody"] + "\n\n" +
                    EncodingChoice.label(EncodingChoice.fromDetected(charset, bom)),
                Strings["saveCopy"], { saveCopy(charset = "UTF-8") })
            Outcome.NotVerified -> offerRetry(job, Strings["saveVerifyBody"])
            is Outcome.Failed -> offerRetry(job, Strings["saveFailedBody"] +
                (outcome.message?.let { "\n\n$it" } ?: ""))
        }
    }

    private fun offerRetry(job: Job, body: String) = act.showDialog(
        Strings["saveFailed"], body, Strings["retry"], {
            saveTo(job.target, job.isNew, job.force, job.charsetOverride)
        }, secondaryLabel = Strings["saveCopy"], secondaryAction = { doSaveAs() })

    private fun saved(job: Job, file: Written, snapshot: String, screenAtSave: Int) {
        completions++
        doc.savedTo(job.target, snapshot, job.charsetOverride)
        if (file.name != null) state.name = file.name
        knownSize = file.size; knownMtime = file.modified
        act.lastEditorUri = job.target.toString()
        act.lastEditorCharset = state.charset
        act.lastEditorBom = state.bom
        // Conversion landed: on-disk encoding is now the choice; clear
        // the pending conversion.
        if (act.pendingConversionUri == job.target.toString()) {
            act.pendingConversionUri = null
            act.pendingConversionChoice = null
        }
        act.addRecent(job.target, state.name, state.kind)
        if (screenAtSave == act.screenGeneration) {
            screen.updateStatus() // title (SaveAs name) + dirty dot
            act.toast(Strings["saved"])
        }
    }
}
