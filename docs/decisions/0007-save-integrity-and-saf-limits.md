# ADR 0007: Save integrity within SAF limits

Status: accepted

## Context

Saving is where a text editor can destroy data. The failure modes are
mundane and all happened or nearly happened: edits made during a save
marked as saved; two saves racing; a write truncating the original and
then failing; characters silently replaced with `?` when the file's
charset cannot represent them; an external change overwritten without a
word; a dirty document discarded by a new intent or process death.

The platform constraint: files are reached through the Storage Access
Framework (ADR 0002). SAF generally offers no temp-file-and-rename, so the
classic atomic-replace guarantee is unavailable for most providers.

## Decision

Make save honest and conservative rather than atomic-but-faked:

- The dirty baseline is the **saved snapshot**; dirty is recomputed
  against its fingerprint when a save completes, so edits during the save
  remain dirty.
- One write in flight, enforced by a save gate; further save requests
  queue and re-run with the latest text.
- Writes are chunked, flushed, and **verified** (reported size vs. bytes
  written). Any failure keeps the document dirty and offers Retry or
  Save-a-copy. Success is never claimed on a failed or unverified write.
- Encoding is strict: unmappable characters are an error with a UTF-8
  copy option, never `?`. Charset and BOM detected on open are preserved.
- Size/mtime are checked before overwriting; an external modification
  warns first.
- Dirty documents guard every exit: back, new intent, and recreation all
  confirm or restore. Instance state carries dirty text up to 200k
  characters; beyond that it restores the file plus a dirty flag and an
  honest notice instead of pretending.
- Save-over is blocked when it cannot be safe: streaming prefix (ADR
  0005), incomplete load, or binary content opened as text. Save-a-copy
  remains available in those states.

## Consequences

- The app never reports "saved" for text that is not on disk, and the
  common races (edit-during-save, double-save, external change) are
  handled structurally.
- A crash or power loss mid-write can still leave a truncated file,
  because SAF gives no atomic replace. The README states this plainly and
  tells users to keep backups of irreplaceable documents.
- Verification depends on the provider reporting size truthfully; where it
  does not, the app errs toward keeping the document dirty.
- Strict encoding can block a save that a lenient editor would complete
  with `?` substitutions. That friction is intentional: silent data loss
  is worse than a dialog.
- More states to test (queued saves, failed verify, external change,
  oversize dirty restore) — covered by JVM tests on the save policy, with
  per-provider SAF behavior still needing device verification.
