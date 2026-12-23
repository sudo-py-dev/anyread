# Releasing

One file here per version holds its release notes. The Release workflow
tests, builds and signs the APK from `main`, then publishes it.

## Optional: save a signing key

Without a saved key, each release is signed with a key made for that run
and thrown away. It installs normally, but the next version will not
install over it: people have to uninstall first, which clears the app's
recents and settings.

To let versions install over each other, save one key and use it for
every release from then on. Use the key of any AnyRead you have already shared. If there is none,
`./build.sh` makes one in `~/.anyread-signing`. Keep a backup of that
folder: GitHub never shows a saved secret again.

On the computer that holds the key, with the GitHub CLI signed in:

```bash
base64 < ~/.anyread-signing/anyread.keystore | gh secret set SIGNING_KEYSTORE_BASE64
gh secret set SIGNING_PASSWORD < ~/.anyread-signing/keystore-password.txt
```

Anyone who can change workflows in this repository could use the key, so
give write access only to people you trust with it.

## Each release

1. On `main`, set `VERSION_NAME` in `build.sh`, and `versionName` and a
   higher `versionCode` in `AndroidManifest.xml`.
2. Add `docs/releases/<version>.md`.
3. On GitHub, open Actions, Release, Run workflow, and type the version.
   Tick the draft box to look it over before others can see it.
4. With a saved key, compare the signing certificate in the run's summary
   with the last release. It must be the same.

The APK is published as `AnyRead.apk` in every release, so
`releases/latest/download/AnyRead.apk` always downloads the newest one.
0.0.1 was published as `AnyRead-v0.0.1.apk`, and the website links to that
name: when the next version is out, change it there to `AnyRead.apk`.

A version that is already released is refused, never replaced.
