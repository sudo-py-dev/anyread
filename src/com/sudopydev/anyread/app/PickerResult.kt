package com.sudopydev.anyread

import android.app.Activity
import android.content.Intent

fun MainActivity.handlePickerResult(requestCode: Int, resultCode: Int, data: Intent?) {
    when (requestCode) {
        REQ_OPEN -> {
            if (resultCode == Activity.RESULT_OK) data?.data?.let { uri ->
                val guard = leaveGuard
                if (guard != null) guard { openUri(uri, data.flags) }
                else openUri(uri, data.flags)
            }
        }
        REQ_SAVE_AS -> {
            // Always clear, cancel included: a stale callback must
            // never fire into a later, unrelated create.
            val callback = pendingSaveAs
                ?: if (awaitingSaveAs) saveAsHandler else null
            pendingSaveAs = null
            awaitingSaveAs = false
            if (resultCode == Activity.RESULT_OK) data?.data?.let { uri ->
                takePersistable(uri, data.flags)
                // No editor left to write from: say so, the file
                // the picker created is still empty.
                if (callback != null) callback(uri)
                else showDialog(Strings["saveFailed"],
                    Strings["saveLostBody"], Strings["ok"], {}, null)
            }
        }
    }
}
