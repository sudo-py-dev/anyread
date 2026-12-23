package com.sudopydev.glassreader

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Pure-JVM editor visibility guard (unit-tested). v1.3.1: an opened .txt
 * rendered completely blank because applyWrap() detached the editor row.
 * These rules back the runtime self-heal in Editor.kt so a non-empty file
 * can never sit in an empty/invisible editor, and editor colors are
 * asserted for contrast in both themes.
 */
object EditorGuard {
    // Editor colors mirror Palette (Glass.kt) exactly.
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

/**
 * Content direction for the editor gutter (v1.3.2). The gutter belongs on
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
        var firstRtl: Boolean? = null
        val limit = minOf(text.length, 8000)
        for (i in 0 until limit) {
            val c = text[i]
            if (!c.isLetter()) continue
            val r = isRtlLetter(c)
            if (firstRtl == null) firstRtl = r
            if (r) rtl++ else ltr++
        }
        return when {
            rtl == 0 && ltr == 0 -> fallbackRtl
            rtl > ltr -> true
            ltr > rtl -> false
            else -> firstRtl ?: fallbackRtl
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
 * Gutter line-number mapping (v1.3.2): which visual (wrapped) lines start a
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
 * Appearance / language choices (v1.4.1, reference settings screens).
 * Pure rules so persistence + migration are unit-tested:
 * - theme: "system" | "light" | "dark" (anything else = system)
 * - darkStyle: "grey" (#1E1E1E sampled bg, default) | "black"
 *   (true-black bg); applies whenever the effective theme is dark,
 *   including System-dark, and is remembered while in Light.
 * - lang: "system" | "en" | "he". Legacy installs stored only
 *   "en"/"he" or nothing; nothing now means System, which matches
 *   the old behavior (device locale decided).
 */
/**
 * UI direction rules (v1.5.2). Labels follow the UI language, never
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

/** Menu anchoring (v1.5.2): physical left edge of the menu panel.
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

/** Search-mode layout (v1.5.2): one line when it fits, else two. */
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

/**
 * Leaked-chrome guard (v1.5.3 placeholder, v1.7.0 percent chip).
 * "Loading file…" / "טוען קובץ…" and later "0%" kept appearing as
 * EDITOR CONTENT on New text (dirty dot on, undo enabled) even though
 * no code path setTexts them into the editor: the strings exist only
 * as overlay labels (loading note / progress percent / zoom label),
 * so they arrive AFTER the TextWatcher is attached (external
 * insertion: autofill/IME/state-restore harvesting a label) or via a
 * previously poisoned Untitled buffer. Rules:
 * - Brand-new editor: leaked chrome as sole content is never real.
 * - Typed letter-by-letter is real (intermediate texts differ, and
 *   userEdited is set before the full string exists).
 * - A genuine existing/shared file keeps its content verbatim, even
 *   a file whose whole content is "50%".
 */
object PlaceholderGuard {
    private val variants = setOf(
        "Loading file…", "Loading file...",
        "טוען קובץ…", "טוען קובץ...")
    fun isPlaceholder(text: CharSequence): Boolean =
        text.toString().trim() in variants

    /**
     * Sole-content percent chip: "0%".."100%" as the progress/zoom
     * labels render it, plus locale renderings of the same chip:
     * Arabic-Indic / Extended Arabic-Indic / fullwidth digits, the
     * Arabic percent sign, a space before %, bidi control marks, and
     * the RTL-visual "%50" order. Anything else (decimals, signs,
     * 101%+, extra words) is not a chip.
     */
    fun isPercentChip(text: CharSequence): Boolean {
        val s = text.toString().filterNot {
            it == '\u200E' || it == '\u200F' || it == '\u061C' ||
                it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069'
        }.trim { it.isWhitespace() || it == '\u00A0' }
        if (s.isEmpty() || s.length > 6) return false
        fun digit(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in '\u0660'..'\u0669' -> c - '\u0660'
            in '\u06F0'..'\u06F9' -> c - '\u06F0'
            in '\uFF10'..'\uFF19' -> c - '\uFF10'
            else -> -1
        }
        fun isPct(c: Char): Boolean =
            c == '%' || c == '\u066A' || c == '\uFE6A' || c == '\uFF05'
        val digitsPart: String = when {
            isPct(s.last()) -> s.dropLast(1).trim { it.isWhitespace() || it == '\u00A0' }
            isPct(s.first()) -> s.drop(1).trim { it.isWhitespace() || it == '\u00A0' }
            else -> return false
        }
        if (digitsPart.isEmpty() || digitsPart.length > 3) return false
        var value = 0
        for (c in digitsPart) {
            val d = digit(c)
            if (d < 0) return false
            value = value * 10 + d
        }
        return value in 0..100
    }

    /** Any overlay label that must never become editor content. */
    fun isLeakedChrome(text: CharSequence): Boolean =
        isPlaceholder(text) || isPercentChip(text)

    /** Initial text: a brand-new editor drops leaked chrome only;
     *  genuine restored edits in a brand-new buffer, shared text and
     *  opened files (even one literally named Untitled.txt, even one
     *  containing only "50%") keep their content verbatim. */
    fun sanitizeInitial(isBrandNew: Boolean, name: String, text: String): String =
        if (isBrandNew && isLeakedChrome(text)) "" else text
    /**
     * True when a change must be stripped: leaked chrome became the
     * sole content of a brand-new editor in ONE insertion into an
     * empty editor, before any genuine user edit. Typing it out
     * manually (userEdited) or appending to real text is left alone.
     */
    fun shouldStrip(isNewOrUntitled: Boolean, userEdited: Boolean,
                    beforeLength: Int, insertedLength: Int,
                    newText: CharSequence): Boolean =
        isNewOrUntitled && !userEdited && beforeLength == 0 &&
            insertedLength == newText.length && isLeakedChrome(newText)
}

/**
 * Encoding choice (v1.7.0, Settings only — never in the three-dots
 * menu). The persisted choice is the default for NEW files (and
 * shared-text buffers). An existing file keeps its detected encoding
 * on save unless the user changes the choice in Settings while that
 * document is the current one; then the document converts on save
 * (marked dirty, strict encode, unmappable = honest dialog).
 * UTF-16/32 choices write a BOM so the result is self-identifying;
 * UTF-8 BOM is its own explicit choice.
 */
object EncodingChoice {
    val ids = listOf(
        "UTF-8", "UTF-8-BOM", "UTF-16LE", "UTF-16BE",
        "UTF-32LE", "UTF-32BE", "windows-1255", "ISO-8859-8",
        "windows-1252")
    fun normalize(v: String?): String = if (v in ids) v!! else "UTF-8"
    fun label(id: String): String = when (normalize(id)) {
        "UTF-8-BOM" -> "UTF-8 BOM"
        "UTF-16LE" -> "UTF-16 LE"
        "UTF-16BE" -> "UTF-16 BE"
        "UTF-32LE" -> "UTF-32 LE"
        "UTF-32BE" -> "UTF-32 BE"
        else -> normalize(id)
    }
    fun charsetName(id: String): String =
        if (normalize(id) == "UTF-8-BOM") "UTF-8" else normalize(id)
    fun bom(id: String): Boolean = normalize(id) in setOf(
        "UTF-8-BOM", "UTF-16LE", "UTF-16BE", "UTF-32LE", "UTF-32BE")
    /** Choice id matching a detected (charset, bom) pair. */
    fun fromDetected(charset: String, bom: Boolean): String = when {
        charset.equals("UTF-8", true) && bom -> "UTF-8-BOM"
        charset.equals("UTF-8", true) -> "UTF-8"
        charset.equals("UTF-16LE", true) -> "UTF-16LE"
        charset.equals("UTF-16BE", true) -> "UTF-16BE"
        charset.equals("UTF-32LE", true) -> "UTF-32LE"
        charset.equals("UTF-32BE", true) -> "UTF-32BE"
        charset.equals("windows-1255", true) -> "windows-1255"
        charset.equals("ISO-8859-8", true) -> "ISO-8859-8"
        charset.equals("windows-1252", true) -> "windows-1252"
        else -> "UTF-8"
    }
    /** True when applying [id] to a (charset, bom) doc changes nothing. */
    fun same(id: String, charset: String, bom: Boolean): Boolean =
        charsetName(id).equals(charset, true) && bom(id) == bom
}

/**
 * Which URIs from outside may be opened. The activity is exported, so
 * any app can hand it a URI and it opens with OUR identity: a file://
 * path into our own storage would show, share or overwrite drafts and
 * settings on that app's behalf (confused deputy).
 */
object UriPolicy {
    /** [canonicalPath] resolves symlinks and "..", file:// only. */
    fun allowed(scheme: String?, canonicalPath: String?,
                privateDirs: List<String>): Boolean = when (scheme?.lowercase()) {
        "content" -> true
        "file" -> canonicalPath != null &&
            !canonicalPath.startsWith("/proc/") &&
            privateDirs.none {
                canonicalPath == it || canonicalPath.startsWith("$it/")
            }
        else -> false
    }
}
