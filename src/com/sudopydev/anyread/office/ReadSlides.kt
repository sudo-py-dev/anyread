package com.sudopydev.anyread

import com.sudopydev.anyread.Office.Doc
import com.sudopydev.anyread.Office.ParseException
import com.sudopydev.anyread.Office.Slide

internal fun Office.parsePptx(bytes: ByteArray, cancelled: () -> Boolean = { false }): Doc =
    parsePptxParts(unzip(bytes, cancelled = cancelled), cancelled)

internal fun Office.parsePptxParts(parts: Map<String, ByteArray>,
                   cancelled: () -> Boolean = { false }): Doc {
    val slidePaths = parts.keys
        .filter { Regex("ppt/slides/slide\\d+\\.xml").matches(it) }
        .sortedBy { Regex("\\d+").find(it.substringAfterLast('/'))?.value?.toIntOrNull() ?: 0 }
    if (slidePaths.isEmpty()) throw ParseException("Presentation has no readable slides")
    val slides = slidePaths.take(OfficeCaps.MAX_SLIDES).mapIndexed { i, path ->
        if (cancelled()) throw InterruptedException()
        val xml = parts.getValue(path).toString(Charsets.UTF_8)
        val paras = Regex("<(?:\\w+:)?p$OPEN_ATTRS>(.*?)</(?:\\w+:)?p>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).map { tagText(it.groupValues[1], "t").joinToString("") }
            .filter { it.isNotBlank() }.take(500).toList()
        Slide(i + 1, paras.firstOrNull() ?: "", paras.drop(1))
    }
    return Doc(slides, truncated = slidePaths.size > OfficeCaps.MAX_SLIDES)
}
