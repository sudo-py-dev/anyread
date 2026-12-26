package com.sudopydev.anyread

/** Attributes of an element that HAS content. The last character
 *  can't be '/', so a self-closing sibling (`<c r="A1" s="1"/>`,
 *  `<w:p/>`, `<row/>`) is never read as an opening tag that
 *  swallows the element after it. */
internal const val OPEN_ATTRS = "(?:\\s(?:[^>]*[^/>])?)?"

private fun codePoint(code: Int?): String =
    if (code != null && Character.isValidCodePoint(code) && code != 0)
        String(Character.toChars(code)) else ""

internal fun Office.xmlUnescape(s: String): String {
    if (!s.contains('&')) return s
    val named = s.replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'")
    val hexDone = HEX_ENTITY.replace(named) {
        codePoint(it.groupValues[1].toIntOrNull(16))
    }
    val out = DEC_ENTITY.replace(hexDone) {
        codePoint(it.groupValues[1].toIntOrNull())
    }
    return out.replace("&amp;", "&")
}

/** Built once each: a sheet asks for the same few in every cell. */
private val tagPatterns = java.util.concurrent.ConcurrentHashMap<String, Regex>()
private val attrPatterns = java.util.concurrent.ConcurrentHashMap<String, Regex>()

internal fun Office.tagText(xml: String, local: String): List<String> =
    tagPatterns.getOrPut(local) {
        Regex("<(?:\\w+:)?$local$OPEN_ATTRS>(.*?)</(?:\\w+:)?$local>", RegexOption.DOT_MATCHES_ALL) }
        .findAll(xml).map { xmlUnescape(stripTags(it.groupValues[1])) }.toList()

private val HEX_ENTITY = Regex("&#x([0-9a-fA-F]+);")
private val DEC_ENTITY = Regex("&#(\\d+);")
private val TAG_RE = Regex("<[^>]+>")
internal fun Office.stripTags(s: String): String = s.replace(TAG_RE, "")

internal fun Office.attr(tag: String, local: String): String? =
    attrPatterns.getOrPut(local) {
        Regex("(?:^|\\s)(?:\\w+:)?$local\\s*=\\s*\"([^\"]*)\"") }.find(tag)?.groupValues?.get(1)?.let { xmlUnescape(it) }
