package com.sudopydev.anyread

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
    private val act = screen.act
    private val doc = screen.doc
    private val state = doc.state
    private val edit = screen.area.edit
    private val saveGate = SaveGate()
    private var queued: EditorSaveJob? = null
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
        val job = EditorSaveJob(target, isNew, force, charsetOverride)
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
                // Serialize ACTUAL writes per URI: the watchdog
                // may abandon this save at the gate, but the writer lock
                // is held until this IO truly ends, so a newer save to
                // the same URI queues behind it and lands last: a stale
                // write finishing late can never overwrite newer text.
                // Generation checked at write start: superseded before
                // starting = skipped entirely (null, UI ignores stale).
                val outcome = WriteSerializer.run(target.toString(),
                    { saveGate.isCurrent(token) }) { act.writeEditorFile(job, snapshot, charset, bom, knownSize, knownMtime) }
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

    private fun finished(job: EditorSaveJob, outcome: EditorWriteOutcome, snapshot: String,
                         charset: String, bom: Boolean, screenAtSave: Int) {
        stopWatchdog()
        // finish() RELEASES the slot: the queued save started
        // below requests START, not QUEUED.
        val runQueued = saveGate.finish()
        val waiting = queued; queued = null
        when (outcome) {
            is EditorWriteOutcome.Saved -> {
                saved(job, outcome.file, snapshot, screenAtSave)
                // Queued save: write the LATEST text to ITS target.
                if (runQueued && waiting != null) saveTo(waiting.target, waiting.isNew,
                    force = true, charsetOverride = waiting.charsetOverride)
            }
            // Not saved: the queue is DROPPED and the gate released, so
            // the dialog's choices proceed instead of blocking.
            EditorWriteOutcome.ChangedOutside -> act.showDialog(
                Strings["externalTitle"], Strings["externalBody"],
                Strings["overwrite"], {
                    saveTo(job.target, job.isNew, force = true,
                        charsetOverride = job.charsetOverride)
                }, secondaryLabel = Strings["saveCopy"],
                secondaryAction = { doSaveAs() })
            EditorWriteOutcome.Unmappable -> act.showDialog(Strings["saveFailed"],
                Strings["encodeBody"] + "\n\n" +
                    EncodingChoice.label(EncodingChoice.fromDetected(charset, bom)),
                Strings["saveCopy"], { saveCopy(charset = "UTF-8") })
            EditorWriteOutcome.NotVerified -> offerRetry(job, Strings["saveVerifyBody"])
            is EditorWriteOutcome.Failed -> offerRetry(job, Strings["saveFailedBody"] +
                (outcome.message?.let { "\n\n$it" } ?: ""))
        }
    }

    private fun offerRetry(job: EditorSaveJob, body: String) = act.showDialog(
        Strings["saveFailed"], body, Strings["retry"], {
            saveTo(job.target, job.isNew, job.force, job.charsetOverride)
        }, secondaryLabel = Strings["saveCopy"], secondaryAction = { doSaveAs() })

    private fun saved(job: EditorSaveJob, file: EditorWritten, snapshot: String, screenAtSave: Int) {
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
