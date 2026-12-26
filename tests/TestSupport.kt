package com.sudopydev.anyread

/** Every Kotlin source of the app by file name, in whichever folder it lives. */
private val SOURCES: Map<String, java.io.File> =
    java.io.File("src").walkTopDown().filter { it.extension == "kt" }.toList()
        .also { files ->
            val twice = files.groupBy { it.name }.filterValues { it.size > 1 }.keys
            check(twice.isEmpty()) { "source files that exist twice: $twice" }
        }
        .associateBy { it.nameWithoutExtension }

fun allSources(): Collection<java.io.File> = SOURCES.values

private val SPLIT_SOURCES = mapOf(
    "Home" to listOf("Home", "HomeChrome", "RecentFileRow", "RecentAccess"),
    "Detect" to listOf("Detect", "FileMagic", "FileMime", "CharsetSniff"),
    "Markdown" to listOf("Markdown", "MarkdownInline"),
    "HtmlSafe" to listOf("HtmlSafe", "HtmlElements"),
    "PdfPagesView" to listOf("PdfPagesView", "PdfPageInput", "PdfPageMotion", "PdfPagePainter", "PdfPageRequests"),
    "SheetView" to listOf("SheetView", "SheetGeometry", "SheetMotion", "SheetInput", "SheetPainter", "SheetText"),
    "SheetFormat" to listOf("SheetFormat", "SheetFormatPattern"),
    "GroupedList" to listOf("GroupedList", "ChoiceCard"),
    "EditorArea" to listOf("EditorArea", "EditorAreaLayout"),
    "Preview" to listOf("Preview", "MarkdownPreviewText", "MarkdownPreviewFind", "WebPreview"),
    "Editor" to listOf("Editor", "EditorCommands", "EditorEntry", "EditorSnapshot"),
    "EditorSave" to listOf("EditorSave", "EditorFileWriter"),
    "EditorPreview" to listOf("EditorPreview", "PreviewPosition", "PreviewWork"),
    "DirtyTracker" to listOf("DirtyTracker", "FingerprintChunks"),
    "Components" to listOf("Components", "ViewButtons", "SearchControls", "ScreenChrome"),
    "Overlays" to listOf("OverlayHost", "Menus", "Dialogs"),
    "FileOpener" to listOf("OpenFileMetadata", "ReadFileContent", "FileOpener"),
    "Surface" to listOf("Surface", "Icons", "IconView"),
    "Tokens" to listOf("Tokens", "Palette"),
    "Crash" to listOf("Crash", "SupportLinks"),
)

fun source(name: String): String =
    SPLIT_SOURCES.getOrElse(name) { listOf(name) }.joinToString("\n") { SOURCES.getValue(it).readText() }

/** A module's source, all of its files together, so a source check keeps
 *  guarding its rule wherever inside the module the code lives. */
private val MODULES = mapOf(
    "MainActivity" to listOf("MainActivity", "ActivityAppearance", "ActivityChoices", "ActivityLifecycle", "ActivityLaunch", "PickerResult", "Accessibility", "Components", "CrashGuard",
        "CrashScreen", "FileOpener", "Intents", "Keyboard", "Navigation",
        "Overlays", "Recents", "ScreenState", "WindowInsets"),
    "Home" to listOf("Home", "GroupedList", "Settings", "SettingsPickers", "SupportPages",
        "OptionGlyphs"),
    "Editor" to listOf("EditorDocument", "EditorArea", "EditorHistory", "EditorStream",
        "EditorFind", "EditorSave", "EditorPreview", "EditorTint", "Editor"),
    "OfficeView" to listOf("OfficeView", "OfficeScreen", "DocBody", "OfficePieceRenderer", "SheetBody",
        "OfficeTables", "OfficeLogic", "SheetView", "SheetLayout"),
    "PdfView" to listOf("PdfView", "PdfControls", "PdfOpen", "PdfPages", "PdfEngine", "PdfFindBar", "PdfFind", "PdfPagesView",
        "PdfRenderQueue", "ScrollThumb", "PdfLayout", "PdfLogic"))

fun moduleSource(module: String): String =
    MODULES.getValue(module).joinToString("\n") { source(it) }
