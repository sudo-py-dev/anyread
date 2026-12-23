package com.sudopydev.glassreader

import android.os.Build
import android.view.View

/**
 * Overlay keyboard rule (v1.5.3): opening any dialog/menu hides
 * the keyboard. Cancel/outside/back restores focus+keyboard ONLY
 * if the user was editing/searching (an EditText had focus);
 * choosing an action never restores (it may navigate/open input).
 */
fun MainActivity.captureKeyboardTarget(): View? =
    (currentFocus as? android.widget.EditText)?.takeIf { it.isAttachedToWindow }

fun MainActivity.restoreKeyboard(target: View?) {
    if (target != null && target.isAttachedToWindow) showKeyboard(target)
}

fun MainActivity.showKeyboard(target: View) {
    // Only ever called from an intentional action (tap text, New
    // text, find). Opening an existing file never calls this.
    val gen = ++keyboardGeneration
    pendingKeyboardTarget = target
    target.isFocusable = true
    target.isFocusableInTouchMode = true
    target.requestFocusFromTouch()
    target.requestFocus()
    fun attempt() {
        if (gen != keyboardGeneration) return // dismissed/superseded
        if (!target.isAttachedToWindow) return
        if (!target.hasFocus()) { target.requestFocusFromTouch(); target.requestFocus() }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.show(android.view.WindowInsets.Type.ime())
        }
        val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
            as android.view.inputmethod.InputMethodManager
        imm.showSoftInput(target, 0)
    }
    target.post { attempt() }
    target.postDelayed({ attempt() }, 160)
    target.postDelayed({ attempt() }, 420)
    // Pending is only for the window-focus race right after the tap;
    // clear it so later focus changes never re-open the keyboard.
    target.postDelayed({
        if (gen == keyboardGeneration) pendingKeyboardTarget = null
    }, 600)
}

fun MainActivity.hideKeyboard() {
    keyboardGeneration++
    pendingKeyboardTarget = null
    if (android.os.Build.VERSION.SDK_INT >= 30) {
        window.insetsController?.hide(android.view.WindowInsets.Type.ime())
    }
    val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
        as android.view.inputmethod.InputMethodManager
    currentFocus?.windowToken?.let { imm.hideSoftInputFromWindow(it, 0) }
}
