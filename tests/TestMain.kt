package com.sudopydev.anyread

import java.io.ByteArrayOutputStream
import java.io.File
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
    selectTestLanguage(false)
    fileOpenTests()
    localizationTests()
    privacyTests()
    // The app's own sources, for the checks that guard how it is written.
    val mainSrc = moduleSource("MainActivity")
    val homeSrc = moduleSource("Home")
    val editorSrc = moduleSource("Editor")
    val officeSrc = moduleSource("OfficeView")
    val pdfSrc = moduleSource("PdfView")
    val queueSrc = source("PdfRenderQueue")
    val previewSrc = source("Preview")
    val htmlSrc = source("HtmlSafe")
    val surfaceSrc = source("Surface")
    val tokensSrc = source("Tokens")
    val stringsSrc = File("res/values/strings.xml").readText() + File("res/values-iw/strings.xml").readText()
    val crashSrc = source("Crash")
    val manifest = java.io.File("AndroidManifest.xml").readText()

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


    // --- detection: HTML / SVG ---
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


    // --- blank-editor regression ---
    // Root cause was applyWrap() detaching editorRow on first open.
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

    // --- gutter direction / alignment / pill proportions ---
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
    // Pill close to bottom, natural keyboard, sampled greys.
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
    for (hex in listOf("0xFF1E1E1E", "0xFF2C2C2E", "0xFF343436", "0xFF4B4B4D",
        "0xFF98989C", "0xFF66656A", "0xFF5C5C5E", "0xFF9A999E", "0xFFA09FA4"))
        check(tokensSrc.contains(hex), "sampled grey in palette: " + hex)
    check(homeSrc.contains("kindIcon"), "home file-type icons")
    check(!homeSrc.contains("else -> \"grid\""), "txt icon is not grid")
    check(homeSrc.contains("searchRecents"), "search recents >8")
    check(homeSrc.contains("\"plus\""), "one + button opens Open/New menu")
    check(mainSrc.contains("keyboardGeneration"), "pending keyboard cannot re-open")
    check(mainSrc.contains("navInsetPx"), "real nav inset anchors pill")
    // Regression greps: gutter side from content, exact baseline API.
    check(editorSrc.contains("ContentDirection.isRtl"), "gutter direction from content")
    check(editorSrc.contains("editorRow.layoutDirection"), "editor row flips with content")
    check(editorSrc.contains("getLineBounds"), "gutter baseline exact via getLineBounds")
    check(!editorSrc.contains("getLineBaseline"), "no manual baseline drift math")
    check(editorSrc.contains("bottomInset()"), "editor viewport ends above pill")

    // Appearance / Language subpages like the user references.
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
    check(tokensSrc.contains("blackBg") && tokensSrc.contains("0xFF000000"),
        "palette true-black variant")
    check(stringsSrc.contains("Version %1\$s") && stringsSrc.contains("גרסה %1\$s"),
        "version string 0.0.2 both languages")
    check(stringsSrc.contains("name=\"copy_appearance\">\"מראה\""), "appearance hebrew string")

// Tokens: single source, no magic values elsewhere.
    val allSrc = allSources()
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
    // M3 audit greps.
    val mainAll = mainSrc + homeSrc + editorSrc
    check(mainSrc.contains("tooltipText = desc"), "icon buttons get tooltip label")
    check(mainSrc.contains("fun View.m3Button"), "shared M3 button semantics")
    check(mainSrc.contains("stateLayerBg"), "pressed state layer helper")
    check(!mainAll.contains("iconButton(\"edit\""), "duplicate New top icon removed")
    for (bad in listOf("\"Back\"", "\"More\"", "\"Undo\"", "\"Redo\"",
            "\"Previous\"", "\"Next\"", "\"Zoom in\"", "\"Zoom out\""))
        check(!editorSrc.contains(bad) && !mainSrc.contains(bad),
            "no hardcoded English a11y label " + bad)
    check(stringsSrc.contains("name=\"copy_more\">\"אפשרויות נוספות\""),
        "more-options label localized hebrew")
    check(homeSrc.contains("Strings[if (value) \"on\" else \"off\"]"),
        "switch announces on/off state")
    // Icon contrast >= 3:1 on container (M3), both themes.
    check(EditorGuard.contrast(EditorGuard.text(true), 0xFF2C2C2E.toInt()) >= 3.0,
        "dark icon on tonal circle contrast >= 3:1")
    check(EditorGuard.contrast(EditorGuard.text(false), 0xFFE8E8EA.toInt()) >= 3.0,
        "light icon on tonal circle contrast >= 3:1")


    // ---- one icon per file type, distinct by type ----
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
    check(!homeSrc.contains("chevR\")") || homeSrc.contains("showSettings"),
        "home rows: no chevron icon in recents")
    check(!homeSrc.contains("Radius.tile"), "home rows: no tile behind icon")
    check(homeSrc.contains("Tokens.Icon.fileRow"), "home row single token icon")
    check(homeSrc.contains("LoadPolicy.HOME_BATCH"), "home rows batched")
    check(homeSrc.contains("checkStale"), "stale recents checked async")

    // ---- load policy thresholds ----
    check(!LoadPolicy.isChunkedText(2L * 1024 * 1024), "2MB text not chunked")
    check(LoadPolicy.isChunkedText(2L * 1024 * 1024 + 1), ">2MB text chunked")
    check(LoadPolicy.isBig(21L * 1024 * 1024) && !LoadPolicy.isBig(20L * 1024 * 1024),
        "big threshold 20MB")
    check(LoadPolicy.overTextCap(65L * 1024 * 1024), "text cap 64MB")
    eq(LoadPolicy.percent(50, 200), 25, "percent")
    eq(LoadPolicy.percent(5, 0), 0, "percent unknown total")
    check(LoadPolicy.FIRST_PART_BYTES < LoadPolicy.PART_BYTES, "first part smaller")

    // ---- chunker never corrupts text ----
    // Chunker.parts removed as dead code; test safeCut the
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

    // ---- big fixtures, chunk logic timing-bounded ----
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

    // ---- find capped + fast on big text ----
    val hits = FindEngine.findAll(bigTxt, "hello")
    eq(hits.size, LoadPolicy.FIND_MAX_MATCHES, "find capped at max matches")
    eq(FindEngine.findAll("aAaA", "a").size, 4, "find ignore case")
    check(FindEngine.findAll(bigTxt, "zzz-not-present").isEmpty(), "find no match")

    // ---- no whole-file read on open path for chunked text ----
    check(mainSrc.contains("streamText"), "chunked stream path exists")
    check(mainSrc.contains("recentsCache"), "recents cached in memory")
    check(mainSrc.contains("Icons.prewarm"), "icons prewarmed off UI")
    check(mainSrc.contains("showLoadProgress"), "big file progress shown")
    check(editorSrc.contains("pending.onAppend"), "editor appends streamed parts")
    check(editorSrc.contains("LoadPolicy.TINT_MAX_CHARS"), "tint bounded window")
    check(editorSrc.contains("FIND_ASYNC_CHARS"), "find async for big text")
    check(officeSrc.contains("OFFICE_BATCH"), "office blocks batched")
    check(pdfSrc.contains("PDF_CACHE_BYTES"), "pdf cache byte-bounded")


    // ---- save/search/menu/+ /icon fill ----
    check(!editorSrc.contains("saveCircle"), "no save circle in pill")
    check(editorSrc.contains("MenuItem(Strings[\"save\"]"), "save in overflow menu")
    check(mainSrc.contains("fun MainActivity.searchPillRow"), "clean search pill component")
    check(mainSrc.contains("pal.searchStroke"), "sampled search stroke token")
    check(mainSrc.contains("fun MainActivity.searchModeBar"), "search mode single line")
    check(editorSrc.contains("searchModeBar(findInput, findCount"), "editor search one line")
    check(officeSrc.contains("searchModeBar(findInput, findCount"), "office search one line")
    check(homeSrc.contains("searchPillRow(input)"), "recents search clean")
    check(homeSrc.contains("\"plus\""), "one + action button")
    check(!homeSrc.contains("surfacePill(Strings[\"open\"]"), "two home pills removed")
    check(mainSrc.contains("Tokens.Radius.menu"), "large rounded menu card")
    check(surfaceSrc.contains("Path.FillType.WINDING"), "icon fill winding (no fragments)")
    check(!surfaceSrc.contains("fillType = Path.FillType.EVEN_ODD"), "no even-odd fill")


    // ---- + at side, full RTL/LTR text ----
    check(UiDirection.startIsRight(true) && !UiDirection.startIsRight(false),
        "start side right in RTL, left in LTR")
    check(UiDirection.endIsRight(false) && !UiDirection.endIsRight(true),
        "+ end corner right in LTR, left in RTL")
    eq(UiDirection.isolate("English"), "\u2068English\u2069", "bidi isolate wraps label")
    eq(UiDirection.isolate("עברית"), "\u2068עברית\u2069", "bidi isolate hebrew label")
    check(mainSrc.contains("textDirection = uiTextDirection()"),
        "tv forces UI text direction (labels follow UI, not own language)")
    check(mainSrc.contains("input.textDirection = uiTextDirection()"),
        "search input placeholder/cursor UI-start")
    check(mainSrc.contains("val rtl = Strings.hebrew"),
        "menu anchor uses app language, not system locale")
    check(!mainSrc.contains("resources.configuration.layoutDirection"),
        "no system-direction menu anchor left")
    check(mainSrc.contains("panel.pivotX = if (rtl) 0f else width.toFloat()"),
        "menu grows from anchor side, mirrored")
    check(homeSrc.contains("Gravity.BOTTOM or Gravity.END"),
        "+ button at end-bottom side corner")
    check(homeSrc.contains("tv(bidi(label), Tokens.Type.titlePlus"),
        "language rows bidi-isolated at UI start")
    check(homeSrc.contains("tv(act.bidi(value), Tokens.Type.label"),
        "settings values bidi-isolated")
    check(editorSrc.contains("TEXT_DIRECTION_FIRST_STRONG") &&
        officeSrc.contains("TEXT_DIRECTION_FIRST_STRONG"),
        "content keeps own first-strong direction")


    check(SearchLayout.rows(412) == 1 && SearchLayout.rows(360) == 1,
        "search one line at phone width")
    check(SearchLayout.rows(320) == 2, "search max two rows narrow")
    check(editorSrc.contains("act.bottomBar?.visibility = View.GONE"),
        "search hides undo/redo/search pill")
    check(officeSrc.contains("bottomBar?.visibility = View.GONE"),
        "office search hides bottom pill")
    check(editorSrc.contains("screen.preview.pill.visibility = View.GONE"),
        "MD/HTML preview search hides preview pill")
    check(!mainSrc.contains("fun findNavPill"), "stacked find nav pill removed")

    check(mainSrc.contains("fun dialogButton"), "dialog two-button row component")
    check(mainSrc.contains("buttonRow.addView("), "dialog buttons in a row, equal weight")
    check(!mainSrc.contains("surfacePill(secondaryLabel)"),
        "no stacked centered pill+text dialog")
    check(homeSrc.contains("clearRecentsBody"), "clear recents has description")

    check(stringResourceParity(), "HE/EN string key parity")
    check(editorSrc.contains("TEXT_ALIGNMENT_GRAVITY"),
        "editor per-paragraph alignment")
    check(previewSrc.contains("\\u2066"), "code/link LTR isolate in MD preview")
    check(htmlSrc.contains("unicode-bidi:plaintext"),
        "HTML per-block first-strong direction")
    check(officeSrc.contains("IME_ACTION_SEARCH"), "office search Enter = next")

    // ---- left/right anchoring + self-audit sweep ----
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
    check(mainSrc.contains("overlay.layoutDirection = View.LAYOUT_DIRECTION_LTR"),
        "menu/dialog overlay physical, RTL cannot mirror margins")
    check(mainSrc.contains("Gravity.TOP or Gravity.LEFT"),
        "menu gravity physical LEFT, never START")
    check(mainSrc.contains("MenuAnchor.x("), "menu anchored via MenuAnchor")
    check(mainSrc.contains("header = true") || editorSrc.contains("header = true"),
        "menu header row flag")
    check(editorSrc.contains("topMargin = act.topInset()"),
        "segmented below title, no filename overlap")

    check(editorSrc.contains("PlaceholderGuard.sanitizeInitial"),
        "new file empty: loading placeholder never content")
    check(editorSrc.contains("IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS"),
        "editor no autofill insertion")
    check(mainSrc.contains("fun MainActivity.circleBg()"), "one circle token helper")
    check(surfaceSrc.contains("setColor(pal.surface)") &&
        surfaceSrc.contains("pal.searchStroke"),
        "pill flat sampled token fill+stroke, no gradient variant")
    check(!mainSrc.contains("liquidTouch"), "no surface gradient on buttons")
    // ---- placeholder leak, real sequence simulation ----
    // New file flow: bytes empty -> sanitize -> editor empty, dirty
    // false, undo empty. Then external one-shot insertion of the
    // placeholder into the empty editor (autofill/IME/state class,
    // after watcher attach) must strip. Typing it manually must not.
    eq(PlaceholderGuard.sanitizeInitial(true, "Untitled.txt", ""), "",
        "new file initial empty")
    eq(PlaceholderGuard.sanitizeInitial(true, "Untitled.txt", "Loading file…"), "",
        "new file placeholder initial dropped")
    eq(PlaceholderGuard.sanitizeInitial(false, "Untitled.txt", "טוען קובץ…"),
        "טוען קובץ…", "opened untitled file keeps genuine content")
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
    check(!editorSrc.contains("loadingFile"),
        "no loading string anywhere in editor")
    check(editorSrc.contains("PlaceholderGuard.shouldStrip"),
        "watcher strips placeholder insert")
    check(editorSrc.contains("IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS"),
        "autofill excluded")
    check(editorSrc.contains("isSaveEnabled = false") &&
        editorSrc.contains("freezesText = false"),
        "view-state restore cannot insert text")
    check(editorSrc.contains("state.dirty = tracker.isDirty"),
        "dirty only vs baseline fingerprint")
    check(!editorSrc.contains("text = \"0%\""),
        "no canned 0% chip anywhere in editor")
    check(mainSrc.contains("captureKeyboardTarget") &&
        mainSrc.contains("restoreKeyboard(keyboardTarget)"),
        "dialog/menu keyboard capture+restore")
    check(mainSrc.contains("val keyboardTarget = act.captureKeyboardTarget()") &&
        mainSrc.split("= OverlayHost(this, pal.scrim").size == 3,
        "both dialog and menu hide keyboard on open")
    check(mainSrc.contains("restore = false"),
        "action choice does not restore keyboard")

    check(!homeSrc.contains("\"folder\""), "open file icon document not folder")

    check(mainSrc.contains("clipToPadding = true"),
        "scroll viewport clips between bars, text never behind buttons")
    check(mainSrc.contains("Title lives BETWEEN"),
        "title padded between top circles")
    check(!previewSrc.contains("topInset() + act.dp(Tokens.Size.findOffset)"),
        "MD preview no double top offset")

    check(surfaceSrc.contains("Path.FillType.EVEN_ODD") &&
        surfaceSrc.contains("name == \"settings\""),
        "gear even-odd center hole, winding elsewhere")

    // ---- reliability pass ----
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
    // finish RELEASES the slot so the queued save starts;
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
    // XLSX col cap: a cell at ZZ never lands under another column
    val xlsxWide = zipOf(
        "xl/workbook.xml" to """<workbook><sheets><sheet name="S" r:id="rId1"/></sheets></workbook>""",
        "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
        "xl/worksheets/sheet1.xml" to """<worksheet><sheetData><row><c r="ZZ1" t="inlineStr"><is><t>far</t></is></c></row></sheetData></worksheet>""")
    val wideSheet = Office.parseXlsx(xlsxWide).blocks
        .filterIsInstance<Office.Sheet>().first()
    check(wideSheet.rows.all { it.size <= OfficeCaps.MAX_COLS } &&
        wideSheet.truncated, "xlsx past col 64 left out and said so")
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

    // ---- grep guards (wiring) ----
    check(mainSrc.contains("onSaveInstanceState") &&
        mainSrc.contains("restoreState(restored)"), "instance state restore, no intent replay")
    check(mainSrc.contains("leaveGuard") && mainSrc.contains("guard { handleIntent"),
        "onNewIntent dirty guard")
    check(mainSrc.contains("io.shutdownNow()") &&
        mainSrc.contains("removeCallbacksAndMessages"), "onDestroy teardown")
    check(mainSrc.contains("onConfigurationChanged") &&
        mainSrc.contains("docState"), "config change rebuild preserves doc")
    check(mainSrc.contains("activeOverlayDismiss = null") &&
        mainSrc.contains("screenGeneration++"), "overlay orphan cleared on setScreen")
    check(mainSrc.contains("if (activeOverlayDismiss != null) return"),
        "overlay double-tap guard")
    check(mainSrc.contains("menuGeneration == screenGeneration") &&
        mainSrc.contains("dialogGeneration == screenGeneration"),
        "menu/dialog action screen guard")
    check(mainSrc.contains("openFallbacks = uris.drop(1)"),
        "SEND_MULTIPLE fallback queue")
    check(mainSrc.contains("clipUris(intent)"), "ClipData URIs handled")
    check(mainSrc.contains("nothingToOpen"), "empty SEND feedback")
    check(mainSrc.contains("releasePersistableUriPermission"),
        "grants released beyond recents")
    check(mainSrc.contains("ClipData.newUri"), "share ClipData grant")
    check(!mainSrc.contains("fun readAll("), "dead readAll removed")
    check(editorSrc.contains("tracker.markSaved(snapshot)"),
        "baseline = saved snapshot only")
    check(editorSrc.contains("SaveGate") && editorSrc.contains("stillSaving"),
        "concurrent save gate + queue")
    check(editorSrc.contains("WriteVerify.verifyWithRetries") &&
        editorSrc.contains("stream.write(data, off, n)"),
        "chunked write + verify")
    check(editorSrc.contains("StrictEncode.encode"), "strict encode off UI")
    check(editorSrc.contains("ExternalChange.changed"), "external modification check")
    check(editorSrc.contains("pending?.cancelled = true") &&
        editorSrc.indexOf("showDialog(Strings[\"discardTitle\"]") <
            editorSrc.lastIndexOf("pending?.cancelled = true"),
        "confirmLeave cancels stream only on confirm")
    check(editorSrc.contains("fun doSaveAs()") &&
        editorSrc.contains("streamBlocked()"), "SaveAs/Share blocked while streaming")
    check(editorSrc.contains("pending.onError"), "mid-stream error keeps editor")
    check(editorSrc.contains("appendBuffer") && editorSrc.contains("streamingAppend"),
        "streaming append coalesce + light path")
    check(editorSrc.contains("versionAtStart == docVersion"), "find stale version guard")
    check(editorSrc.contains("prepareSafeHtml") &&
        editorSrc.contains("destroySafeWebView(webPreview)"),
        "preview sanitize off UI + WebView destroy")
    check(editorSrc.contains("cachedMdBlocks"), "preview parse cached for zoom")
    check(editorSrc.contains("TINT_JSON_KEY"), "tint precompiled regex")
    check(editorSrc.contains("getLineForVertical"), "gutter visible-only")
    check(!editorSrc.contains("baselineText"), "no full-text baseline compare")
    check(!pdfSrc.contains("synchronized("),
        "pdf bitmaps owned by the UI thread, no locks")
    check(pdfSrc.contains("input.isAttachedToWindow"),
        "go-to-page keyboard guard")
    check(officeSrc.contains("searchDebounce"), "office search debounce")
    check(officeSrc.contains("renderGeneration++"),
        "office batch cancel on leave")
    check(!surfaceSrc.contains("SurfaceDrawable") && !surfaceSrc.contains("liquidTouch") &&
        !surfaceSrc.contains("blurView"), "dead surface/blur code removed")
    check(surfaceSrc.contains("ConcurrentHashMap"), "icons cache concurrent")
    check(manifest.contains("android.intent.action.EDIT"), "EDIT intent filter")
    check(manifest.contains("versionCode=\"2\"") &&
        manifest.contains("versionName=\"0.0.2\""), "v0.0.2 code2")
    check(stringResourceParity(), "HE/EN parity after new strings")
    check(Strings["version"].format("0.0.2").contains("0.0.2"), "version string 0.0.2")

    // ---- AnyRead rebrand + icon + percent-chip leak ----
    val wasHebrew = Strings.hebrew
    selectTestLanguage(false)
    eq(Strings["app"], "AnyRead", "app name EN AnyRead")
    eq(Strings["version"].format("0.0.2"), "Version 0.0.2", "version EN 0.0.2")
    selectTestLanguage(true)
    eq(Strings["app"], "AnyRead", "app name HE AnyRead (Latin brand)")
    eq(Strings["version"].format("0.0.2"), "גרסה 0.0.2", "version HE 0.0.2")
    selectTestLanguage(wasHebrew)
    check(manifest.contains("package=\"com.sudopydev.anyread\""),
        "package unchanged com.sudopydev.anyread")
    check(manifest.contains("android:label=\"@string/app_name\""),
        "launcher/chooser label from app_name")
    check(!manifest.contains("<uses-permission"), "zero permissions manifest")
    check(java.io.File("res/values/strings.xml").readText()
        .contains(">AnyRead<"), "app_name AnyRead")
    check(java.io.File("res/values-iw/strings.xml").readText()
        .contains(">AnyRead<"), "app_name HE AnyRead")
    val projectText = (allSources() +
        java.io.File("res").walkTopDown().filter { it.isFile && it.extension == "xml" } +
        java.io.File(".github").walkTopDown().filter { it.isFile } +
        java.io.File("docs").walkTopDown().filter { it.isFile } +
        listOf("AndroidManifest.xml", "build.sh", "test.sh", "README.md",
            "ARCHITECTURE.md", "CONTRIBUTING.md").map { java.io.File(it) })
        .joinToString("\n") { it.readText() }
    val oldNames = listOf("cle" + "arread", "gla" + "ssreader",
        "gla" + "ss-reader", "cle" + "ar read", "gla" + "ss reader",
        "gla" + "ss")
    check(oldNames.none { projectText.lowercase().contains(it) },
        "no old-name remnant in the project")
    check(!projectText.contains('\u2014'), "no em dash in the project's text")
    check(java.io.File("build.sh").readText().contains("APP_NAME=\"AnyRead\"") &&
        java.io.File("build.sh").readText().contains("VERSION_NAME=\"0.0.2\""),
        "build.sh AnyRead 0.0.2")
    check(moduleSource("Home")
        .contains("Strings[\"app\"]"), "home/settings title from app string")
    // Icon: adaptive fg/bg/monochrome + legacy mipmaps all densities
    val iconForeground = java.io.File("res/drawable/ic_launcher_foreground.xml").readText()
    val iconBackground = java.io.File("res/drawable/ic_launcher_background.xml").readText()
    check(iconBackground.contains("#1E1E1E") && iconBackground.contains("#2C2C2E"),
        "icon bg sampled #1E1E1E/#2C2C2E")
    check(iconForeground.contains("#FFFFFF") && iconForeground.contains("#98989C") &&
        iconForeground.contains("#4B4B4D"), "icon fg white/grey accents")
    check(java.io.File("res/mipmap-anydpi-v33/ic_launcher.xml").readText()
        .contains("<monochrome"), "adaptive monochrome v33")
    check(java.io.File("res/mipmap-anydpi-v26/ic_launcher.xml").readText()
        .contains("ic_launcher_foreground"), "adaptive foreground v26")
    // Legacy PNG mipmaps are local-only assets (not in the
    // repo; minSdk 26 uses the adaptive icon above). Verify them when present
    // so a fresh clone still passes.
    for (d in listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")) {
        val legacy = java.io.File("res/mipmap-$d/ic_launcher.png")
        if (legacy.exists()) check(legacy.length() > 0, "legacy mipmap $d")
        val legacyRound = java.io.File("res/mipmap-$d/ic_launcher_round.png")
        if (legacyRound.exists()) check(legacyRound.length() > 0,
            "legacy round mipmap $d")
    }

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
    check(editorSrc.contains("if (pending != null) container.addView(loadingNote"),
        "percent chip not in hierarchy for new file")
    check(editorSrc.contains("pending.percent()") &&
        !editorSrc.contains("text = \"0%\""),
        "chip starts at real stream percent, never canned 0%")
    check(mainSrc.contains("isSaveEnabled = false; freezesText = false") &&
        mainSrc.contains("IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS"),
        "all tv() labels autofill/save hardened")
    check(editorSrc.contains("leakedNow") &&
        editorSrc.contains("putBoolean(\"brandNew\", isBrandNew)"),
        "snapshot never poisons restore with leaked chrome")
    check(mainSrc.contains("leakedRestore") &&
        mainSrc.contains("restoredBrandNew = brandNew"),
        "restore of leaked chip opens empty/clean")

    // ---- encoding (Settings only) ----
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
    val hebrewText = "שלום AnyRead 123"
    val wantBomById = mapOf(
        "UTF-8-BOM" to listOf(0xEF, 0xBB, 0xBF),
        "UTF-16LE" to listOf(0xFF, 0xFE),
        "UTF-16BE" to listOf(0xFE, 0xFF),
        "UTF-32LE" to listOf(0xFF, 0xFE, 0, 0),
        "UTF-32BE" to listOf(0, 0, 0xFE, 0xFF))
    for (id in EncodingChoice.ids) {
        val sample = if (id == "windows-1252") "Café AnyRead 123" else hebrewText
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
    check(homeSrc.contains("fun MainActivity.showEncoding()"),
        "encoding settings subpage")
    check(homeSrc.contains("navRow(Strings[\"encoding\"]"),
        "encoding row in settings")
    check(homeSrc.contains("EncodingChoice.charsetName(encodingMode)"),
        "new file uses settings encoding")
    check(!editorSrc.contains("Strings[\"encoding\"]"),
        "no encoding selector in editor three-dots")
    check(editorSrc.contains("pendingConversionChoice") &&
        editorSrc.contains("conversionChoice != null) tracker.forceDirty"),
        "current-doc conversion marks dirty")
    check(mainSrc.contains("pendingConversionUri = doc"),
        "settings change queues current-doc conversion")
    check(mainSrc.contains("prefs.getString(\"encoding\""),
        "encoding choice persisted")
    check(stringResourceParity(), "HE/EN parity after encoding strings")


    // ---- save verify by content, stale provider SIZE ----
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
    check(editorSrc.contains("verifyWithRetries") &&
        editorSrc.contains("compareStream") &&
        editorSrc.contains("openInputStream(target)"),
        "editor save verifies content read-back with retries")
    check(!editorSrc.contains("Size mismatch after save"),
        "old size-only failure path gone")

    // --- crash report: minimal, no personal data ---
    val secretError = IllegalStateException(
        "failed content://com.example/secret-file.pdf for user@example.com")
    val info = CrashReport.fromThrowable("0.0.1", "Android 15 (API 35)",
        "Google Pixel 9", "pdf", "open pdf", secretError)
    val report = CrashReport.format(info)
    check(report.contains("App version: 0.0.1"), "report app version")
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
    eq(parsed.appVersion, "0.0.1", "parse app version")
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
    check(mainSrc.contains("setDefaultUncaughtExceptionHandler") &&
        mainSrc.contains("crashPending") &&
        mainSrc.contains("showCrashReport"),
        "global crash guard wired, no auto-reopen")
    check(pdfSrc.contains("val count: Int = pdf.count") &&
        pdfSrc.contains("drawNote"),
        "pdf page count once at open + failed page says so")

    // ---- PDF viewer logic (screenshot: wide strip, 5/1) ----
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
    // Zoom bounds + double tap
    eq(PdfLogic.clampUserScale(0.5f), 1f, "pdf zoom min")
    eq(PdfLogic.clampUserScale(99f), PdfLogic.MAX_USER_SCALE, "pdf zoom max")
    eq(PdfLogic.doubleTapTarget(1f), PdfLogic.DOUBLE_TAP_SCALE, "double tap in")
    eq(PdfLogic.doubleTapTarget(2.5f), 1f, "double tap out")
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
    check(!PdfRenderPlan.needsTile(1080, 1080f) && PdfRenderPlan.needsTile(1080, 2160f),
        "tile only when zoomed")
    // Wiring greps
    check(!pdfSrc.contains("var invert = pal.dark"),
        "pdf invert not dark default")
    check(pdfSrc.contains("PdfLogic.indicator") &&
        pdfSrc.contains("LAYOUT_DIRECTION_LTR"),
        "pdf indicator isolated LTR")
    check(pdfSrc.contains("onSizeChanged") &&
        pdfSrc.contains("scrollFor(at.anchor"),
        "pdf holds its place on size change")
    check(pdfSrc.contains("RENDER_MODE_FOR_DISPLAY") &&
        pdfSrc.contains("tileRegion"),
        "pdf sharp tile render")
    check(pdfSrc.contains("loadingPill") && pdfSrc.contains("widePageHint"),
        "pdf loading + wide hint")
    check(mainSrc.contains("Alpha safeguard"),
        "top bar alpha safeguard wired")


    // ---- crash guard discoverable (user: don't see it) ----
    eq(CrashReport.reportCount(""), 0, "crash count empty")
    eq(CrashReport.reportCount("  "), 0, "crash count blank")
    eq(CrashReport.reportCount(report), 1, "crash count one")
    eq(CrashReport.reportCount(
        CrashReport.appendToLog(report, report)), 2, "crash count two")
    eq(CrashReport.reportCount(log),
        log.split("\n\n---\n\n").count { it.isNotBlank() },
        "crash count bounded log")
    check(stringResourceParity(), "HE/EN parity crash strings")
    val hebrewBeforeCrash = Strings.hebrew
    selectTestLanguage(false)
    eq(Strings["noCrashes"], "No crashes recorded", "status EN exact")
    eq(Strings["crashGuardOn"], "Crash guard is on", "guard on EN")
    check(Strings["crashCountMany"].format(3) == "3 crashes recorded",
        "count status EN")
    selectTestLanguage(true)
    check(Strings["crashGuardOn"].isNotBlank() &&
        Strings["noCrashes"].isNotBlank() &&
        Strings["crashContains"].isNotBlank(), "crash strings HE present")
    check(Strings["crashCountMany"].format(3).contains("3"),
        "count status HE")
    selectTestLanguage(hebrewBeforeCrash)
    check(homeSrc.contains("fun crashRow()") &&
        homeSrc.contains("\"shield\"") &&
        homeSrc.contains("reportCount(crashLog())"),
        "settings crash row shield+status always")
    check(homeSrc.indexOf("crashRow()") <
        homeSrc.indexOf("sectionLabel(Strings[\"editor\"])"),
        "crash row near top, above editor section")
    check(homeSrc.contains("backToSettings = true"),
        "crash page back returns to settings")
    check(mainSrc.contains("crashGuardOn") &&
        mainSrc.contains("crashEmptyBody") &&
        mainSrc.contains("crashContains") &&
        mainSrc.contains("crashNever"),
        "crash empty state explains guard+contents")
    check(mainSrc.contains("githubIssue") &&
        mainSrc.contains("copyReport(report)") &&
        mainSrc.contains("shareReport(report)") &&
        mainSrc.contains("clearReports"),
        "real crash actions wired (no example report)")
    check(surfaceSrc.contains("\"shield\" to \"M12 1L3 5v6"),
        "shield icon material path")


    // ---- unclean shutdown + PDF native serialization ----
    val crumb = CrashReport.Breadcrumb("0.0.1", "pdf", "pdf render",
        "page 1 of 5 pt 1190x842 bmp 1600x1132")
    val crumbText = CrashReport.formatBreadcrumb(crumb)
    eq(CrashReport.parseBreadcrumb(crumbText), crumb,
        "breadcrumb round-trip")
    eq(CrashReport.parseBreadcrumb(""), null, "breadcrumb empty null")
    eq(CrashReport.parseBreadcrumb("garbage"), null,
        "breadcrumb garbage null")
    check(CrashReport.shouldReportUnclean(crumb, false, "0.0.1"),
        "unclean dirty marker reports")
    check(!CrashReport.shouldReportUnclean(crumb, true, "0.0.1"),
        "unclean suppressed when java report pending")
    check(!CrashReport.shouldReportUnclean(crumb, false, "0.0.2"),
        "unclean suppressed after upgrade")
    check(!CrashReport.shouldReportUnclean(
        crumb.copy(screen = "crash"), false, "0.0.1"),
        "unclean no loop on crash screen")
    check(!CrashReport.shouldReportUnclean(null, false, "0.0.1"),
        "unclean clean exit no report")
    val hostileCrumb = CrashReport.Breadcrumb("0.0.1", "pdf",
        "pdf render", "page 1 of 5 content://x/secret.pdf")
    val uncleanReport = CrashReport.uncleanReport("0.0.1",
        "Android 15 (API 35)", "Google Pixel 9", hostileCrumb)
    check(uncleanReport.contains("Closed unexpectedly"),
        "unclean report title")
    check(uncleanReport.contains("Device: Google Pixel 9") &&
        uncleanReport.contains("Screen: pdf") &&
        uncleanReport.contains("Action: pdf render"),
        "unclean report model/screen/action")
    check(!uncleanReport.contains("content://") &&
        !uncleanReport.contains("secret"),
        "unclean breadcrumb sanitized, no URI/name")
    check(CrashReport.issueUrl(CrashReport.parse(uncleanReport))
        .contains("template=crash_report.yml"), "unclean issue url")
    check(PdfRenderPolicy.MAX_PIXELS <= 3_000_000L &&
        PdfLogic.TILE_MAX_PIXELS <= 3_000_000L &&
        LoadPolicy.PDF_CACHE_BYTES <= 24 * 1024 * 1024,
        "pdf memory caps tightened")
    check(mainSrc.contains("newSingleThreadExecutor") &&
        mainSrc.contains("running.marker") &&
        mainSrc.contains("fd.sync()"),
        "pdf single thread + sync marker")
    check(mainSrc.contains("override fun onStop()") &&
        mainSrc.contains("clearRunningMarker()") &&
        mainSrc.contains("shouldReportUnclean"),
        "marker cleared clean background, checked launch")
    check(mainSrc.contains("closedTitle") &&
        mainSrc.contains("recordUnclean"),
        "closed unexpectedly screen wired")
    check(!pdfSrc.contains("io.execute"),
        "pdf no shared-pool renderer access")
    check(queueSrc.contains("if (closed || running) return") &&
        queueSrc.split("worker.execute").size - 1 == 2,
        "pdf one native call at a time")
    check(queueSrc.contains("fits(it)"), "pdf look-ahead only within the memory cap")
    check(queueSrc.contains("crumb(action, detail)\n                val result") &&
        pdfSrc.contains("breadcrumb(\"pdf\", \"open pdf\""),
        "breadcrumbs before native pdf ops")
    check(stringResourceParity(), "HE/EN parity closed strings")

    // ---- 4 source-review bugs (b19656c) ----
    // 1) Queued save must start after finish; failure drops queue
    //    and releases gate; hung save times out, stale token dead.
    val saveGate = SaveGate()
    eq(saveGate.request(0), SaveGate.Decision.START, "save1 starts")
    val saveToken = saveGate.token()
    eq(saveGate.request(10), SaveGate.Decision.QUEUED, "save2 queues")
    check(saveGate.finish(), "finish reports queued")
    eq(saveGate.request(20), SaveGate.Decision.START,
        "queued save actually starts (was: re-queued forever)")
    check(!saveGate.isCurrent(saveToken), "old token not current")
    // failure path: queue dropped by caller, gate released by finish
    eq(saveGate.request(30), SaveGate.Decision.QUEUED, "save3 queues")
    check(saveGate.finish(), "failed save finish reports queued")
    eq(saveGate.request(40), SaveGate.Decision.START,
        "retry after failure proceeds")
    check(!saveGate.finish(), "gate frees after retry")
    // timeout: hung write abandoned, later save proceeds
    eq(saveGate.request(0), SaveGate.Decision.START, "hung save starts")
    val hungToken = saveGate.token()
    eq(saveGate.request(1000), SaveGate.Decision.QUEUED,
        "save queues behind hung write")
    check(saveGate.abandonStale(SaveGate.TIMEOUT_MS + 1),
        "hung save abandoned at timeout")
    check(!saveGate.busy && !saveGate.hasQueued,
        "timeout clears gate+queue")
    check(!saveGate.isCurrent(hungToken),
        "stale completion ignored")
    eq(saveGate.request(SaveGate.TIMEOUT_MS + 2),
        SaveGate.Decision.START, "later save after timeout starts")
    saveGate.finish()
    // request-time abandon: pressing save again after timeout starts
    val gate1101b = SaveGate()
    gate1101b.request(0)
    eq(gate1101b.request(SaveGate.TIMEOUT_MS + 5),
        SaveGate.Decision.START, "save press after timeout starts")
    gate1101b.finish()

    // 2) Reordering text is dirty (order-sensitive fingerprint +
    //    exact baseline compare for the leave warning).
    check(Fingerprint.of("ab") != Fingerprint.of("ba"),
        "fingerprint order matters")
    check(Fingerprint.of("one\ntwo\n") != Fingerprint.of("two\none\n"),
        "fingerprint line reorder matters")
    val reorder = DirtyTracker(); reorder.reset("ab\ncd")
    reorder.setCurrent("cd\nab")
    check(reorder.isDirty, "reorder dirty")
    check(reorder.isDirtyExact("cd\nab"), "reorder exact dirty")
    check(!reorder.isDirtyExact("ab\ncd"), "baseline exact clean")
    reorder.setCurrent("ab\ncd")
    check(!reorder.isDirty, "undo back to baseline clean")
    // cut/paste reorder through watcher-style edits
    val cutPaste = DirtyTracker(); cutPaste.reset("one\ntwo\n")
    cutPaste.edit("one\n", "", before = "", after = "tw",
        window = "two\n", windowStart = 0)
    check(cutPaste.isDirty, "cut dirty")
    cutPaste.edit("", "one\n", before = "o\n", after = "",
        window = "two\none\n", windowStart = 0)
    check(cutPaste.isDirty, "paste-reorder still dirty")
    check(cutPaste.isDirtyExact("two\none\n"),
        "paste-reorder exact dirty (leave warning fires)")
    // in-place permuted replacement, then back
    val permute = DirtyTracker(); permute.reset("abcd")
    permute.edit("bc", "cb", before = "a", after = "d",
        window = "acbd", windowStart = 0)
    check(permute.isDirty, "permuted region dirty")
    permute.edit("cb", "bc", before = "a", after = "d",
        window = "abcd", windowStart = 0)
    check(!permute.isDirty, "permute back clean")
    // streamed baseline + reorder of shown prefix stays dirty
    val streamReorder = DirtyTracker(); streamReorder.reset("part1")
    streamReorder.addSegment("part2")
    streamReorder.addBaselineSegment("part2")
    check(!streamReorder.isDirty, "streamed chunk clean")
    check(streamReorder.isDirtyExact("part2part1"),
        "streamed reorder exact dirty")

    // 3) Draft/shared transport always UTF-8; file encoding only
    //    at write time.
    val draftText = "שלום hello 😀"
    eq(DraftTransport.decode(DraftTransport.encode(draftText)), draftText,
        "draft transport roundtrip hebrew+emoji")
    eq(DraftTransport.decodeCharsetFor(null), "UTF-8",
        "legacy draft decodes UTF-8")
    eq(DraftTransport.decodeCharsetFor("windows-1255"), "UTF-8",
        "draft never decoded as file encoding")
    eq(DraftTransport.decodeCharsetFor("UTF-16LE"), "UTF-8",
        "draft never decoded as UTF-16")
    // ...and saving that text in the chosen encoding still works
    eq(String(StrictEncode.encode("שלום", "windows-1255", false),
        java.nio.charset.Charset.forName("windows-1255")), "שלום",
        "save encoding applies at write")
    eq(String(StrictEncode.encode(draftText, "UTF-16LE", true),
        java.nio.charset.Charset.forName("UTF-16LE"))
        .removePrefix("\uFEFF"), draftText,
        "UTF-16 save roundtrip")

    // 4) Save/undo/share/state blocked until final chunk FLUSHED;
    //    incomplete stream: copy only, never overwrite, no snapshot.
    check(StreamPolicy.blocked(true, false, false),
        "streaming blocks save/undo")
    check(!StreamPolicy.canSave(true, false, false, false),
        "no save-over while streaming")
    check(!StreamPolicy.canSave(true, false, false, true),
        "no save-copy of prefix while streaming")
    check(StreamPolicy.canSave(true, true, false, false),
        "save after final flush")
    check(!StreamPolicy.canSave(true, false, true, false),
        "incomplete: no overwrite with prefix")
    check(StreamPolicy.canSave(true, false, true, true),
        "incomplete: save copy allowed")
    check(!StreamPolicy.canUndoRedo(true, false, false),
        "no undo while streaming (tail drop)")
    check(StreamPolicy.canUndoRedo(true, true, false),
        "undo after final flush")
    check(!StreamPolicy.canSnapshotText(true, false, false),
        "no draft snapshot of prefix")
    check(!StreamPolicy.canSnapshotText(true, false, true),
        "no draft snapshot of incomplete prefix")
    check(StreamPolicy.canSnapshotText(true, true, false),
        "draft snapshot after flush")
    check(StreamPolicy.canSave(false, false, false, false),
        "non-streamed save unaffected")

    // Wiring: guards live in the real paths, not just policy objects
    check(editorSrc.contains("StreamPolicy.canSave") &&
        editorSrc.contains("streamFlushedComplete = true"),
        "saveTo itself stream-guarded, flush flag set on final")
    check(editorSrc.contains("fun doUndo() { if (!streamBlocked()) history.undo() }") &&
        editorSrc.contains("fun doRedo() { if (!streamBlocked()) history.redo() }") &&
        editorSrc.split("streamBlocked()) return").size - 1 >= 3,
        "undo/redo/save/share stream-blocked")
    check(editorSrc.contains("state.undoStack.clear()") &&
        editorSrc.contains("never snapshot a streamed prefix") ||
        editorSrc.contains("Never snapshot a streamed prefix"),
        "prefix snapshots cleared at stream end")
    check(editorSrc.contains("tracker.edit(removedSegment, inserted") &&
        editorSrc.contains("isDirtyExact(edit.text)"),
        "watcher order edits + exact leave dirty")
    check(editorSrc.contains("abandonStale()") &&
        editorSrc.contains("isCurrent(token)"),
        "save watchdog + stale completion guard")
    check(editorSrc.contains("bytesCharset") &&
        editorSrc.contains("putString(\"textEncoding\""),
        "editor transport charset + draft tag")
    check(mainSrc.contains("DraftTransport.encode(text)") &&
        mainSrc.contains("decodeCharsetFor") &&
        mainSrc.contains("bytesCharset = DraftTransport.TEXT_ENCODING"),
        "restore+shared text UTF-8 transport")
    check(mainSrc.contains("if (eof) null else pending"),
        "EOF first part passes no pending")


    // ---- no example report; timed-out write race;
    //      >4M reorder; Settings Support section ----
    // Example/sample crash report completely gone (user).
    check(!crashSrc.contains("sampleReport") &&
        !stringsSrc.contains("copy_preview_sample") &&
        !stringsSrc.contains("copy_copy_sample") &&
        !mainSrc.contains("sampleActions"),
        "example crash report removed everywhere")
    check(mainSrc.contains("crashGuardOn") &&
        mainSrc.contains("crashContains") &&
        mainSrc.contains("crashNever"),
        "crash empty state guard+status+contains kept")

    // Timed-out write race: slow old write abandoned at the gate,
    // fast newer save must land LAST. Simulated provider: a shared
    // "file" string; old write blocks inside the writer lock.
    val raceGate = SaveGate()
    eq(raceGate.request(0), SaveGate.Decision.START, "old save starts")
    val oldToken = raceGate.token()
    val savedText = java.util.concurrent.atomic.AtomicReference("original")
    val writeOrder = java.util.Collections.synchronizedList(mutableListOf<String>())
    val oldInside = java.util.concurrent.CountDownLatch(1)
    val releaseOld = java.util.concurrent.CountDownLatch(1)
    val oldThread = Thread {
        WriteSerializer.run("content://doc/1",
            { raceGate.isCurrent(oldToken) }) {
            oldInside.countDown()
            releaseOld.await() // hung provider write
            savedText.set("OLD"); writeOrder.add("old")
        }
    }
    oldThread.start(); oldInside.await()
    // Watchdog abandons old at the gate; UI/gate unblock...
    check(raceGate.abandonStale(SaveGate.TIMEOUT_MS + 1),
        "watchdog abandons hung save at gate")
    eq(raceGate.request(SaveGate.TIMEOUT_MS + 2),
        SaveGate.Decision.START, "newer save starts after abandon")
    val newToken = raceGate.token()
    val newThread = Thread {
        WriteSerializer.run("content://doc/1",
            { raceGate.isCurrent(newToken) }) {
            savedText.set("NEW"); writeOrder.add("new")
        }
    }
    newThread.start()
    Thread.sleep(150) // newer write must be queued behind old IO
    eq(savedText.get(), "original",
        "newer write waits for actual old completion")
    check(writeOrder.isEmpty(), "nothing landed while old hung")
    releaseOld.countDown() // old finally finishes, lands first...
    oldThread.join(5000); newThread.join(5000)
    eq(writeOrder.toList(), listOf("old", "new"),
        "writes serialized old then new")
    eq(savedText.get(), "NEW",
        "newer save wins, stale write never overwrites")
    check(!raceGate.isCurrent(oldToken) && raceGate.isCurrent(newToken),
        "stale completion still ignored at gate")
    raceGate.finish()
    // Superseded before write start: skipped entirely.
    var skippedRan = false
    val skipped = WriteSerializer.run("content://doc/1", { false }) {
        skippedRan = true; "ran"
    }
    check(skipped == null && !skippedRan,
        "generation checked at write start, stale skipped")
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
        "copy", "save-a-copy escapes hung URI")
    releaseOther.countDown(); hungThread.join(5000)
    check(editorSrc.contains("WriteSerializer.run(target.toString()") &&
        editorSrc.contains("{ saveGate.isCurrent(token) }"),
        "editor writes serialized per URI, generation at start")

    // Reorder >4M chars: adjacency-preserving block swap. Sum/xor/
    // pair/triple are IDENTICAL; only the position-weighted rolling
    // hash differs, and the exact baseline is over the 4M cap, so
    // the fingerprint alone must (and does) detect it.
    val blockA = "a".repeat(2_100_000)
    val blockB = "b".repeat(2_100_000)
    val bigText = "xy" + blockA + "xy" + blockB + "xy"
    val bigSwapped = "xy" + blockB + "xy" + blockA + "xy"
    check(bigText.length > DirtyTracker.MAX_EXACT_BASELINE_CHARS,
        "reorder fixture over 4M cap")
    val fpBig = Fingerprint.of(bigText)
    val fpSwap = Fingerprint.of(bigSwapped)
    check(fpBig.length == fpSwap.length && fpBig.sum == fpSwap.sum &&
        fpBig.xor == fpSwap.xor && fpBig.pair == fpSwap.pair &&
        fpBig.triple == fpSwap.triple,
        "adjacency-preserving swap invisible to old mixes")
    check(fpBig.rolling != fpSwap.rolling,
        "rolling hash sees >4M reorder")
    val bigTracker = DirtyTracker(); bigTracker.reset(bigText)
    check(!bigTracker.isDirty, "big baseline clean")
    bigTracker.setCurrent(bigSwapped)
    check(bigTracker.isDirty, ">4M reorder dirty by fingerprint")
    check(bigTracker.isDirtyExact(bigSwapped),
        ">4M reorder leave warning fires (no exact cap gate)")
    bigTracker.setCurrent(bigText)
    check(!bigTracker.isDirty, "big undo back clean")
    // Watcher-style incremental edits on the >4M text: replace block
    // A with B, then block B with A (chunk windows like the watcher).
    val incremental = DirtyTracker(); incremental.reset(bigText)
    val rangeA = incremental.chunkRangeFor(2, blockA.length)
    val winA = bigSwapped.substring(rangeA.first,
        rangeA.second) // same length swap: window aligns
    incremental.edit(blockA, blockB, before = "y", after = "x",
        window = winA, windowStart = rangeA.first)
    check(incremental.isDirty, "incremental big edit dirty")
    val posB = 2 + blockA.length + 2
    val rangeB = incremental.chunkRangeFor(posB, blockB.length)
    val winB = bigSwapped.substring(rangeB.first, rangeB.second)
    incremental.edit(blockB, blockA, before = "y", after = "x",
        window = winB, windowStart = rangeB.first)
    check(incremental.isDirty, "incremental >4M reorder still dirty")
    check(incremental.isDirtyExact(bigSwapped),
        "incremental >4M reorder exact-path dirty")
    // Incremental rolling equals full recompute after small edits.
    val smallTracker = DirtyTracker(); smallTracker.reset("hello world, hello AnyRead")
    val rangeS = smallTracker.chunkRangeFor(6, 5)
    smallTracker.edit("world", "there", before = "o ", after = ", ",
        window = "hello there, hello AnyRead".substring(
            rangeS.first, rangeS.second), windowStart = rangeS.first)
    check(smallTracker.isDirty, "small watcher edit dirty")
    smallTracker.setCurrent("hello world, hello AnyRead")
    check(!smallTracker.isDirty, "small revert clean")
    check(editorSrc.contains("tracker.chunkRangeFor(a, b)") &&
        editorSrc.contains("window = window, windowStart = editWinStart"),
        "watcher supplies chunk window to tracker")

    // Settings Support section + footer (reference adapted).
    check(homeSrc.contains("sectionLabel(Strings[\"support\"])") &&
        homeSrc.contains("supportRow(Strings[\"whatsNew\"], external = true)") &&
        homeSrc.contains("supportRow(Strings[\"helpCenter\"], external = true)") &&
        homeSrc.contains("supportRow(Strings[\"sendFeedback\"], external = false)") &&
        homeSrc.contains("supportRow(Strings[\"legal\"], external = false)"),
        "support card rows arrows/chevrons")
    check(homeSrc.contains("SupportLinks.ISSUE_CHOOSER") &&
        homeSrc.contains("showWhatsNew()") &&
        homeSrc.contains("showHelpCenter()") &&
        homeSrc.contains("showLegal()"),
        "support destinations wired")
    check(homeSrc.contains("getIdentifier(\"ic_launcher\"") &&
        homeSrc.contains("appVersionName() + \" (\" + appVersionCode()"),
        "footer icon + version (code)")
    eq(SupportLinks.REPO, "https://github.com/sudo-py-dev/anyread",
        "support repo link")
    eq(SupportLinks.ISSUE_CHOOSER,
        "https://github.com/sudo-py-dev/anyread/issues/new/choose",
        "feedback issue chooser link")
    check(stringResourceParity(), "HE/EN parity support strings")
    val hebrewBeforeSupport = Strings.hebrew
    selectTestLanguage(false)
    eq(Strings["whatsNew"], "What's new", "whatsNew EN")
    eq(Strings["support"], "Support", "support EN")
    check(Strings["changelogBody"].contains("0.0.2") &&
        Strings["legalBody"].contains("MIT") &&
        Strings["helpBody"].contains("Crash reports"),
        "support page bodies EN")
    selectTestLanguage(true)
    check(Strings["whatsNew"].isNotBlank() &&
        Strings["helpCenter"].isNotBlank() &&
        Strings["sendFeedback"].isNotBlank() &&
        Strings["legal"].isNotBlank() &&
        Strings["changelogBody"].contains("0.0.2"),
        "support strings HE present")
    selectTestLanguage(hebrewBeforeSupport)
    check(surfaceSrc.contains("\"external\" to \"M9 5v2h6.59") &&
        surfaceSrc.contains("\"external\")) scaleX = -1f"),
        "external arrow icon + RTL mirror")

    auditOfficeTests()
    auditTextTests()
    auditSecurityTests()
    auditUiRuleTests()
    auditOfficeViewerTests()
    auditEditorTests()
    pdfTests()
    sheetTests()

    println("checks=$checks failures=$failures")

    if (failures > 0) kotlin.system.exitProcess(1)
    println("ALL TESTS PASS")
}
