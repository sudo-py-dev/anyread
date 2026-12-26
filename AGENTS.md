# AnyRead

- Keep the framework-only Kotlin app and shell build. No Compose or runtime dependencies.
- Use GitHub CI for builds and tests. Look at the results for the exact commit; don't compile locally.
- `app/` owns navigation and document I/O. `files/` owns pure document and save policies. `home/`, `editor/`, `pdf/`, `office/` and `crash/` own their screens. Common views and tokens live in `ui/`.
- Keep production Kotlin files under 200 lines, one job each. Use immutable values when possible. Prefer explicit null handling to `!!`.
- Add user-visible copy to both `res/values/strings.xml` and `res/values-iw/strings.xml`. Use tokens for UI dimensions, colors and motion. Check light, dark, Hebrew RTL, small screens, landscape, tablets and large text when a layout changes.
- For a bug fix, add a regression that fails first. Keep all existing tests. CI checks Kotlin style, Android lint, JVM tests, the APK build and zero permissions.
- Keep file contents and names out of diagnostic reports. Don't add permissions, networking, tracking or private-data backup.
- Never commit the release signing key. Never push to `main`, open a PR, merge or publish without the owner's approval.
