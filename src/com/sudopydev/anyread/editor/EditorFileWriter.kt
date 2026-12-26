package com.sudopydev.anyread

import android.net.Uri

internal class EditorSaveJob(val target: Uri, val isNew: Boolean, val force: Boolean,
                  val charsetOverride: String?)
internal class EditorWritten(val size: Long, val modified: Long, val name: String?)
internal sealed class EditorWriteOutcome {
    class Saved(val file: EditorWritten) : EditorWriteOutcome()
    object ChangedOutside : EditorWriteOutcome()
    object Unmappable : EditorWriteOutcome()
    object NotVerified : EditorWriteOutcome()
    class Failed(val message: String?) : EditorWriteOutcome()
}

/** The write itself, off the UI thread. */
internal fun MainActivity.writeEditorFile(job: EditorSaveJob, snapshot: String, charset: String,
                                          bom: Boolean, knownSize: Long, knownMtime: Long): EditorWriteOutcome {
    val target = job.target
    return try {
        if (!job.isNew && !job.force) {
            val (size, modified) = fileMeta(target)
            if (ExternalChange.changed(knownSize, knownMtime, size, modified))
                return EditorWriteOutcome.ChangedOutside
        }
        val data = StrictEncode.encode(snapshot, charset, bom)
        val out = contentResolver.openOutputStream(target, "wt")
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
        // created SAF document often reports 0/stale size, a
        // false failure. Retries let the provider settle; matching
        // bytes always pass.
        var modified = 0L
        val verdict = WriteVerify.verifyWithRetries(data.size.toLong(),
            sleep = { Thread.sleep(it) }) {
            val (reported, m) = fileMeta(target)
            modified = m
            reported to readBack(target, data)
        }
        if (verdict == WriteVerify.Result.MISMATCH) EditorWriteOutcome.NotVerified
        // True size is what we wrote+verified, even if the
        // provider still reports a stale SIZE.
        else EditorWriteOutcome.Saved(EditorWritten(data.size.toLong(), modified,
            if (job.isNew) displayName(target) else null))
    } catch (e: StrictEncode.UnmappableException) {
        EditorWriteOutcome.Unmappable
    } catch (e: Exception) {
        EditorWriteOutcome.Failed(e.message)
    } catch (e: OutOfMemoryError) {
        EditorWriteOutcome.Failed("Out of memory")
    }
}

private fun MainActivity.readBack(target: Uri, data: ByteArray): WriteVerify.ReadBack = try {
    contentResolver.openInputStream(target)?.use {
        WriteVerify.compareStream(data, it)
    } ?: WriteVerify.ReadBack.UNAVAILABLE
} catch (e: Exception) { WriteVerify.ReadBack.UNAVAILABLE }
