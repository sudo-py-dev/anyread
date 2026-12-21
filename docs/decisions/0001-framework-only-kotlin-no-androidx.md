# ADR 0001: Framework-only Kotlin, no AndroidX

Status: accepted

## Context

ClearRead is a document reader/editor. The conventional Android stack —
Gradle, AndroidX, Compose or Views libraries, a PDF library, an office
library — would bring a large dependency tree, version churn, and an APK
many times the size of the app's own code. The app needs: view building,
intents/SAF, `PdfRenderer`, a WebView, and ZIP/XML parsing. All of that
exists in the Android framework and the Kotlin standard library.

## Decision

Write the app in Kotlin against the Android framework only. No AndroidX, no
third-party dependencies, no Gradle. The build is a shell script:
`aapt2` for resources, `kotlinc` for code, `d8` for dexing, `zipalign` and
`apksigner` to finish. UI is built in code. Office formats are parsed by
hand from their ZIP/XML parts. Tests are a dependency-free JVM main, not
JUnit.

## Consequences

- The APK stays well under 1 MB and the whole dependency surface is the
  platform itself — nothing to audit, pin, or update.
- Builds are fast and reproducible from a JDK, the Android SDK, and
  `kotlinc`; there is no Gradle daemon, plugin resolution, or network fetch
  at build time.
- Pure-logic files (detection, parsing, sanitizing, save policy) compile
  and test on a plain JVM.
- We reimplement things libraries would provide — icons, menus, dialogs,
  office parsing, Markdown — and own their bugs and edge cases. Office
  rendering is therefore a readable approximation, not fidelity.
- No Compose/AndroidX conveniences: lifecycle, insets, RTL, and state
  restore are handled explicitly, which is more code but also fewer
  surprises.
- Contributors need the manual toolchain rather than "open in Android
  Studio and sync"; `build.sh` and the README carry that burden.
