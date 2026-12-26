package com.sudopydev.anyread

import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.TextView

fun MainActivity.showEditor(uri: Uri?, name: String, result: Detect.Result, bytes: ByteArray,
                            pending: PendingTextLoad? = null,
                            restoredDirty: Boolean = false,
                            restoredCursor: Int = 0,
                            restoredPreview: Boolean = false,
                            restoredBrandNew: Boolean = false,
                            restoredLossy: Boolean = false,
                            bytesCharset: String? = null) {
    EditorScreen(this, EditorRequest(uri, name, result, bytes, pending,
        restoredDirty, restoredCursor, restoredPreview, restoredBrandNew,
        restoredLossy, bytesCharset)).show()
}

/** Small label floating over content; never content itself. */
fun MainActivity.floatingNote(): TextView =
    tv("", Tokens.Type.small, pal.text2, gravity = Gravity.CENTER).apply {
        visibility = View.GONE
        isFocusable = false; isFocusableInTouchMode = false
        isClickable = false
        setPadding(dp(Tokens.Space.page), dp(Tokens.Space.md), dp(Tokens.Space.page), dp(Tokens.Space.md))
        background = GradientDrawable().apply {
            cornerRadius = dpF(Tokens.Radius.tab); setColor(pal.surface)
        }
    }

fun simpleWatcher(onChange: () -> Unit): TextWatcher = object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun afterTextChanged(s: Editable?) { onChange() }
}
