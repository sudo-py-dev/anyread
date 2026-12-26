package com.sudopydev.anyread

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

private fun androidStrings(folder: String): List<Element> {
    val file = File("res/$folder/strings.xml")
    val entries = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(file).getElementsByTagName("string")
    return (0 until entries.length).map { entries.item(it) as Element }
}

private val translations by lazy {
    listOf("values", "values-iw").map { folder ->
        androidStrings(folder).associate { node ->
            val xml = node.textContent
            node.getAttribute("name") to xml.removeSurrounding("\"")
                .replace("\\n", "\n").replace("\\\"", "\"")
        }
    }
}

fun selectTestLanguage(hebrew: Boolean) {
    val catalog = translations[if (hebrew) 1 else 0]
    Strings.install(hebrew, catalog::getValue)
}

fun stringResourceParity(): Boolean = translations[0].keys == translations[1].keys

fun localizationTests() {
    val english = androidStrings("values")
    val hebrew = androidStrings("values-iw")
    val englishNames = english.map { it.getAttribute("name") }
    val hebrewNames = hebrew.map { it.getAttribute("name") }
    check(englishNames.size == englishNames.toSet().size, "no duplicate English string resources")
    check(hebrewNames.size == hebrewNames.toSet().size, "no duplicate Hebrew string resources")
    eq(englishNames.toSet(), hebrewNames.toSet(), "Hebrew has every English string resource")
    val dynamic = setOf("binaryTitle", "binaryBody", "lossyTitle", "lossyBody", "incompleteTitle",
        "incompleteBody", "restoreLostTitle", "restoreLostBody", "changelogBody", "legalBody", "helpBody")
    val literalKey = Regex("""Strings\["([A-Za-z0-9]+)"]""")
    val keys = allSources().flatMap { file -> literalKey.findAll(file.readText()).map { it.groupValues[1] }.toList() }.toSet()
    val formatNames = Detect.Kind.entries.map { it.nameKey }
    for (key in keys + dynamic + formatNames) {
        val res = Strings.resourceName(key)
        check(translations.all { catalog -> !catalog[res].isNullOrBlank() }, "UI copy $key resolves in both languages")
    }
    val placeholder = Regex("""%(?:[1-9]\d*\$)?[ds]""")
    for (name in englishNames) {
        val formats = translations.map { catalog -> placeholder.findAll(catalog.getValue(name)).map { it.value }.sorted().toList() }
        eq(formats[0], formats[1], "$name keeps its format arguments in Hebrew")
    }
    for (name in listOf("copy_open", "copy_settings", "copy_save_failed_body", "copy_help_body")) {
        check(name in englishNames && name in hebrewNames, "$name is an Android string in both languages")
    }
}
