#!/usr/bin/env bash
# JVM tests: pure logic plus the source rules (tokens, RTL, save guards).
# Needs a JDK and kotlinc only, no Android SDK.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

KOTLINC="${KOTLINC:-kotlinc}"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
command -v "$KOTLINC" >/dev/null || { echo "kotlinc not found (set KOTLINC)" >&2; exit 1; }

# Files free of Android APIs. A file added here must stay that way.
LOGIC=(crash/Crash crash/SupportLinks
       editor/HtmlSafe editor/HtmlElements editor/Markdown editor/MarkdownInline
       files/Chunked files/Detect files/CharsetSniff files/FileMagic files/FileMime files/EditorGuard files/DocumentLayoutPolicy
       files/PlaceholderGuard files/EncodingChoice files/UriPolicy files/TextSample
       files/Fingerprint files/FingerprintChunks files/DirtyTracker files/SaveGate files/WriteVerify
       files/DocumentEncoding files/DocumentLimits
       office/Office office/OfficeArchive office/OfficeXml office/OfficeLogic
       office/ReadWord office/ReadWorkbook office/ReadSlides office/ReadOpenDocument
       office/ReadRtf office/ReadBinaryOffice
       office/SheetFormat office/SheetFormatPattern office/SheetLayout office/SheetLook
       pdf/PdfFind pdf/PdfLayout pdf/PdfLogic
       ui/Strings ui/Tokens ui/Palette)
SOURCES=()
for name in "${LOGIC[@]}"; do SOURCES+=("src/com/sudopydev/anyread/$name.kt"); done

OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
"$KOTLINC" -nowarn -include-runtime -d "$OUT/tests.jar" "${SOURCES[@]}" tests/*.kt
"$JAVA" -jar "$OUT/tests.jar"
