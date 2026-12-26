# Architecture

AnyRead is a single-module, framework-only Kotlin Android app: no
AndroidX, no third-party dependencies, no Gradle. The build is a shell
script driving `aapt2` → `kotlinc` → `d8` → `zipalign` → `apksigner`
directly. Min SDK 26, target SDK 35, package `com.sudopydev.anyread`.

The codebase is one package of small files, each with one job, sorted into
a folder per area. The folders only organize files: every file declares
`package com.sudopydev.anyread`, so moving one needs no import changes. A
screen that outgrows a function becomes a class with its parts in
neighbouring files (see the editor). Pure logic (detection, parsing,
sanitizing, save policy) is kept free of Android APIs where practical so it
runs under plain JVM tests.

## Source map

All sources live in `src/com/sudopydev/anyread/`, one folder per area:

### `app/`: The activity, navigation, and opening files

| File | Role |
|---|---|
| `MainActivity.kt` | The single activity: lifecycle, settings state, executors, rebuild on configuration change, activity results. |
| `Navigation.kt`, `ScreenState.kt`, `Recents.kt` | Swapping screens, saving and restoring them, the recents list. |
| `Intents.kt`, `FileOpener.kt`, `OpenFileMetadata.kt`, `ReadFileContent.kt` | Incoming and outgoing intents, and the detect-then-open pipeline. |

### `home/`: Home, settings, support pages

| File | Role |
|---|---|
| `Home.kt`, `HomeChrome.kt`, `HomeSelection.kt`, `RecentFileRow.kt`, `RecentAccess.kt` | Home screen: recents, search, open/new; picking several recents to remove. |
| `Settings.kt`, `SettingsPickers.kt`, `SupportPages.kt` | Settings, its choice pages, and the in-app support pages. |

### `editor/`: Text editor, Markdown and HTML preview

| File | Role |
|---|---|
| `Editor.kt`, `EditorCommands.kt`, `EditorSnapshot.kt` | Editor layout, commands and draft recovery state. |
| `EditorDocument.kt` | What is open, without views: decoding, encoding, dirty state, what may be saved over. |
| `EditorArea.kt`, `EditorAreaLayout.kt`, `TextMarker.kt` | Text view, line-number gutter, wrap, content direction; the cursor and selection markers. |
| `EditorHistory.kt`, `EditorStream.kt` | Change tracking and undo/redo; appending the parts of a big file. |
| `EditorSave.kt`, `EditorFind.kt`, `EditorPreview.kt`, `EditorTint.kt` | Guarded saving, find, plain/preview switching, syntax tint. |
| `Preview.kt`, `WebPreview.kt` | Markdown preview and the hardened WebView for HTML/SVG. |
| `Markdown.kt`, `MarkdownInline.kt` | Markdown blocks and inline parsing, separate from native rendering. |
| `HtmlSafe.kt` | HTML sanitizer: strips scripts, handlers, `javascript:` URLs, iframes/objects/forms, meta-refresh; injects CSP. Pure logic. |

### `pdf/`: PDF viewer

| File | Role |
|---|---|
| `PdfOpen.kt`, `PdfPages.kt` | Opening a PDF (password, streamed files) and what can be asked of an open one. |
| `PdfEngine.kt` | The only code that touches the platform renderers: `PdfRenderer`, and `PdfRendererPreV` on updated Android 12 to 14. |
| `PdfFindBar.kt`, `PdfFind.kt` | Search in a PDF: the bar, and the order, stepping and count of matches plus link hit-testing (pure). |
| `PdfView.kt` | The PDF screen: bars, menu, go to page, hints, saved state. |
| `PdfPagesView.kt`, `PdfPageInput.kt`, `PdfPageMotion.kt`, `PdfPagePainter.kt`, `PdfPageRequests.kt` | PDF viewport, scrolling, gestures and accessibility, drawing, and tile requests. |
| `PdfRenderQueue.kt` | Decides what to render next, one native call at a time, and owns the bitmaps. |
| `PdfLayout.kt`, `PdfLogic.kt` | Page positions, reading place, zoom, sharp-region and memory rules. Pure logic. |

### `office/`: Documents and spreadsheets

| File | Role |
|---|---|
| `OfficeView.kt` | Read-only office screen: search, zoom, and its two bodies (flowing document, sheets). |
| `OfficeTables.kt` | Aligned tables inside flowing text. |
| `SheetView.kt`, `SheetGeometry.kt`, `SheetMotion.kt`, `SheetInput.kt`, `SheetPainter.kt`, `SheetNodes.kt` | Sheet viewport, frozen panes, drawing, scrolling, input and TalkBack cells. |
| `SheetLayout.kt`, `SheetLook.kt`, `SheetFormat.kt` | Cell sizes and positions; alignment, bold, merges and panes; Excel number and date formats. Pure logic. |
| `OfficeLogic.kt` | How a document is cut into lazily shown pieces, searched, and measured. Pure logic. |
| `Office.kt`, `OfficeArchive.kt`, `OfficeXml.kt`, `Read*.kt` | Read-only parsers for DOCX/XLSX/PPTX/ODT/ODS/ODP/RTF and best-effort legacy DOC/XLS/PPT text extraction. Pure logic, JVM-tested. |

### `files/`: Detection, loading and save rules shared by the screens

| File | Role |
|---|---|
| `Detect.kt`, `FileMagic.kt`, `FileMime.kt`, `CharsetSniff.kt` | File-type and charset detection: metadata, file signatures, ZIP subtypes, and encoding samples. |
| `TextSample.kt` | Bounded text-versus-binary checks, including decoded UTF-16 and UTF-32 samples. Pure logic. |
| `Chunked.kt` | Chunked/streaming load policy for large text files (parts, caps, coalesced appends). |
| `PlaceholderGuard.kt`, `UriPolicy.kt` | Placeholder/autofill protection and incoming URI checks. |
| `SaveGate.kt`, `DirtyTracker.kt`, `Fingerprint.kt`, `DocumentEncoding.kt`, `WriteVerify.kt`, `DocumentLimits.kt` | Save integrity, dirty tracking, encoding, read-back verification and document limits. |

### `ui/`: Shared UI parts, design tokens, strings

| File | Role |
|---|---|
| `OverlayHost.kt`, `Menus.kt`, `Dialogs.kt` | The shared host for menus and dialogs: scrim, focus, keyboard, back, scrolling when space is short. |
| `Components.kt`, `ViewButtons.kt`, `ScreenChrome.kt`, `SearchControls.kt`, `GroupedList.kt`, `OptionGlyphs.kt` | Shared UI parts: bars, pills, buttons, search, grouped rows and switches, icons. |
| `WindowInsets.kt`, `Keyboard.kt`, `Accessibility.kt` | System bars and cutouts, keyboard, roles and headings for screen readers. |
| `Segmented.kt` | The switch used for Plain/Preview and for the sheets of a workbook. |
| `ScrollThumb.kt` | The drag handle for long content, shared by PDFs and sheets. |
| `Surface.kt`, `Icons.kt`, `IconView.kt` | Surface primitives: floating bars, vector icons and press motion. |
| `Tokens.kt` and `Palette.kt` | Design tokens: colors, spacing, radius, type, icon/component sizes, alpha and motion. Grep tests ban raw hex/dp/durations elsewhere. |
| `Strings.kt`, `AndroidStrings.kt` | Look up localized copy from `res/values/strings.xml` and `res/values-iw/strings.xml`. |

### `crash/`: Crash capture and reports

| File | Role |
|---|---|
| `CrashGuard.kt`, `CrashScreen.kt`, `Crash.kt` | Local crash capture, its screen, and the report format (pure). |

Supporting pieces: `AndroidManifest.xml` (file URI intent filters; **zero
permissions**), `res/` (launcher icon, base strings and
styles; most UI is built in code), `tests/` (JVM test suite), `test.sh`,
`build.sh`, and `.github/workflows/`.

## Screens and navigation

There is one activity and no fragment/navigation library. A screen is a
view hierarchy built by a function (`showHome`, `showEditor`, …) and swapped
into the activity's root; a screen-generation counter invalidates async
callbacks belonging to screens that no longer exist. Overlays (menus,
dialogs) sit in a dedicated overlay layer with physical anchoring (see
[ADR 0006](docs/decisions/0006-rtl-physical-anchoring.md)). Configuration
changes (theme, font scale, rotation) rebuild the current screen while
preserving document state; `onSaveInstanceState` persists URI, kind,
charset, cursor, preview mode, PDF place and zoom, and dirty text up to a bounded
size, with an honest notice when the text is too large to stash.

## Threading

- The UI thread only renders and handles input. File I/O, detection,
  office parsing, Markdown/HTML parse-and-sanitize, encoding, and
  display-name resolution run on a background executor.
- Every async completion checks a generation/screen token before touching
  views, so a slow parse finishing after the user navigated away is
  dropped, not applied to the wrong screen.
- `onDestroy` tears down in order: executor shutdown, callbacks removed,
  `PdfRenderer`/file descriptor closed on the PDF thread, WebView
  stopped and destroyed.
- Per-keystroke work is bounded: dirty state is an incremental
  length+hash fingerprint, content-direction detection scans a bounded
  sample, the gutter draws only visible lines, and search is debounced
  with match caps.

## File detection

The system picker and file `VIEW` intents do not require a known extension
or a specific MIME type. The existing URI policy still guards local paths.
Opening a file is a pipeline, not an extension lookup:

1. Metadata first: display name, declared MIME type, size.
2. A bounded sample (256 KB; whole file when small) is sniffed for magic
   bytes: PDF, ZIP, OLE (legacy office / encrypted OOXML), RTF, images
   that are really SVG, and so on.
3. ZIP containers are subtyped by their entries (`word/`, `xl/`, `ppt/`,
   ODF `mimetype`) so DOCX/XLSX/PPTX/ODT/ODS/ODP are told apart even when
   misnamed; detection and parsing share a single unzip pass, and only XML
   parts are inflated (embedded media is never decompressed).
4. Text charset is detected from BOM and byte patterns (UTF-8/16/32,
   windows-1255 for Hebrew) and remembered for save.
5. Binary content masquerading as text triggers a warning and blocks
   save-over; a Save-a-copy path remains available.

The detected kind, not the filename, decides which screen opens, and is
shown to the user. Zero-byte files get an honest error for PDF/office and
an empty editor for text. Encrypted OOXML (OLE container with
`EncryptionInfo`) gets a password notice instead of a parse error.

## Streaming large files

Text files load in parts off the UI thread and append to the editor in
coalesced chunks, so a multi-megabyte log opens progressively instead of
blocking. A 64 MB cap bounds memory; known-oversize files are refused up
front. While a file is still streaming, Save / Save As / Share are blocked
(saving a prefix would silently truncate the document), leaving the screen
asks for confirmation before cancelling the stream, and a mid-stream
failure keeps the editor and your edits, marks the document incomplete,
blocks save-over, and still allows Save-a-copy. See
[ADR 0005](docs/decisions/0005-big-file-streaming.md).

Office and preview parsing have their own bounds: entry-count and
total-size caps, per-sheet column/cell caps, block/slide caps, RTF
depth/output caps, a 2M-character preview cap, and cancellation when the
user leaves mid-parse. PDF rendering caps bitmap dimensions/pixels, and
the page cache drops the pages farthest from the screen first (never a
visible one). A PDF that arrives as a stream is copied to a private cache
file, 256 MB at most, that is unlinked as soon as it is open.

## Save integrity

Saving is treated as the one operation that must never lie:

- The dirty baseline is the **saved snapshot**. Edits made while a save is
  in flight stay dirty when it completes; they are never marked saved.
- A save gate allows one write at a time; extra save requests queue and
  re-run with the latest text instead of racing.
- Writes are chunked and flushed, then the file is read back and compared
  with the bytes written. Any failure keeps the document dirty and
  offers Retry or Save-a-copy, never a silent success.
- Encoding is strict: a character that cannot be represented in the file's
  charset is an error (with a UTF-8 copy option), never a `?`.
- A file whose bytes did not all decode is copy-only: writing it back would
  make the replacement characters permanent.
- A save runs on its own executor and finishes even when the screen or the
  activity closes meanwhile.
- Before overwriting, size/mtime are checked so an external modification
  warns instead of being clobbered.
- SAF generally cannot do temp-file-and-rename, so atomic replace is not
  faked; the mitigations above are what stands in for it. See
  [ADR 0007](docs/decisions/0007-save-integrity-and-saf-limits.md).

## RTL and direction

Hebrew is a first-class layout, not a mirror afterthought:

- UI language (system/English/Hebrew) drives layout direction centrally;
  language and labels are forced to the UI direction so they never flip
  with content.
- **Content direction is separate from UI direction.** The editor gutter
  sits on the side the *content* reads from (majority of strong letters,
  tie broken by first strong character, UI direction for empty files), and
  each paragraph gets its own direction. An English file in a Hebrew UI
  keeps its gutter on the left.
- Menus and overlays are anchored with **physical** coordinates in a
  forced-LTR overlay layer, because inherited RTL mirroring of physical
  margins was the root cause of menus appearing on the wrong side. See
  [ADR 0006](docs/decisions/0006-rtl-physical-anchoring.md).
- Filenames are LTR-embedded so mixed-direction names don't scramble.

## Design system

`Tokens.kt` and `Palette.kt` are where raw design values live: palette (sampled
programmatically from reference screenshots, e.g. background `#1E1E1E`,
surface `#2C2C2E`, stroke `#4B4B4D`, secondary text `#98989C`), spacing,
radius, type, icon sizes, alpha, and motion durations. Grep-based tests
fail the build if a raw hex color, literal dp, or literal duration appears
elsewhere. Component rules follow Material 3 guidance where it counts: one
filled primary per screen, icon-only buttons only for familiar actions
(with content description and tooltip), ≥48 dp targets. See
[ADR 0003](docs/decisions/0003-design-tokens-sampled-palette.md).

## Testing

`tests/` is a dependency-free JVM suite (no JUnit, same framework-only
spirit; run it with `./test.sh`) covering detection, ZIP subtypes, charsets,
office/RTF/legacy fixtures, Markdown, HTML sanitizing, chunking, save
policy, gutter math, text contrast, and the token grep guards. The UI is
checked by hand on a real phone.
