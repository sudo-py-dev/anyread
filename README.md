<div align="center">
  <img src="docs/icon.svg" alt="AnyRead app icon" width="88">
  <h1>AnyRead</h1>
  <p><strong>Open almost any document on Android, offline and with zero permissions.</strong></p>
  <p>Free and open source. Reads PDF, Office, Markdown and HTML files, and edits text and code.<br>For Android 8.0 and newer, in English and Hebrew.</p>

[**Download AnyRead**](https://github.com/sudo-py-dev/anyread/releases/latest) · [Website](https://sudopydev.vercel.app/tool/anyread) · [Features](#features) · [Formats](#formats) · [Privacy](#privacy) · [Building](#building) · [Known limits](#status-and-honest-limits)

[![Latest release](https://img.shields.io/github/v/release/sudo-py-dev/anyread?color=e0a03c)](https://github.com/sudo-py-dev/anyread/releases/latest)
[![CI](https://github.com/sudo-py-dev/anyread/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/sudo-py-dev/anyread/actions/workflows/ci.yml)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3ddc84)](#building)
[![Permissions: none](https://img.shields.io/badge/permissions-none-3584e4)](#privacy)
[![License: MIT](https://img.shields.io/badge/license-MIT-9141ac)](LICENSE)

</div>

AnyRead is a native Android file reader and text editor. It opens text, code,
Markdown, HTML, PDF and office documents, detects what a file really is even
when it is misnamed, and never touches the network. It is written in Kotlin
against the Android framework only: no AndroidX, no third-party
dependencies, no Gradle.

## Why

Most document viewers want an account, a cloud upload, a pile of permissions,
or a 100 MB install. AnyRead is the opposite: a small, quiet app that opens
the file you tapped, shows it cleanly, lets you edit the formats that are safe
to edit, and gets out of the way. Files stay on your device; the only way a
document leaves is when you tap Share yourself.

## Features

### Reading and editing

- **Text & code editor**: line numbers with a content-direction gutter,
  find, word wrap toggle, undo/redo, syntax tinting, font zoom, and
  per-paragraph direction so mixed Hebrew/English text lays out correctly.
- **Encoding preserved**: UTF-8/16/32 (with BOM) and windows-1255 are
  detected on open and written back on save. Characters that cannot be
  encoded are an error, never silently replaced with `?`.
- **Markdown**: plain editor ⇄ native preview (headings, emphasis,
  checklists, quotes, code, tables, links with a confirm step, RTL).
- **HTML / XHTML / SVG**: plain editor ⇄ safe rendered view: JavaScript
  off, storage off, file/content access off, every request intercepted,
  CSP `default-src 'none'`, active content stripped before load, external
  links open only after you confirm. Inline CSS and `data:` images work;
  remote resources become placeholders.
- **PDF**: read-only, on the platform `PdfRenderer`: continuous scrolling,
  pinch and double-tap zoom that stays sharp, go-to-page, a drag handle for
  long files, fit width/page/height, invert, and reopening where you left
  off. On Android 15, and on 12 to 14 with current system updates, also
  text search, tappable links and password-protected files.
- **Office**: DOCX, XLSX, PPTX, ODT, ODS, ODP, and RTF parsed natively
  (headings, emphasis, lists, tables, sheet tabs, slides), read-only,
  with in-document search and font zoom.

### Opening files

- Registers for `VIEW`, `EDIT`, `SEND`, and `SEND_MULTIPLE` intents by MIME
  type **and** by file extension, so it shows up in "Open with" for the
  files it handles.
- **Real type detection**: metadata, magic bytes, ZIP subtype (DOCX vs
  XLSX vs ODT…), and charset sniffing decide how a file opens, not just its
  name. A `.txt` that is really a PDF opens as a PDF; the detected type is
  shown in the UI.
- **Big files stream in parts** off the UI thread (64 MB cap) instead of
  freezing or running out of memory; saving is guarded until loading
  completes.
- Recents on the home screen (persistable URI grants), search, swipe to
  remove, or select several (or all) and remove them together.

### Design

- Clean, quiet, reference-matched UI: flat black/grey (or white) surfaces,
  one filled primary action per screen, floating surface control pills with
  backdrop blur on API 31+ (translucent fallback below), specular rim,
  press flex/spring.
- Every color, spacing, radius, type size, and motion value comes from a
  single design-token source; the palette was sampled programmatically from
  reference screenshots rather than eyeballed.
- Light/dark (true-black or sampled-grey dark), system/English/Hebrew
  language, subpages that open up and close down, ≥48 dp touch targets,
  content descriptions and tooltips on icon-only actions.
- The keyboard behaves naturally: existing files open unfocused, tap to
  edit, controls lift above the IME.

## Formats

| Format | Support |
|---|---|
| Text, code, JSON, XML, CSV, logs | **Read + write** |
| Markdown | **Read + write**, native preview |
| HTML, HTM, XHTML, SVG | **Read + write**, safe rendered view |
| PDF | Read-only |
| DOCX, XLSX, PPTX | Read-only (native parser) |
| ODT, ODS, ODP, RTF | Read-only (native parser) |
| DOC, XLS, PPT (legacy binary) | **Best-effort** extracted text, labeled as such in the app |
| Encrypted office files | Detected and reported; not opened |
| Password-protected PDF | Opened with its password on Android 15, or 12 to 14 with system updates |

Editing is deliberately limited to plain-text formats. Office and PDF
round-tripping done badly destroys documents, so AnyRead does not pretend
to do it.

## Privacy

- **Zero permissions.** The manifest declares none: no internet, no
  storage, no contacts, nothing. Files are reached only through the system
  picker and intents you initiate (Storage Access Framework).
- **Fully offline.** There is no network code path to audit: no `INTERNET`
  permission means the OS would block it anyway.
- No accounts, no analytics, no ads, no tracking.
- Recents and settings live in app-private storage. A document leaves the
  device only through the system share sheet, when you tap Share.

## Building

No Gradle, no AndroidX. The package is `com.sudopydev.anyread`, min SDK 26,
target SDK 35. You need:

- JDK 17
- Android SDK with platform 35 and build-tools 35.0.0
- Kotlin compiler (`kotlinc`, developed against 2.0.21)

```sh
./build.sh
```

The script compiles resources with `aapt2`, Kotlin with `kotlinc`, dexes
with `d8`, then zipaligns and signs with `apksigner`. Signing uses your own
keystore, kept **outside** the repository; never commit a keystore or its
password (see `.gitignore`).

Publishing a version is described in [docs/releases](docs/releases/README.md).

JVM tests cover detection, charset handling, office/RTF/legacy parsing,
Markdown, HTML sanitizing, chunking, and save/reliability logic, plus grep
guards that keep raw colors/sizes out of the UI code. They need only a JDK
and `kotlinc`:

```sh
./test.sh
```

CI runs the same tests and builds the APK on every pull request.

See [ARCHITECTURE.md](ARCHITECTURE.md) for how the code is organized and
[docs/decisions/](docs/decisions/) for the reasoning behind the major
choices.

## Status and honest limits

AnyRead is under active development and **not yet a polished public
release**. In particular:

- It has **not been systematically tested on physical devices or an
  emulator**. Verification so far is JVM unit tests plus rendered QA
  previews inspected by eye; those previews are replicas of the UI, not
  device screenshots. Real-device feel (keyboard/IME behavior, intent
  chooser behavior per OEM, PDF zoom, backdrop-blur performance, Hebrew
  glyph rendering, and SAF write-back per storage provider) still needs
  on-device confirmation.
- Legacy DOC/XLS/PPT support is text extraction only; layout, images, and
  some content will be missing.
- Office rendering is a readable approximation (structure, emphasis,
  tables), not pixel-faithful layout. Embedded media is not rendered.
- Saving through SAF cannot atomically replace a file the way a
  temp-file-and-rename can on a normal filesystem. AnyRead writes in
  chunks, flushes, reads the result back, and keeps your edits marked
  dirty on any failure, but a crash mid-write can still leave a truncated
  file. Keep backups of documents you cannot lose.
- Files over the 64 MB cap are refused rather than opened partially. PDFs
  are read in place and have no such cap, except 256 MB when another app
  hands them over as a stream.
- Sheets show values, not formulas, and leave out cell colors, borders,
  charts and conditional formats. Dates, currency and percentages follow
  the file's format; the rarer formats (fractions, conditions) show the
  plain number. This covers XLSX; ODS shows the text saved in the file.
- A sheet shows its first 2,000 rows and 64 columns; the app says so when
  a file has more.
- A text file with bytes that do not match its encoding opens read-and-copy
  only: saving over it would destroy those bytes.

Bug reports with the file type, Android version, and what you expected vs.
saw are very welcome.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

MIT, see [LICENSE](LICENSE).


## Crash reports

If AnyRead crashes, the next launch shows a clean report screen
instead of reopening whatever crashed. The report is minimal: app
version, Android version, device model, screen/action, exception
class and top stack frames, never file content, file names, URIs,
or personal data. Nothing is sent automatically; you choose Copy,
Share, or Open GitHub issue (prefilled with the
[crash report template](.github/ISSUE_TEMPLATE/crash_report.yml)).
Past reports live in Settings > Crash reports and can be cleared.
