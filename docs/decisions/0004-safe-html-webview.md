# ADR 0004: Safe HTML rendering in a hardened WebView

Status: accepted

## Context

Users open HTML files — saved pages, exports, attachments — and expect them
to render, not show as source. Rendering HTML with a stock WebView is
rendering untrusted code: scripts, trackers, form posts, `file://` access,
and navigation traps. The app is offline and zero-permission (ADR 0002),
so a rendered page must not become a network or filesystem side channel.
Writing a full HTML/CSS renderer by hand is not realistic.

## Decision

Render HTML/XHTML/SVG in a WebView hardened in layers, with the plain-text
editor always one toggle away:

- JavaScript disabled; DOM storage off; file and content access off;
  mixed content never allowed; safe browsing on; downloads blocked.
- Every request is intercepted: only `data:` and `about:blank` pass.
  Remote images and resources become placeholders, with a visible
  blocked-content note.
- Before load, a sanitizer strips scripts, event handlers, `javascript:`
  URLs, iframes, objects, forms, and meta-refresh, and injects a CSP of
  `default-src 'none'` (inline styles and `data:` images still honored).
- External links never navigate in place; tapping one asks for
  confirmation, then hands off to the browser.
- Sanitizing runs off the UI thread with a 2M-character input cap; the
  WebView is reused while previewing and destroyed on leaving.
- A dark-reader toggle inverts the page for night reading.

## Consequences

- An HTML attachment can be read safely: it cannot run code, phone home,
  read local files, or silently redirect.
- Pages that depend on JavaScript or remote assets render incompletely —
  by design, and the UI says content was blocked rather than failing
  silently.
- Defense is layered (sanitizer + CSP + interception + settings), so one
  missed construct does not by itself open a hole.
- The sanitizer is ours to maintain; novel active-content constructs must
  be added to it, and the JVM tests around it are the safety net.
- WebView behavior still varies by OEM/version and needs on-device
  verification, which has not happened systematically yet.
