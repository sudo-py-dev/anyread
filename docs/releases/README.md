# Releasing

One file here per version holds its release notes. The Release workflow
tests and builds the APK from `main`, waits for your approval, then signs
and publishes it.

The key is never near other code. The job that downloads tools and builds
has no key. The job that signs runs nothing from the repository.

## Once: save the signing key

Android installs an update only if it has the same key as the installed
app, so one key is used for every release. A release without a saved key is
refused. 0.0.1 was signed with a one-time key, so people have to uninstall
it once before the next version.

1. **Make the environment.** On GitHub, open Settings, Environments, New
   environment, and name it `release`. Add yourself as required reviewer,
   untick "Allow administrators to bypass", and under deployment branches
   allow only `main`. Working alone, leave "Prevent self-review" off, or
   nobody can approve.
2. **Make the key**, on your own computer. `./build.sh` makes one in
   `~/.anyread-signing` if there is none. Keep a backup of that folder in a
   safe place: GitHub never shows a saved secret again.
3. **Save it in the environment**, with the GitHub CLI signed in:

```bash
cd ~/.anyread-signing
base64 < anyread.keystore | gh secret set SIGNING_KEYSTORE_BASE64 --env release --repo sudo-py-dev/anyread
gh secret set SIGNING_PASSWORD --env release --repo sudo-py-dev/anyread < keystore-password.txt
keytool -exportcert -keystore anyread.keystore -alias anyread -storepass:file keystore-password.txt \
  | sha256sum | cut -d' ' -f1 | gh variable set SIGNING_CERT_SHA256 --env release --repo sudo-py-dev/anyread
```

On a Mac, write `shasum -a 256` in place of `sha256sum`.

Without `--env release` the key would be open to every workflow in the
repository, so the Release workflow refuses to run if it finds it there.

## Once: protect the repository

In Settings:

- **Rules, for `main`:** require a pull request and the CI check
  `test-and-build`, and block force pushes and deletion. Working alone, set
  0 approvals.
- **Rules, for tags `v*`:** block updates and deletion.
- **General, Releases:** turn on immutable releases.
- **Actions, General:** require approval for all outside contributors, and
  give workflows read-only permissions.

## Each release

1. On `main`, set `VERSION_NAME` in `build.sh`, and `versionName` and a
   higher `versionCode` in `AndroidManifest.xml`.
2. Add `docs/releases/<version>.md`.
3. On GitHub, open Actions, Release, Run workflow, and type the version.
   Tick the draft box to look it over before others can see it.
4. When the build is ready, GitHub asks you to approve the `sign` job. Check
   that you started this run yourself, then approve it.

The APK is published as `AnyRead.apk` in every release, so
`releases/latest/download/AnyRead.apk` always downloads the newest one.
0.0.1 was published as `AnyRead-v0.0.1.apk`, and the website links to that
name: when the next version is out, change it there to `AnyRead.apk`.

A version that is already released is refused, never replaced.
