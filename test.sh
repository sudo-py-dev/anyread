#!/usr/bin/env bash
# JVM tests: pure logic plus the source rules (tokens, RTL, save guards).
# Needs a JDK and kotlinc only, no Android SDK.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

KOTLINC="${KOTLINC:-kotlinc}"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
command -v "$KOTLINC" >/dev/null || { echo "kotlinc not found (set KOTLINC)" >&2; exit 1; }

# Files free of Android APIs. A file added here must stay that way.
LOGIC=(Detect Guard HtmlSafe Markdown Office OfficeLogic Strings Tokens
       Chunked Reliability Crash PdfLogic PdfLayout PdfFind
       SheetFormat SheetLook SheetLayout)
SOURCES=()
for name in "${LOGIC[@]}"; do SOURCES+=("src/com/sudopydev/glassreader/$name.kt"); done

OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
"$KOTLINC" -nowarn -include-runtime -d "$OUT/tests.jar" "${SOURCES[@]}" tests/*.kt
"$JAVA" -jar "$OUT/tests.jar"
