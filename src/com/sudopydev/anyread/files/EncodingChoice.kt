package com.sudopydev.anyread

/**
 * Encoding choice (Settings only, never in the three-dots
 * menu). The persisted choice is the default for NEW files (and
 * shared-text buffers). An existing file keeps its detected encoding
 * on save unless the user changes the choice in Settings while that
 * document is the current one; then the document converts on save
 * (marked dirty, strict encode, unmappable = honest dialog).
 * UTF-16/32 choices write a BOM so the result is self-identifying;
 * UTF-8 BOM is its own explicit choice.
 */
object EncodingChoice {
    val ids = listOf(
        "UTF-8", "UTF-8-BOM", "UTF-16LE", "UTF-16BE",
        "UTF-32LE", "UTF-32BE", "windows-1255", "ISO-8859-8",
        "windows-1252")
    fun normalize(v: String?): String = v?.takeIf { it in ids } ?: "UTF-8"
    fun label(id: String): String = when (normalize(id)) {
        "UTF-8-BOM" -> "UTF-8 BOM"
        "UTF-16LE" -> "UTF-16 LE"
        "UTF-16BE" -> "UTF-16 BE"
        "UTF-32LE" -> "UTF-32 LE"
        "UTF-32BE" -> "UTF-32 BE"
        else -> normalize(id)
    }
    fun charsetName(id: String): String =
        if (normalize(id) == "UTF-8-BOM") "UTF-8" else normalize(id)
    fun bom(id: String): Boolean = normalize(id) in setOf(
        "UTF-8-BOM", "UTF-16LE", "UTF-16BE", "UTF-32LE", "UTF-32BE")
    /** Choice id matching a detected (charset, bom) pair. */
    fun fromDetected(charset: String, bom: Boolean): String = when {
        charset.equals("UTF-8", true) && bom -> "UTF-8-BOM"
        charset.equals("UTF-8", true) -> "UTF-8"
        charset.equals("UTF-16LE", true) -> "UTF-16LE"
        charset.equals("UTF-16BE", true) -> "UTF-16BE"
        charset.equals("UTF-32LE", true) -> "UTF-32LE"
        charset.equals("UTF-32BE", true) -> "UTF-32BE"
        charset.equals("windows-1255", true) -> "windows-1255"
        charset.equals("ISO-8859-8", true) -> "ISO-8859-8"
        charset.equals("windows-1252", true) -> "windows-1252"
        else -> "UTF-8"
    }
    /** True when applying [id] to a (charset, bom) doc changes nothing. */
    fun same(id: String, charset: String, bom: Boolean): Boolean =
        charsetName(id).equals(charset, true) && bom(id) == bom
}
