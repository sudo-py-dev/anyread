package com.sudopydev.anyread

/**
 * Replace every element named in [names] (tag + content up to its
 * first closing tag, or the lone tag when it is never closed) with
 * [replacement]. One forward scan with a remembered closing-tag
 * position per name, so a file of unclosed tags stays linear.
 */
internal fun replaceElements(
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
