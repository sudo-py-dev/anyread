package com.sudopydev.anyread

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

private fun androidStrings(folder: String): List<Element> {
    val file = File("res/$folder/strings.xml")
    val entries = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(file).getElementsByTagName("string")
    return (0 until entries.length).map { entries.item(it) as Element }
}

fun localizationTests() {
    val english = androidStrings("values")
    val hebrew = androidStrings("values-iw")
    val englishNames = english.map { it.getAttribute("name") }
    val hebrewNames = hebrew.map { it.getAttribute("name") }
    check(englishNames.size == englishNames.toSet().size, "no duplicate English string resources")
    check(hebrewNames.size == hebrewNames.toSet().size, "no duplicate Hebrew string resources")
    eq(englishNames.toSet(), hebrewNames.toSet(), "Hebrew has every English string resource")
    for (name in listOf("copy_open", "copy_settings", "copy_save_failed_body", "copy_help_body")) {
        check(name in englishNames && name in hebrewNames, "$name is an Android string in both languages")
    }
}
