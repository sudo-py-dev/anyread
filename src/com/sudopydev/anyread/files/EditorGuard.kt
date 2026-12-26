package com.sudopydev.anyread

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Pure-JVM editor visibility guard (unit-tested). An opened .txt once
 * rendered completely blank because applyWrap() detached the editor row.
 * These rules back the runtime self-heal in Editor.kt so a non-empty file
 * can never sit in an empty/invisible editor, and editor colors are
 * asserted for contrast in both themes.
 */
object EditorGuard {
    // Editor colors mirror Palette (Surface.kt) exactly.
    fun bg(dark: Boolean, blackBg: Boolean = false): Int = Palette(dark, blackBg).bg
    fun text(dark: Boolean): Int = Palette(dark).text
    fun hint(dark: Boolean): Int = Palette(dark).text3
    fun gutter(dark: Boolean): Int = Palette(dark).gutter

    fun clampFontSp(sp: Float): Float =
        if (sp.isNaN() || sp <= 0f) 15f else sp.coerceIn(11f, 25f)

    /** True when the editor state would show blank and must self-heal. */
    fun needsHeal(
        fileNonEmpty: Boolean,
        editorEmpty: Boolean,
        attached: Boolean,
        visible: Boolean,
        alpha: Float,
        heightPx: Int,
        dirty: Boolean
    ): Boolean {
        if (!attached || !visible || alpha < 0.99f) return true
        if (heightPx <= 0) return true
        if (fileNonEmpty && editorEmpty && !dirty) return true
        return false
    }

    /** WCAG contrast ratio between two ARGB colors. */
    fun contrast(a: Int, b: Int): Double {
        fun lum(c: Int): Double {
            fun ch(v: Int): Double {
                val s = v / 255.0
                return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * ch((c shr 16) and 0xFF) +
                0.7152 * ch((c shr 8) and 0xFF) +
                0.0722 * ch(c and 0xFF)
        }
        val la = lum(a); val lb = lum(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }
}
