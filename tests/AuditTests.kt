package com.sudopydev.glassreader

/** Regressions from the 1.11.0 audit; run by main() in TestMain.kt. */
private fun partsOf(vararg entries: Pair<String, String>): Map<String, ByteArray> =
    entries.associate { (name, xml) -> name to xml.toByteArray() }

private fun elapsedMs(block: () -> Unit): Long {
    val start = System.nanoTime(); block()
    return (System.nanoTime() - start) / 1_000_000
}

fun auditOfficeTests() {
    fun rows(sheetData: String): List<List<String>> =
        (Office.parseXlsxParts(partsOf("xl/worksheets/sheet1.xml" to
            "<worksheet><sheetData>$sheetData</sheetData></worksheet>"))
            .blocks.first() as Office.Sheet).rows

    // A styled empty cell/row is self-closing: it must not swallow the
    // next one (42 used to show up in A1).
    eq(rows("""<row r="1"><c r="A1" s="1"/><c r="B1"><v>42</v></c></row>"""),
        listOf(listOf("", "42")), "xlsx: empty styled cell keeps columns")
    eq(rows("""<row r="1"><c r="A1"><v>1</v></c></row><row r="2"/>""" +
        """<row r="4" ht="1"><c r="A4"><v>4</v></c></row>"""),
        listOf(listOf("1"), listOf(), listOf(), listOf("4")),
        "xlsx: sparse rows keep their position")
    check(rows("""<row r="1048576"><c r="A1048576"><v>1</v></c></row>""").size <=
        OfficeCaps.MAX_ROWS, "xlsx: far row cannot allocate a million rows")

    eq(Office.formatNumber("1E20"), "100000000000000000000", "xlsx: 1E20 keeps magnitude")
    eq(Office.formatNumber("1E+30"), "1E+30", "xlsx: huge number stays scientific")
    eq(Office.formatNumber("0.30000000000000004"), "0.3", "xlsx: float noise rounded")
    eq(Office.formatNumber("1500"), "1500", "xlsx: integer zeros kept")
    eq(Office.formatNumber("-2.50"), "-2.5", "xlsx: negative decimal")
    eq(Office.formatNumber("0.0"), "0", "xlsx: zero")
    eq(Office.formatNumber("n/a"), "n/a", "xlsx: non-number untouched")

    val word = Office.parseDocxParts(partsOf("word/document.xml" to
        "<w:document><w:body><w:p w:rsid=\"1\"/><w:tbl><w:tr>" +
        "<w:tc><w:p><w:r><w:t>A</w:t></w:r></w:p></w:tc>" +
        "<w:tc><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc></w:tr></w:tbl>" +
        "<w:p><w:r><w:t>x</w:t><w:br w:type=\"page\"/><w:t>y&#x110000;z</w:t></w:r></w:p>" +
        "</w:body></w:document>")).blocks
    eq(word.first(), Office.Table(listOf(listOf("A", "B"))),
        "docx: empty paragraph before a table keeps the table")
    eq(Office.Doc(word.drop(1)).plainText().trim(), "x\nyz",
        "docx: page break + invalid entity keep the text")

    val ods = Office.parseOdfParts(partsOf("content.xml" to
        "<table:table table:name=\"S\"><table:table-row><table:table-cell table:style=\"a\"/>" +
        "<table:table-cell><text:p>B</text:p></table:table-cell></table:table-row>" +
        "<table:table-row table:number-rows-repeated=\"2\"><table:table-cell/></table:table-row>" +
        "<table:table-row><table:table-cell><text:p>end</text:p></table:table-cell></table:table-row>" +
        "<table:table-row table:number-rows-repeated=\"1048000\"><table:table-cell/></table:table-row>" +
        "</table:table>"), Detect.Kind.ODS).blocks.first() as Office.Sheet
    eq(ods.rows, listOf(listOf("", "B"), listOf(), listOf(), listOf("end")),
        "ods: empty cells and repeated rows keep positions")
    val odt = Office.parseOdfParts(partsOf("content.xml" to
        "<text:p text:style-name=\"P1\"/><table:table><table:table-row>" +
        "<table:table-cell/><table:table-cell><text:p>B</text:p></table:table-cell>" +
        "</table:table-row></table:table>"), Detect.Kind.ODT).blocks
    eq(odt, listOf<Office.Block>(Office.Table(listOf(listOf("", "B")))),
        "odt: empty paragraph + empty cell keep the table")
}

fun auditTextTests() {
    // Charset guessed from the first 256KB, disproved by the rest.
    val bytes = ByteArray(300_000) { 'a'.code.toByte() } +
        "שלום".toByteArray(charset("windows-1255"))
    val guess = Detect.detect("a.txt", null, bytes.copyOf(262_144))
    eq(guess.charset, "UTF-8", "charset: sample alone looks like UTF-8")
    val fixed = Detect.recheckCharset(guess, bytes)
    eq(fixed.charset, "windows-1255", "charset: whole file corrects the guess")
    val text = String(bytes, charset(fixed.charset))
    check(StrictEncode.encode(text, fixed.charset, false).contentEquals(bytes),
        "charset: late Hebrew survives open + save byte for byte")

    val broken = byteArrayOf(65, 0xFF.toByte(), 66)
    check(LossyDecode.isLossy(broken, "UTF-8", String(broken, Charsets.UTF_8)),
        "lossy: undecodable byte detected")
    val genuine = "a\uFFFDb".toByteArray()
    check(!LossyDecode.isLossy(genuine, "UTF-8", String(genuine, Charsets.UTF_8)),
        "lossy: a real U+FFFD in the file is not damage")

    // Hostile Markdown used to take seconds (1764ms for 1000 brackets).
    for (unit in listOf("[", "![", "*a ", "**a", "~~a", "`a", "[a](", "[a]( "))
        check(elapsedMs { Markdown.parse(unit.repeat(20_000)) } < 3_000,
            "markdown: 20k x '$unit' parses in bounded time")
    val link = (Markdown.parse("[a](http://x \"title\") ![p](q.png) [b] (c) [](d)")
        .first() as Markdown.Block.Para).runs
    eq(link.first(), Markdown.Run("a", link = "http://x"), "markdown: link with title")
    check(link.any { it.imageAlt && it.text.endsWith("p") }, "markdown: image alt")
    check(link.none { it.link == "c" || it.link == "d" }, "markdown: near-links stay text")
}

fun auditSecurityTests() {
    // The CSP must be live even when <head> only exists in a comment.
    for (page in listOf("<html><!--<head>--><body>hi", "<html><title><head></title>hi",
        "<!DOCTYPE html><html><head><title>t</title></head><body>hi", "hi")) {
        val html = HtmlSafe.sanitize(page).html
        val csp = html.indexOf("Content-Security-Policy")
        check(csp in 0 until html.indexOf("hi") && html.indexOf("<!--") !in 0 until csp,
            "html: CSP precedes document content: $page")
        eq(Regex("Content-Security-Policy").findAll(html).count(), 1, "html: one CSP: $page")
    }
    for (evil in listOf("<scr<script></script>ipt>alert(1)</script>",
        "<SCRIPT\n src=x>", "<iframe><iframe>", "<script/x>1</script >", "<script"))
        check(!Regex("<(script|iframe)", RegexOption.IGNORE_CASE)
            .containsMatchIn(HtmlSafe.sanitize(evil).html), "html: active tag gone: $evil")
    for (unit in listOf("<script>", "<video>", "</form>", "<form ", "<input>"))
        check(elapsedMs { HtmlSafe.sanitize(unit.repeat(50_000)) } < 3_000,
            "html: 50k x '$unit' sanitizes in bounded time")
    check(HtmlSafe.sanitizeSvg("<svg><script>x</script><path d=\"M0 0\"/></svg>").html
        .let { it.contains("<path") && !it.contains("script>") }, "svg: drawing kept, script gone")

    val own = listOf("/data/user/0/com.sudopydev.glassreader")
    fun allowed(scheme: String?, path: String? = null) = UriPolicy.allowed(scheme, path, own)
    check(allowed("content") && allowed("CONTENT"), "uri: content allowed")
    check(allowed("file", "/data/local/tmp/a.txt"), "uri: public file allowed")
    check(!allowed("file", own[0] + "/shared_prefs/glassreader.xml"),
        "uri: another app cannot open our private files through us")
    check(!allowed("file", own[0]) && !allowed("file", null) &&
        !allowed("file", "/proc/self/maps"), "uri: private root, unresolved, proc refused")
    check(allowed("file", own[0] + "2/x"), "uri: similarly named package is not ours")
    check(!allowed("http") && !allowed("javascript") && !allowed(null), "uri: other schemes refused")
}

fun auditUiRuleTests() {
    // WCAG relative luminance and contrast.
    fun channel(v: Int): Double = (v / 255.0).let {
        if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
    fun luminance(c: Int) = 0.2126 * channel(c shr 16 and 255) +
        0.7152 * channel(c shr 8 and 255) + 0.0722 * channel(c and 255)
    fun contrast(a: Int, b: Int): Double {
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }
    for (p in listOf(Palette(false), Palette(true), Palette(true, true))) {
        val name = "dark=${p.dark} black=${p.blackBg}"
        for ((what, color) in listOf("text" to p.text, "text2" to p.text2,
            "text3" to p.text3, "placeholder" to p.placeholder, "gutter" to p.gutter,
            "danger" to p.danger)) for (bg in listOf(p.bg, p.surface))
            check(contrast(color, bg) >= 4.5, "contrast: $what $name")
        for ((what, color) in listOf("comment" to p.codeComment, "string" to p.codeString,
            "keyword" to p.codeKeyword, "key" to p.codeKey, "number" to p.codeNumber))
            check(contrast(color, p.bg) >= 4.5, "contrast: code $what $name")
        check(contrast(p.onDanger, p.dangerFill) >= 4.5 &&
            contrast(p.onAccent, p.accent) >= 4.5, "contrast: button labels $name")
    }

    fun top(anchor: Int, menu: Int, screen: Int) = MenuAnchor.y(anchor, 48, menu, screen, 8, 6)
    eq(top(10, 300, 900), 64, "menu: below its button when it fits")
    eq(top(800, 300, 900), 494, "menu: above a button near the bottom")
    eq(top(10, 384, 400), 8, "menu: stays on a short screen")
    eq(top(10, 2_000, 400), 8, "menu: too tall starts at the margin and scrolls")

    val manifest = java.io.File("AndroidManifest.xml").readText()
    for (change in listOf("orientation", "screenSize", "uiMode", "fontScale", "density", "locale"))
        check(Regex("configChanges=\"[^\"]*\\b$change\\b").containsMatchIn(manifest),
            "manifest: $change handled without losing the open document")
    check(moduleSource("MainActivity").contains(
        "if (Build.VERSION.SDK_INT >= 28) info.longVersionCode"),
        "android 8: opening Settings must not need an Android 9 call")
    check(!manifest.contains("uses-permission"), "manifest: zero permissions")
}

fun auditOfficeViewerTests() {
    val rows = List(95) { r -> List(3) { c -> if (c == 2) "" else "r$r c$c" } }
    val table = Office.Table(rows)
    val para = Office.Para(listOf(Office.Run("Some "), Office.Run("bold", bold = true)))
    val pieces = OfficeLogic.pieces(listOf(para, table, Office.Table(emptyList())))
    eq(pieces.size, 4, "office: long table cut into pieces, empty one gone")
    eq(pieces.drop(1).map { it.from to it.to }, listOf(0 to 40, 40 to 80, 80 to 95),
        "office: pieces cover every row once")
    eq(OfficeLogic.columnCount(rows), 2, "office: blank trailing columns dropped")
    eq(OfficeLogic.texts(pieces[0]), listOf("Some bold"), "office: runs searched as one text")
    val texts = pieces.asSequence().map { OfficeLogic.texts(it) }
    eq(OfficeLogic.find(texts, "R94 C1"), listOf(OfficeLogic.Hit(3, 29)),
        "office: finds a cell that was never scrolled to")
    eq(OfficeLogic.find(texts, "some BOLD").size, 1, "office: finds across formatting")
    check(OfficeLogic.find(texts, "").isEmpty(), "office: empty query finds nothing")
    eq(OfficeLogic.find(texts, "r", cap = 5).size, 5, "office: hits capped")
    eq(OfficeLogic.longestPerColumn(listOf(listOf("a", "bbb"), listOf("cc\nd")), 2),
        listOf("cc", "bbb"), "office: one width per column, by longest line")

    // Sparse, short and past-the-cap cells keep honest positions.
    fun sheet(xml: String) = Office.parseXlsxParts(mapOf(
        "xl/workbook.xml" to "<workbook><sheets><sheet name=\"S\" r:id=\"rId1\"/></sheets></workbook>"
            .toByteArray(),
        "xl/worksheets/sheet1.xml" to "<sheetData>$xml</sheetData>".toByteArray()))
        .blocks.first() as Office.Sheet
    val far = sheet("<row r=\"1\"><c r=\"A1\"><v>1</v></c><c r=\"BM1\"><v>2</v></c></row>")
    check(far.truncated && far.rows == listOf(listOf("1")),
        "xlsx: a value past the last column is announced, not misplaced")
    check(sheet("<row r=\"2001\"><c r=\"A2001\"><v>1</v></c></row>").truncated,
        "xlsx: rows past the cap are announced")
    check(!sheet("<row r=\"1\"><c r=\"A1\"><v>1</v></c></row><row r=\"9999\"><c r=\"A9999\" s=\"1\"/></row>")
        .truncated, "xlsx: empty styled rows past the cap are no loss")
    val wasHebrew = Strings.hebrew
    Strings.hebrew = true
    check(Office.parseLegacy(ByteArray(0), Detect.Kind.LEGACY_DOC).note!!.contains("פורמט ישן"),
        "office: notes follow the app language")
    Strings.hebrew = wasHebrew
}

/** Rules whose bugs only show inside a running editor. */
fun auditEditorTests() {
    val editor = moduleSource("Editor")
    check(editor.contains("if (doc.version == 0 && !state.dirty && doc.initialText"),
        "editor: text the user cleared and saved never comes back")
    check(editor.contains("if (edited) find.textChanged()"),
        "editor: find positions refresh after an edit")
    check(editor.contains("state.charset = charsetOverride"),
        "editor: a UTF-8 copy keeps saving as UTF-8")
    check(editor.contains("lossy -> \"lossy\""),
        "editor: a file with undecodable bytes is copy-only")
    check(moduleSource("MainActivity").contains("awaitingSaveAs || pendingSaveAs != null"),
        "save as: an open picker survives process death")
    for (file in java.io.File("src/com/sudopydev/glassreader").listFiles()!!)
        check(file.readLines().size <= 900, "modularity: ${file.name} stays under 900 lines")
}
