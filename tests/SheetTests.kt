package com.sudopydev.glassreader

import java.util.Locale

fun sheetTests() {
    fun f(code: String, raw: String) = SheetFormat(code).format(raw)
    // Numbers
    eq(f("#,##0.00", "1234567.891"), "1,234,567.89", "format: thousands")
    eq(f("#,##0", "999.5"), "1,000", "format: rounds half up, then groups")
    eq(f("0%", "0.155"), "16%", "format: percent")
    eq(f("0.00%", "0.1525"), "15.25%", "format: percent decimals")
    eq(f("0.0#", "1.5"), "1.5", "format: optional decimals dropped")
    eq(f("0000", "42"), "0042", "format: leading zeros")
    eq(f("$#,##0.00", "-5"), "-$5.00", "format: sign before the currency")
    eq(f("#,##0;(#,##0)", "-1234"), "(1,234)", "format: negatives in brackets")
    eq(f("#,##0_);[Red](#,##0)", "-1234"), "(1,234)", "format: color and padding ignored")
    eq(f("0;-0;\"none\"", "0"), "none", "format: own text for zero")
    eq(f("[\$₪-40D] #,##0", "1500"), "₪ 1,500", "format: currency by region")
    eq(f("#,##0,\"K\"", "12500"), "13K", "format: in thousands")
    eq(f("0.00E+00", "12345"), "1.23E+04", "format: scientific")
    eq(f("0.00E+00", "0.00099999"), "1.00E-03", "format: scientific carry")
    eq(f("0.0", "-0.01"), "0.0", "format: no minus zero")
    eq(f("0.00\" kg\"", "3"), "3.00 kg", "format: quoted unit")
    eq(f("#", "0"), "", "format: # hides zero, as Excel does")
    // Not understood: the plain number, never a wrong one.
    eq(f("# ?/?", "0.5"), "0.5", "format: fractions stay plain")
    eq(f("000-0000", "5551234"), "5551234", "format: split digits stay plain")
    eq(f("[>100]0.0;0", "50"), "50", "format: conditions stay plain")
    eq(f("0.00", "abc"), "abc", "format: not a number")
    eq(f("0.00", "1E999999999"), Office.formatNumber("1E999999999"), "format: absurd exponent not written out")
    // Dates
    eq(f("dd/mm/yyyy", "45291"), "31/12/2023", "date: day first")
    eq(f("yyyy-mm-dd hh:mm", "45291.75"), "2023-12-31 18:00", "date: mm is minutes after hours")
    eq(f("h:mm AM/PM", "0.5"), "12:00 PM", "date: noon")
    eq(f("h:mm AM/PM", "0"), "12:00 AM", "date: midnight")
    eq(f("mm:ss.0", "0.000729166666"), "01:03.0", "date: minutes before seconds")
    eq(f("[h]:mm:ss", "1.5"), "36:00:00", "date: hours past a day")
    eq(f("d-mmm-yy", "1"), "1-Jan-00", "date: first day of 1900")
    eq(f("d/m/yyyy", "61"), "1/3/1900", "date: after Excel's extra leap day")
    eq(f("[\$-40D]d mmmm yyyy", "45291"), "31 דצמבר 2023", "date: Hebrew month")
    eq(f("dddd", "45291"), "Sunday", "date: weekday")
    eq(SheetFormat("yyyy").format("0", date1904 = true), "1904", "date: Mac epoch")
    eq(f("yyyy-mm-dd", "-3"), "-3", "date: none before the calendar")
    eq(f("yyyy-mm-dd", "99999999"), "99999999", "date: none past the year 9999")
    eq(f("hh:mm", "0.9999999"), "00:00", "date: rounds to the second")
    eq(SheetFormat.regionalDate(Locale.US), "m/d/yyyy", "date: US order")
    eq(SheetFormat.regionalDate(Locale.UK), "dd/mm/yyyy", "date: UK order")
    check(SheetFormat.of(0, emptyMap()) == null && SheetFormat.of(49, emptyMap()) == null &&
        SheetFormat.of(9, emptyMap())!!.format("0.5") == "50%", "format: built-in ids")

    // A workbook with styles, merges and frozen panes
    val styles = """<styleSheet><numFmts count="1"><numFmt numFmtId="164" formatCode="&quot;${'$'}&quot;#,##0.00"/></numFmts>
        <fonts><font><sz val="11"/></font><font><b/><sz val="11"/></font><font><b val="0"/></font></fonts>
        <cellStyleXfs><xf numFmtId="9" fontId="1"/></cellStyleXfs>
        <cellXfs><xf numFmtId="0" fontId="0"/><xf numFmtId="164" fontId="1"/><xf numFmtId="14" fontId="2" applyAlignment="1"><alignment horizontal="center"/></xf></cellXfs></styleSheet>"""
    val sheet = Office.parseXlsxParts(mapOf(
        "xl/styles.xml" to styles.toByteArray(),
        "xl/worksheets/sheet1.xml" to ("""<worksheet><sheetViews><sheetView rightToLeft="1" workbookViewId="0"><pane xSplit="1" ySplit="2" state="frozen"/></sheetView></sheetViews><sheetData>""" +
            """<row r="1"><c r="A1" t="inlineStr"><is><t>Title</t></is></c></row>""" +
            """<row r="3"><c r="A3" s="1"><v>1234.5</v></c><c r="B3" s="2"><v>45291</v></c><c r="C3"><v>7</v></c><c r="D3" t="b"><v>1</v></c><c r="E3" s="1"/></row>""" +
            """</sheetData><mergeCells><mergeCell ref="A1:D1"/><mergeCell ref="bad"/></mergeCells></worksheet>""").toByteArray()))
        .blocks.first() as Office.Sheet
    eq(sheet.rows[2][0], "$1,234.50", "xlsx: custom format used")
    check(sheet.rows[2][1].contains("2023"), "xlsx: a date reads as a date")
    val look = sheet.look
    check(look.isBold(2, 0) && !look.isBold(2, 1) && !look.isBold(0, 0), "xlsx: bold as in the file")
    eq(listOf(look.align(0, 0), look.align(2, 0), look.align(2, 1), look.align(2, 3)),
        listOf(SheetLook.NATURAL, SheetLook.RIGHT, SheetLook.CENTER, SheetLook.CENTER), "xlsx: alignment")
    eq(look.merges, listOf(SheetLook.Area(0, 0, 0, 3)), "xlsx: merges, bad ones skipped")
    eq(listOf(look.frozenRows, look.frozenColumns, look.rtl), listOf(2, 1, true), "xlsx: panes and direction")
    check(look.align(99, 99) == 0 && !look.isBold(99, 99), "look: outside the data is plain")
    check(SheetLook().isBold(0, 5) && !SheetLook().isBold(1, 5), "look: first row bold when unstyled")
    eq(listOf(0, 25, 26, 63).map { SheetLook.letters(it) }, listOf("A", "Z", "AA", "BL"), "sheet: column letters")
    check(SheetLook.area("B2:B2") != null && SheetLook.area("ZZZ1:ZZZ2") == null &&
        SheetLook.area("C3:A1") == null, "sheet: merge refs")

    // Layout: one unit per letter
    val m = SheetLayout.Companion.Metrics(padX = 1f, padY = 1f, line = 10f,
        minWidth = 6f, maxWidth = 22f, maxLines = 4)
    val rows = listOf(listOf("a wide title over everything", "", ""), listOf("ab", "x".repeat(50), "1"),
        listOf("abcdefghi", "a\nb", ""), emptyList())
    val laid = SheetLayout.measure(rows, SheetLook(merges = listOf(SheetLook.Area(0, 0, 0, 2))), m,
        { t, _ -> t.length.toFloat() }, { t, _, w -> t.lines().sumOf { (it.length + w.toInt() - 1) / w.toInt() } })
    eq(listOf(laid.width(0), laid.width(1), laid.width(2)), listOf(11f, 22f, 6f), "layout: columns fit, a merged title aside")
    eq(listOf(laid.height(0), laid.height(1), laid.height(2), laid.height(3)), listOf(12f, 32f, 22f, 12f), "layout: rows fit wrapped lines")
    eq(laid.totalWidth, 39f, "layout: total")
    check(laid.columnAt(0f) == 0 && laid.columnAt(11f) == 1 && laid.columnAt(38f) == 2 &&
        laid.columnAt(999f) == 2 && laid.rowAt(-5f) == 0, "layout: cell under a point, clamped")
    check(laid.merge(0, 2) == SheetLook.Area(0, 0, 0, 2) && laid.merge(1, 0) == null, "layout: merged cells")
    check(SheetLayout(FloatArray(2) { 1f }, FloatArray(2) { 1f },
        listOf(SheetLook.Area(1, 1, 5000, 60), SheetLook.Area(0, 0, 900, 0))).merges ==
        listOf(SheetLook.Area(0, 0, 1, 0)), "layout: merges cut to the sheet")

    // The biggest sheet the app opens is measured without a long wait.
    val big = List(2000) { r -> List(64) { c -> if (c == 5) "some longer text that wraps $r" else "$r.$c" } }
    val start = System.nanoTime()
    SheetLayout.measure(big, SheetLook(), m, { t, _ -> t.length.toFloat() }, { _, _, _ -> 2 })
    check((System.nanoTime() - start) / 1_000_000 < 1500, "layout: big sheet is quick")

    val view = java.io.File("src/com/sudopydev/glassreader/SheetView.kt").readText()
    check(view.contains("SheetNodes(this"), "sheet: cells are there for TalkBack")
    val switch = java.io.File("src/com/sudopydev/glassreader/Segmented.kt").readText()
    check(switch.contains("to.left - from.first"),
        "switch: fill follows laid-out cells, so it is right in Hebrew")
}
