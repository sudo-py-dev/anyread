package com.sudopydev.glassreader

import android.net.Uri
import java.nio.charset.Charset

class EditorState(
    var uri: Uri?,
    var name: String,
    val kind: Detect.Kind,
    var charset: String,
    var bom: Boolean
) {
    var dirty = false
    var wrap = true
    val undoStack = ArrayDeque<String>()
    val redoStack = ArrayDeque<String>()
    var lastSnapshot = ""
    var applyingHistory = false
}

/** What to open, and what a restored screen already knew about it. */
class EditorRequest(
    val uri: Uri?, val name: String, val result: Detect.Result, val bytes: ByteArray,
    val pending: PendingTextLoad? = null,
    val restoredDirty: Boolean = false,
    val restoredCursor: Int = 0,
    val restoredPreview: Boolean = false,
    val restoredBrandNew: Boolean = false,
    val restoredLossy: Boolean = false,
    val bytesCharset: String? = null)

/** The open document, without any views: decoded text, encoding, dirty
 *  tracking and the rules for what may be saved over the original. */
class EditorDocument(act: MainActivity, val request: EditorRequest) {
    val uri = request.uri
    val result = request.result
    val pending = request.pending
    val state = EditorState(uri, request.name, result.kind, result.charset, result.bom)
    // Dirty = incremental fingerprint vs saved/loaded baseline.
    val tracker = DirtyTracker()
    /** Text as opened (streamed files: the first part). */
    val initialText: String
    /** Bytes this charset can't hold were replaced while decoding, and
     *  saving would make that permanent: the original stays copy-only. */
    var lossy: Boolean
    // Leaked chrome must NEVER become content: loading placeholder
    // (v1.5.3) and percent chip "0%" (v1.7.0) both appeared in New
    // text with dirty + undo on, arriving after creation (autofill/
    // IME/state-restore harvesting an overlay label) or via a
    // poisoned restored buffer. PlaceholderGuard strips sole-content
    // chrome here, in the TextWatcher, and in the self-heal.
    // Only a brand-new never-saved editor gets stripping;
    // shared/opened files keep genuine content.
    val isBrandNew = uri == null && (result.via == "new" || request.restoredBrandNew)
    var userEdited: Boolean
    var version = 0 // bumped per edit; stale find/preview dies

    // Stream safety (v1.10.1): pending.complete flips on the IO
    // thread before the final chunk reaches the editor, so save/
    // undo/share gate on streamFlushedComplete (UI thread, set only
    // after the final append is in the editor), never on complete.
    // pending != null always means appends are still queued for the
    // UI thread (loader passes null when the first part was EOF).
    var streamFlushedComplete = pending == null
    var streamIncomplete = false
    val streamBusy: Boolean
        get() = pending != null && !streamFlushedComplete && !streamIncomplete

    init {
        // Encoding conversion (v1.7.0): existing files keep the detected
        // encoding unless the user changed Encoding in Settings while
        // this was the current document; then this open applies the
        // choice to save (dirty below, strict encode, honest dialog).
        var conversionChoice: String? = null
        if (uri != null) {
            act.lastEditorUri = uri.toString()
            act.lastEditorCharset = result.charset; act.lastEditorBom = result.bom
            val choice = act.pendingConversionChoice
            if (choice != null && act.pendingConversionUri == uri.toString() &&
                !EncodingChoice.same(choice, state.charset, state.bom)) {
                conversionChoice = choice
                state.charset = EncodingChoice.charsetName(choice)
                state.bom = EncodingChoice.bom(choice)
            }
        }
        state.wrap = act.wrapDefault

        // Internal transport is always UTF-8 (restored drafts, shared
        // text): decode those bytes as UTF-8 even when the file will be
        // SAVED in another encoding (state.charset). Decoding transport
        // bytes as windows-1255/UTF-16 garbled them (v1.10.1).
        val decodeCharset = request.bytesCharset ?: result.charset
        val decoded = decode(request.bytes, decodeCharset)
        lossy = request.restoredLossy || (request.bytesCharset == null &&
            LossyDecode.isLossy(request.bytes, decodeCharset, decoded))
        initialText = PlaceholderGuard.sanitizeInitial(isBrandNew, request.name, decoded)

        val restoredEdits = request.restoredDirty && initialText == decoded
        state.lastSnapshot = initialText
        tracker.reset(initialText)
        if (restoredEdits || conversionChoice != null) tracker.forceDirty = true
        state.dirty = tracker.isDirty
        userEdited = restoredEdits || conversionChoice != null
        act.carriedHistory?.let { (undo, redo) ->
            state.undoStack.addAll(undo); state.redoStack.addAll(redo)
            act.carriedHistory = null
        }
    }

    private fun decode(bytes: ByteArray, charset: String): String {
        val text = try {
            String(bytes, Charset.forName(charset)).removePrefix("\uFEFF")
        } catch (e: Exception) {
            String(bytes, Charsets.UTF_8)
        }
        // A non-empty file must never decode to blank silently.
        return if (text.isEmpty() && bytes.isNotEmpty())
            String(bytes, Charsets.UTF_8).removePrefix("\uFEFF") else text
    }

    /** Why saving over the original would destroy content (a string key
     *  prefix), or null when it is safe. Once a document was saved as
     *  its own copy there is no original left to protect. */
    val copyOnlyReason: String?
        get() = when {
            state.uri != uri -> null
            result.binary -> "binary"
            streamIncomplete -> "incomplete"
            lossy -> "lossy"
            else -> null
        }

    /** The whole document now lives in [target] in this encoding. */
    fun savedTo(target: Uri, snapshot: String, charsetOverride: String?) {
        state.uri = target
        if (charsetOverride != null) { state.charset = charsetOverride; state.bom = false }
        if (target != uri && streamIncomplete) {
            streamIncomplete = false; streamFlushedComplete = true
        }
        tracker.markSaved(snapshot)
        state.dirty = tracker.isDirty
    }

    /** History starts from the complete text: any prefix snapshot would
     *  truncate the tail on undo. */
    fun restartHistory(text: CharSequence) {
        state.undoStack.clear(); state.redoStack.clear()
        state.lastSnapshot = if (text.length <= UndoPolicy.MAX_SNAPSHOT_CHARS)
            text.toString() else ""
    }

    /** Leaked chrome was removed: an empty, clean, brand-new document. */
    fun resetEmpty() {
        tracker.reset("")
        state.dirty = false
        restartHistory("")
    }

    fun hasLeakedChrome(text: CharSequence): Boolean =
        isBrandNew && !userEdited && PlaceholderGuard.isLeakedChrome(text)
}
