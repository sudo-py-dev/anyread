# ADR 0002: Fully offline, zero permissions

Status: accepted

## Context

Document viewers are a privacy-sensitive category: the files people open —
contracts, statements, IDs, medical records — are exactly the ones that
should not leave the device. Typical viewers request broad storage access,
internet for ads/analytics/cloud conversion, and accounts. Each permission
is both a risk and a reason for a user to distrust the app.

Android's Storage Access Framework and intent system already provide a
permission-free path: the user picks a file, or another app hands one over,
and the grant covers exactly that document.

## Decision

Declare **zero permissions** in the manifest — no `INTERNET`, no storage,
nothing. All file access goes through SAF and intents (`VIEW`, `EDIT`,
`SEND`, `SEND_MULTIPLE`). There is no network code, no account, no
analytics, no ads. Recents use persistable URI grants the user already
approved by opening the file. A document leaves the device only through the
system share sheet at the user's explicit tap.

## Consequences

- Privacy is enforced by the OS, not by policy: without `INTERNET` the app
  cannot phone home even if a future bug tried.
- Install friction disappears — there is no permission prompt to explain.
- Features that need the network are off the table by design: no cloud
  sync, no remote rendering/conversion, no fetching remote images in HTML
  (they become placeholders), no update checks.
- File access is limited to what SAF grants: no browsing arbitrary paths,
  write-back depends on the provider honoring the grant, and atomic
  temp-file replace is generally unavailable (see ADR 0007).
- Some platform conveniences that require permissions (e.g. broad media
  access) are simply not available; the picker is the way in.
