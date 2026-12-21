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

    private val activeTags = listOf(
        "script", "iframe", "object", "embed", "form", "frame", "frameset",
        "applet", "base", "link", "noscript", "template", "slot", "portal"
    )
    private val voidActive = listOf(
        "input", "button", "select", "textarea", "keygen", "source", "track"
    )


    // Precompiled once: sanitize runs per preview render.
    private val META_RE = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val MEDIA_RE = Regex(
        "<(audio|video)\\b([^>]*)>.*?</\\1\\s*>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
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
    private val HTML_TAG_RE = Regex("<html\\b", RegexOption.IGNORE_CASE)
    private val HEAD_TAG_RE = Regex("<head\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val HTML_OPEN_RE = Regex("<html\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val BODY_RE = Regex("<body[^>]*>(.*)</body>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ACTIVE_RES = activeTags.map { tag ->
        Triple(
            Regex("<$tag\\b[^>]*>.*?</$tag\\s*>",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
            Regex("<$tag\\b[^>]*/>", RegexOption.IGNORE_CASE),
            Regex("</?$tag\\b[^>]*>", RegexOption.IGNORE_CASE))
    }
    private val VOID_RES = voidActive.map { tag ->
        Regex("<$tag\\b[^>]*>(?:.*?</$tag\\s*>)?",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    }

    fun sanitize(input: String, darkReader: Boolean = false): Result {
        var blocked = 0
        var html = input

        // 1. Active container elements, with their content.
        for ((re, selfClose, lone) in ACTIVE_RES) {
            blocked += re.findAll(html).count()
            html = re.replace(html, "")
            blocked += selfClose.findAll(html).count()
            html = selfClose.replace(html, "")
            blocked += lone.findAll(html).count()
            html = lone.replace(html, "")
        }
        // 2. Form controls / media sources (void or paired).
        for (re in VOID_RES) {
            blocked += re.findAll(html).count()
            html = re.replace(html, "")
        }
        // 3. All meta (refresh/charset/viewport we re-inject our own) + title kept.
        blocked += META_RE.findAll(html).count()
        html = META_RE.replace(html, "")

        // 4. Audio/video: keep element shell only if src is data:, else drop.
        html = MEDIA_RE.replace(html) { m ->
            val src = attrValue(m.groupValues[2], "src")
            if (src != null && src.trim().lowercase().startsWith("data:")) m.value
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

        // 7. Wrap fragments, inject CSP + viewport (+ optional dark reader).
        val head = "<meta charset=\"utf-8\">" +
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
        val hasHtml = HTML_TAG_RE.containsMatchIn(html)
        val hasHead = HEAD_TAG_RE.containsMatchIn(html)
        val out = when {
            hasHtml && hasHead ->
                HEAD_TAG_RE.replace(html) { it.value + head }
            hasHtml ->
                HTML_OPEN_RE.replace(html) { it.value + "<head>$head</head>" }
            else -> "<!DOCTYPE html><html><head>$head</head><body>$html</body></html>"
        }
        return Result(out, blocked)
    }

    /** Wrap an SVG document as a safe HTML page (script etc. stripped). */
    fun sanitizeSvg(input: String, darkReader: Boolean = false): Result {
        val inner = sanitize(input, darkReader)
        val body = BODY_RE.find(inner.html)?.groupValues?.get(1) ?: inner.html
        val page = "<!DOCTYPE html><html><head>" +
            "<meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
            "<meta http-equiv=\"Content-Security-Policy\" content=\"$CSP\">" +
            "<style>body{margin:0;display:flex;align-items:center;justify-content:center;" +
            "min-height:100vh}svg{max-width:100vw;max-height:100vh;width:auto;height:auto}" +
            (if (darkReader) "html{filter:invert(1) hue-rotate(180deg);background:#fff}" else "") +
            "</style></head><body>$body</body></html>"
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
