package com.sudopydev.anyread

import com.sudopydev.anyread.SheetFormatPattern.Part
import com.sudopydev.anyread.SheetFormatPattern.Section
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDateTime
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * One Excel number format, such as `#,##0.00` or `dd/mm/yyyy`. Excel
 * stores a date as 45291 and 15% as 0.15; the format is what makes them
 * readable. Anything not understood shows the plain number, never a
 * wrong one. Pure JVM, tested.
 */
class SheetFormat(code: String) {
    private val sections = SheetFormatPattern.parse(code)

    /** [raw] is the number as stored in the file. */
    fun format(raw: String, date1904: Boolean = false): String {
        val plain = Office.formatNumber(raw)
        val number = raw.trim().toBigDecimalOrNull() ?: return plain
        // Past every double; also keeps 1E999999999 from being written out.
        if (number.signum() != 0 && number.precision() - number.scale() !in -320..310) return plain
        val section = when {
            number.signum() < 0 && sections.size > 1 -> sections[1]
            number.signum() == 0 && sections.size > 2 -> sections[2]
            else -> sections[0]
        }
        if (!section.understood) return plain
        if (section.isDate) return date(section, number, date1904) ?: plain
        // A section of its own for negatives brings its own sign.
        val own = number.signum() < 0 && sections.size > 1
        return number(section, if (own) number.abs() else number, plain) ?: plain
    }

    private fun number(section: Section, value: BigDecimal, plain: String): String? {
        val slots = section.parts.filterIsInstance<Part.Digits>()
        if (slots.size > 1) return null // digits split by text: phone numbers, fractions
        val percents = section.parts.count { it is Part.Percent }
        val digits = slots.firstOrNull()?.let {
            digits(it.marks, value.abs().scaleByPowerOfTen(2 * percents)) ?: return null
        } ?: ""
        val body = section.parts.joinToString("") {
            when (it) {
                is Part.Text -> it.text
                is Part.Digits -> digits
                is Part.Percent -> "%"
                is Part.Raw -> plain.removePrefix("-")
                is Part.Time -> ""
            }
        }
        val shown = section.parts.any { it is Part.Raw } || digits.any { it in '1'..'9' }
        return if (value.signum() < 0 && shown) "-$body" else body
    }

    private fun digits(marks: String, value: BigDecimal): String? {
        val e = marks.indexOfFirst { it == 'E' || it == 'e' }
        if (e >= 0) return scientific(marks.substring(0, e), marks.substring(e + 1), value)
        val point = marks.indexOf('.')
        val whole = if (point < 0) marks else marks.substring(0, point)
        val decimals = if (point < 0) "" else marks.substring(point + 1).filter { it != ',' }
        // Commas after the last digit divide by a thousand each.
        val scaled = value.scaleByPowerOfTen(-3 * marks.takeLastWhile { it == ',' }.length)
        val text = scaled.setScale(decimals.length, RoundingMode.HALF_UP).toPlainString()
        val least = whole.count { it == '0' }
        val digits = text.substringBefore('.').trimStart('0').padStart(least, '0')
        val left = if (whole.trimEnd(',').contains(',')) grouped(digits) else digits
        // Zeros at the end stay only where the format asks for them.
        val places = text.substringAfter('.', "")
        val right = places.take(1 + (places.indices.lastOrNull {
            places[it] != '0' || decimals[it] == '0' } ?: -1))
        return if (point < 0) left else "$left.$right"
    }

    private fun scientific(mantissa: String, exponent: String, value: BigDecimal): String? {
        if (mantissa.count { it in "0#?" } - mantissa.substringAfter('.', "").length != 1) return null
        val places = mantissa.substringAfter('.', "").length
        val rounded = value.round(MathContext(places + 1, RoundingMode.HALF_UP))
        val power = if (rounded.signum() == 0) 0 else rounded.precision() - rounded.scale() - 1
        val head = rounded.scaleByPowerOfTen(-power).setScale(places, RoundingMode.HALF_UP).toPlainString()
        val sign = if (power < 0) "-" else if (exponent.startsWith("+")) "+" else ""
        return head + "E" + sign + Math.abs(power).toString()
            .padStart(exponent.count { it == '0' }, '0')
    }

    private fun grouped(digits: String): String =
        digits.reversed().chunked(3).joinToString(",").reversed()

    private fun date(section: Section, serial: BigDecimal, date1904: Boolean): String? {
        val days = serial.toDouble()
        if (days < 0 || days >= 2_958_466) return null // Excel shows #### here
        val marks = section.parts.filterIsInstance<Part.Time>().map { it.mark }
        val places = marks.firstOrNull { it.startsWith(".") }?.let { it.length - 1 } ?: 0
        val unit = Math.pow(10.0, places.toDouble())
        val ticks = Math.round(days * 86_400 * unit)
        val seconds = Math.floorDiv(ticks, unit.toLong())
        // Excel believes 1900 was a leap year: days before March are off by one.
        val start = when {
            date1904 -> LocalDateTime.of(1904, 1, 1, 0, 0)
            days < 60 -> LocalDateTime.of(1899, 12, 31, 0, 0)
            else -> LocalDateTime.of(1899, 12, 30, 0, 0)
        }
        val at = start.plusSeconds(seconds)
        val half = marks.any { it.contains('/') }
        val hour = if (half) (at.hour + 11) % 12 + 1 else at.hour
        fun two(n: Number, mark: String) = n.toString().padStart(if (mark.length > 1) 2 else 1, '0')
        var index = -1
        return section.parts.joinToString("") { part ->
            if (part !is Part.Time) return@joinToString (part as? Part.Text)?.text ?: ""
            index++
            val mark = part.mark
            when {
                mark.startsWith("[") -> {
                    val unitSeconds = when (mark[1]) { 'h' -> 3600L; 'm' -> 60L; else -> 1L }
                    (seconds / unitSeconds).toString().padStart(mark.length - 2, '0')
                }
                mark.startsWith(".") -> "." + Math.floorMod(ticks, unit.toLong())
                    .toString().padStart(places, '0')
                mark.contains('/') -> (if (at.hour < 12) "AM" else "PM").take(if (mark.length > 3) 2 else 1)
                mark[0] == 'y' -> if (mark.length <= 2) two(at.year % 100, "yy") else at.year.toString()
                mark[0] == 'd' -> when (mark.length) {
                    1, 2 -> two(at.dayOfMonth, mark)
                    3 -> at.dayOfWeek.getDisplayName(TextStyle.SHORT, section.locale)
                    else -> at.dayOfWeek.getDisplayName(TextStyle.FULL, section.locale)
                }
                mark[0] == 'h' -> two(hour, mark)
                mark[0] == 's' -> two(at.second, mark)
                isMinute(marks, index) -> two(at.minute, mark)
                else -> when (mark.length) {
                    1, 2 -> two(at.monthValue, mark)
                    3 -> at.month.getDisplayName(TextStyle.SHORT, section.locale)
                    5 -> at.month.getDisplayName(TextStyle.FULL, section.locale).take(1)
                    else -> at.month.getDisplayName(TextStyle.FULL, section.locale)
                }
            }
        }
    }

    /** `m` means minutes right after hours or right before seconds. */
    private fun isMinute(marks: List<String>, at: Int): Boolean =
        marks[at].length <= 2 && (marks.getOrNull(at - 1)?.trim('[')?.startsWith("h") == true ||
            marks.getOrNull(at + 1)?.trim('[')?.startsWith("s") == true)

    companion object {
        /** Ids every file may use without spelling the format out. */
        private val BUILT_IN = mapOf(1 to "0", 2 to "0.00", 3 to "#,##0", 4 to "#,##0.00",
            9 to "0%", 10 to "0.00%", 11 to "0.00E+00", 15 to "d-mmm-yy", 16 to "d-mmm",
            17 to "mmm-yy", 18 to "h:mm AM/PM", 19 to "h:mm:ss AM/PM", 20 to "h:mm",
            21 to "h:mm:ss", 37 to "#,##0;(#,##0)", 38 to "#,##0;(#,##0)",
            39 to "#,##0.00;(#,##0.00)", 40 to "#,##0.00;(#,##0.00)", 45 to "mm:ss",
            46 to "[h]:mm:ss", 47 to "mm:ss.0")

        /** The format with this id; null shows the plain number. */
        fun of(id: Int, custom: Map<Int, String>, locale: Locale = Locale.getDefault()): SheetFormat? {
            val code = custom[id] ?: when (id) {
                // The two that follow the reader's region, as in Excel.
                14 -> regionalDate(locale)
                22 -> regionalDate(locale) + " h:mm"
                else -> BUILT_IN[id]
            } ?: return null
            if (code.equals("General", ignoreCase = true) || code == "@") return null
            return try { SheetFormat(code) } catch (e: Exception) { null }
        }

        fun regionalDate(locale: Locale): String {
            val pattern = try {
                DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.SHORT, null,
                    java.time.chrono.IsoChronology.INSTANCE, locale)
            } catch (e: Exception) { "" }
            val day = pattern.indexOf('d'); val month = pattern.indexOf('M'); val year = pattern.indexOf('y')
            if (day < 0 || month < 0 || year < 0) return "yyyy-mm-dd"
            val mark = pattern.firstOrNull { it in "./-" } ?: '/'
            return when {
                year < month -> "yyyy${mark}mm${mark}dd"
                day < month -> "dd${mark}mm${mark}yyyy"
                else -> "m${mark}d${mark}yyyy"
            }
        }

    }
}
