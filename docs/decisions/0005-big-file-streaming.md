# ADR 0005: Big files stream in parts

Status: accepted

## Context

Text files people actually open — logs, CSV exports, JSON dumps — can be
tens of megabytes. Reading one whole on the UI thread freezes the app;
reading it whole anywhere risks OOM once it lands in an editable text
buffer with undo history and syntax tinting. Refusing large files outright
fails the "open the file I tapped" promise; opening them naively fails
worse, and saving a partially loaded file would silently truncate the
original.

## Decision

- Text files load **in parts** off the UI thread and append to the editor
  in coalesced chunks, so the document is readable while the rest streams
  in. A 64 MB cap bounds total size; files known to exceed it are refused
  up front with a clear message.
- While streaming, Save, Save As, and Share are blocked — the in-memory
  text is a prefix, and writing it back would destroy the tail.
- Leaving mid-stream asks for confirmation first and cancels the stream
  only on confirm, never before the dialog.
- A mid-stream failure keeps the editor and any edits, marks the document
  incomplete, blocks save-over, and still allows Save-a-copy of what
  loaded.
- Related bounds apply elsewhere: office entry/total/sheet/slide caps with
  cancellation, a 2M-character preview cap, PDF bitmap caps, bounded undo,
  and search match caps. Unknown-size PDFs are not read into memory to
  check size; the file descriptor goes to the renderer and bitmap caps
  bound render memory.

## Consequences

- Large logs and exports open progressively instead of freezing or
  crashing, and the dangerous operation (saving a prefix) is impossible
  rather than merely warned about.
- The editor must tolerate text growing underneath the user: appends use a
  light path, dirty tracking is incremental, and direction detection works
  on a bounded sample.
- Streaming state complicates every exit path (back, new intent, rotation,
  process death); each must decide what "the document" is at that moment.
- The 64 MB cap is a hard refusal for bigger files. That is a deliberate
  trade: predictable memory over universal opening.
- Real large-file feel (append jank, scroll, tint cost) is unverified on
  device; the bounds are conservative until measured.
