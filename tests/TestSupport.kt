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

fun source(name: String): String = SOURCES.getValue(name).readText()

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
    MODULES.getValue(module).joinToString("\n") { source(it) }
