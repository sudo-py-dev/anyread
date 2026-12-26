package com.sudopydev.anyread

/**
 * Leaked-chrome guard (placeholder, percent chip).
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
        if (digitsPart.any { digit(it) < 0 }) return false
        return digitsPart.fold(0) { value, c -> value * 10 + digit(c) } in 0..100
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
