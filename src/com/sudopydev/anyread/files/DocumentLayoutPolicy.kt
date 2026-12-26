package com.sudopydev.anyread

/**
 * Content direction for the editor gutter. The gutter belongs on
 * the text-start side of the FILE, not the UI language: an English file in
 * a Hebrew UI gets a left gutter, a Hebrew file in an English UI gets a
 * right gutter. Majority of strong letters wins (so code with a few Hebrew
 * comments stays LTR, Hebrew prose with some English stays RTL); a tie
 * goes to the first strong letter; no strong letters (empty/numbers/code
 * symbols) falls back to the UI language.
 */
object ContentDirection {
    fun isRtl(text: CharSequence, fallbackRtl: Boolean): Boolean {
        var rtl = 0
        var ltr = 0
        val limit = minOf(text.length, 8000)
        for (i in 0 until limit) {
            val c = text[i]
            if (!c.isLetter()) continue
            if (isRtlLetter(c)) rtl++ else ltr++
        }
        return when {
            rtl == 0 && ltr == 0 -> fallbackRtl
            rtl > ltr -> true
            ltr > rtl -> false
            else -> isRtlLetter(text.first { it.isLetter() }) // a tie: the first letter decides
        }
    }

    private fun isRtlLetter(c: Char): Boolean {
        val code = c.code
        return code in 0x0590..0x05FF || // Hebrew
            code in 0x0600..0x06FF || // Arabic
            code in 0x0750..0x077F || // Arabic Supplement
            code in 0x08A0..0x08FF || // Arabic Extended-A
            code in 0xFB1D..0xFDFF || // Hebrew/Arabic presentation forms
            code in 0xFE70..0xFEFF
    }
}

/**
 * Gutter line-number mapping: which visual (wrapped) lines start a
 * logical line, and that logical line's number. The number is drawn at the
 * first visual line's exact baseline (TextView.getLineBounds), so wrapped
 * continuations never get a number and numbers never drift.
 */
object GutterMath {
    /** Pairs of (visualLineIndex, logicalLineNumber) for logical starts. */
    fun logicalStarts(text: CharSequence, visualStarts: IntArray): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var counted = 0
        var lineNo = 1
        for (i in visualStarts.indices) {
            val start = visualStarts[i].coerceIn(0, text.length)
            while (counted < start) {
                if (text[counted] == '\n') lineNo++
                counted++
            }
            if (start == 0 || text[start - 1] == '\n') out.add(i to lineNo)
        }
        return out
    }

    /** Gutter width in dp: tight for 1-2 digits, grows with line count. */
    fun gutterWidthDp(lineCount: Int): Int {
        val digits = maxOf(1, lineCount).toString().length
        return (digits * 8 + 20).coerceIn(36, 68)
    }
}

/**
 * Appearance / language choices (reference settings screens).
 * Pure rules for the saved settings:
 * - theme: "system" | "light" | "dark" (anything else = system)
 * - darkStyle: "grey" (#1E1E1E sampled bg, default) | "black"
 *   (true-black bg); applies whenever the effective theme is dark,
 *   including System-dark, and is remembered while in Light.
 * - lang: "system" | "en" | "he". With no choice, follow the device.
 */
/**
 * UI direction rules. Labels follow the UI language, never
 * their own: "English" inside Hebrew UI aligns right (start), and
 * "עברית" inside English UI aligns left. Content (editor/MD/office)
 * keeps its own first-strong direction instead.
 */
object UiDirection {
    /** Start side is the right edge in RTL, left edge in LTR. */
    fun startIsRight(hebrew: Boolean): Boolean = hebrew
    /** End side (the + corner): right in LTR, left in RTL. */
    fun endIsRight(hebrew: Boolean): Boolean = !hebrew
    /** Bidi isolate: foreign label/filename keeps its own reading
     *  order while its placement follows the UI start side. */
    fun isolate(text: String): String = "\u2068" + text + "\u2069"
}

/** Menu anchoring: physical left edge of the menu panel.
 *  RTL: menu's left edge aligns with the anchor's left edge (three-dots
 *  top-left -> menu under it on the left; + bottom-left -> menu above
 *  it on the left). LTR: menu's right edge aligns with anchor's right.
 *  Always clamped inside screen margins. Pure, unit-tested. */
object MenuAnchor {
    fun x(anchorLeft: Int, anchorWidth: Int, menuWidth: Int,
          screenWidth: Int, margin: Int, rtl: Boolean): Int {
        val raw = if (rtl) anchorLeft else anchorLeft + anchorWidth - menuWidth
        val maxX = maxOf(margin, screenWidth - menuWidth - margin)
        return raw.coerceIn(margin, maxX)
    }
    /** Top edge: under the anchor when it fits, else above it, else
     *  wherever the whole menu stays on screen (short landscape). */
    fun y(anchorTop: Int, anchorHeight: Int, menuHeight: Int,
          screenHeight: Int, margin: Int, gap: Int): Int {
        val below = anchorTop + anchorHeight + gap
        val lowest = maxOf(margin, screenHeight - margin - menuHeight)
        if (below <= lowest) return below
        val above = anchorTop - gap - menuHeight
        return if (above >= margin) above else lowest
    }
    /** Content width: measured, floored, capped ~280dp, screen-safe. */
    fun width(measured: Int, minW: Int, maxW: Int, screenWidth: Int, margin: Int): Int =
        measured.coerceIn(minOf(minW, maxW),
            maxOf(minOf(minW, maxW), minOf(maxW, screenWidth - 2 * margin)))
}

/** Search-mode layout: one line when it fits, else two. */
object SearchLayout {
    fun rows(widthDp: Int): Int = if (widthDp >= 360) 1 else 2
}

object SettingsLogic {
    fun normalizeTheme(v: String?): String =
        if (v == "light" || v == "dark") v else "system"

    fun normalizeDarkStyle(v: String?): String =
        if (v == "black") "black" else "grey"

    fun normalizeLang(v: String?): String =
        if (v == "en" || v == "he") v else "system"

    fun isDark(theme: String?, systemDark: Boolean): Boolean =
        when (normalizeTheme(theme)) {
            "dark" -> true
            "light" -> false
            else -> systemDark
        }

    /** Background color for the effective theme + dark style. */
    fun bg(dark: Boolean, darkStyle: String?): Int =
        EditorGuard.bg(dark, normalizeDarkStyle(darkStyle) == "black")

    fun hebrewFor(lang: String?, systemHebrew: Boolean): Boolean =
        when (normalizeLang(lang)) {
            "he" -> true
            "en" -> false
            else -> systemHebrew
        }
}
