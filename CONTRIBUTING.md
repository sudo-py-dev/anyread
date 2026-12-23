# Contributing

Thanks for looking. AnyRead is small on purpose; contributions that keep
it that way are the most welcome.

## Before you start

- Read [ARCHITECTURE.md](ARCHITECTURE.md) and the
  [decision records](docs/decisions/). Several constraints are deliberate
  and non-negotiable without discussion first: framework-only Kotlin (no
  AndroidX, no new dependencies), zero permissions, fully offline, one
  design-token source.
- For anything bigger than a bug fix, open an issue first so we agree on
  the approach before you spend time on code.
- The project is MIT-licensed (see [LICENSE](LICENSE)). By contributing
  you agree your contribution is distributed under the same license.

## Building and testing

You need JDK 17, Android SDK platform 35 + build-tools 35.0.0, and
`kotlinc`. Then:

```sh
./build.sh
```

Signing uses your own keystore outside the repo — never commit a keystore
or password. Run the JVM tests before submitting; add tests for new
detection/parsing/save-policy logic. They need only a JDK and `kotlinc`:

```sh
./test.sh
```

CI runs the same tests and builds the APK on every pull request.

## Ground rules

- **No new permissions, no network code.** If a feature needs either, it
  needs an ADR-level discussion first.
- **Tokens only.** No raw hex colors, literal dp, or literal durations
  outside `Tokens.kt` — the tests enforce this.
- **RTL is not optional.** Check your change in Hebrew: menus anchor
  physically, content direction is independent of UI direction
  (ADR 0006).
- **Never lie about saving.** Failures keep the document dirty and tell
  the user; see ADR 0007.
- **Honest limits.** If a format or path is best-effort, label it that way
  in the UI and the docs. Don't claim device testing you didn't do — say
  what you verified and how (JVM tests, previews, device + Android
  version).
- **One job per file.** Grow a screen by adding a part next to it, not by
  growing its function; the tests cap files at 900 lines. A new
  Android-free file goes into the list in `test.sh`.
- Keep changes surgical and in the existing style: one package, files in the
  folder of their area, screens as functions, pure logic free of Android
  APIs where practical.

## Reporting bugs

Include: file type (and whether it was misnamed), Android version and
device, how you opened the file (picker, share, "Open with"), and what you
expected vs. what happened. A small sample file that reproduces the issue
helps enormously — scrub anything private from it first.
