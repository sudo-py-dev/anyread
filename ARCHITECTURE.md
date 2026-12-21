# Architecture

ClearRead is a single-module, framework-only Kotlin Android app: no
AndroidX, no third-party dependencies, no Gradle. The build is a shell
script driving `aapt2` → `kotlinc` → `d8` → `zipalign` → `apksigner`
directly. Min SDK 26, target SDK 35, package `com.sudopydev.glassreader`.

The codebase is deliberately flat: one package, a handful of files, each
with a clear job. Pure logic (detection, parsing, sanitizing, save policy)
is kept free of Android APIs where practical so it runs under plain JVM
tests.

## Source map

All sources live in `src/com/sudopydev/glassreader/`:

| File | Role |
|---|---|
| `MainActivity.kt` | The single activity: intent handling (`VIEW`/`EDIT`/`SEND`/`SEND_MULTIPLE`), screen routing, recents, settings state, file opening pipeline, save orchestration, instance-state save/restore. The largest file by design — it is the coordinator, and screens are functions it calls. |
| `Home.kt` | Home screen (recents, search, open/new), settings, appearance and language subpages. |
| `Editor.kt` | Text/code editor screen: gutter, find, wrap, undo/redo, syntax tint, dirty tracking, keyboard/IME handling, per-paragraph direction. |
| `Preview.kt` | Markdown preview and safe HTML view (hardened WebView), plain⇄rendered switching, zoom. |
| `PdfView.kt` | PDF pager on `PdfRenderer`: render cache with bitmap caps, pinch zoom, page navigation, invert. |
| `OfficeView.kt` | Read-only office document rendering (blocks, tables, sheet tabs, slides), search, font zoom. |
| `Office.kt` | Native parsers for DOCX/XLSX/PPTX/ODT/ODS/ODP/RTF and best-effort legacy DOC/XLS/PPT text extraction. Pure logic, JVM-tested. |
| `Detect.kt` | File-type and charset detection: metadata, magic bytes, ZIP subtype, BOM/charset sniffing (UTF-8/16/32, windows-1255). Pure logic. |
| `Markdown.kt` | Markdown parser/renderer model (blocks and inline runs). Pure logic, linear-time inline parsing. |
| `HtmlSafe.kt` | HTML sanitizer: strips scripts, handlers, `javascript:` URLs, iframes/objects/forms, meta-refresh; injects CSP. Pure logic. |
| `Chunked.kt` | Chunked/streaming load policy for large text files (parts, caps, coalesced appends). |
| `Guard.kt` | Guards: binary-content detection, placeholder/autofill guard, external-change check, restore and share policy. |
| `Reliability.kt` | Save integrity: save gate (one write in flight, queue), dirty fingerprinting, strict encoding, write verification, undo bounds. |
| `Glass.kt` | Glass UI primitives: floating bars/pills, backdrop blur, icons (drawn Material-style paths), press/spring motion. |
| `Tokens.kt` | The single design-token source: colors, spacing, radius, type, icon/component sizes, alpha, motion. Grep tests ban raw hex/dp/durations elsewhere. |
| `Strings.kt` | Localized strings (English/Hebrew) and UI-direction handling. |

Supporting pieces: `AndroidManifest.xml` (intent filters by MIME type and
extension; **zero permissions**), `res/` (launcher icon, base strings and
styles — most UI is built in code), `tests/TestMain.kt` (JVM test suite),
`build.sh`.

## Screens and navigation

There is one activity and no fragment/navigation library. A screen is a
view hierarchy built by a function (`showHome`, `showEditor`, …) and swapped
into the activity's root; a screen-generation counter invalidates async
callbacks belonging to screens that no longer exist. Overlays (menus,
dialogs) sit in a dedicated overlay layer with physical anchoring (see
[ADR 0006](docs/decisions/0006-rtl-physical-anchoring.md)). Configuration
changes (theme, font scale, rotation) rebuild the current screen while
preserving document state; `onSaveInstanceState` persists URI, kind,
charset, cursor, preview mode, PDF page, and dirty text up to a bounded
size, with an honest notice when the text is too large to stash.

## Threading

- The UI thread only renders and handles input. File I/O, detection,
  office parsing, Markdown/HTML parse-and-sanitize, encoding, and
  display-name resolution run on a background executor.
- Every async completion checks a generation/screen token before touching
  views, so a slow parse finishing after the user navigated away is
  dropped, not applied to the wrong screen.
- `onDestroy` tears down in order: executor shutdown, callbacks removed,
  `PdfRenderer`/file descriptor closed under the render lock, WebView
  stopped and destroyed.
- Per-keystroke work is bounded: dirty state is an incremental
  length+hash fingerprint, content-direction detection scans a bounded
  sample, the gutter draws only visible lines, and search is debounced
  with match caps.

## File detection

Opening a file is a pipeline, not an extension lookup:

1. Metadata first: display name, declared MIME type, size.
2. A bounded sample (256 KB; whole file when small) is sniffed for magic
   bytes — PDF, ZIP, OLE (legacy office / encrypted OOXML), RTF, images
   that are really SVG, and so on.
3. ZIP containers are subtyped by their entries (`word/`, `xl/`, `ppt/`,
   ODF `mimetype`) so DOCX/XLSX/PPTX/ODT/ODS/ODP are told apart even when
   misnamed; detection and parsing share a single unzip pass, and only XML
   parts are inflated (embedded media is never decompressed).
4. Text charset is detected from BOM and byte patterns (UTF-8/16/32,
   windows-1255 for Hebrew) and remembered for save.
5. Binary content masquerading as text triggers a warning and blocks
   save-over; a Save-a-copy path remains available.

The detected kind — not the filename — decides which screen opens, and is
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
user leaves mid-parse. PDF rendering caps bitmap dimensions/pixels and
recycles evicted pages (never the displayed one).

## Save integrity

Saving is treated as the one operation that must never lie:

- The dirty baseline is the **saved snapshot**. Edits made while a save is
  in flight stay dirty when it completes; they are never marked saved.
- A save gate allows one write at a time; extra save requests queue and
  re-run with the latest text instead of racing.
- Writes are chunked and flushed, then the reported size is verified
  against the bytes written. Any failure keeps the document dirty and
  offers Retry or Save-a-copy — never a silent success.
- Encoding is strict: a character that cannot be represented in the file's
  charset is an error (with a UTF-8 copy option), never a `?`.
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

`Tokens.kt` is the only place raw values may live: palette (sampled
programmatically from reference screenshots — e.g. background `#1E1E1E`,
surface `#2C2C2E`, stroke `#4B4B4D`, secondary text `#98989C`), spacing,
radius, type, icon sizes, alpha, and motion durations. Grep-based tests
fail the build if a raw hex color, literal dp, or literal duration appears
elsewhere. Component rules follow Material 3 guidance where it counts: one
filled primary per screen, icon-only buttons only for familiar actions
(with content description and tooltip), ≥48 dp targets. See
[ADR 0003](docs/decisions/0003-design-tokens-sampled-palette.md).

## Testing

`tests/TestMain.kt` is a dependency-free JVM suite (no JUnit — same
framework-only spirit) covering detection, ZIP subtypes, charsets,
office/RTF/legacy fixtures, Markdown, HTML sanitizing, chunking, save
policy, gutter math, and the token grep guards. UI verification so far is
rendered QA previews inspected by eye; the app has **not** been
systematically device- or emulator-tested, and the README says so plainly.
