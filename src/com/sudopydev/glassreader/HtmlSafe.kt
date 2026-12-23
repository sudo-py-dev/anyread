package com.sudopydev.glassreader

/**
 * Safe HTML preparation, pure JVM (unit-tested). Defense in depth:
 * the WebView also runs with JavaScript disabled, no file/content access,
 * and every network request intercepted — this sanitizer is layer one.
 *
 * Removes active content (script/iframe/object/embed/form/meta-refresh/
 * base/link/frame/applet), event handlers, javascript:/vbscript:/
 * data:text/html URLs, srcset, external CSS (@import / url(http...)),
 * and remote media (replaced with a blocked placeholder). Inline CSS and
 * data: images survive. Injects a strict CSP + viewport.
 */
object HtmlSafe {

    data class Result(val html: String, val blocked: Int)

    const val CSP =
        "default-src 'none'; style-src 'unsafe-inline'; img-src data:; " +
        "font-src data:; media-src data:; base-uri 'none'; form-action 'none'"

    /** Removed together with their content. */
    private val activeTags = setOf(
        "script", "iframe", "object", "embed", "form", "frame", "frameset",
        "applet", "base", "link", "noscript", "template", "slot", "portal",
        "input", "button", "select", "textarea", "keygen", "source", "track"
    )
    private val mediaTags = setOf("audio", "video")

    /** Stripping one tag can splice a new one together
     *  (`<scr<script></script>ipt>`): repeat until stable, bounded. */
    private const val MAX_STRIP_PASSES = 8

    // Precompiled once: sanitize runs per preview render.
    private val META_RE = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val IMG_RE = Regex("<img\\b([^>]*)>", RegexOption.IGNORE_CASE)
    private val SVG_IMAGE_RE = Regex("<image\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val ATTR_RE = Regex(
        "\\s(on\\w+|srcset|background|poster|formaction|ping|manifest)\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)",
        RegexOption.IGNORE_CASE)
    private val HREF_RE = Regex(
        "\\s(href|xlink:href|action|cite|data)\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)",
        RegexOption.IGNORE_CASE)
    private val CTRL_RE = Regex("[\\u0000-\\u0020]")
    private val CSS_URL_RE = Regex(
        "url\\(\\s*(?!data:)['\"]?[^)]*\\)", RegexOption.IGNORE_CASE)
    private val IMPORT_RE = Regex("@import[^;]+;", RegexOption.IGNORE_CASE)
    private val EXPR_RE = Regex("expression\\s*\\([^)]*\\)", RegexOption.IGNORE_CASE)
    private val DOCTYPE_RE = Regex("^\\s*<!doctype", RegexOption.IGNORE_CASE)
    private val HTML_TAG_RE = Regex("<html\\b", RegexOption.IGNORE_CASE)

    /**
     * Replace every element named in [names] (tag + content up to its
     * first closing tag, or the lone tag when it is never closed) with
     * [replacement]. One forward scan with a remembered closing-tag
     * position per name, so a file of unclosed tags stays linear.
     */
    private fun replaceElements(
        html: String, names: Set<String>,
        replacement: (attrs: String, whole: String) -> String
    ): String {
        val out = StringBuilder(html.length)
        val closers = HashMap<String, Int>()
        fun closerAfter(name: String, from: Int): Int {
            val known = closers[name]
            if (known != null && (known < 0 || known >= from)) return known
            return html.indexOf("</$name", from, ignoreCase = true)
                .also { closers[name] = it }
        }
        var i = 0
        while (i < html.length) {
            val open = html.indexOf('<', i)
            if (open < 0) { out.append(html, i, html.length); break }
            out.append(html, i, open)
            val closing = html.startsWith("/", open + 1)
            val nameStart = if (closing) open + 2 else open + 1
            val nameLimit = minOf(html.length, nameStart + MAX_NAME + 1)
            val nameEnd = (nameStart until nameLimit)
                .firstOrNull { !html[it].isLetterOrDigit() } ?: maxOf(nameStart, nameLimit)
            val name = html.substring(nameStart, nameEnd).lowercase()
            if (name !in names) { out.append('<'); i = open + 1; continue }
            val tagEnd = html.indexOf('>', nameEnd)
            if (tagEnd < 0) { out.append("&lt;"); i = open + 1; continue }
            val close = if (closing || html[tagEnd - 1] == '/') -1
                else closerAfter(name, tagEnd + 1)
            val closeEnd = if (close < 0) -1 else html.indexOf('>', close)
            val end = if (closeEnd < 0) tagEnd + 1 else closeEnd + 1
            out.append(replacement(html.substring(nameEnd, tagEnd),
                html.substring(open, end)))
            i = end
        }
        return out.toString()
    }

    private const val MAX_NAME = 16

    fun sanitize(input: String, darkReader: Boolean = false): Result {
        val clean = clean(input)
        // Our head (CSP included) always comes FIRST, never injected at
        // the document's own <head>: that tag may only exist inside a
        // comment or string, which would leave the page without a CSP.
        // The parser folds the document's later <html>/<head> into ours.
        val fragment = !HTML_TAG_RE.containsMatchIn(clean.html)
        val doctype = if (fragment || DOCTYPE_RE.containsMatchIn(input))
            "<!DOCTYPE html>" else ""
        val body = if (fragment) "<body>${clean.html}</body></html>" else clean.html
        return Result("$doctype<html><head>${headFor(darkReader)}</head>$body",
            clean.blocked)
    }

    private fun headFor(darkReader: Boolean): String =
        "<meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
            "<meta http-equiv=\"Content-Security-Policy\" content=\"$CSP\">" +
            "<style>html{-webkit-text-size-adjust:100%}body{margin:0}" +
            "p,div,li,td,th,h1,h2,h3,h4,h5,h6,blockquote{unicode-bidi:plaintext}" +
            "pre,code{direction:ltr;unicode-bidi:isolate;text-align:left}" +
            "img,video,table{max-width:100%}pre{overflow-x:auto}" +
            (if (darkReader)
                "html{filter:invert(1) hue-rotate(180deg);background:#fff}" +
                "img,video,svg{filter:invert(1) hue-rotate(180deg)}"
             else "") +
            "</style>"

    /** Active content, remote references and handlers removed. */
    private fun clean(input: String): Result {
        var blocked = 0
        var html = input

        // 1-2. Active containers, form controls, media sources.
        for (pass in 1..MAX_STRIP_PASSES) {
            val before = html
            html = replaceElements(html, activeTags) { _, _ -> blocked++; "" }
            if (html == before) break
        }
        // 3. All meta (refresh/charset/viewport we re-inject our own) + title kept.
        blocked += META_RE.findAll(html).count()
        html = META_RE.replace(html, "")

        // 4. Audio/video: keep element shell only if src is data:, else drop.
        html = replaceElements(html, mediaTags) { attrs, whole ->
            val src = attrValue(attrs, "src")
            if (src != null && src.trim().lowercase().startsWith("data:")) whole
            else { blocked++; placeholder("media") }
        }

        // 5. Images: data: only; remote/local replaced with alt placeholder.
        html = IMG_RE.replace(html) { m ->
            val attrs = m.groupValues[1]
            val src = attrValue(attrs, "src")?.trim()
            val alt = attrValue(attrs, "alt")?.trim().orEmpty()
            when {
                src != null && src.lowercase().startsWith("data:image/") ->
                    "<img src=\"${escapeAttr(src)}\" alt=\"${escapeAttr(alt)}\" style=\"max-width:100%;height:auto\">"
                else -> { blocked++; placeholder(alt.ifBlank { "image" }) }
            }
        }
        // SVG <image> external refs
        html = SVG_IMAGE_RE.replace(html) { m ->
            val href = attrValue(m.value, "href") ?: attrValue(m.value, "xlink:href")
            if (href != null && href.trim().lowercase().startsWith("data:image/")) m.value
            else { blocked++; "" }
        }

        // 6. Dangerous attributes everywhere: on*, srcset, background,
        //    poster, formaction, xlink:href/href with bad schemes.
        blocked += ATTR_RE.findAll(html).count()
        html = ATTR_RE.replace(html, "")

        html = HREF_RE.replace(html) { m ->
            val raw = m.groupValues[2].trim('"', '\'')
            val v = raw.trim().lowercase()
                .replace(CTRL_RE, "")
            val bad = v.startsWith("javascript:") || v.startsWith("vbscript:") ||
                v.startsWith("data:text/html") || v.startsWith("data:application") ||
                v.startsWith("file:") || v.startsWith("content:")
            if (bad) { blocked++; "" } else m.value
        }
        // style attributes / style blocks: kill url(...) non-data + @import + expression
        blocked += CSS_URL_RE.findAll(html).count()
        html = CSS_URL_RE.replace(html, "url(data:,)")
        blocked += IMPORT_RE.findAll(html).count()
        html = IMPORT_RE.replace(html, "")
        blocked += EXPR_RE.findAll(html).count()
        html = EXPR_RE.replace(html, "")

        return Result(html, blocked)
    }

    /** Wrap an SVG document as a safe HTML page (script etc. stripped). */
    fun sanitizeSvg(input: String, darkReader: Boolean = false): Result {
        val inner = clean(input)
        val page = "<!DOCTYPE html><html><head>" +
            "<meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
            "<meta http-equiv=\"Content-Security-Policy\" content=\"$CSP\">" +
            "<style>body{margin:0;display:flex;align-items:center;justify-content:center;" +
            "min-height:100vh}svg{max-width:100vw;max-height:100vh;width:auto;height:auto}" +
            (if (darkReader) "html{filter:invert(1) hue-rotate(180deg);background:#fff}" else "") +
            "</style></head><body>${inner.html}</body></html>"
        return Result(page, inner.blocked)
    }

    private fun placeholder(label: String): String =
        "<span style=\"display:inline-block;padding:10px 14px;border:1px dashed #888;" +
            "border-radius:10px;color:#888;font:14px sans-serif\">🖼 ${escapeHtml(label)}</span>"

    private fun attrValue(attrs: String, name: String): String? {
        val re = Regex(
            "(?:^|\\s)${Regex.escape(name)}\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))",
            RegexOption.IGNORE_CASE)
        val m = re.find(attrs) ?: return null
        return m.groupValues[1].ifEmpty { m.groupValues[2].ifEmpty { m.groupValues[3] } }
    }

    private fun escapeAttr(s: String): String =
        s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")

    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;")
}
