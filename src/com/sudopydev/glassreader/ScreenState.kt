package com.sudopydev.glassreader

import android.net.Uri
import android.os.Bundle

/** Persist last-screen snapshot (incl. dirty editor text when it
 *  fits RestorePolicy) so a crash can offer explicit Restore.
 *  Local only; never part of the crash report. */
fun MainActivity.persistRecovery() {
    try {
        val state = stateProvider?.invoke() ?: return
        val edit = prefs.edit()
        for (key in prefs.all.keys.filter { it.startsWith("rec_") })
            edit.remove(key)
        for (key in state.keySet()) {
            when (val v = state.get(key)) {
                is String -> edit.putString("rec_" + key, v)
                is Int -> edit.putInt("rec_" + key, v)
                is Boolean -> edit.putBoolean("rec_" + key, v)
            }
        }
        edit.apply()
    } catch (_: Throwable) { }
}

fun MainActivity.recoveryBundle(): Bundle? {
    val keys = prefs.all.keys.filter { it.startsWith("rec_") }
    if (keys.isEmpty()) return null
    val bundle = Bundle()
    for (key in keys) {
        val name = key.removePrefix("rec_")
        when (val v = prefs.all[key]) {
            is String -> bundle.putString(name, v)
            is Int -> bundle.putInt(name, v)
            is Boolean -> bundle.putBoolean(name, v)
        }
    }
    return bundle
}

/** Restore a screen snapshot (recreation / process death / config
 *  rebuild). Returns false when nothing usable was stored. */
fun MainActivity.restoreState(state: Bundle): Boolean {
    return try {
        when (state.getString("screen")) {
            "home" -> { showHome(); true }
            "settings" -> { showSettings(); true }
            "appearance" -> { showAppearance(); true }
            "language" -> { showLanguage(); true }
            "encoding" -> { showEncoding(); true }
            "whatsNew" -> { showWhatsNew(); true }
            "helpCenter" -> { showHelpCenter(); true }
            "legal" -> { showLegal(); true }
            "pdf" -> {
                val uri = state.getString("uri")?.let { Uri.parse(it) }
                    ?: return false
                showPdf(uri, state.getString("name") ?: "PDF",
                    ++openGeneration, state.getInt("page", 0))
                true
            }
            "office" -> {
                val uri = state.getString("uri")?.let { Uri.parse(it) }
                    ?: return false
                pendingOfficeView = state
                val held = carriedOffice
                if (held != null) buildOfficeScreen(uri,
                    state.getString("name") ?: "", held.first, held.second)
                else openUri(uri)
                true
            }
            "editor" -> {
                val uri = state.getString("uri")?.let { Uri.parse(it) }
                val name = state.getString("name") ?: Strings["untitled"]
                val kind = try {
                    Detect.Kind.valueOf(state.getString("kind") ?: "TEXT")
                } catch (e: Exception) { Detect.Kind.TEXT }
                val result = Detect.Result(kind,
                    state.getString("charset") ?: "UTF-8",
                    state.getBoolean("bom"), "restore",
                    binary = state.getBoolean("binary"))
                val text = state.getString("text")
                val brandNew = state.getBoolean("brandNew")
                // A brand-new buffer restored with sole leaked
                // chrome ("0%", loading placeholder) and no
                // genuine edit is empty + clean, never dirty.
                val leakedRestore = brandNew &&
                    !state.getBoolean("userEdited") && text != null &&
                    PlaceholderGuard.isLeakedChrome(text)
                when {
                    text != null -> {
                        // Draft transport is UTF-8 (tagged), even
                        // when the file saves as windows-1255/
                        // UTF-16: decode as UTF-8, keep charset
                        // for the next save only (v1.10.1).
                        showEditor(uri, name, result,
                            DraftTransport.encode(text), null,
                            restoredDirty = state.getBoolean("dirty") &&
                                !leakedRestore,
                            restoredCursor = state.getInt("cursor", 0),
                            restoredPreview = state.getBoolean("preview"),
                            restoredBrandNew = brandNew,
                            restoredLossy = state.getBoolean("lossy"),
                            bytesCharset = DraftTransport
                                .decodeCharsetFor(
                                    state.getString("textEncoding")))
                        true
                    }
                    uri != null -> {
                        // Dirty buffer too large for the Bundle (or
                        // clean file): reopen from disk, honestly.
                        pendingRestoreNotice = state.getBoolean("lostChanges")
                        openUri(uri)
                        true
                    }
                    else -> false
                }
            }
            else -> false
        }
    } catch (e: Exception) { false }
}
