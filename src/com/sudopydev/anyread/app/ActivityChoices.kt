package com.sudopydev.anyread

internal class ChoiceCache {
    // Prefs cached in memory after first read (cold start + hot paths
    // never re-read SharedPreferences); setters update cache + disk.
    internal var cacheTheme: String? = null
    internal var cacheDarkStyle: String? = null
    internal var cacheLang: String? = null
    internal var cacheFont: Float? = null
    internal var cacheWrap: Boolean? = null
    internal var cacheLineNumbers: Boolean? = null
    internal var cacheEncoding: String? = null
}

/** Persisted encoding choice (Settings only): default for
 *  new files; a change queues conversion of the current doc. */
var MainActivity.encodingMode: String
    get() = choiceCache.cacheEncoding ?: EncodingChoice.normalize(
        prefs.getString("encoding", null)).also { choiceCache.cacheEncoding = it }
    set(v) {
        val next = EncodingChoice.normalize(v)
        if (next == encodingMode) return
        choiceCache.cacheEncoding = next
        prefs.edit().putString("encoding", next).apply()
        val doc = lastEditorUri
        if (doc != null) {
            if (EncodingChoice.same(next, lastEditorCharset, lastEditorBom)) {
                pendingConversionUri = null; pendingConversionChoice = null
            } else {
                pendingConversionUri = doc; pendingConversionChoice = next
            }
        }
    }
var MainActivity.themeMode: String
    get() = choiceCache.cacheTheme ?: SettingsLogic.normalizeTheme(
        prefs.getString("theme", "system")).also { choiceCache.cacheTheme = it }
    set(v) { choiceCache.cacheTheme = SettingsLogic.normalizeTheme(v)
        prefs.edit().putString("theme", choiceCache.cacheTheme).apply() }
// Dark background style: "grey" sampled #1E1E1E (default)
// or "black" true black. Applies whenever effective theme is dark.
var MainActivity.darkStyle: String
    get() = choiceCache.cacheDarkStyle ?: SettingsLogic.normalizeDarkStyle(
        prefs.getString("darkStyle", "grey")).also { choiceCache.cacheDarkStyle = it }
    set(v) { choiceCache.cacheDarkStyle = SettingsLogic.normalizeDarkStyle(v)
        prefs.edit().putString("darkStyle", choiceCache.cacheDarkStyle).apply() }
// Language: "system" | "en" | "he". No saved choice means System.
var MainActivity.langMode: String
    get() = choiceCache.cacheLang ?: SettingsLogic.normalizeLang(
        prefs.getString("lang", null)).also { choiceCache.cacheLang = it }
    set(v) { choiceCache.cacheLang = SettingsLogic.normalizeLang(v)
        prefs.edit().putString("lang", choiceCache.cacheLang).apply() }

private fun systemHebrew(): Boolean {
    val l = java.util.Locale.getDefault().language
    return l == "he" || l == "iw"
}
fun MainActivity.applyLanguage() {
    installAndroidStrings(this, SettingsLogic.hebrewFor(langMode, systemHebrew()))
}
var MainActivity.fontSizeSp: Float
    get() = choiceCache.cacheFont ?: EditorGuard.clampFontSp(
        prefs.getFloat("fontSize", 15f)).also { choiceCache.cacheFont = it }
    set(v) { choiceCache.cacheFont = v; prefs.edit().putFloat("fontSize", v).apply() }
var MainActivity.wrapDefault: Boolean
    get() = choiceCache.cacheWrap ?: prefs.getBoolean("wrap", true).also { choiceCache.cacheWrap = it }
    set(v) { choiceCache.cacheWrap = v; prefs.edit().putBoolean("wrap", v).apply() }
var MainActivity.lineNumbers: Boolean
    get() = choiceCache.cacheLineNumbers
        ?: prefs.getBoolean("lineNumbers", true).also { choiceCache.cacheLineNumbers = it }
    set(v) { choiceCache.cacheLineNumbers = v
        prefs.edit().putBoolean("lineNumbers", v).apply() }
