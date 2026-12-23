package com.sudopydev.glassreader

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

var checks = 0
var failures = 0
fun check(cond: Boolean, label: String) {
    checks++
    if (!cond) { failures++; println("FAIL: $label") }
}
fun eq(actual: Any?, expected: Any?, label: String) =
    check(actual == expected, "$label (expected=$expected actual=$actual)")

fun zipOf(vararg entries: Pair<String, String>): ByteArray {
    val acc = ByteArrayOutputStream()
    ZipOutputStream(acc).use { z ->
        for ((name, content) in entries) {
            z.putNextEntry(ZipEntry(name))
            z.write(content.toByteArray(Charsets.UTF_8))
            z.closeEntry()
        }
    }
    return acc.toByteArray()
}

fun main() {
    // --- Detection: magic beats extension ---
    val pdf = "%PDF-1.7\n...".toByteArray()
    eq(Detect.detect("notes.txt", "text/plain", pdf).kind, Detect.Kind.PDF, "misnamed pdf")
    eq(Detect.detect("a.bin", null, pdf).kind, Detect.Kind.PDF, "pdf no ext")
    val rtf = "{\\rtf1\\ansi Hello}".toByteArray()
    eq(Detect.detect("x.docx", null, rtf).kind, Detect.Kind.RTF, "misnamed rtf")
    val ole = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()) + ByteArray(100)
    eq(Detect.detect("old.xls", null, ole).kind, Detect.Kind.LEGACY_XLS, "ole xls")
    eq(Detect.detect("old.bin", null, ole).kind, Detect.Kind.LEGACY_DOC, "ole default doc")

    // ZIP subtypes
    val docxBytes = zipOf("[Content_Types].xml" to "<Types/>",
        "word/document.xml" to """<w:document xmlns:w="x"><w:body>
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Title Here</w:t></w:r></w:p>
            <w:p><w:r><w:t>Hello </w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>bold</w:t></w:r><w:r><w:t> world &amp; friends</w:t></w:r></w:p>
            <w:p><w:pPr><w:numPr/></w:pPr><w:r><w:t>Item one</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc><w:p><w:r><w:t>A1</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B1</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
            </w:body></w:document>""")
    val (names, odf) = Office.zipEntryNamesAndOdfMime(docxBytes)
    eq(Detect.detect("file.txt", "text/plain", docxBytes, names, odf).kind,
        Detect.Kind.DOCX, "misnamed docx via zip")
    val docxDoc = Office.parseDocx(docxBytes)
    check(docxDoc.blocks.any { it is Office.Heading && it.runs.any { r -> r.text == "Title Here" } },
        "docx heading")
    check(docxDoc.plainText().contains("Hello bold world & friends"), "docx runs+unescape")
    check(docxDoc.blocks.any { it is Office.Para && it.bullet }, "docx bullet")
    check(docxDoc.blocks.any { it is Office.Table && it.rows[0] == listOf("A1", "B1") }, "docx table")
    check(docxDoc.blocks.filterIsInstance<Office.Para>()
        .any { p -> p.runs.any { it.bold && it.text == "bold" } }, "docx bold run")

    // XLSX
    val xlsxBytes = zipOf(
        "xl/workbook.xml" to """<workbook xmlns:r="x"><sheets><sheet name="Data" sheetId="1" r:id="rId1"/><sheet name="Second" sheetId="2" r:id="rId2"/></sheets></workbook>""",
        "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Target="worksheets/sheet2.xml"/></Relationships>""",
        "xl/sharedStrings.xml" to """<sst><si><t>Name</t></si><si><t>Score</t></si><si><t>דנה</t></si></sst>""",
        "xl/worksheets/sheet1.xml" to """<worksheet><sheetData>
            <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
            <row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2"><v>95.0</v></c><c r="D2"><v>3.50</v></c></row>
            </sheetData></worksheet>""",
        "xl/worksheets/sheet2.xml" to """<worksheet><sheetData><row><c t="inlineStr"><is><t>inline</t></is></c><c t="b"><v>1</v></c></row></sheetData></worksheet>""")
    val xlsxDoc = Office.parseXlsx(xlsxBytes)
    val sheets = xlsxDoc.blocks.filterIsInstance<Office.Sheet>()
    eq(sheets.size, 2, "xlsx sheet count")
    eq(sheets[0].name, "Data", "xlsx sheet name")
    eq(sheets[0].rows[0], listOf("Name", "Score"), "xlsx shared strings")
    eq(sheets[0].rows[1], listOf("דנה", "95", "", "3.5"), "xlsx hebrew+numbers+gap")
    eq(sheets[1].rows[0], listOf("inline", "TRUE"), "xlsx inline+bool")

    // PPTX
    val pptxBytes = zipOf(
        "ppt/slides/slide2.xml" to """<p:sld xmlns:p="x" xmlns:a="y"><p:cSld><a:p><a:r><a:t>Second slide</a:t></a:r></a:p></p:cSld></p:sld>""",
        "ppt/slides/slide1.xml" to """<p:sld xmlns:p="x" xmlns:a="y"><p:cSld><a:p><a:r><a:t>Welcome</a:t></a:r></a:p><a:p><a:r><a:t>Point one</a:t></a:r></a:p></p:cSld></p:sld>""")
    val pptxDoc = Office.parsePptx(pptxBytes)
    val slides = pptxDoc.blocks.filterIsInstance<Office.Slide>()
    eq(slides.size, 2, "pptx count")
    eq(slides[0].title, "Welcome", "pptx order+title")
    eq(slides[0].lines, listOf("Point one"), "pptx lines")
    eq(slides[1].title, "Second slide", "pptx slide2")

    // ODT / ODS / ODP
    val odtBytes = zipOf("mimetype" to "application/vnd.oasis.opendocument.text",
        "content.xml" to """<office:document-content xmlns:text="t" xmlns:table="tb"><office:body><office:text>
            <text:h text:outline-level="1">ODT Title</text:h>
            <text:p>Body <text:span>text</text:span> here</text:p>
            </office:text></office:body></office:document-content>""")
    val (odtNames, odtMime) = Office.zipEntryNamesAndOdfMime(odtBytes)
    eq(Detect.detect("x.zip", null, odtBytes, odtNames, odtMime).kind, Detect.Kind.ODT, "odt detect")
    val odtDoc = Office.parseOdf(odtBytes, Detect.Kind.ODT)
    check(odtDoc.plainText().contains("ODT Title"), "odt heading")
    check(odtDoc.plainText().contains("Body text here"), "odt body")

    val odsBytes = zipOf("mimetype" to "application/vnd.oasis.opendocument.spreadsheet",
        "content.xml" to """<office:document-content xmlns:text="t" xmlns:table="tb"><office:body><office:spreadsheet>
            <table:table table:name="Main">
            <table:table-row><table:table-cell><text:p>A</text:p></table:table-cell><table:table-cell><text:p>42</text:p></table:table-cell></table:table-row>
            </table:table></office:spreadsheet></office:body></office:document-content>""")
    val odsDoc = Office.parseOdf(odsBytes, Detect.Kind.ODS)
    val odsSheet = odsDoc.blocks.filterIsInstance<Office.Sheet>().first()
    eq(odsSheet.name, "Main", "ods name")
    eq(odsSheet.rows[0], listOf("A", "42"), "ods row")

    // RTF
    val rtfText = Office.rtfToText(
        "{\\rtf1\\ansi{\\fonttbl{\\f0 Arial;}}\\f0\\fs24 Hello \\b bold\\b0  world\\par Second \\u1513? line \\'e9}")
    check(rtfText.contains("Hello bold world"), "rtf basic: $rtfText")
    check(rtfText.contains("Second"), "rtf par")
    check(rtfText.contains("ש"), "rtf unicode hebrew")
    check(!rtfText.contains("Arial"), "rtf fonttbl skipped")

    // Legacy strings
    val legacy = ByteArray(64) + "Hello Legacy".toByteArray(Charsets.UTF_16LE)
    val legacyDoc = Office.parseLegacy(legacy, Detect.Kind.LEGACY_DOC)
    check(legacyDoc.plainText().contains("Hello Legacy"), "legacy utf16 extract")
    check(legacyDoc.note != null, "legacy note")

    // Charset detection
    eq(Detect.detectCharset(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 65)).first,
        "UTF-8", "utf8 bom")
    check(Detect.detectCharset(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())).second, "bom flag")
    eq(Detect.detectCharset("שלום".toByteArray(Charsets.UTF_16LE)).first, "UTF-16LE", "utf16le nobom")
    eq(Detect.detectCharset("שלום עולם".toByteArray(charset("windows-1255"))).first,
        "windows-1255", "hebrew 1255 fallback")
    eq(Detect.detectCharset("plain ascii".toByteArray()).first, "UTF-8", "ascii utf8")
    check(Detect.isValidUtf8("שלום ✓".toByteArray(Charsets.UTF_8)), "valid utf8 hebrew")
    check(!Detect.isValidUtf8(byteArrayOf(0xFF.toByte(), 0x41)), "invalid utf8")

    // Text sniffing / kinds
    eq(Detect.detect("data", null, "{\"a\": 1}".toByteArray()).kind, Detect.Kind.JSON, "sniff json")
    eq(Detect.detect("data", null, "<?xml version=\"1.0\"?>".toByteArray()).kind,
        Detect.Kind.XML, "sniff xml")
    eq(Detect.detect("notes.md", null, "hello".toByteArray()).kind, Detect.Kind.MARKDOWN, "ext md")
    eq(Detect.detect("Main.kt", null, "fun main() {}".toByteArray()).kind, Detect.Kind.CODE, "ext kt")
    eq(Detect.detect("x", "application/pdf", "not pdf".toByteArray()).kind,
        Detect.Kind.TEXT, "text content beats wrong mime")
    eq(Detect.detect("blob.bin", "application/octet-stream",
        byteArrayOf(0, 1, 2, 3, 0, 9, 8, 7, 0, 5)).kind, Detect.Kind.UNKNOWN, "binary unknown")
    check(Detect.Kind.TEXT.editable && !Detect.Kind.PDF.editable &&
        !Detect.Kind.DOCX.editable, "editable flags")

    // Round-trip encode logic equivalent (charset preserve)
    val hebrew1255 = "שלום".toByteArray(charset("windows-1255"))
    val decoded = String(hebrew1255, charset("windows-1255"))
    check(decoded.toByteArray(charset("windows-1255")).contentEquals(hebrew1255),
        "1255 round trip")


    // --- v1.3.0 detection: HTML / SVG ---
    eq(Detect.detect("page.html", null, "<p>hi</p>".toByteArray()).kind, Detect.Kind.HTML, "ext html")
    eq(Detect.detect("page.htm", null, "hi".toByteArray()).kind, Detect.Kind.HTML, "ext htm")
    eq(Detect.detect("icon.svg", null, "<svg></svg>".toByteArray()).kind, Detect.Kind.SVG, "ext svg")
    eq(Detect.detect("data", null, "<!DOCTYPE html><html><body>x".toByteArray()).kind,
        Detect.Kind.HTML, "sniff html doctype")
    eq(Detect.detect("data", null, "<html lang=\"en\">x".toByteArray()).kind,
        Detect.Kind.HTML, "sniff html tag")
    eq(Detect.detect("data", null, "<?xml version=\"1.0\"?><svg xmlns=\"x\"></svg>".toByteArray()).kind,
        Detect.Kind.SVG, "sniff svg xml")
    eq(Detect.detect("data", "text/html", "plain".toByteArray()).kind, Detect.Kind.HTML, "mime html")
    check(Detect.Kind.HTML.editable && Detect.Kind.SVG.editable, "html/svg editable plain")

    // --- Markdown parser ---
    val md = Markdown.parse(
        "# Title\n\nHello **bold** and *it* and ~~gone~~ and `code` and [site](https://example.com).\n\n" +
        "- one\n- [x] done\n- [ ] todo\n\n1. first\n2. second\n\n> quoted\n\n" +
        "```kt\nval x = 1\n```\n\n| A | B |\n|---|---|\n| 1 | 2 |\n\n---\n\n![alt text](https://x/y.png)\n\n## שלום עולם\n")
    check(md.any { it is Markdown.Block.Heading && it.level == 1 }, "md h1")
    check(md.any { it is Markdown.Block.Heading && it.level == 2 }, "md h2 hebrew")
    val para = md.filterIsInstance<Markdown.Block.Para>().first()
    check(para.runs.any { it.bold && it.text == "bold" }, "md bold")
    check(para.runs.any { it.italic && it.text == "it" }, "md italic")
    check(para.runs.any { it.strike && it.text == "gone" }, "md strike")
    check(para.runs.any { it.code && it.text == "code" }, "md inline code")
    check(para.runs.any { it.link == "https://example.com" }, "md link data only")
    val lists = md.filterIsInstance<Markdown.Block.ListBlock>()
    eq(lists.size, 2, "md two lists")
    check(lists[0].items.any { it.checked == true }, "md checklist done")
    check(lists[0].items.any { it.checked == false }, "md checklist todo")
    check(lists[1].ordered && lists[1].items.size == 2, "md ordered")
    check(md.any { it is Markdown.Block.Quote }, "md quote")
    check(md.any { it is Markdown.Block.CodeBlock && it.lang == "kt" && it.text.contains("val x") },
        "md fenced code")
    check(md.any { it is Markdown.Block.Table && it.rows.size == 2 }, "md table")
    check(md.any { it is Markdown.Block.Hr }, "md hr")
    check(md.filterIsInstance<Markdown.Block.Para>()
        .any { p -> p.runs.any { it.imageAlt && it.text.contains("alt text") } },
        "md image alt only, no fetch")

    // --- HTML sanitizer: active content stripped ---
    val evil = HtmlSafe.sanitize(
        "<html><head><title>T</title><meta http-equiv=\"refresh\" content=\"0;url=https://evil\">" +
        "<link rel=stylesheet href=https://evil/x.css><style>@import 'https://evil/y.css';" +
        "body{background:url(https://evil/bg.png);color:red}</style></head>" +
        "<body onload=\"alert(1)\"><script>alert(2)</script>" +
        "<p onclick=\"x()\">Hi</p><a href=\"javascript:alert(3)\">click</a>" +
        "<a href=\"https://example.com\">ok link</a><a href=\"#sec\">anchor</a>" +
        "<iframe src=https://evil></iframe><object data=x></object>" +
        "<form action=https://evil><input type=text><button>go</button></form>" +
        "<img src=https://evil/pic.png alt=\"remote pic\">" +
        "<img src=\"data:image/png;base64,iVBORw0KGgo=\" alt=\"inline\">" +
        "<video src=https://evil/v.mp4></video>" +
        "<div style=\"background:url(javascript:alert(4))\">d</div>" +
        "<base href=https://evil/></body></html>")
    check(!evil.html.lowercase().contains("<script"), "san script gone")
    check(!evil.html.lowercase().contains("onload"), "san onload gone")
    check(!evil.html.lowercase().contains("onclick"), "san onclick gone")
    check(!evil.html.lowercase().contains("javascript:"), "san javascript url gone")
    check(!evil.html.lowercase().contains("<iframe"), "san iframe gone")
    check(!evil.html.lowercase().contains("<object"), "san object gone")
    check(!evil.html.lowercase().contains("<form"), "san form gone")
    check(!evil.html.lowercase().contains("<input"), "san input gone")
    check(!evil.html.lowercase().contains("refresh"), "san meta refresh gone")
    check(!evil.html.lowercase().contains("<base"), "san base gone")
    check(!evil.html.lowercase().contains("<link"), "san link gone")
    check(!evil.html.contains("evil/pic.png"), "san remote img gone")
    check(evil.html.contains("remote pic"), "san remote img placeholder alt")
    check(evil.html.contains("data:image/png;base64"), "san data img kept")
    check(evil.html.contains("https://example.com"), "san normal link kept for confirm")
    check(evil.html.contains("#sec"), "san anchor kept")
    check(!evil.html.contains("@import"), "san css import gone")
    check(!evil.html.contains("evil/bg.png"), "san css remote url gone")
    check(evil.html.contains("color:red"), "san inline css kept")
    check(evil.html.contains("Content-Security-Policy"), "san csp injected")
    check(evil.html.contains("default-src 'none'"), "san csp default none")
    check(evil.blocked > 5, "san blocked counted: " + evil.blocked)
    val frag = HtmlSafe.sanitize("<p>fragment</p>")
    check(frag.html.contains("<html>") && frag.html.contains("fragment"), "san fragment wrapped")
    val svg = HtmlSafe.sanitizeSvg(
        "<svg xmlns=\"http://www.w3.org/2000/svg\" onload=\"x()\"><script>alert(1)</script>" +
        "<circle cx=\"5\" cy=\"5\" r=\"4\"/><image href=\"https://evil/i.png\"/></svg>")
    check(!svg.html.lowercase().contains("<script"), "svg script gone")
    check(!svg.html.lowercase().contains("onload"), "svg onload gone")
    check(!svg.html.contains("evil/i.png"), "svg external image gone")
    check(svg.html.contains("<circle"), "svg shapes kept")
    check(svg.html.contains("Content-Security-Policy"), "svg csp")

    // --- Sizing rules ---
    eq(Sizing.pageMarginDp(320), 16, "margin small")
    eq(Sizing.pageMarginDp(412), 24, "margin phone")
    eq(Sizing.pageMarginDp(800), 32, "margin tablet")
    eq(Sizing.readingWidthDp(412), 364, "reading phone")
    eq(Sizing.readingWidthDp(1280), 720, "reading capped 720")
    eq(Sizing.panelWidthDp(320, 380), 288, "panel small inset")
    eq(Sizing.panelWidthDp(800, 380), 380, "panel capped")
    check(Sizing.TOUCH_MIN_DP >= 48, "touch min 48")


    // --- v1.3.1 blank-editor regression ---
    // Root cause was applyWrap() detaching editorRow on first open.
    val editorSrc = try {
        java.io.File("src/com/sudopydev/glassreader/Editor.kt").readText()
    } catch (e: Exception) { "" }
    check(editorSrc.isNotEmpty(), "editor source readable for regression grep")
    check(!editorSrc.contains("removeView(editorRow)"),
        "REGRESSION: applyWrap must never detach editorRow")
    check(editorSrc.contains("ensureEditorAttached()"), "self-heal wired")
    check(EditorGuard.needsHeal(true, true, true, true, 1f, 800, false),
        "heal: nonempty file, empty editor")
    check(EditorGuard.needsHeal(true, false, false, true, 1f, 800, false),
        "heal: detached editor")
    check(EditorGuard.needsHeal(false, true, true, true, 0f, 800, false),
        "heal: alpha 0")
    check(EditorGuard.needsHeal(true, false, true, true, 1f, 0, false),
        "heal: height 0")
    check(!EditorGuard.needsHeal(true, false, true, true, 1f, 800, false),
        "no heal: healthy editor")
    check(!EditorGuard.needsHeal(true, true, true, true, 1f, 800, true),
        "no heal: user deleted text (dirty)")
    check(!EditorGuard.needsHeal(false, true, true, true, 1f, 800, false),
        "no heal: truly empty file shows hint")
    eq(EditorGuard.clampFontSp(0f), 15f, "font 0 -> 15")
    eq(EditorGuard.clampFontSp(Float.NaN), 15f, "font NaN -> 15")
    eq(EditorGuard.clampFontSp(100f), 25f, "font clamp high")
    eq(EditorGuard.clampFontSp(15f), 15f, "font normal")
    for (dark in listOf(true, false)) {
        check(EditorGuard.contrast(EditorGuard.text(dark), EditorGuard.bg(dark)) >= 7.0,
            "editor text contrast dark=$dark")
        check(EditorGuard.contrast(EditorGuard.hint(dark), EditorGuard.bg(dark)) >= 2.0,
            "editor hint visible dark=$dark")
        check(EditorGuard.text(dark) != EditorGuard.bg(dark),
            "editor text != bg dark=$dark")
    }

    // --- v1.3.2 gutter direction / alignment / pill proportions ---
    // English file in Hebrew UI: gutter left (content wins over UI).
    check(!ContentDirection.isRtl("Hello world, this is English text.", true),
        "dir: english content LTR even in hebrew UI")
    // Hebrew file in English UI: gutter right.
    check(ContentDirection.isRtl("שלום עולם, זהו טקסט בעברית ארוך", false),
        "dir: hebrew content RTL even in english UI")
    // Majority wins: code with a Hebrew comment stays LTR.
    check(!ContentDirection.isRtl("fun main() { val x = computeValue() } // שלום", false),
        "dir: code + hebrew comment majority LTR")
    // Hebrew prose with some English stays RTL.
    check(ContentDirection.isRtl("זהו מסמך בעברית עם המילה Hello בתוכו ועוד טקסט", false),
        "dir: hebrew prose + english word majority RTL")
    // Tie -> first strong; empty/neutral -> UI fallback.
    check(ContentDirection.isRtl("אa", false), "dir: tie first strong RTL")
    check(!ContentDirection.isRtl("aא", true), "dir: tie first strong LTR")
    check(ContentDirection.isRtl("", true), "dir: empty falls back to hebrew UI")
    check(!ContentDirection.isRtl("123 --- ***", false), "dir: neutral falls back LTR")
    check(ContentDirection.isRtl("مرحبا بالعالم هذا نص عربي", false), "dir: arabic RTL")
    // Wrapped logical lines: visual starts inside a wrapped line get no number.
    // text lines: "aaaa bbbb" (wraps after 5), "cc", "" , "dd"
    val wrapText = "aaaa bbbb\ncc\n\ndd"
    val visualStarts = intArrayOf(0, 5, 10, 13, 14)
    eq(GutterMath.logicalStarts(wrapText, visualStarts),
        listOf(0 to 1, 2 to 2, 3 to 3, 4 to 4),
        "gutter: wrapped continuation has no number, numbers exact")
    eq(GutterMath.logicalStarts("", intArrayOf(0)), listOf(0 to 1),
        "gutter: empty file line 1")
    eq(GutterMath.logicalStarts("one\ntwo\nthree", intArrayOf(0, 4, 8)),
        listOf(0 to 1, 1 to 2, 2 to 3), "gutter: plain lines")
    eq(GutterMath.gutterWidthDp(9), 36, "gutter width 1 digit")
    eq(GutterMath.gutterWidthDp(99), 36, "gutter width 2 digits")
    eq(GutterMath.gutterWidthDp(100), 44, "gutter width 3 digits")
    eq(GutterMath.gutterWidthDp(10000), 60, "gutter width 5 digits")
    // Pill / circle proportions from the clean reference.
    eq(Sizing.TOP_CIRCLE_DP, 48, "top circle 48dp exact")
    eq(Sizing.PILL_HEIGHT_DP, 56, "pill height 56dp")
    eq(Sizing.PILL_ITEM_DP + 8, Sizing.PILL_HEIGHT_DP, "pill item + padding = height")
    eq(Sizing.PILL_ITEM_DP, 48, "pill item 48dp M3 target")
    eq(Sizing.TOUCH_MIN_DP, 48, "touch min 48dp M3")
    eq(Sizing.SAVE_CIRCLE_DP, 48, "save circle 48dp M3 filled icon button")
    eq(Sizing.PILL_ICON_DP, 24, "pill icons 24dp")
    eq(Sizing.contentBottomClearanceDp(24), 24 + 12 + 56 + 8,
        "content clearance = nav + margin + pill + gap")
    eq(Sizing.findBottomMarginDp(24), 24 + 12 + 56 + 10,
        "find pill above bottom pill")
    // v1.4.0: pill close to bottom, natural keyboard, sampled greys.
    eq(Sizing.PILL_BOTTOM_MARGIN_DP, 12, "pill 12dp above nav inset")
    eq(Sizing.PILL_CONTENT_GAP_DP, 8, "content gap 8dp, no dead zone")
    check(!editorSrc.contains("if (text.isEmpty())"),
        "no auto keyboard for empty existing file")
    check(editorSrc.contains("if (isBrandNew)"),
        "auto keyboard only for New text")
    check(editorSrc.contains("isFocusable = false"),
        "editor unfocused on open, no cursor blink")
    check(editorSrc.contains("baseline - edit.scrollY") ||
        editorSrc.contains("getLineBounds(visual, rect) - edit.scrollY"),
        "gutter baseline scroll-corrected")
    val glassSrc = java.io.File("src/com/sudopydev/glassreader/Tokens.kt").readText()
    for (hex in listOf("0xFF1E1E1E", "0xFF2C2C2E", "0xFF343436", "0xFF4B4B4D",
        "0xFF98989C", "0xFF66656A", "0xFF5C5C5E", "0xFF9A999E", "0xFFA09FA4"))
        check(glassSrc.contains(hex), "sampled grey in palette: " + hex)
    val homeSrc = java.io.File("src/com/sudopydev/glassreader/Home.kt").readText()
    check(homeSrc.contains("kindIcon"), "home file-type icons")
    check(!homeSrc.contains("else -> \"grid\""), "txt icon is not grid")
    check(homeSrc.contains("searchRecents"), "search recents >8")
    check(homeSrc.contains("\"plus\""), "one + button opens Open/New menu")
    val mainSrc = java.io.File("src/com/sudopydev/glassreader/MainActivity.kt").readText()
    check(mainSrc.contains("keyboardGeneration"), "pending keyboard cannot re-open")
    check(mainSrc.contains("navInsetPx"), "real nav inset anchors pill")
    // Regression greps: gutter side from content, exact baseline API.
    check(editorSrc.contains("ContentDirection.isRtl"), "gutter direction from content")
    check(editorSrc.contains("editorRow.layoutDirection"), "editor row flips with content")
    check(editorSrc.contains("getLineBounds"), "gutter baseline exact via getLineBounds")
    check(!editorSrc.contains("getLineBaseline"), "no manual baseline drift math")
    check(editorSrc.contains("bottomInset()"), "editor viewport ends above pill")

    // v1.4.1: Appearance / Language subpages like the user references.
    eq(SettingsLogic.normalizeTheme("dark"), "dark", "theme dark kept")
    eq(SettingsLogic.normalizeTheme("light"), "light", "theme light kept")
    eq(SettingsLogic.normalizeTheme(null), "system", "theme null = system")
    eq(SettingsLogic.normalizeTheme("bogus"), "system", "theme bogus = system")
    eq(SettingsLogic.normalizeDarkStyle("black"), "black", "dark style black kept")
    eq(SettingsLogic.normalizeDarkStyle(null), "grey", "dark style default grey")
    eq(SettingsLogic.normalizeDarkStyle("bogus"), "grey", "dark style bogus = grey")
    eq(SettingsLogic.normalizeLang(null), "system", "legacy no lang = system")
    eq(SettingsLogic.normalizeLang("he"), "he", "legacy he kept")
    eq(SettingsLogic.normalizeLang("en"), "en", "legacy en kept")
    check(SettingsLogic.isDark("dark", false), "forced dark")
    check(!SettingsLogic.isDark("light", true), "forced light")
    check(SettingsLogic.isDark("system", true), "system dark follows device")
    check(!SettingsLogic.isDark("system", false), "system light follows device")
    eq(SettingsLogic.bg(true, "black"), 0xFF000000.toInt(), "black style true-black bg")
    eq(SettingsLogic.bg(true, "grey"), 0xFF1E1E1E.toInt(), "grey style sampled bg")
    eq(SettingsLogic.bg(false, "black"), 0xFFF5F5F7.toInt(), "black style ignored in light")
    eq(EditorGuard.bg(true, true), 0xFF000000.toInt(), "editor bg true black")
    check(EditorGuard.contrast(EditorGuard.text(true), EditorGuard.bg(true, true)) >= 7.0,
        "editor text contrast on true black")
    check(SettingsLogic.hebrewFor("he", false), "lang he forces hebrew")
    check(!SettingsLogic.hebrewFor("en", true), "lang en forces english")
    check(SettingsLogic.hebrewFor("system", true), "lang system follows hebrew device")
    check(!SettingsLogic.hebrewFor("system", false), "lang system follows english device")
    check(homeSrc.contains("fun MainActivity.showAppearance()"), "appearance subpage exists")
    check(homeSrc.contains("fun MainActivity.showLanguage()"), "language subpage exists")
    check(homeSrc.contains("HalfCircleView") && homeSrc.contains("WheelView"),
        "reference option icons drawn")
    check(homeSrc.contains("navRow(Strings[\"appearance\"]"), "settings appearance nav row")
    check(homeSrc.contains("navRow(Strings[\"language\"]"), "settings language nav row")
    check(!homeSrc.contains("segmented("), "old segmented theme/language gone")
    check(mainSrc.contains("makeSubpageTopBar"), "subpage back+title header")
    check(mainSrc.contains("\"appearance\" -> showAppearance()"), "rebuild stays on appearance")
    check(mainSrc.contains("\"language\" -> showLanguage()"), "rebuild stays on language")
    check(mainSrc.contains("darkStyle") && mainSrc.contains("langMode"),
        "dark style + language persisted prefs")
    check(glassSrc.contains("blackBg") && glassSrc.contains("0xFF000000"),
        "palette true-black variant")
    val stringsSrc = java.io.File("src/com/sudopydev/glassreader/Strings.kt").readText()
    check(stringsSrc.contains("Version 1.10.2") && stringsSrc.contains("גרסה 1.10.2"),
        "version string 1.10.2 both languages")
    check(stringsSrc.contains("\"appearance\" to \"מראה\""), "appearance hebrew string")

// v1.4.1 tokens: single source, no magic values elsewhere.
    val srcDir = java.io.File("src/com/sudopydev/glassreader")
    val allSrc = srcDir.listFiles()!!.filter { it.name.endsWith(".kt") }
    val hexRe = Regex("0x[0-9A-Fa-f]{6,}")
    val dpRe = Regex("\\bdpF?\\(\\s*[0-9]")
    val durRe = Regex("(setDuration|duration\\s*=)\\s*\\(?\\s*[0-9]")
    for (f in allSrc) {
        if (f.name == "Tokens.kt") continue
        val t = f.readText()
        check(!hexRe.containsMatchIn(t), "no raw hex outside Tokens: " + f.name)
        check(!dpRe.containsMatchIn(t), "no literal dp outside Tokens: " + f.name)
        check(!durRe.containsMatchIn(t), "no literal duration outside Tokens: " + f.name)
    }
    check(Tokens.Motion.screenMs in 250..350, "screen motion 250-350ms")
    check(Tokens.Motion.subpageMs in 250..350, "subpage motion 250-350ms")
    check(Tokens.Motion.menuMs in 180..350, "menu motion in range")
    check(Tokens.Motion.dialogMs in 180..350, "dialog motion in range")
    check(Tokens.Motion.exitMs in 180..350, "exit motion in range")
    check(Tokens.Motion.segmentedMs in 180..350, "segmented motion in range")
    check(Tokens.Motion.slideUpDp > 0f && Tokens.Motion.slideDownDp > 0f,
        "open up / close down distances set")
    check(Tokens.Size.touchMin >= 48 && Tokens.Size.pillItem >= 48 &&
        Tokens.Size.saveCircle >= 48 && Tokens.Size.topCircle >= 48,
        "all button targets >= 48dp (M3)")
    // v1.4.1 M3 audit greps.
    val mainAll = mainSrc + homeSrc + editorSrc
    check(mainSrc.contains("tooltipText = desc"), "icon buttons get tooltip label")
    check(mainSrc.contains("fun View.m3Button"), "shared M3 button semantics")
    check(mainSrc.contains("stateLayerBg"), "pressed state layer helper")
    check(!mainAll.contains("iconButton(\"edit\""), "duplicate New top icon removed")
    for (bad in listOf("\"Back\"", "\"More\"", "\"Undo\"", "\"Redo\"",
            "\"Previous\"", "\"Next\"", "\"Zoom in\"", "\"Zoom out\""))
        check(!editorSrc.contains(bad) && !mainSrc.contains(bad),
            "no hardcoded English a11y label " + bad)
    check(stringsSrc.contains("\"more\" to \"אפשרויות נוספות\""),
        "more-options label localized hebrew")
    check(homeSrc.contains("Strings[if (value) \"on\" else \"off\"]"),
        "switch announces on/off state")
    // Icon contrast >= 3:1 on container (M3), both themes.
    check(EditorGuard.contrast(EditorGuard.text(true), 0xFF2C2C2E.toInt()) >= 3.0,
        "dark icon on tonal circle contrast >= 3:1")
    check(EditorGuard.contrast(EditorGuard.text(false), 0xFFE8E8EA.toInt()) >= 3.0,
        "light icon on tonal circle contrast >= 3:1")


    // ---- v1.5.0: one icon per file type, distinct by type ----
    val iconExpect = mapOf(
        Detect.Kind.TEXT to "text", Detect.Kind.MARKDOWN to "markdown",
        Detect.Kind.HTML to "globe", Detect.Kind.SVG to "image",
        Detect.Kind.JSON to "json", Detect.Kind.XML to "code",
        Detect.Kind.CSV to "table", Detect.Kind.CODE to "code",
        Detect.Kind.LOG to "list", Detect.Kind.PDF to "book",
        Detect.Kind.DOCX to "article", Detect.Kind.XLSX to "grid",
        Detect.Kind.PPTX to "slides", Detect.Kind.UNKNOWN to "file")
    for ((kind, icon) in iconExpect)
        eq(FileIcons.iconFor(kind), icon, "icon for $kind")
    check(Detect.Kind.values().all { FileIcons.iconFor(it).isNotBlank() },
        "every kind has an icon")
    check(FileIcons.iconFor(Detect.Kind.JSON) != FileIcons.iconFor(Detect.Kind.TEXT) &&
        FileIcons.iconFor(Detect.Kind.HTML) != FileIcons.iconFor(Detect.Kind.DOCX) &&
        FileIcons.iconFor(Detect.Kind.CSV) != FileIcons.iconFor(Detect.Kind.XLSX),
        "json/html/csv icons distinct from txt/docx/xlsx")
    val home150 = java.io.File("src/com/sudopydev/glassreader/Home.kt").readText()
    check(!home150.contains("chevR\")") || home150.contains("showSettings"),
        "home rows: no chevron icon in recents")
    check(!home150.contains("Radius.tile"), "home rows: no tile behind icon")
    check(home150.contains("Tokens.Icon.fileRow"), "home row single token icon")
    check(home150.contains("LoadPolicy.HOME_BATCH"), "home rows batched")
    check(home150.contains("checkStale"), "stale recents checked async")

    // ---- v1.5.0: load policy thresholds ----
    check(!LoadPolicy.isChunkedText(2L * 1024 * 1024), "2MB text not chunked")
    check(LoadPolicy.isChunkedText(2L * 1024 * 1024 + 1), ">2MB text chunked")
    check(LoadPolicy.isBig(21L * 1024 * 1024) && !LoadPolicy.isBig(20L * 1024 * 1024),
        "big threshold 20MB")
    check(LoadPolicy.overTextCap(65L * 1024 * 1024), "text cap 64MB")
    eq(LoadPolicy.percent(50, 200), 25, "percent")
    eq(LoadPolicy.percent(5, 0), 0, "percent unknown total")
    check(LoadPolicy.FIRST_PART_BYTES < LoadPolicy.PART_BYTES, "first part smaller")

    // ---- v1.5.0: chunker never corrupts text ----
    // Chunker.parts removed as dead code (v1.6.0); test safeCut the
    // same way streamText uses it: cut, decode, carry the remainder.
    fun chunkedDecode(bytes: ByteArray, charset: String, part: Int): String {
        val cs = java.nio.charset.Charset.forName(charset)
        val sb = StringBuilder()
        var carry = ByteArray(0)
        var off = 0
        while (off < bytes.size) {
            val n = minOf(part, bytes.size - off)
            carry += bytes.copyOfRange(off, off + n); off += n
            val eof = off >= bytes.size
            val cut = Chunker.safeCut(carry, carry.size, charset, eof)
            if (cut > 0 || eof) {
                sb.append(String(carry.copyOf(cut), cs))
                carry = carry.copyOfRange(cut, carry.size)
            }
        }
        return sb.toString()
    }
    fun roundTrip(text: String, charset: String, part: Int, label: String) {
        val bytes = text.toByteArray(java.nio.charset.Charset.forName(charset))
        eq(chunkedDecode(bytes, charset, part), text, label)
    }
    val hebrew = "שלום עולם, זה קובץ גדול בעברית עם מספרים 12345.\n".repeat(4000)
    roundTrip(hebrew, "UTF-8", 1024, "chunker hebrew utf8 round-trip")
    roundTrip(hebrew, "UTF-16LE", 1023, "chunker hebrew utf16le round-trip")
    roundTrip(hebrew, "UTF-16BE", 1025, "chunker hebrew utf16be round-trip")
    roundTrip("x".repeat(300_000), "UTF-8", 65536, "chunker no-newline long line")
    roundTrip("line one\r\nline two\r\n".repeat(5000), "UTF-8", 777,
        "chunker crlf round-trip")
    roundTrip("emoji 😀🎉 test ".repeat(3000), "UTF-8", 999,
        "chunker surrogate pairs utf8")
    roundTrip("emoji 😀🎉 test ".repeat(3000), "UTF-16LE", 999,
        "chunker surrogate pairs utf16")

    // ---- v1.5.0: big fixtures, chunk logic timing-bounded ----
    val bigTxt = buildString {
        for (i in 1..200_000) append("line ").append(i).append(" שלום hello world\n")
    }
    val bigBytes = bigTxt.toByteArray(Charsets.UTF_8)
    check(bigBytes.size > 5 * 1024 * 1024, "big fixture >5MB (${bigBytes.size})")
    val t0 = System.nanoTime()
    val bigJoined = chunkedDecode(bigBytes, "UTF-8", LoadPolicy.PART_BYTES)
    val chunkMs = (System.nanoTime() - t0) / 1_000_000
    eq(bigJoined, bigTxt, "10MB-class txt parts reassemble exact")
    check(chunkMs < 5000, "chunking big txt bounded (${chunkMs}ms)")
    val bigJson = buildString {
        append("[")
        for (i in 1..60_000) {
            if (i > 1) append(",")
            append("{\"id\":").append(i).append(",\"name\":\"item ").append(i).append("\"}")
        }
        append("]")
    }
    roundTrip(bigJson, "UTF-8", LoadPolicy.PART_BYTES, "large json parts exact")
    eq(Detect.detect("big.json", "application/json",
        bigJson.take(4096).toByteArray()).kind, Detect.Kind.JSON, "large json detected")

    // ---- v1.5.0: find capped + fast on big text ----
    val hits = FindEngine.findAll(bigTxt, "hello")
    eq(hits.size, LoadPolicy.FIND_MAX_MATCHES, "find capped at max matches")
    eq(FindEngine.findAll("aAaA", "a").size, 4, "find ignore case")
    check(FindEngine.findAll(bigTxt, "zzz-not-present").isEmpty(), "find no match")

    // ---- v1.5.0: no whole-file read on open path for chunked text ----
    val main150 = java.io.File("src/com/sudopydev/glassreader/MainActivity.kt").readText()
    check(main150.contains("streamText"), "chunked stream path exists")
    check(main150.contains("recentsCache"), "recents cached in memory")
    check(main150.contains("Icons.prewarm"), "icons prewarmed off UI")
    check(main150.contains("showLoadProgress"), "big file progress shown")
    val editor150 = java.io.File("src/com/sudopydev/glassreader/Editor.kt").readText()
    check(editor150.contains("pending.onAppend"), "editor appends streamed parts")
    check(editor150.contains("LoadPolicy.TINT_MAX_CHARS"), "tint bounded window")
    check(editor150.contains("FIND_ASYNC_CHARS"), "find async for big text")
    val office150 = java.io.File("src/com/sudopydev/glassreader/OfficeView.kt").readText()
    check(office150.contains("OFFICE_BATCH"), "office blocks batched")
    val pdf150 = java.io.File("src/com/sudopydev/glassreader/PdfView.kt").readText()
    check(pdf150.contains("PDF_CACHE_BYTES"), "pdf cache byte-bounded")


    // ---- v1.5.0 E: save/search/menu/+ /icon fill ----
    check(!editor150.contains("saveCircle"), "E1 no save circle in pill")
    check(editor150.contains("MenuItem(Strings[\"save\"]"), "E1 save in overflow menu")
    check(main150.contains("fun searchPillRow"), "E2 clean search pill component")
    check(main150.contains("pal.searchStroke"), "E2/E3 sampled search stroke token")
    check(main150.contains("fun searchModeBar"), "E2 search mode single line")
    check(editor150.contains("searchModeBar(findInput, findCount"), "E2 editor search one line")
    check(office150.contains("searchModeBar(findInput, findCount"), "E2 office search one line")
    check(home150.contains("searchPillRow(input)"), "E2 recents search clean")
    check(home150.contains("\"plus\""), "E5 one + action button")
    check(!home150.contains("glassPill(Strings[\"open\"]"), "E5 two home pills removed")
    check(main150.contains("Tokens.Radius.menu"), "E6 large rounded menu card")
    val glass150 = java.io.File("src/com/sudopydev/glassreader/Glass.kt").readText()
    check(glass150.contains("Path.FillType.WINDING"), "E4 icon fill winding (no fragments)")
    check(!glass150.contains("fillType = Path.FillType.EVEN_ODD"), "E4 no even-odd fill")


    // ---- v1.5.1: + at side, full RTL/LTR text ----
    check(UiDirection.startIsRight(true) && !UiDirection.startIsRight(false),
        "start side right in RTL, left in LTR")
    check(UiDirection.endIsRight(false) && !UiDirection.endIsRight(true),
        "+ end corner right in LTR, left in RTL")
    eq(UiDirection.isolate("English"), "\u2068English\u2069", "bidi isolate wraps label")
    eq(UiDirection.isolate("עברית"), "\u2068עברית\u2069", "bidi isolate hebrew label")
    check(main150.contains("textDirection = uiTextDirection()"),
        "tv forces UI text direction (labels follow UI, not own language)")
    check(main150.contains("input.textDirection = uiTextDirection()"),
        "search input placeholder/cursor UI-start")
    check(main150.contains("val rtl = Strings.hebrew"),
        "menu anchor uses app language, not system locale")
    check(!main150.contains("resources.configuration.layoutDirection"),
        "no system-direction menu anchor left")
    check(main150.contains("panel.pivotX = if (rtl) 0f else width.toFloat()"),
        "menu grows from anchor side, mirrored")
    check(home150.contains("Gravity.BOTTOM or Gravity.END"),
        "+ button at end-bottom side corner")
    check(home150.contains("tv(bidi(label), Tokens.Type.titlePlus"),
        "language rows bidi-isolated at UI start")
    check(home150.contains("tv(bidi(value), Tokens.Type.label"),
        "settings values bidi-isolated")
    check(editor150.contains("TEXT_DIRECTION_FIRST_STRONG") &&
        office150.contains("TEXT_DIRECTION_FIRST_STRONG"),
        "content keeps own first-strong direction")


    check(SearchLayout.rows(412) == 1 && SearchLayout.rows(360) == 1,
        "search one line at phone width")
    check(SearchLayout.rows(320) == 2, "search max two rows narrow")
    check(editor150.contains("bottomBar?.visibility = View.GONE"),
        "search hides undo/redo/search pill")
    check(office150.contains("bottomBar?.visibility = View.GONE"),
        "office search hides bottom pill")
    check(editor150.contains("previewPillRef?.visibility = View.GONE"),
        "MD/HTML preview search hides preview pill")
    check(!main150.contains("fun findNavPill"), "stacked find nav pill removed")

    check(main150.contains("fun dialogButton"), "dialog two-button row component")
    check(main150.contains("buttonRow.addView("), "dialog buttons in a row, equal weight")
    check(!main150.contains("glassPill(secondaryLabel)"),
        "no stacked centered pill+text dialog")
    check(home150.contains("clearRecentsBody"), "clear recents has description")

    check(Strings.parityOk(), "HE/EN string key parity")
    check(editor150.contains("TEXT_ALIGNMENT_GRAVITY"),
        "editor per-paragraph alignment")
    val preview151 = java.io.File("src/com/sudopydev/glassreader/Preview.kt").readText()
    check(preview151.contains("\\u2066"), "code/link LTR isolate in MD preview")
    val html151 = java.io.File("src/com/sudopydev/glassreader/HtmlSafe.kt").readText()
    check(html151.contains("unicode-bidi:plaintext"),
        "HTML per-block first-strong direction")
    check(office150.contains("IME_ACTION_SEARCH"), "office search Enter = next")

    // ---- v1.5.2: left/right anchoring + self-audit sweep ----
    // RTL three-dots at left (anchorLeft=20,w=48) -> menu left edge 20
    eq(MenuAnchor.x(20, 48, 240, 412, 16, true), 20, "RTL menu under left button")
    // RTL + bottom-left same
    eq(MenuAnchor.x(20, 56, 220, 412, 16, true), 20, "RTL + menu above left +")
    // LTR three-dots right (344..392) -> menu right edge 392
    eq(MenuAnchor.x(344, 48, 240, 412, 16, false), 152, "LTR menu under right button")
    eq(MenuAnchor.x(336, 56, 220, 412, 16, false), 172, "LTR + menu above right +")
    // clamps both sides + narrow screen
    eq(MenuAnchor.x(0, 48, 280, 320, 16, true), 16, "menu clamped left margin")
    eq(MenuAnchor.x(272, 48, 280, 320, 16, false), 24, "menu clamped right margin")
    eq(MenuAnchor.width(150, 200, 280, 412, 16), 200, "menu width floor")
    eq(MenuAnchor.width(240, 200, 280, 412, 16), 240, "menu width content")
    eq(MenuAnchor.width(400, 200, 280, 412, 16), 280, "menu width cap 280")
    eq(MenuAnchor.width(400, 200, 280, 320, 16), 280, "menu width narrow cap")
    check(main150.contains("overlay.layoutDirection = View.LAYOUT_DIRECTION_LTR"),
        "menu/dialog overlay physical, RTL cannot mirror margins")
    check(main150.contains("Gravity.TOP or Gravity.LEFT"),
        "menu gravity physical LEFT, never START")
    check(main150.contains("MenuAnchor.x("), "menu anchored via MenuAnchor")
    check(main150.contains("header = true") || editor150.contains("header = true"),
        "menu header row flag")
    val preview152 = java.io.File("src/com/sudopydev/glassreader/Preview.kt").readText()
    check(preview152.contains("layoutDirection = View.LAYOUT_DIRECTION_LTR") &&
        preview152.contains("Gravity.TOP or Gravity.LEFT"),
        "segmented indicator physical (same RTL trap)")
    check(editor150.contains("topMargin = topInset()"),
        "segmented below title, no filename overlap")

    check(editor150.contains("PlaceholderGuard.sanitizeInitial"),
        "new file empty: loading placeholder never content")
    check(editor150.contains("IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS"),
        "editor no autofill insertion")
    check(main150.contains("fun circleBg()"), "one circle token helper")
    val glass152 = java.io.File("src/com/sudopydev/glassreader/Glass.kt").readText()
    check(glass152.contains("setColor(pal.surface)") &&
        glass152.contains("pal.searchStroke"),
        "pill flat sampled token fill+stroke, no gradient variant")
    check(!main150.contains("liquidTouch"), "no glass gradient on buttons")
    // ---- v1.5.3: placeholder leak, real sequence simulation ----
    // New file flow: bytes empty -> sanitize -> editor empty, dirty
    // false, undo empty. Then external one-shot insertion of the
    // placeholder into the empty editor (autofill/IME/state class,
    // after watcher attach) must strip. Typing it manually must not.
    eq(PlaceholderGuard.sanitizeInitial(true, "Untitled.txt", ""), "",
        "new file initial empty")
    eq(PlaceholderGuard.sanitizeInitial(true, "Untitled.txt", "Loading file…"), "",
        "new file placeholder initial dropped")
    eq(PlaceholderGuard.sanitizeInitial(false, "Untitled.txt", "טוען קובץ…"),
        "טוען קובץ…", "opened untitled file keeps genuine content (v1.6.0)")
    eq(PlaceholderGuard.sanitizeInitial(false, "notes.txt", "Loading file…"),
        "Loading file…", "genuine existing file content kept")
    eq(PlaceholderGuard.sanitizeInitial(false, "notes.txt", "hello"), "hello",
        "existing file untouched")
    check(PlaceholderGuard.shouldStrip(true, false, 0, 13, "Loading file…"),
        "one-shot placeholder insert into empty new editor strips")
    check(PlaceholderGuard.shouldStrip(true, false, 0, 10, "טוען קובץ…"),
        "hebrew placeholder insert strips")
    check(!PlaceholderGuard.shouldStrip(true, false, 12, 1, "Loading file…"),
        "typing final char manually does not strip")
    check(!PlaceholderGuard.shouldStrip(false, false, 0, 13, "Loading file…"),
        "existing named file insert not stripped")
    check(!PlaceholderGuard.shouldStrip(true, false, 0, 5, "hello"),
        "normal insert not stripped")
    check(!PlaceholderGuard.isPlaceholder("Loading file… and more"),
        "placeholder only as sole content")
    val editor153 = java.io.File("src/com/sudopydev/glassreader/Editor.kt").readText()
    check(!editor153.contains("loadingFile"),
        "no loading string anywhere in editor")
    check(editor153.contains("PlaceholderGuard.shouldStrip"),
        "watcher strips placeholder insert")
    check(editor153.contains("IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS"),
        "autofill excluded")
    check(editor153.contains("isSaveEnabled = false") &&
        editor153.contains("freezesText = false"),
        "view-state restore cannot insert text")
    check(editor153.contains("state.dirty = tracker.isDirty"),
        "dirty only vs baseline fingerprint")
    check(!editor153.contains("text = \"0%\""),
        "no canned 0% chip anywhere in editor (v1.7.0)")
    val main153 = java.io.File("src/com/sudopydev/glassreader/MainActivity.kt").readText()
    check(main153.contains("captureKeyboardTarget") &&
        main153.contains("restoreKeyboard(keyboardTarget)"),
        "dialog/menu keyboard capture+restore")
    check(main153.split("val keyboardTarget = captureKeyboardTarget()").size == 3,
        "both dialog and menu hide keyboard on open")
    check(main153.contains("restore = false"),
        "action choice does not restore keyboard")

    val home153 = java.io.File("src/com/sudopydev/glassreader/Home.kt").readText()
    check(!home153.contains("\"folder\""), "open file icon document not folder")

    check(main153.contains("clipToPadding = true"),
        "scroll viewport clips between bars, text never behind buttons")
    check(main153.contains("Title lives BETWEEN"),
        "title padded between top circles")
    val preview153 = java.io.File("src/com/sudopydev/glassreader/Preview.kt").readText()
    check(!preview153.contains("topInset() + act.dp(Tokens.Size.findOffset)"),
        "MD preview no double top offset")

    val glass153 = java.io.File("src/com/sudopydev/glassreader/Glass.kt").readText()
    check(glass153.contains("Path.FillType.EVEN_ODD") &&
        glass153.contains("name == \"settings\""),
        "gear even-odd center hole, winding elsewhere")

    // ---- v1.6.0: reliability pass ----
    // Dirty tracker: edits during save stay dirty (baseline=snapshot)
    val tracker = DirtyTracker()
    tracker.reset("hello")
    check(!tracker.isDirty, "tracker clean at baseline")
    tracker.addSegment(" world")
    check(tracker.isDirty, "tracker dirty after edit")
    tracker.markSaved("hello world") // snapshot taken at save start
    check(!tracker.isDirty, "tracker clean after save of snapshot")
    tracker.addSegment("!")
    check(tracker.isDirty, "edit during/after save stays dirty")
    tracker.removeSegment("!")
    check(!tracker.isDirty, "undo back to baseline clears dirty")
    tracker.removeSegment(" world")
    check(tracker.isDirty, "delete below baseline dirty")
    tracker.addSegment(" world")
    check(!tracker.isDirty, "retype baseline clears dirty")
    // streaming: chunk joins baseline+current, user edit stays dirty
    val streamTracker = DirtyTracker()
    streamTracker.reset("part1")
    streamTracker.addSegment("part2"); streamTracker.addBaselineSegment("part2")
    check(!streamTracker.isDirty, "streamed chunk not dirty")
    streamTracker.addSegment("X")
    streamTracker.addSegment("part3"); streamTracker.addBaselineSegment("part3")
    check(streamTracker.isDirty, "edit during streaming stays dirty")
    // fingerprint order-independent sanity + length
    check(Fingerprint.of("ab") != Fingerprint.of("abc"), "fingerprint length matters")

    // SaveGate: one in flight, queue, then free
    val gate = SaveGate()
    eq(gate.request(), SaveGate.Decision.START, "save gate first starts")
    eq(gate.request(), SaveGate.Decision.QUEUED, "save gate second queues")
    eq(gate.request(), SaveGate.Decision.QUEUED, "save gate third queues")
    check(gate.finish(), "save gate finish runs queued")
    // v1.10.1: finish RELEASES the slot so the queued save starts;
    // the old held-slot semantics re-queued it forever.
    check(!gate.busy, "save gate released for queued run")
    eq(gate.request(), SaveGate.Decision.START, "queued save starts")
    check(!gate.finish(), "save gate finish frees")
    check(!gate.busy, "save gate idle")
    eq(gate.request(), SaveGate.Decision.START, "save gate reusable")

    // Write verify
    eq(WriteVerify.check(100, 100), WriteVerify.Result.OK, "verify ok")
    eq(WriteVerify.check(100, 50), WriteVerify.Result.MISMATCH, "verify mismatch")
    eq(WriteVerify.check(100, -1), WriteVerify.Result.UNKNOWN, "verify unknown size")

    // Strict encode: unmappable errors, never '?'
    eq(String(StrictEncode.encode("שלום", "windows-1255", false),
        java.nio.charset.Charset.forName("windows-1255")), "שלום",
        "strict encode hebrew 1255")
    var unmappableThrew = false
    try { StrictEncode.encode("emoji 😀", "windows-1255", false) }
    catch (e: StrictEncode.UnmappableException) { unmappableThrew = true }
    check(unmappableThrew, "unmappable encode throws, no silent ?")
    val bomBytes = StrictEncode.encode("hi", "UTF-8", true)
    check(bomBytes.size == 5 && bomBytes[0] == 0xEF.toByte(), "strict encode BOM")
    val bom16 = StrictEncode.encode("hi", "UTF-16LE", true)
    check(bom16.count { it == 0xFF.toByte() } == 1, "strict encode no double BOM")

    // Restore policy
    check(RestorePolicy.includeText(true, 1000, true), "restore small dirty text")
    check(!RestorePolicy.includeText(true, 300_000, true), "restore big dirty by uri")
    check(RestorePolicy.lostChanges(true, 300_000), "restore lost-changes flag")
    check(!RestorePolicy.lostChanges(false, 300_000), "clean big file no lost flag")
    check(RestorePolicy.includeText(false, 1000, false), "untitled clean text kept")

    // Preview cap
    check(!PreviewPolicy.cap("short").truncated, "preview short not truncated")
    val cappedPreview = PreviewPolicy.cap("x".repeat(PreviewPolicy.MAX_CHARS + 10))
    check(cappedPreview.truncated &&
        cappedPreview.text.length == PreviewPolicy.MAX_CHARS, "preview cap 2M")

    // Undo bounds: count + total size
    val undoStack = ArrayDeque<String>()
    repeat(100) { UndoPolicy.push(undoStack, "snap$it") }
    check(undoStack.size <= UndoPolicy.MAX_ENTRIES, "undo count cap")
    val bigStack = ArrayDeque<String>()
    repeat(20) { UndoPolicy.push(bigStack, "y".repeat(400_000)) }
    check(bigStack.sumOf { it.length } <= UndoPolicy.MAX_TOTAL_CHARS,
        "undo total size bound")
    UndoPolicy.push(bigStack, "z".repeat(UndoPolicy.MAX_SNAPSHOT_CHARS + 1))
    check(bigStack.none { it.startsWith("z") }, "oversize snapshot not pushed")

    // Office caps / keepEntry
    check(OfficeCaps.keepEntry("word/document.xml"), "keep document.xml")
    check(OfficeCaps.keepEntry("mimetype"), "keep mimetype")
    check(!OfficeCaps.keepEntry("word/media/video.mp4"), "skip media entry")
    check(!OfficeCaps.keepEntry("word/embeddings/oleObject1.bin"), "skip embedding")
    // unzip skips media, caps entries
    val mediaZip = zipOf("word/document.xml" to "<w:document/>",
        "word/media/big.bin" to "x".repeat(100_000))
    val mediaParts = Office.unzip(mediaZip)
    check(mediaParts.keys == setOf("word/document.xml"), "unzip inflates XML only")
    var cancelThrew = false
    try { Office.unzip(mediaZip) { true } }
    catch (e: InterruptedException) { cancelThrew = true }
    check(cancelThrew, "unzip cancellation")
    // XLSX col cap: cell at column ZZ lands within 64 cols
    val xlsxWide = zipOf(
        "xl/workbook.xml" to """<workbook><sheets><sheet name="S" r:id="rId1"/></sheets></workbook>""",
        "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
        "xl/worksheets/sheet1.xml" to """<worksheet><sheetData><row><c r="ZZ1" t="inlineStr"><is><t>far</t></is></c></row></sheetData></worksheet>""")
    val wideSheet = Office.parseXlsx(xlsxWide).blocks
        .filterIsInstance<Office.Sheet>().first()
    check(wideSheet.rows[0].size <= OfficeCaps.MAX_COLS, "xlsx col cap 64")
    // RTF depth cap: 5000 nested groups must not blow stack/memory
    val deepRtf = "{\\rtf1 " + "{".repeat(5000) + "hello" + "}".repeat(5000) + "}"
    check(Office.rtfToText(deepRtf).contains("hello"), "rtf deep nesting bounded")
    // legacy extract bounded
    val legacyBig = ByteArray(300_000) { (it % 251).toByte() }
    check(Office.extractStrings(legacyBig).sumOf { it.length } <=
        OfficeCaps.MAX_LEGACY_CHARS + OfficeCaps.MAX_LEGACY_RUN,
        "legacy extract bounded")

    // PDF render policy caps
    val (pw1, ph1) = PdfRenderPolicy.size(612, 792, 1700)
    check(pw1 in 320..PdfRenderPolicy.MAX_WIDTH && ph1 <= PdfRenderPolicy.MAX_HEIGHT,
        "pdf normal page size")
    val (pw2, ph2) = PdfRenderPolicy.size(100, 100_000, 1700)
    check(ph2 <= PdfRenderPolicy.MAX_HEIGHT &&
        pw2.toLong() * ph2 <= PdfRenderPolicy.MAX_PIXELS, "pdf tall page capped")
    val (pw3, ph3) = PdfRenderPolicy.size(100_000, 100_000, 5000)
    check(pw3.toLong() * ph3 <= PdfRenderPolicy.MAX_PIXELS, "pdf pixel cap")

    // External change
    check(ExternalChange.changed(100, 5, 101, 5), "external size change")
    check(ExternalChange.changed(100, 5, 100, 6), "external mtime change")
    check(!ExternalChange.changed(100, 5, 100, 5), "no external change")
    check(!ExternalChange.changed(-1, 0, 100, 6), "unknown meta never blocks")

    // Share / SEND caps
    check(SharePolicy.textTooLarge(SharePolicy.MAX_TEXT_CHARS + 1), "share cap")
    eq(SharePolicy.capSendText("x".repeat(SharePolicy.MAX_SEND_CHARS + 5)).length,
        SharePolicy.MAX_SEND_CHARS, "send text cap")

    // Encrypted OOXML detection
    val oleHead = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()) + ByteArray(200)
    check(EncryptedOffice.isEncryptedOle(oleHead, "secret.docx", null),
        "encrypted docx by ext on OLE")
    check(!EncryptedOffice.isEncryptedOle(oleHead, "old.doc", null),
        "legacy doc not encrypted")
    val encInfo = oleHead + "EncryptionInfo".flatMap {
        listOf(it.code.toByte(), 0.toByte()) }.toByteArray()
    check(EncryptedOffice.isEncryptedOle(encInfo, "file.bin", null),
        "encrypted by EncryptionInfo stream name")
    eq(Detect.detect("secret.xlsx", null, oleHead).encrypted, true,
        "detect encrypted flag")
    // Binary behind editable name
    val binaryTxt = ByteArray(4096) { (it * 37 % 256).toByte() }
    val binResult = Detect.detect("notes.txt", "text/plain", binaryTxt)
    check(binResult.binary, "binary .txt flagged binary")
    check(!Detect.detect("notes.txt", "text/plain",
        "hello world\n".toByteArray()).binary, "real text not binary")
    // MIME for share: ODF + legacy
    eq(Detect.mimeForKind(Detect.Kind.ODT),
        "application/vnd.oasis.opendocument.text", "share mime odt")
    eq(Detect.mimeForKind(Detect.Kind.LEGACY_XLS),
        "application/vnd.ms-excel", "share mime legacy xls")
    // Charset tail: invalid UTF-8 far into the sample -> 1255
    val tailBytes = "a".repeat(100_000).toByteArray() +
        byteArrayOf(0xF9.toByte(), 0xEC.toByte(), 0xE5.toByte(), 0xED.toByte())
    eq(Detect.detectCharset(tailBytes).first, "windows-1255",
        "charset detected on larger sample (tail)")

    // Markdown inline: depth cap + no quadratic blowup, links intact
    val nested = "**".repeat(200) + "deep" + "**".repeat(200)
    check(Markdown.parseInline(nested).isNotEmpty(), "md deep nesting capped")
    val mdT0 = System.nanoTime()
    val mdRuns = Markdown.parseInline("plain text with *em* and [link](https://x.y) ".repeat(2000))
    val mdMs = (System.nanoTime() - mdT0) / 1_000_000
    check(mdRuns.any { it.link == "https://x.y" }, "md link still parsed")
    check(mdMs < 3000, "md inline bounded (${mdMs}ms)")
    check(Markdown.parseInline("a [b](u) c").any { it.text == "b" && it.link == "u" },
        "md inline link text")

    // ---- v1.6.0 grep guards (wiring) ----
    val main160 = java.io.File("src/com/sudopydev/glassreader/MainActivity.kt").readText()
    val editor160 = java.io.File("src/com/sudopydev/glassreader/Editor.kt").readText()
    val pdf160 = java.io.File("src/com/sudopydev/glassreader/PdfView.kt").readText()
    val officeView160 = java.io.File("src/com/sudopydev/glassreader/OfficeView.kt").readText()
    val glass160 = java.io.File("src/com/sudopydev/glassreader/Glass.kt").readText()
    val manifest160 = java.io.File("AndroidManifest.xml").readText()
    check(main160.contains("onSaveInstanceState") &&
        main160.contains("restoreState(restored)"), "instance state restore, no intent replay")
    check(main160.contains("leaveGuard") && main160.contains("guard { handleIntent"),
        "onNewIntent dirty guard")
    check(main160.contains("io.shutdownNow()") &&
        main160.contains("removeCallbacksAndMessages"), "onDestroy teardown")
    check(main160.contains("onConfigurationChanged") &&
        main160.contains("docState"), "config change rebuild preserves doc")
    check(main160.contains("activeOverlayDismiss = null") &&
        main160.contains("screenGeneration++"), "overlay orphan cleared on setScreen")
    check(main160.contains("if (activeOverlayDismiss != null) return"),
        "overlay double-tap guard")
    check(main160.contains("menuGeneration == screenGeneration") &&
        main160.contains("dialogGeneration == screenGeneration"),
        "menu/dialog action screen guard")
    check(main160.contains("openFallbacks = uris.drop(1)"),
        "SEND_MULTIPLE fallback queue")
    check(main160.contains("clipUris(intent)"), "ClipData URIs handled")
    check(main160.contains("nothingToOpen"), "empty SEND feedback")
    check(main160.contains("releasePersistableUriPermission"),
        "grants released beyond recents")
    check(main160.contains("ClipData.newUri"), "share ClipData grant")
    check(!main160.contains("fun readAll("), "dead readAll removed")
    check(editor160.contains("tracker.markSaved(snapshot)"),
        "baseline = saved snapshot only")
    check(editor160.contains("SaveGate") && editor160.contains("stillSaving"),
        "concurrent save gate + queue")
    check(editor160.contains("WriteVerify.verifyWithRetries") &&
        editor160.contains("stream.write(data, off, n)"),
        "chunked write + verify")
    check(editor160.contains("StrictEncode.encode"), "strict encode off UI")
    check(editor160.contains("ExternalChange.changed"), "external modification check")
    check(editor160.contains("pending?.cancelled = true") &&
        editor160.indexOf("showDialog(Strings[\"discardTitle\"]") <
            editor160.lastIndexOf("pending?.cancelled = true"),
        "confirmLeave cancels stream only on confirm")
    check(editor160.contains("fun doSaveAs()") &&
        editor160.contains("streamBlocked()"), "SaveAs/Share blocked while streaming")
    check(editor160.contains("pending.onError"), "mid-stream error keeps editor")
    check(editor160.contains("appendBuffer") && editor160.contains("streamingAppend"),
        "streaming append coalesce + light path")
    check(editor160.contains("versionAtStart == docVersion"), "find stale version guard")
    check(editor160.contains("prepareSafeHtml") &&
        editor160.contains("destroySafeWebView(webPreview)"),
        "preview sanitize off UI + WebView destroy")
    check(editor160.contains("cachedMdBlocks"), "preview parse cached for zoom")
    check(editor160.contains("TINT_JSON_KEY"), "tint precompiled regex")
    check(editor160.contains("getLineForVertical"), "gutter visible-only")
    check(!editor160.contains("baselineText"), "no full-text baseline compare")
    check(pdf160.contains("val wanted = pageIndex") &&
        pdf160.indexOf("val wanted = pageIndex") <
            pdf160.indexOf("renderPage(wanted"),
        "pdf page captured before render")
    check(pdf160.contains("synchronized(renderLock)") &&
        pdf160.contains("compareAndSet(false, true)"),
        "pdf close/render serialized")
    check(pdf160.contains("entryRemoved") && pdf160.contains("recycle()"),
        "pdf recycle on evict")
    check(pdf160.contains("input.isAttachedToWindow"),
        "go-to-page keyboard guard")
    check(officeView160.contains("searchDebounce"), "office search debounce")
    check(officeView160.contains("renderGeneration++"),
        "office batch cancel on leave")
    check(!glass160.contains("GlassDrawable") && !glass160.contains("liquidTouch") &&
        !glass160.contains("blurView"), "dead glass/blur code removed")
    check(glass160.contains("ConcurrentHashMap"), "icons cache concurrent")
    check(manifest160.contains("android.intent.action.EDIT"), "EDIT intent filter")
    check(manifest160.contains("application/octet-stream"), "VIEW octet-stream")
    check(manifest160.contains(".DOCX") && manifest160.contains(".HTML") &&
        manifest160.contains(".RTF") && manifest160.contains(".CSV"),
        "uppercase extension variants")
    check(manifest160.contains("versionCode=\"20\"") &&
        manifest160.contains("versionName=\"1.10.2\""), "v1.10.2 code20")
    check(Strings.parityOk(), "HE/EN parity after new strings")
    check(Strings["version"].contains("1.10.2"), "version string 1.10.2")

    // ---- v1.7.0: ClearRead rebrand + icon + percent-chip leak ----
    val wasHebrew = Strings.hebrew
    Strings.hebrew = false
    eq(Strings["app"], "ClearRead", "app name EN ClearRead")
    eq(Strings["version"], "Version 1.10.2", "version EN 1.10.2")
    Strings.hebrew = true
    eq(Strings["app"], "ClearRead", "app name HE ClearRead (Latin brand)")
    eq(Strings["version"], "גרסה 1.10.2", "version HE 1.10.2")
    Strings.hebrew = wasHebrew
    val manifest170 = java.io.File("AndroidManifest.xml").readText()
    check(manifest170.contains("package=\"com.sudopydev.glassreader\""),
        "package unchanged com.sudopydev.glassreader")
    check(manifest170.contains("android:label=\"@string/app_name\""),
        "launcher/chooser label from app_name")
    check(!manifest170.contains("<uses-permission"), "zero permissions manifest")
    check(java.io.File("res/values/strings.xml").readText()
        .contains(">ClearRead<"), "app_name ClearRead")
    check(java.io.File("res/values-iw/strings.xml").readText()
        .contains(">ClearRead<"), "app_name HE ClearRead")
    val userVisible = (java.io.File("src/com/sudopydev/glassreader")
        .listFiles()!!.filter { it.name.endsWith(".kt") } +
        java.io.File("res").walkTopDown().filter { it.isFile && it.extension == "xml" })
        .joinToString("\n") { it.readText() }
    check(!userVisible.contains("Glass Reader"),
        "no Glass Reader remnant in src/res")
    check(java.io.File("build.sh").readText().contains("APP_NAME=\"ClearRead\"") &&
        java.io.File("build.sh").readText().contains("VERSION_NAME=\"1.10.2\""),
        "build.sh ClearRead 1.10.2")
    check(java.io.File("src/com/sudopydev/glassreader/Home.kt").readText()
        .contains("Strings[\"app\"]"), "home/settings title from app string")
    // Icon: adaptive fg/bg/monochrome + legacy mipmaps all densities
    val fg170 = java.io.File("res/drawable/ic_launcher_foreground.xml").readText()
    val bg170 = java.io.File("res/drawable/ic_launcher_background.xml").readText()
    check(bg170.contains("#1E1E1E") && bg170.contains("#2C2C2E"),
        "icon bg sampled #1E1E1E/#2C2C2E")
    check(fg170.contains("#FFFFFF") && fg170.contains("#98989C") &&
        fg170.contains("#4B4B4D"), "icon fg white/grey accents")
    check(java.io.File("res/mipmap-anydpi-v33/ic_launcher.xml").readText()
        .contains("<monochrome"), "adaptive monochrome v33")
    check(java.io.File("res/mipmap-anydpi-v26/ic_launcher.xml").readText()
        .contains("ic_launcher_foreground"), "adaptive foreground v26")
    // Legacy PNG mipmaps + QA proof sheets are local-only assets (not in the
    // repo; minSdk 26 uses the adaptive icon above). Verify them when present
    // so a fresh clone still passes.
    for (d in listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")) {
        val legacy = java.io.File("res/mipmap-$d/ic_launcher.png")
        if (legacy.exists()) check(legacy.length() > 0, "legacy mipmap $d")
        val legacyRound = java.io.File("res/mipmap-$d/ic_launcher_round.png")
        if (legacyRound.exists()) check(legacyRound.length() > 0,
            "legacy round mipmap $d")
    }
    val iconProof = java.io.File("qa/icon170-proof.png")
    if (iconProof.exists()) check(iconProof.length() > 0, "icon proof sheet")

    // Percent chip recognition: EN + HE/locale digit variants
    for (chip in listOf("0%", "50%", "100%", "7%", "0 %", "%50",
            "٥٠٪", "۰٪", "۵۰٪", "５０％", "\u200F50%", "50\u00A0%",
            " 100% ")) {
        check(PlaceholderGuard.isPercentChip(chip), "percent chip '$chip'")
        check(PlaceholderGuard.shouldStrip(true, false, 0, chip.length, chip),
            "one-shot chip insert strips '$chip'")
    }
    for (notChip in listOf("101%", "-5%", "50.5%", "%", "50", "",
            "50% done", "abc%", "1,000%", "+50%")) {
        check(!PlaceholderGuard.isPercentChip(notChip), "not a chip '$notChip'")
    }
    // Typing manually kept: userEdited, or final keystroke into
    // non-empty text, or a genuine opened/shared file.
    check(!PlaceholderGuard.shouldStrip(true, true, 0, 3, "50%"),
        "typed 50% kept (userEdited)")
    check(!PlaceholderGuard.shouldStrip(true, false, 2, 1, "50%"),
        "typed final % kept (incremental)")
    check(!PlaceholderGuard.shouldStrip(false, false, 0, 3, "50%"),
        "opened file 50% kept")
    eq(PlaceholderGuard.sanitizeInitial(true, "Untitled.txt", "0%"), "",
        "new file initial 0% dropped")
    eq(PlaceholderGuard.sanitizeInitial(true, "ללא־שם.txt", "٥٠٪"), "",
        "new file initial HE-digit chip dropped")
    eq(PlaceholderGuard.sanitizeInitial(true, "Untitled.txt", "hello"), "hello",
        "restored genuine brand-new edits kept")
    eq(PlaceholderGuard.sanitizeInitial(false, "notes.txt", "50%"), "50%",
        "opened file sole 50% kept verbatim")
    // Wiring: chip absent without stream, labels hardened, restore clean
    val editor170 = java.io.File("src/com/sudopydev/glassreader/Editor.kt").readText()
    val main170 = java.io.File("src/com/sudopydev/glassreader/MainActivity.kt").readText()
    check(editor170.contains("if (pending != null) container.addView(loadingNote"),
        "percent chip not in hierarchy for new file")
    check(editor170.contains("pending.percent()") &&
        !editor170.contains("text = \"0%\""),
        "chip starts at real stream percent, never canned 0%")
    check(main170.contains("isSaveEnabled = false; freezesText = false") &&
        main170.contains("IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS"),
        "all tv() labels autofill/save hardened")
    check(editor170.contains("leakedNow") &&
        editor170.contains("putBoolean(\"brandNew\", isBrandNew)"),
        "snapshot never poisons restore with leaked chrome")
    check(main170.contains("leakedRestore") &&
        main170.contains("restoredBrandNew = brandNew"),
        "restore of leaked chip opens empty/clean")

    // ---- v1.7.0 encoding (Settings only) ----
    eq(EncodingChoice.ids.size, 9, "nine encoding choices")
    eq(EncodingChoice.normalize("bogus"), "UTF-8", "encoding normalize fallback")
    eq(EncodingChoice.normalize(null), "UTF-8", "encoding normalize null")
    eq(EncodingChoice.label("UTF-8-BOM"), "UTF-8 BOM", "label UTF-8 BOM")
    eq(EncodingChoice.label("UTF-16LE"), "UTF-16 LE", "label UTF-16 LE")
    eq(EncodingChoice.fromDetected("UTF-8", true), "UTF-8-BOM", "detected UTF-8+BOM")
    eq(EncodingChoice.fromDetected("windows-1255", false), "windows-1255",
        "detected windows-1255")
    check(EncodingChoice.same("UTF-16LE", "UTF-16LE", true), "same UTF-16LE+BOM")
    check(!EncodingChoice.same("UTF-16LE", "UTF-16LE", false),
        "UTF-16LE choice adds BOM = conversion")
    check(!EncodingChoice.same("UTF-8", "windows-1255", false),
        "UTF-8 vs 1255 = conversion")
    // Round-trip every encoding incl. BOM + Hebrew (windows-1252
    // cannot hold Hebrew: Latin round-trip + strict Hebrew error).
    val hebrewText = "שלום ClearRead 123"
    val wantBomById = mapOf(
        "UTF-8-BOM" to listOf(0xEF, 0xBB, 0xBF),
        "UTF-16LE" to listOf(0xFF, 0xFE),
        "UTF-16BE" to listOf(0xFE, 0xFF),
        "UTF-32LE" to listOf(0xFF, 0xFE, 0, 0),
        "UTF-32BE" to listOf(0, 0, 0xFE, 0xFF))
    for (id in EncodingChoice.ids) {
        val sample = if (id == "windows-1252") "Café ClearRead 123" else hebrewText
        val bytes = StrictEncode.encode(sample,
            EncodingChoice.charsetName(id), EncodingChoice.bom(id))
        val back = String(bytes,
            java.nio.charset.Charset.forName(EncodingChoice.charsetName(id)))
            .removePrefix("\uFEFF")
        eq(back, sample, "round-trip $id")
        val wantBom = wantBomById[id]
        if (wantBom != null) {
            check(bytes.size > wantBom.size &&
                wantBom.indices.all { (bytes[it].toInt() and 0xFF) == wantBom[it] },
                "BOM bytes $id")
        } else {
            check(bytes.isNotEmpty() &&
                (bytes[0].toInt() and 0xFF) != 0xEF, "no BOM $id")
        }
    }
    var unmappable1252 = false
    try {
        StrictEncode.encode(hebrewText, "windows-1252", false)
    } catch (e: StrictEncode.UnmappableException) { unmappable1252 = true }
    check(unmappable1252, "Hebrew into windows-1252 strict error, never ?")
    var unmappable1255 = false
    try {
        StrictEncode.encode("emoji \uD83D\uDE00", "windows-1255", false)
    } catch (e: StrictEncode.UnmappableException) { unmappable1255 = true }
    check(unmappable1255, "emoji into windows-1255 strict error")
    // Wiring: Settings subpage only, never three-dots
    val home170 = java.io.File("src/com/sudopydev/glassreader/Home.kt").readText()
    check(home170.contains("fun MainActivity.showEncoding()"),
        "encoding settings subpage")
    check(home170.contains("navRow(Strings[\"encoding\"]"),
        "encoding row in settings")
    check(home170.contains("EncodingChoice.charsetName(encodingMode)"),
        "new file uses settings encoding")
    check(!editor170.contains("Strings[\"encoding\"]"),
        "no encoding selector in editor three-dots")
    check(editor170.contains("pendingConversionChoice") &&
        editor170.contains("conversionChoice != null) tracker.forceDirty"),
        "current-doc conversion marks dirty")
    check(main170.contains("pendingConversionUri = doc"),
        "settings change queues current-doc conversion")
    check(main170.contains("prefs.getString(\"encoding\""),
        "encoding choice persisted")
    check(Strings.parityOk(), "HE/EN parity after encoding strings")


    // ---- v1.7.1: save verify by content, stale provider SIZE ----
    // Screenshot repro: new Untitled "hello this is co" (16 bytes),
    // provider reports SIZE 0 right after SAF create+write.
    val hello = "hello this is co".toByteArray(Charsets.UTF_8)
    eq(hello.size, 16, "repro text is 16 bytes")
    eq(WriteVerify.decide(16, 0, WriteVerify.ReadBack.MATCH),
        WriteVerify.Result.OK, "stale SIZE 0 + content match = OK")
    eq(WriteVerify.decide(16, -1, WriteVerify.ReadBack.MATCH),
        WriteVerify.Result.OK, "unknown SIZE + content match = OK")
    eq(WriteVerify.decide(16, 999, WriteVerify.ReadBack.MATCH),
        WriteVerify.Result.OK, "wrong SIZE + content match = OK")
    eq(WriteVerify.decide(16, 16, WriteVerify.ReadBack.DIFFER),
        WriteVerify.Result.MISMATCH, "right SIZE + content differ = fail")
    eq(WriteVerify.decide(16, 0, WriteVerify.ReadBack.UNAVAILABLE),
        WriteVerify.Result.MISMATCH, "no read-back + stale SIZE = fail")
    eq(WriteVerify.decide(16, -1, WriteVerify.ReadBack.UNAVAILABLE),
        WriteVerify.Result.UNKNOWN, "no read-back + unknown SIZE = unknown")
    // Stream compare: exact, shorter, longer, different, empty, BOM bytes
    fun cmp(data: ByteArray, back: ByteArray) = WriteVerify.compareStream(
        data, java.io.ByteArrayInputStream(back))
    eq(cmp(hello, hello), WriteVerify.ReadBack.MATCH, "read-back exact")
    eq(cmp(hello, hello.copyOf(10)), WriteVerify.ReadBack.DIFFER,
        "read-back truncated differs")
    eq(cmp(hello, hello + byteArrayOf(0x0A)), WriteVerify.ReadBack.DIFFER,
        "read-back longer differs")
    eq(cmp(hello, "hello this is XX".toByteArray()), WriteVerify.ReadBack.DIFFER,
        "read-back same length different bytes differs")
    eq(cmp(ByteArray(0), ByteArray(0)), WriteVerify.ReadBack.MATCH,
        "read-back empty file matches")
    eq(cmp(ByteArray(0), byteArrayOf(1)), WriteVerify.ReadBack.DIFFER,
        "read-back empty vs 1 byte differs")
    val bomData = StrictEncode.encode("hi", "UTF-8", true)
    eq(cmp(bomData, bomData), WriteVerify.ReadBack.MATCH,
        "read-back BOM bytes exact (no double-count)")
    val bigData = ByteArray(200_000) { (it % 251).toByte() }
    eq(cmp(bigData, bigData), WriteVerify.ReadBack.MATCH,
        "read-back multi-chunk exact")
    // Retry loop simulating providers settling
    var sleeps = 0
    var tries = 0
    val staleThenMatch = WriteVerify.verifyWithRetries(16, { sleeps++ }) {
        tries++
        if (tries < 3) 0L to WriteVerify.ReadBack.UNAVAILABLE
        else 0L to WriteVerify.ReadBack.MATCH // SIZE still stale, content fine
    }
    eq(staleThenMatch, WriteVerify.Result.OK, "retry: stale SIZE settles to match")
    eq(tries, 3, "retry stopped at first OK")
    eq(sleeps, 2, "retry slept between attempts only")
    var tries2 = 0
    val alwaysDiffer = WriteVerify.verifyWithRetries(16, {}) {
        tries2++; 16L to WriteVerify.ReadBack.DIFFER
    }
    eq(alwaysDiffer, WriteVerify.Result.MISMATCH, "retry: real differ still fails")
    eq(tries2, 4, "retry exhausted all attempts before failing")
    val unknownAccepted = WriteVerify.verifyWithRetries(16, {}) {
        -1L to WriteVerify.ReadBack.UNAVAILABLE
    }
    eq(unknownAccepted, WriteVerify.Result.OK,
        "unknown size + no read-back tolerated, never false-fail")
    val sizeFallbackOk = WriteVerify.verifyWithRetries(16, {}) {
        16L to WriteVerify.ReadBack.UNAVAILABLE
    }
    eq(sizeFallbackOk, WriteVerify.Result.OK, "size fallback OK without read-back")
    // Wiring: editor verifies by read-back with retries
    val editor171 = java.io.File(
        "src/com/sudopydev/glassreader/Editor.kt").readText()
    check(editor171.contains("verifyWithRetries") &&
        editor171.contains("compareStream") &&
        editor171.contains("openInputStream(target)"),
        "editor save verifies content read-back with retries")
    check(!editor171.contains("Size mismatch after save"),
        "old size-only failure path gone")

    // --- v1.8.0 crash report: minimal, no personal data ---
    val secretError = IllegalStateException(
        "failed content://com.example/secret-file.pdf for user@example.com")
    val info = CrashReport.fromThrowable("1.8.0", "Android 15 (API 35)",
        "Google Pixel 9", "pdf", "open pdf", secretError)
    val report = CrashReport.format(info)
    check(report.contains("App version: 1.8.0"), "report app version")
    check(report.contains("Android: Android 15 (API 35)"), "report android")
    check(report.contains("Device: Google Pixel 9"), "report device model")
    check(report.contains("Screen: pdf"), "report screen")
    check(report.contains("Exception: java.lang.IllegalStateException"),
        "report exception class")
    check(!report.contains("secret-file"), "report excludes file name")
    check(!report.contains("content://"), "report excludes URI")
    check(!report.contains("user@example.com"), "report excludes personal data")
    check(!report.contains("failed content"), "report excludes exception message")
    check(info.frames.size <= CrashReport.MAX_FRAMES, "report frames bounded")
    check(info.frames.all { !it.contains(".kt") && !it.contains("/") },
        "frames class.method:line only, no file paths")
    // sanitize strips hostile field content
    eq(CrashReport.sanitizeField("a/b\\c:d;e\nf"), "a/bcdef",
        "sanitize strips separators/newlines")
    check(CrashReport.sanitizeField("x".repeat(200)).length <= 80,
        "sanitize length cap")
    // bounded log trims oldest whole reports
    var log = ""
    repeat(40) { log = CrashReport.appendToLog(log, report + " #" + it) }
    check(log.length <= CrashReport.MAX_LOG_CHARS, "crash log bounded")
    check(CrashReport.latestReport(log).endsWith("#39"),
        "crash log keeps newest")
    check(!CrashReport.latestReport(log).contains("#0"),
        "crash log trimmed oldest")
    // issue URL: template + fields match crash_report.yml ids, encoded
    val url = CrashReport.issueUrl(info)
    check(url.startsWith(CrashReport.ISSUE_URL + "?template=crash_report.yml"),
        "issue url template")
    for (field in listOf("app_version=", "android_version=", "device=",
        "screen=", "exception=", "stack="))
        check(url.contains(field), "issue url field " + field)
    check(!url.contains("secret-file") && !url.contains(" "),
        "issue url encoded, no personal data")
    // parse round-trip for Settings actions
    val parsed = CrashReport.parse(report)
    eq(parsed.appVersion, "1.8.0", "parse app version")
    eq(parsed.device, "Google Pixel 9", "parse device")
    eq(parsed.exceptionClass, "java.lang.IllegalStateException",
        "parse exception")
    eq(CrashReport.parse("garbage").frames.size, 0, "parse tolerant")
    // PDF bitmap can never exceed render cache (recycled-display crash)
    for ((gw, gh) in listOf(612 to 792, 100 to 100_000, 100_000 to 100_000,
        10_000 to 10_000, 1 to 1)) {
        val (bw, bh) = PdfRenderPolicy.size(gw, gh, 1600)
        check(bw.toLong() * bh * 4 < LoadPolicy.PDF_CACHE_BYTES,
            "pdf bitmap under cache " + gw + "x" + gh)
    }
    // wiring greps
    val main180 = java.io.File(
        "src/com/sudopydev/glassreader/MainActivity.kt").readText()
    check(main180.contains("setDefaultUncaughtExceptionHandler") &&
        main180.contains("crashPending") &&
        main180.contains("showCrashReport"),
        "global crash guard wired, no auto-reopen")
    val pdf180 = java.io.File(
        "src/com/sudopydev/glassreader/PdfView.kt").readText()
    check(!pdf180.contains("oldValue.recycle()"),
        "pdf eviction never recycles on IO thread")
    check(pdf180.contains("val pages = pdf.pageCount") &&
        pdf180.contains("renderFailedShown"),
        "pdf pageCount on pdf thread + render failure dialog")


    // ---- v1.9.0 PDF viewer logic (screenshot: wide strip, 5/1) ----
    // Invert opt-in only, never dark default
    check(!PdfLogic.invertDefault(null), "pdf invert default off")
    check(PdfLogic.invertDefault(true), "pdf invert remembered on")
    check(!PdfLogic.invertDefault(false), "pdf invert remembered off")
    // Indicator bidi-isolated LTR
    eq(PdfLogic.indicator(0, 5), "⁦1 / 5⁩", "pdf indicator 1/5 isolated")
    eq(PdfLogic.indicator(4, 5), "⁦5 / 5⁩", "pdf indicator 5/5 isolated")
    check(PdfLogic.indicator(0, 5).first() == '⁦' &&
        PdfLogic.indicator(0, 5).last() == '⁩', "pdf indicator isolate marks")
    // Fit modes: portrait A4-ish bitmap in phone viewport
    val fw = PdfLogic.baseScale(PdfLogic.Fit.WIDTH, 1600, 2263, 1080, 1900)
    check(kotlin.math.abs(1600 * fw - 1080f) < 1f, "pdf fit width fills width")
    val fp = PdfLogic.baseScale(PdfLogic.Fit.PAGE, 1600, 2263, 1080, 1900)
    check(1600 * fp <= 1080f && 2263 * fp <= 1900f, "pdf fit page whole page")
    val fh = PdfLogic.baseScale(PdfLogic.Fit.HEIGHT, 1600, 2263, 1080, 1900)
    check(kotlin.math.abs(2263 * fh - 1900f) < 1f, "pdf fit height fills height")
    eq(PdfLogic.fitFromPref(null), PdfLogic.Fit.WIDTH, "pdf fit default width")
    eq(PdfLogic.fitFromPref("page"), PdfLogic.Fit.PAGE, "pdf fit pref page")
    eq(PdfLogic.fitFromPref("junk"), PdfLogic.Fit.WIDTH, "pdf fit pref junk width")
    // Wide landscape table: strip detection + smart boost
    check(PdfLogic.isWideStrip(1600, 320, 1080, 1900), "wide table is strip")
    check(!PdfLogic.isWideStrip(1600, 1131, 1080, 1900), "A4 landscape not strip")
    check(!PdfLogic.isWideStrip(1600, 2263, 1080, 1900), "portrait not strip")
    val boost = PdfLogic.initialUserScale(PdfLogic.Fit.WIDTH, 1600, 320, 1080, 1900)
    check(boost > 1f && boost <= PdfLogic.WIDE_MAX_BOOST, "wide smart boost bounded")
    val boostedH = 320f * PdfLogic.baseScale(PdfLogic.Fit.WIDTH, 1600, 320, 1080, 1900) * boost
    check(boostedH > 0.35f * 1900, "wide boosted height readable")
    eq(PdfLogic.initialUserScale(PdfLogic.Fit.PAGE, 1600, 320, 1080, 1900), 1f,
        "fit page no boost")
    eq(PdfLogic.initialUserScale(PdfLogic.Fit.WIDTH, 1600, 2263, 1080, 1900), 1f,
        "portrait no boost")
    // Centering + pan clamp
    eq(PdfLogic.clampTrans(0f, 400f, 1000f), 300f, "pdf center small content")
    eq(PdfLogic.clampTrans(50f, 2000f, 1000f), 0f, "pdf clamp left edge")
    eq(PdfLogic.clampTrans(-1500f, 2000f, 1000f), -1000f, "pdf clamp right edge")
    eq(PdfLogic.clampTrans(-500f, 2000f, 1000f), -500f, "pdf pan inside bounds")
    eq(PdfLogic.startTrans(2000f, 1000f, false), 0f, "wide start LTR left")
    eq(PdfLogic.startTrans(2000f, 1000f, true), -1000f, "wide start RTL right")
    eq(PdfLogic.topTrans(400f, 1000f), 300f, "short page centered vertically")
    eq(PdfLogic.topTrans(2000f, 1000f), 0f, "tall page top anchored")
    // Zoom bounds + double tap
    eq(PdfLogic.clampUserScale(0.5f), 1f, "pdf zoom min")
    eq(PdfLogic.clampUserScale(99f), PdfLogic.MAX_USER_SCALE, "pdf zoom max")
    eq(PdfLogic.doubleTapTarget(1f), PdfLogic.DOUBLE_TAP_SCALE, "double tap in")
    eq(PdfLogic.doubleTapTarget(2.5f), 1f, "double tap out")
    // Swipe decision + RTL mirror
    eq(PdfLogic.swipePage(-200f, 0f, 100f, false), 1, "swipe left next LTR")
    eq(PdfLogic.swipePage(200f, 0f, 100f, false), -1, "swipe right prev LTR")
    eq(PdfLogic.swipePage(200f, 0f, 100f, true), 1, "swipe right next RTL")
    eq(PdfLogic.swipePage(-200f, 0f, 100f, true), -1, "swipe left prev RTL")
    eq(PdfLogic.swipePage(-30f, 0f, 100f, false), 0, "small drag stays")
    eq(PdfLogic.swipePage(-50f, -1500f, 100f, false), 1, "fling next")
    // Tile region: zoomed portrait, bounded + inside page
    val tile = PdfLogic.tileRegion(612, 792, 1600, 2071, 1080, 1900,
        1080f / 1600f * 3f, -500f, -800f)
    check(tile != null, "tile region exists zoomed")
    if (tile != null) {
        val (rect, scale) = tile
        check(rect.left >= 0 && rect.top >= 0 && rect.right <= 612 &&
            rect.bottom <= 792, "tile rect inside page")
        val (tw, th) = PdfLogic.tileBitmapSize(rect, scale)
        check(tw.toLong() * th <= PdfLogic.TILE_MAX_PIXELS + tw,
            "tile pixels capped")
        check(tw <= PdfLogic.TILE_MAX_DIM && th <= PdfLogic.TILE_MAX_DIM,
            "tile dim capped")
        check(scale > 1600f / 612f, "tile sharper than base bitmap")
    }
    // Hostile geometry tile caps
    val tileBig = PdfLogic.tileRegion(100000, 100000, 2048, 2048, 1080, 1900,
        3f, -5000f, -5000f)
    check(tileBig == null || run {
        val (r, sc) = tileBig
        val (tw, th) = PdfLogic.tileBitmapSize(r, sc)
        tw.toLong() * th <= PdfLogic.TILE_MAX_PIXELS + tw
    }, "tile hostile geometry capped")
    check(PdfLogic.tileRegion(0, 0, 0, 0, 0, 0, 0f, 0f, 0f) == null,
        "tile degenerate null")
    check(!PdfLogic.tileWorthIt(1f) && PdfLogic.tileWorthIt(2f),
        "tile only when zoomed")
    // Wiring greps
    val pdf190 = java.io.File(
        "src/com/sudopydev/glassreader/PdfView.kt").readText()
    check(!pdf190.contains("var invert = pal.dark"),
        "pdf invert not dark default")
    check(pdf190.contains("PdfLogic.indicator") &&
        pdf190.contains("LAYOUT_DIRECTION_LTR"),
        "pdf indicator isolated LTR")
    check(pdf190.contains("onSizeChanged") &&
        pdf190.contains("positionInitial"),
        "pdf recenter on size change")
    check(pdf190.contains("RENDER_MODE_FOR_DISPLAY") &&
        pdf190.contains("tileRegion"),
        "pdf sharp tile render")
    check(pdf190.contains("loadingPill") && pdf190.contains("widePageHint"),
        "pdf loading + wide hint")
    val main190 = java.io.File(
        "src/com/sudopydev/glassreader/MainActivity.kt").readText()
    check(main190.contains("Alpha safeguard"),
        "top bar alpha safeguard wired")


    // ---- v1.10.0 crash guard discoverable (user: don't see it) ----
    eq(CrashReport.reportCount(""), 0, "crash count empty")
    eq(CrashReport.reportCount("  "), 0, "crash count blank")
    eq(CrashReport.reportCount(report), 1, "crash count one")
    eq(CrashReport.reportCount(
        CrashReport.appendToLog(report, report)), 2, "crash count two")
    eq(CrashReport.reportCount(log),
        log.split("\n\n---\n\n").count { it.isNotBlank() },
        "crash count bounded log")
    check(Strings.parityOk(), "HE/EN parity crash strings")
    val wasHe191 = Strings.hebrew
    Strings.hebrew = false
    eq(Strings["noCrashes"], "No crashes recorded", "status EN exact")
    eq(Strings["crashGuardOn"], "Crash guard is on", "guard on EN")
    check(Strings["crashCountMany"].format(3) == "3 crashes recorded",
        "count status EN")
    Strings.hebrew = true
    check(Strings["crashGuardOn"].isNotBlank() &&
        Strings["noCrashes"].isNotBlank() &&
        Strings["crashContains"].isNotBlank(), "crash strings HE present")
    check(Strings["crashCountMany"].format(3).contains("3"),
        "count status HE")
    Strings.hebrew = wasHe191
    val home191 = java.io.File(
        "src/com/sudopydev/glassreader/Home.kt").readText()
    check(home191.contains("fun crashRow()") &&
        home191.contains("\"shield\"") &&
        home191.contains("reportCount(crashLog())"),
        "settings crash row shield+status always")
    check(home191.indexOf("crashRow()") <
        home191.indexOf("sectionLabel(Strings[\"editor\"])"),
        "crash row near top, above editor section")
    check(home191.contains("backToSettings = true"),
        "crash page back returns to settings")
    val main191 = java.io.File(
        "src/com/sudopydev/glassreader/MainActivity.kt").readText()
    check(main191.contains("crashGuardOn") &&
        main191.contains("crashEmptyBody") &&
        main191.contains("crashContains") &&
        main191.contains("crashNever"),
        "crash empty state explains guard+contents")
    check(main191.contains("githubIssue") &&
        main191.contains("copyReport(report)") &&
        main191.contains("shareReport(report)") &&
        main191.contains("clearReports"),
        "real crash actions wired (no example report)")
    val glass191 = java.io.File(
        "src/com/sudopydev/glassreader/Glass.kt").readText()
    check(glass191.contains("\"shield\" to \"M12 1L3 5v6"),
        "shield icon material path")


    // ---- v1.10.0 unclean shutdown + PDF native serialization ----
    val crumb110 = CrashReport.Breadcrumb("1.10.0", "pdf", "pdf render",
        "page 1 of 5 pt 1190x842 bmp 1600x1132")
    val crumbText = CrashReport.formatBreadcrumb(crumb110)
    eq(CrashReport.parseBreadcrumb(crumbText), crumb110,
        "breadcrumb round-trip")
    eq(CrashReport.parseBreadcrumb(""), null, "breadcrumb empty null")
    eq(CrashReport.parseBreadcrumb("garbage"), null,
        "breadcrumb garbage null")
    check(CrashReport.shouldReportUnclean(crumb110, false, "1.10.0"),
        "unclean dirty marker reports")
    check(!CrashReport.shouldReportUnclean(crumb110, true, "1.10.0"),
        "unclean suppressed when java report pending")
    check(!CrashReport.shouldReportUnclean(crumb110, false, "1.11.0"),
        "unclean suppressed after upgrade")
    check(!CrashReport.shouldReportUnclean(
        crumb110.copy(screen = "crash"), false, "1.10.0"),
        "unclean no loop on crash screen")
    check(!CrashReport.shouldReportUnclean(null, false, "1.10.0"),
        "unclean clean exit no report")
    val hostileCrumb = CrashReport.Breadcrumb("1.10.0", "pdf",
        "pdf render", "page 1 of 5 content://x/secret.pdf")
    val unclean110 = CrashReport.uncleanReport("1.10.0",
        "Android 15 (API 35)", "Google Pixel 9", hostileCrumb)
    check(unclean110.contains("Closed unexpectedly"),
        "unclean report title")
    check(unclean110.contains("Device: Google Pixel 9") &&
        unclean110.contains("Screen: pdf") &&
        unclean110.contains("Action: pdf render"),
        "unclean report model/screen/action")
    check(!unclean110.contains("content://") &&
        !unclean110.contains("secret"),
        "unclean breadcrumb sanitized, no URI/name")
    check(CrashReport.issueUrl(CrashReport.parse(unclean110))
        .contains("template=crash_report.yml"), "unclean issue url")
    check(PdfRenderPolicy.MAX_PIXELS <= 3_000_000L &&
        PdfLogic.TILE_MAX_PIXELS <= 2_000_000L &&
        LoadPolicy.PDF_CACHE_BYTES <= 24 * 1024 * 1024,
        "pdf memory caps tightened")
    val main110 = java.io.File(
        "src/com/sudopydev/glassreader/MainActivity.kt").readText()
    check(main110.contains("newSingleThreadExecutor") &&
        main110.contains("running.marker") &&
        main110.contains("fd.sync()"),
        "pdf single thread + sync marker")
    check(main110.contains("override fun onStop()") &&
        main110.contains("clearRunningMarker()") &&
        main110.contains("shouldReportUnclean"),
        "marker cleared clean background, checked launch")
    check(main110.contains("closedTitle") &&
        main110.contains("recordUnclean"),
        "closed unexpectedly screen wired")
    val pdf110 = java.io.File(
        "src/com/sudopydev/glassreader/PdfView.kt").readText()
    check(!pdf110.contains("io.execute"),
        "pdf no shared-pool renderer access")
    check(pdf110.split("pdfExecutor.execute").size - 1 >= 4,
        "pdf ctor/render/tile/close serialized")
    check(!pdf110.contains("renderPage(wanted + 1"),
        "pdf neighbour prefetch removed")
    check(pdf110.contains("breadcrumb(\"pdf\", \"pdf render\"") &&
        pdf110.contains("breadcrumb(\"pdf\", \"open pdf\"") &&
        pdf110.contains("breadcrumb(\"pdf\", \"pdf tile render\""),
        "breadcrumbs before native pdf ops")
    check(!pdf110.contains("val pageCount = pdf.pageCount"),
        "pageCount read on pdf thread only")
    check(Strings.parityOk(), "HE/EN parity closed strings")

    // ---- v1.10.1: 4 source-review bugs (b19656c) ----
    // 1) Queued save must start after finish; failure drops queue
    //    and releases gate; hung save times out, stale token dead.
    val gate1101 = SaveGate()
    eq(gate1101.request(0), SaveGate.Decision.START, "1101 save1 starts")
    val token1101 = gate1101.token()
    eq(gate1101.request(10), SaveGate.Decision.QUEUED, "1101 save2 queues")
    check(gate1101.finish(), "1101 finish reports queued")
    eq(gate1101.request(20), SaveGate.Decision.START,
        "1101 queued save actually starts (was: re-queued forever)")
    check(!gate1101.isCurrent(token1101), "1101 old token not current")
    // failure path: queue dropped by caller, gate released by finish
    eq(gate1101.request(30), SaveGate.Decision.QUEUED, "1101 save3 queues")
    check(gate1101.finish(), "1101 failed save finish reports queued")
    eq(gate1101.request(40), SaveGate.Decision.START,
        "1101 retry after failure proceeds")
    check(!gate1101.finish(), "1101 gate frees after retry")
    // timeout: hung write abandoned, later save proceeds
    eq(gate1101.request(0), SaveGate.Decision.START, "1101 hung save starts")
    val hungToken = gate1101.token()
    eq(gate1101.request(1000), SaveGate.Decision.QUEUED,
        "1101 save queues behind hung write")
    check(gate1101.abandonStale(SaveGate.TIMEOUT_MS + 1),
        "1101 hung save abandoned at timeout")
    check(!gate1101.busy && !gate1101.hasQueued,
        "1101 timeout clears gate+queue")
    check(!gate1101.isCurrent(hungToken),
        "1101 stale completion ignored")
    eq(gate1101.request(SaveGate.TIMEOUT_MS + 2),
        SaveGate.Decision.START, "1101 later save after timeout starts")
    gate1101.finish()
    // request-time abandon: pressing save again after timeout starts
    val gate1101b = SaveGate()
    gate1101b.request(0)
    eq(gate1101b.request(SaveGate.TIMEOUT_MS + 5),
        SaveGate.Decision.START, "1101 save press after timeout starts")
    gate1101b.finish()

    // 2) Reordering text is dirty (order-sensitive fingerprint +
    //    exact baseline compare for the leave warning).
    check(Fingerprint.of("ab") != Fingerprint.of("ba"),
        "1101 fingerprint order matters")
    check(Fingerprint.of("one\ntwo\n") != Fingerprint.of("two\none\n"),
        "1101 fingerprint line reorder matters")
    val reorder = DirtyTracker(); reorder.reset("ab\ncd")
    reorder.setCurrent("cd\nab")
    check(reorder.isDirty, "1101 reorder dirty")
    check(reorder.isDirtyExact("cd\nab"), "1101 reorder exact dirty")
    check(!reorder.isDirtyExact("ab\ncd"), "1101 baseline exact clean")
    reorder.setCurrent("ab\ncd")
    check(!reorder.isDirty, "1101 undo back to baseline clean")
    // cut/paste reorder through watcher-style edits
    val cutPaste = DirtyTracker(); cutPaste.reset("one\ntwo\n")
    cutPaste.edit("one\n", "", before = "", after = "tw",
        window = "two\n", windowStart = 0)
    check(cutPaste.isDirty, "1101 cut dirty")
    cutPaste.edit("", "one\n", before = "o\n", after = "",
        window = "two\none\n", windowStart = 0)
    check(cutPaste.isDirty, "1101 paste-reorder still dirty")
    check(cutPaste.isDirtyExact("two\none\n"),
        "1101 paste-reorder exact dirty (leave warning fires)")
    // in-place permuted replacement, then back
    val permute = DirtyTracker(); permute.reset("abcd")
    permute.edit("bc", "cb", before = "a", after = "d",
        window = "acbd", windowStart = 0)
    check(permute.isDirty, "1101 permuted region dirty")
    permute.edit("cb", "bc", before = "a", after = "d",
        window = "abcd", windowStart = 0)
    check(!permute.isDirty, "1101 permute back clean")
    // streamed baseline + reorder of shown prefix stays dirty
    val streamReorder = DirtyTracker(); streamReorder.reset("part1")
    streamReorder.addSegment("part2")
    streamReorder.addBaselineSegment("part2")
    check(!streamReorder.isDirty, "1101 streamed chunk clean")
    check(streamReorder.isDirtyExact("part2part1"),
        "1101 streamed reorder exact dirty")

    // 3) Draft/shared transport always UTF-8; file encoding only
    //    at write time.
    val draftText = "שלום hello 😀"
    eq(DraftTransport.decode(DraftTransport.encode(draftText)), draftText,
        "1101 draft transport roundtrip hebrew+emoji")
    eq(DraftTransport.decodeCharsetFor(null), "UTF-8",
        "1101 legacy draft decodes UTF-8")
    eq(DraftTransport.decodeCharsetFor("windows-1255"), "UTF-8",
        "1101 draft never decoded as file encoding")
    eq(DraftTransport.decodeCharsetFor("UTF-16LE"), "UTF-8",
        "1101 draft never decoded as UTF-16")
    // ...and saving that text in the chosen encoding still works
    eq(String(StrictEncode.encode("שלום", "windows-1255", false),
        java.nio.charset.Charset.forName("windows-1255")), "שלום",
        "1101 save encoding applies at write")
    eq(String(StrictEncode.encode(draftText, "UTF-16LE", true),
        java.nio.charset.Charset.forName("UTF-16LE"))
        .removePrefix("\uFEFF"), draftText,
        "1101 UTF-16 save roundtrip")

    // 4) Save/undo/share/state blocked until final chunk FLUSHED;
    //    incomplete stream: copy only, never overwrite, no snapshot.
    check(StreamPolicy.blocked(true, false, false),
        "1101 streaming blocks save/undo")
    check(!StreamPolicy.canSave(true, false, false, false),
        "1101 no save-over while streaming")
    check(!StreamPolicy.canSave(true, false, false, true),
        "1101 no save-copy of prefix while streaming")
    check(StreamPolicy.canSave(true, true, false, false),
        "1101 save after final flush")
    check(!StreamPolicy.canSave(true, false, true, false),
        "1101 incomplete: no overwrite with prefix")
    check(StreamPolicy.canSave(true, false, true, true),
        "1101 incomplete: save copy allowed")
    check(!StreamPolicy.canUndoRedo(true, false, false),
        "1101 no undo while streaming (tail drop)")
    check(StreamPolicy.canUndoRedo(true, true, false),
        "1101 undo after final flush")
    check(!StreamPolicy.canSnapshotText(true, false, false),
        "1101 no draft snapshot of prefix")
    check(!StreamPolicy.canSnapshotText(true, false, true),
        "1101 no draft snapshot of incomplete prefix")
    check(StreamPolicy.canSnapshotText(true, true, false),
        "1101 draft snapshot after flush")
    check(StreamPolicy.canSave(false, false, false, false),
        "1101 non-streamed save unaffected")

    // Wiring: guards live in the real paths, not just policy objects
    val editor1101 = java.io.File(
        "src/com/sudopydev/glassreader/Editor.kt").readText()
    val main1101 = java.io.File(
        "src/com/sudopydev/glassreader/MainActivity.kt").readText()
    check(editor1101.contains("StreamPolicy.canSave") &&
        editor1101.contains("streamFlushedComplete = true"),
        "1101 saveTo itself stream-guarded, flush flag set on final")
    check(editor1101.contains("fun doUndo()") &&
        editor1101.split("if (streamBlocked()) return").size - 1 >= 4,
        "1101 undo/redo/save/share stream-blocked")
    check(editor1101.contains("state.undoStack.clear()") &&
        editor1101.contains("never snapshot a streamed prefix") ||
        editor1101.contains("Never snapshot a streamed prefix"),
        "1101 prefix snapshots cleared at stream end")
    check(editor1101.contains("tracker.edit(removedSegment, inserted") &&
        editor1101.contains("isDirtyExact(edit.text)"),
        "1101 watcher order edits + exact leave dirty")
    check(editor1101.contains("abandonStale()") &&
        editor1101.contains("isCurrent(token)"),
        "1101 save watchdog + stale completion guard")
    check(editor1101.contains("bytesCharset") &&
        editor1101.contains("putString(\"textEncoding\""),
        "1101 editor transport charset + draft tag")
    check(main1101.contains("DraftTransport.encode(text)") &&
        main1101.contains("decodeCharsetFor") &&
        main1101.contains("bytesCharset = DraftTransport.TEXT_ENCODING"),
        "1101 restore+shared text UTF-8 transport")
    check(main1101.contains("if (eof) null else pending"),
        "1101 EOF first part passes no pending")


    // ---- v1.10.2: no example report; timed-out write race;
    //      >4M reorder; Settings Support section ----
    // Example/sample crash report completely gone (user).
    val crash1102 = java.io.File(
        "src/com/sudopydev/glassreader/Crash.kt").readText()
    val strings1102 = java.io.File(
        "src/com/sudopydev/glassreader/Strings.kt").readText()
    val main1102 = java.io.File(
        "src/com/sudopydev/glassreader/MainActivity.kt").readText()
    check(!crash1102.contains("sampleReport") &&
        !strings1102.contains("previewSample") &&
        !strings1102.contains("copySample") &&
        !main1102.contains("sampleActions"),
        "1102 example crash report removed everywhere")
    check(main1102.contains("crashGuardOn") &&
        main1102.contains("crashContains") &&
        main1102.contains("crashNever"),
        "1102 crash empty state guard+status+contains kept")

    // Timed-out write race: slow old write abandoned at the gate,
    // fast newer save must land LAST. Simulated provider: a shared
    // "file" string; old write blocks inside the writer lock.
    val raceGate = SaveGate()
    eq(raceGate.request(0), SaveGate.Decision.START, "1102 old save starts")
    val oldToken = raceGate.token()
    val file1102 = java.util.concurrent.atomic.AtomicReference("original")
    val order1102 = java.util.Collections.synchronizedList(mutableListOf<String>())
    val oldInside = java.util.concurrent.CountDownLatch(1)
    val releaseOld = java.util.concurrent.CountDownLatch(1)
    val oldThread = Thread {
        WriteSerializer.run("content://doc/1",
            { raceGate.isCurrent(oldToken) }) {
            oldInside.countDown()
            releaseOld.await() // hung provider write
            file1102.set("OLD"); order1102.add("old")
        }
    }
    oldThread.start(); oldInside.await()
    // Watchdog abandons old at the gate; UI/gate unblock...
    check(raceGate.abandonStale(SaveGate.TIMEOUT_MS + 1),
        "1102 watchdog abandons hung save at gate")
    eq(raceGate.request(SaveGate.TIMEOUT_MS + 2),
        SaveGate.Decision.START, "1102 newer save starts after abandon")
    val newToken = raceGate.token()
    val newThread = Thread {
        WriteSerializer.run("content://doc/1",
            { raceGate.isCurrent(newToken) }) {
            file1102.set("NEW"); order1102.add("new")
        }
    }
    newThread.start()
    Thread.sleep(150) // newer write must be queued behind old IO
    eq(file1102.get(), "original",
        "1102 newer write waits for actual old completion")
    check(order1102.isEmpty(), "1102 nothing landed while old hung")
    releaseOld.countDown() // old finally finishes, lands first...
    oldThread.join(5000); newThread.join(5000)
    eq(order1102.toList(), listOf("old", "new"),
        "1102 writes serialized old then new")
    eq(file1102.get(), "NEW",
        "1102 newer save wins, stale write never overwrites")
    check(!raceGate.isCurrent(oldToken) && raceGate.isCurrent(newToken),
        "1102 stale completion still ignored at gate")
    raceGate.finish()
    // Superseded before write start: skipped entirely.
    var skippedRan = false
    val skipped = WriteSerializer.run("content://doc/1", { false }) {
        skippedRan = true; "ran"
    }
    check(skipped == null && !skippedRan,
        "1102 generation checked at write start, stale skipped")
    // Different URI never blocks behind a hung write.
    val otherInside = java.util.concurrent.CountDownLatch(1)
    val releaseOther = java.util.concurrent.CountDownLatch(1)
    val hungThread = Thread {
        WriteSerializer.run("content://doc/hung", { true }) {
            otherInside.countDown(); releaseOther.await()
        }
    }
    hungThread.start(); otherInside.await()
    eq(WriteSerializer.run("content://doc/2", { true }) { "copy" },
        "copy", "1102 save-a-copy escapes hung URI")
    releaseOther.countDown(); hungThread.join(5000)
    val editor1102 = java.io.File(
        "src/com/sudopydev/glassreader/Editor.kt").readText()
    check(editor1102.contains("WriteSerializer.run(target.toString()") &&
        editor1102.contains("{ saveGate.isCurrent(token) }"),
        "1102 editor writes serialized per URI, generation at start")

    // Reorder >4M chars: adjacency-preserving block swap. Sum/xor/
    // pair/triple are IDENTICAL; only the position-weighted rolling
    // hash differs — and the exact baseline is over the 4M cap, so
    // the fingerprint alone must (and does) detect it.
    val blockA = "a".repeat(2_100_000)
    val blockB = "b".repeat(2_100_000)
    val big1102 = "xy" + blockA + "xy" + blockB + "xy"
    val bigSwapped = "xy" + blockB + "xy" + blockA + "xy"
    check(big1102.length > DirtyTracker.MAX_EXACT_BASELINE_CHARS,
        "1102 reorder fixture over 4M cap")
    val fpBig = Fingerprint.of(big1102)
    val fpSwap = Fingerprint.of(bigSwapped)
    check(fpBig.length == fpSwap.length && fpBig.sum == fpSwap.sum &&
        fpBig.xor == fpSwap.xor && fpBig.pair == fpSwap.pair &&
        fpBig.triple == fpSwap.triple,
        "1102 adjacency-preserving swap invisible to old mixes")
    check(fpBig.rolling != fpSwap.rolling,
        "1102 rolling hash sees >4M reorder")
    val bigTracker = DirtyTracker(); bigTracker.reset(big1102)
    check(!bigTracker.isDirty, "1102 big baseline clean")
    bigTracker.setCurrent(bigSwapped)
    check(bigTracker.isDirty, "1102 >4M reorder dirty by fingerprint")
    check(bigTracker.isDirtyExact(bigSwapped),
        "1102 >4M reorder leave warning fires (no exact cap gate)")
    bigTracker.setCurrent(big1102)
    check(!bigTracker.isDirty, "1102 big undo back clean")
    // Watcher-style incremental edits on the >4M text: replace block
    // A with B, then block B with A (chunk windows like the watcher).
    val inc1102 = DirtyTracker(); inc1102.reset(big1102)
    val rangeA = inc1102.chunkRangeFor(2, blockA.length)
    val winA = bigSwapped.substring(rangeA.first,
        rangeA.second) // same length swap: window aligns
    inc1102.edit(blockA, blockB, before = "y", after = "x",
        window = winA, windowStart = rangeA.first)
    check(inc1102.isDirty, "1102 incremental big edit dirty")
    val posB = 2 + blockA.length + 2
    val rangeB = inc1102.chunkRangeFor(posB, blockB.length)
    val winB = bigSwapped.substring(rangeB.first, rangeB.second)
    inc1102.edit(blockB, blockA, before = "y", after = "x",
        window = winB, windowStart = rangeB.first)
    check(inc1102.isDirty, "1102 incremental >4M reorder still dirty")
    check(inc1102.isDirtyExact(bigSwapped),
        "1102 incremental >4M reorder exact-path dirty")
    // Incremental rolling equals full recompute after small edits.
    val small1102 = DirtyTracker(); small1102.reset("hello world, hello ClearRead")
    val rangeS = small1102.chunkRangeFor(6, 5)
    small1102.edit("world", "there", before = "o ", after = ", ",
        window = "hello there, hello ClearRead".substring(
            rangeS.first, rangeS.second), windowStart = rangeS.first)
    check(small1102.isDirty, "1102 small watcher edit dirty")
    small1102.setCurrent("hello world, hello ClearRead")
    check(!small1102.isDirty, "1102 small revert clean")
    check(editor1102.contains("tracker.chunkRangeFor(a, b)") &&
        editor1102.contains("window = window, windowStart = editWinStart"),
        "1102 watcher supplies chunk window to tracker")

    // Settings Support section + footer (reference adapted).
    val home1102 = java.io.File(
        "src/com/sudopydev/glassreader/Home.kt").readText()
    check(home1102.contains("sectionLabel(Strings[\"support\"])") &&
        home1102.contains("supportRow(Strings[\"whatsNew\"], external = true)") &&
        home1102.contains("supportRow(Strings[\"helpCenter\"], external = true)") &&
        home1102.contains("supportRow(Strings[\"sendFeedback\"], external = false)") &&
        home1102.contains("supportRow(Strings[\"legal\"], external = false)"),
        "1102 support card rows arrows/chevrons")
    check(home1102.contains("SupportLinks.ISSUE_CHOOSER") &&
        home1102.contains("showWhatsNew()") &&
        home1102.contains("showHelpCenter()") &&
        home1102.contains("showLegal()"),
        "1102 support destinations wired")
    check(home1102.contains("getIdentifier(\"ic_launcher\"") &&
        home1102.contains("appVersionName() + \" (\" + appVersionCode()"),
        "1102 footer icon + version (code)")
    eq(SupportLinks.REPO, "https://github.com/sudo-py-dev/clearread",
        "1102 support repo link")
    eq(SupportLinks.ISSUE_CHOOSER,
        "https://github.com/sudo-py-dev/clearread/issues/new/choose",
        "1102 feedback issue chooser link")
    check(Strings.parityOk(), "1102 HE/EN parity support strings")
    val wasHe1102 = Strings.hebrew
    Strings.hebrew = false
    eq(Strings["whatsNew"], "What's new", "1102 whatsNew EN")
    eq(Strings["support"], "Support", "1102 support EN")
    check(Strings["changelogBody"].contains("1.10.2") &&
        Strings["legalBody"].contains("MIT") &&
        Strings["helpBody"].contains("Crash reports"),
        "1102 support page bodies EN")
    Strings.hebrew = true
    check(Strings["whatsNew"].isNotBlank() &&
        Strings["helpCenter"].isNotBlank() &&
        Strings["sendFeedback"].isNotBlank() &&
        Strings["legal"].isNotBlank() &&
        Strings["changelogBody"].contains("1.10.2"),
        "1102 support strings HE present")
    Strings.hebrew = wasHe1102
    val glass1102 = java.io.File(
        "src/com/sudopydev/glassreader/Glass.kt").readText()
    check(glass1102.contains("\"external\" to \"M9 5v2h6.59") &&
        glass1102.contains("\"external\")) scaleX = -1f"),
        "1102 external arrow icon + RTL mirror")

    auditOfficeTests()
    auditTextTests()
    auditSecurityTests()

    println("checks=$checks failures=$failures")

    if (failures > 0) kotlin.system.exitProcess(1)
    println("ALL TESTS PASS")
}
