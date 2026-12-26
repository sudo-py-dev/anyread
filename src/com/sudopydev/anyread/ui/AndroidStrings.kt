package com.sudopydev.anyread

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** A localized resource context; never retain an Activity in the shared catalog. */
@SuppressLint("DiscouragedApi") // The existing shell build shares logical keys with plain JVM code.
fun installAndroidStrings(context: Context, hebrew: Boolean) {
    val app = context.applicationContext
    val config = Configuration(app.resources.configuration).apply {
        setLocale(if (hebrew) Locale.forLanguageTag("he") else Locale.ENGLISH)
    }
    val resources = app.createConfigurationContext(config).resources
    val packageName = app.packageName
    val cache = ConcurrentHashMap<String, String>()
    Strings.install(hebrew) { name ->
        cache.getOrPut(name) {
            val id = resources.getIdentifier(name, "string", packageName)
            check(id != 0) { "Missing string resource: $name" }
            resources.getString(id)
        }
    }
}
