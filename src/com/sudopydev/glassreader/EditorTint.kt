package com.sudopydev.glassreader

import android.text.Spannable
import android.text.style.ForegroundColorSpan
import android.widget.EditText

// Precompiled tint patterns: compiled once, not per debounce tick.
private val TINT_JSON_KEY = Regex("\"(?:\\\\.|[^\"\\\\])*\"\\s*:")
private val TINT_JSON_STR = Regex(":\\s*(\"(?:\\\\.|[^\"\\\\])*\")")
private val TINT_JSON_NUM = Regex("\\b-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?\\b")
private val TINT_JSON_KW = Regex("\\b(?:true|false|null)\\b")
private val TINT_MD_HEAD = Regex("(?m)^#{1,6}\\s.*$")
private val TINT_MD_BOLD = Regex("\\*\\*[^*]+\\*\\*")
private val TINT_MD_CODE = Regex("`[^`\\n]+`")
private val TINT_MD_LINK = Regex("\\[[^\\]]+\\]\\([^)]+\\)")
private val TINT_MD_QUOTE = Regex("(?m)^>.*$")
private val TINT_XML_COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
private val TINT_XML_TAG = Regex("</?[A-Za-z][\\w:.-]*")
private val TINT_XML_ATTR = Regex("\\s[\\w:.-]+(?==)")
private val TINT_XML_STR = Regex("\"[^\"]*\"")
private val TINT_CODE_COMMENT = Regex("//[^\\n]*|#[^\\n]*")
private val TINT_CODE_STR = Regex("\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'")
private val TINT_CODE_NUM = Regex("\\b\\d+(?:\\.\\d+)?\\b")
private val TINT_CODE_KW = Regex(
    "\\b(?:fun|val|var|class|object|interface|return|if|else|when|for|while|import|package|public|private|static|void|int|function|const|let|new|try|catch|throw|def|print|async|await)\\b")

fun MainActivity.applySyntaxTint(edit: EditText, kind: Detect.Kind) {
    val s = edit.text ?: return
    // Bounded window only: big files tint the head/visible range,
    // never a full-text regex scan on the UI thread.
    val limit = minOf(s.length, LoadPolicy.TINT_MAX_CHARS)
    s.getSpans(0, limit, ForegroundColorSpan::class.java).forEach { s.removeSpan(it) }
    val text = s.subSequence(0, limit).toString()
    fun span(start: Int, end: Int, color: Int) {
        if (start < end && end <= s.length) {
            s.setSpan(ForegroundColorSpan(color), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    fun regexSpan(pattern: Regex, color: Int, group: Int = 0) {
        try {
            for (m in pattern.findAll(text)) {
                val g = m.groups[group] ?: continue
                span(g.range.first, g.range.last + 1, color)
            }
        } catch (e: Exception) { }
    }
    when (kind) {
        Detect.Kind.JSON -> {
            regexSpan(TINT_JSON_KEY, pal.codeKey)
            regexSpan(TINT_JSON_STR, pal.codeString, 1)
            regexSpan(TINT_JSON_NUM, pal.codeNumber)
            regexSpan(TINT_JSON_KW, pal.codeKeyword)
        }
        Detect.Kind.MARKDOWN -> {
            regexSpan(TINT_MD_HEAD, pal.codeKey)
            regexSpan(TINT_MD_BOLD, pal.codeKeyword)
            regexSpan(TINT_MD_CODE, pal.codeString)
            regexSpan(TINT_MD_LINK, pal.codeNumber)
            regexSpan(TINT_MD_QUOTE, pal.codeComment)
        }
        Detect.Kind.XML, Detect.Kind.HTML, Detect.Kind.SVG -> {
            regexSpan(TINT_XML_COMMENT, pal.codeComment)
            regexSpan(TINT_XML_TAG, pal.codeKey)
            regexSpan(TINT_XML_ATTR, pal.codeKeyword)
            regexSpan(TINT_XML_STR, pal.codeString)
        }
        Detect.Kind.CODE, Detect.Kind.LOG, Detect.Kind.CSV -> {
            regexSpan(TINT_CODE_COMMENT, pal.codeComment)
            regexSpan(TINT_CODE_STR, pal.codeString)
            regexSpan(TINT_CODE_NUM, pal.codeNumber)
            regexSpan(TINT_CODE_KW, pal.codeKeyword)
        }
        else -> { }
    }
}
