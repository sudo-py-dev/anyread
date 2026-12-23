package com.sudopydev.glassreader

import android.content.Intent
import android.net.Uri

const val REQ_OPEN = 4101
const val REQ_SAVE_AS = 4102

/** User-tapped external link (Support section): browser only,
 *  the app itself has no network code or permission. */
fun MainActivity.openExternal(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) { toast(Strings["linkBlocked"]) }
}

/** Does this intent carry a document (as opposed to a plain launch)? */
fun MainActivity.opensDocument(intent: Intent): Boolean = intent.action in setOf(
    Intent.ACTION_VIEW, Intent.ACTION_EDIT,
    Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)

fun MainActivity.handleIntent(intent: Intent?): Boolean {
    if (intent == null) return false
    return try {
        when (intent.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> {
                val uri = intent.data ?: clipUris(intent).firstOrNull()
                    ?: return false
                openUri(uri, intent.flags); true
            }
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val uri = try {
                    intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                } catch (e: Exception) { null }
                    ?: clipUris(intent).firstOrNull()
                if (uri != null) { openUri(uri, intent.flags); true }
                else {
                    val text = try {
                        intent.getStringExtra(Intent.EXTRA_TEXT)
                    } catch (e: Exception) { null }
                    if (!text.isNullOrEmpty()) {
                        showEditor(null, Strings["untitled"],
                            Detect.Result(Detect.Kind.TEXT,
                                EncodingChoice.charsetName(encodingMode),
                                EncodingChoice.bom(encodingMode), "send"),
                            DraftTransport.encode(
                                SharePolicy.capSendText(text)),
                            bytesCharset = DraftTransport.TEXT_ENCODING)
                        true
                    } else {
                        toast(Strings["nothingToOpen"])
                        showHome(); true
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris = try {
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                } catch (e: Exception) { null }?.filterNotNull()
                    ?: clipUris(intent)
                val first = uris.firstOrNull()
                if (first == null) {
                    toast(Strings["nothingToOpen"]); showHome(); true
                } else {
                    if (uris.size > 1) toast(Strings["multipleNotice"])
                    openFallbacks = uris.drop(1)
                    openFallbackFlags = intent.flags
                    openUri(first, intent.flags); true
                }
            }
            else -> false
        }
    } catch (e: Exception) {
        // Malformed extras from another app must never crash us.
        showHome(); true
    }
}

fun MainActivity.clipUris(intent: Intent): List<Uri> {
    val clip = try { intent.clipData } catch (e: Exception) { null }
        ?: return emptyList()
    val out = ArrayList<Uri>()
    for (i in 0 until clip.itemCount) {
        try { clip.getItemAt(i).uri?.let { out.add(it) } }
        catch (e: Exception) { }
    }
    return out
}

fun MainActivity.pickFile() {
    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
            "text/*", "application/pdf", "application/json", "application/xml",
            "application/rtf", "application/msword", "application/vnd.ms-excel",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.oasis.opendocument.text",
            "application/vnd.oasis.opendocument.spreadsheet",
            "application/vnd.oasis.opendocument.presentation",
            "application/octet-stream"))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }
    try { startActivityForResult(intent, REQ_OPEN) }
    catch (e: Exception) { toast(Strings["unsupported"]) }
}

fun MainActivity.createFile(suggestedName: String, mime: String, onCreated: (Uri) -> Unit) {
    pendingSaveAs = onCreated
    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = mime
        putExtra(Intent.EXTRA_TITLE, suggestedName)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }
    try { startActivityForResult(intent, REQ_SAVE_AS) }
    catch (e: Exception) {
        pendingSaveAs = null
        toast(Strings["saveFailed"])
    }
}

fun MainActivity.shareUri(uri: Uri, name: String, kind: Detect.Kind) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = Detect.mimeForKind(kind)
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, name)
        // ClipData carries the grant to every chooser target.
        clipData = android.content.ClipData.newUri(contentResolver, name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try { startActivity(Intent.createChooser(intent, Strings["share"])) }
    catch (e: Exception) { toast(Strings["unsupported"]) }
}

fun MainActivity.shareText(text: String, name: String) {
    if (SharePolicy.textTooLarge(text.length)) {
        showDialog(Strings["share"], Strings["shareTooLargeBody"],
            Strings["ok"], {}, null)
        return
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        putExtra(Intent.EXTRA_SUBJECT, name)
    }
    try { startActivity(Intent.createChooser(intent, Strings["share"])) }
    catch (e: Exception) { toast(Strings["unsupported"]) }
}
