package com.sudopydev.anyread

import java.util.Locale

/** Parses the parts and sections of an Excel number format. */
internal object SheetFormatPattern {
    sealed class Part {
        class Text(val text: String) : Part()
        /** Digit placeholders and the marks among them. */
        class Digits(val marks: String) : Part()
        /** `yyyy`, `mm`, `AM/PM`, `[h]`... */
        class Time(val mark: String) : Part()
        object Percent : Part()
        object Raw : Part()
    }

    class Section(val parts: List<Part>, val locale: Locale, val understood: Boolean) {
        val isDate = parts.any { it is Part.Time }
    }

    fun parse(code: String): List<Section> = split(code).map { read(it) }

    private fun read(code: String): Section {
        val parts = ArrayList<Part>()
        var locale = Locale.ENGLISH
        var understood = true
        val text = StringBuilder()
        fun flush() { if (text.isNotEmpty()) { parts.add(Part.Text(text.toString())); text.clear() } }
        fun add(part: Part) { flush(); parts.add(part) }
        var i = 0
        while (i < code.length) {
            val c = code[i]
            val rest = code.substring(i)
            when {
                c == '"' -> {
                    val end = code.indexOf('"', i + 1).let { if (it < 0) code.length else it }
                    text.append(code, i + 1, end); i = end + 1
                }
                c == '\\' -> { if (i + 1 < code.length) text.append(code[i + 1]); i += 2 }
                // Room as wide as a character, or filled with one.
                c == '_' || c == '*' -> i += 2
                c == '[' -> {
                    val end = code.indexOf(']', i)
                    if (end < 0) { understood = false; break }
                    val inner = code.substring(i + 1, end)
                    when {
                        inner.isNotEmpty() && inner.lowercase().let { t -> t.all { it == t[0] } && t[0] in "hms" } ->
                            add(Part.Time("[" + inner.lowercase() + "]"))
                        inner.startsWith("$") -> {
                            text.append(inner.drop(1).substringBefore('-'))
                            // The low half of the id names the language: 0D Hebrew.
                            if (inner.substringAfter('-', "").uppercase().endsWith("40D"))
                                locale = Locale.forLanguageTag("he")
                        }
                        inner.firstOrNull()?.let { it in "<>=" } == true -> understood = false
                        // Colors
                    }
                    i = end + 1
                }
                rest.startsWith("General", ignoreCase = true) -> { add(Part.Raw); i += 7 }
                rest.startsWith("AM/PM", ignoreCase = true) -> { add(Part.Time("am/pm")); i += 5 }
                rest.startsWith("A/P", ignoreCase = true) -> { add(Part.Time("a/p")); i += 3 }
                c == '@' -> { add(Part.Raw); i++ }
                c == '%' -> { add(Part.Percent); i++ }
                c.lowercaseChar() in "ymdhs" -> {
                    val run = rest.takeWhile { it.equals(c, ignoreCase = true) }
                    add(Part.Time(run.lowercase())); i += run.length
                    // ss.000
                    if (c.lowercaseChar() == 's' && code.startsWith(".0", i)) {
                        val zeros = code.substring(i + 1).takeWhile { it == '0' }
                        if (zeros.length > 3) understood = false
                        add(Part.Time(".$zeros")); i += 1 + zeros.length
                    }
                }
                c in "0#?" || (c == '.' && i + 1 < code.length && code[i + 1] in "0#?") -> {
                    val run = requireNotNull(Regex("[0#?.,]+(?:[Ee][+-][0#?]+)?").matchAt(code, i)).value
                    if (run.count { it == '.' } > 1 || code.getOrNull(i + run.length) == '/') understood = false
                    add(Part.Digits(run)); i += run.length
                }
                else -> { text.append(c); i++ }
            }
        }
        flush()
        // "0.00 mm": letters that only look like a date next to digits.
        if (parts.any { it is Part.Time } && parts.any { it is Part.Digits }) understood = false
        return Section(parts, locale, understood)
    }

    private fun split(code: String): List<String> {
        val out = ArrayList<String>()
        val now = StringBuilder()
        var quoted = false
        var i = 0
        while (i < code.length) {
            val c = code[i]
            if (c == '\\' && !quoted && i + 1 < code.length) {
                now.append(c).append(code[i + 1]); i += 2; continue
            }
            if (c == '"') quoted = !quoted
            if (c == ';' && !quoted) { out.add(now.toString()); now.clear() } else now.append(c)
            i++
        }
        out.add(now.toString())
        return out
    }
}
