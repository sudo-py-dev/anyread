package com.sudopydev.anyread

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

fun privacyTests() {
    val manifest = File("AndroidManifest.xml").readText()
    check(manifest.contains("android:allowBackup=\"false\""), "no automatic app backup")
    check(manifest.contains("android:fullBackupContent=\"false\""), "no app backup before Android 12")
    val privacyRules = File("res/xml/data_extraction_rules.xml")
    check(privacyRules.isFile && manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""),
        "Android 12 and newer use explicit extraction rules")
    if (privacyRules.isFile) {
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(privacyRules)
        val privateDomains = setOf("root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref")
        for (mode in listOf("cloud-backup", "device-transfer")) {
            val exclusions = (xml.getElementsByTagName(mode).item(0) as Element).getElementsByTagName("exclude")
            val excluded = (0 until exclusions.length).map { exclusions.item(it) as Element }
                .filter { it.getAttribute("path") == "." }.map { it.getAttribute("domain") }.toSet()
            check(excluded.containsAll(privateDomains), "$mode excludes private app data")
        }
    }
}
