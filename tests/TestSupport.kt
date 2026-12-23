package com.sudopydev.glassreader

private const val SRC = "src/com/sudopydev/glassreader"

/** A module's source, all of its files together, so a source check keeps
 *  guarding its rule wherever inside the module the code lives. */
private val MODULES = mapOf(
    "MainActivity" to listOf("MainActivity", "Accessibility", "Components", "CrashGuard",
        "CrashScreen", "FileOpener", "Intents", "Keyboard", "Navigation",
        "Overlays", "Recents", "ScreenState", "WindowInsets"),
    "Home" to listOf("Home", "GroupedList", "Settings", "SettingsPickers", "SupportPages",
        "OptionGlyphs"),
    "Editor" to listOf("EditorDocument", "EditorArea", "EditorHistory", "EditorStream",
        "EditorFind", "EditorSave", "EditorPreview", "EditorTint", "Editor"),
    "OfficeView" to listOf("OfficeView", "OfficeTables", "OfficeLogic", "SheetView", "SheetLayout"),
    "PdfView" to listOf("PdfView", "PdfOpen", "PdfPages", "PdfEngine", "PdfFindBar", "PdfFind", "PdfPagesView",
        "PdfRenderQueue", "ScrollThumb", "PdfLayout", "PdfLogic"))

fun moduleSource(module: String): String =
    MODULES.getValue(module).joinToString("\n") {
        java.io.File("$SRC/$it.kt").readText()
    }
