# ADR 0006: RTL with physical overlay anchoring

Status: accepted

## Context

ClearRead is bilingual English/Hebrew with full RTL. Two classes of bug
kept recurring:

1. **Menus on the wrong side.** An overlay container inherited the RTL
   layout direction, so physical margins were mirrored and a menu anchored
   to the right edge appeared on the left (and vice versa).
2. **Content flipped by UI language.** The editor gutter followed the UI
   direction, so an English file in a Hebrew UI got its line numbers on
   the right, drifting from the text.

Android's start/end abstraction is right for layout that should mirror,
and wrong for geometry that is already computed in physical pixels.

## Decision

- **Overlays are physical.** Menus and dialogs live in a forced-LTR
  overlay layer and are positioned with physical anchor math (anchor
  bounds, screen edges, content width clamped to 200–280 dp). The same
  rule applies to any custom-drawn indicator positioned by coordinates,
  e.g. the segmented-control pill.
- **UI direction and content direction are separate.** UI language drives
  chrome layout centrally, and labels are forced to the UI direction. The
  editor gutter side follows the *content* (majority of strong letters,
  tie broken by first strong character, UI direction when empty), numbers
  align toward the text, and each paragraph gets its own direction.
- Filenames are LTR-embedded so mixed-direction names render in order.
- Dialogs mirror as a whole in RTL (button order included); the
  open-up/close-down motion standard is direction-independent.

## Consequences

- Menus open next to the button that summoned them, in both languages —
  the single most visible RTL bug class is closed structurally, not by
  patching coordinates per screen.
- Mixed-language documents read correctly regardless of UI language,
  which is the common case for Hebrew users opening English files.
- Developers must know which of the two systems they are in: start/end
  for mirroring layout, physical pixels for anchored geometry. Mixing
  them reintroduces the bug; this ADR is the reference.
- Direction detection is heuristic (strong-letter majority); a file that
  starts with a short opposite-direction header can pick the "wrong"
  gutter side until content dominates. Accepted: it is stable, testable,
  and right for the overwhelmingly common case.
