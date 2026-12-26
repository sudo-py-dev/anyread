# ADR 0003: Single design-token source, sampled palette

Status: accepted

## Context

Early iterations drifted: greys that almost matched, pills a few dp too
tall, one screen's spacing disagreeing with another's. "Clean" turned out
to be a precise, measurable property of the reference UI the design follows
(exact background, surface, hairline, and secondary-text values) and
eyeballing hex codes kept missing it. Hard-coded values scattered across
screens made every correction a hunt.

## Decision

- All visual constants (colors, spacing, radius, type sizes, icon and
  component sizes, alpha, motion durations) live in one file,
  `Tokens.kt` and `Palette.kt`, and are referenced everywhere else.
- Palette values are **sampled programmatically** from reference
  screenshots (region medians, dominant-color histograms), not picked by
  eye. Current dark palette, for example: background `#1E1E1E`, surface
  `#2C2C2E`, stroke `#4B4B4D`, secondary text `#98989C`, with a true-black
  `#000000` variant.
- Grep-based tests enforce the rule: a raw hex color, literal dp value, or
  literal duration outside `Tokens.kt` fails the test suite.
- Component behavior follows Material 3 guidance where it counts: one
  filled primary per screen, icon-only buttons only for familiar actions
  (with content description and tooltip), ≥48 dp touch targets.

- **Readability wins over sampling.** Text a user has to read keeps at least
  4.5:1 contrast on every surface it sits on; tests compute it from the
  tokens. The reference's dimmest grey reached 2.4:1, so it is used only for
  decorative glyphs (`glyphDim`), and light secondary text and the red are
  slightly darker than sampled.

## Consequences

- A design correction is a one-line token change that propagates
  everywhere, instead of a sweep through every screen.
- Screens cannot silently drift apart; the grep guards catch regressions
  at test time.
- The palette matches the reference measurably, and re-sampling a new
  reference is a script run, not an argument.
- Token discipline has a cost: genuinely one-off values must still be
  named and added to `Tokens.kt`, which is friction by design.
- Sampling inherits the reference's quirks (e.g. near-duplicate greys);
  values are consolidated deliberately when that happens, and the sampled
  record is kept so the choice is auditable.
