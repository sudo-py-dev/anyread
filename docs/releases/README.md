# Releasing

One file here per version holds its release notes. The Release workflow
tests, builds and signs the APK from `main`, then publishes it.

## Once: save the signing key

Every update must be signed with the same key, or phones refuse it. Use
the key of any ClearRead you have already shared. If there is none,
`./build.sh` makes one in `~/.clearread-signing`. Keep a backup of that
folder: GitHub never shows a saved secret again.

On the computer that holds the key, with the GitHub CLI signed in:

```bash
base64 < ~/.clearread-signing/clearread.keystore | gh secret set SIGNING_KEYSTORE_BASE64
gh secret set SIGNING_PASSWORD < ~/.clearread-signing/keystore-password.txt
```

Anyone who can change workflows in this repository could use the key, so
give write access only to people you trust with it.

## Each release

1. On `main`, set `VERSION_NAME` in `build.sh`, and `versionName` and a
   higher `versionCode` in `AndroidManifest.xml`.
2. Add `docs/releases/<version>.md`.
3. On GitHub, open Actions, Release, Run workflow, and type the version.
   Tick the draft box to look it over before others can see it.
4. Compare the signing certificate in the run's summary with the last
   release. It must be the same.

A version that is already released is refused, never replaced.
