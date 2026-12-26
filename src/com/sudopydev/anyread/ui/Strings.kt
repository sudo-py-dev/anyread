package com.sudopydev.anyread

/** Shared copy lookup; the app provides Android resources for the selected language. */
object Strings {
    private data class Catalog(val hebrew: Boolean, val read: (String) -> String)

    @Volatile
    private var catalog: Catalog? = null // why: the app can switch languages without restarting.

    val hebrew: Boolean get() = catalog?.hebrew ?: false

    fun install(hebrew: Boolean, read: (String) -> String) {
        catalog = Catalog(hebrew, read)
    }

    operator fun get(key: String): String = requireNotNull(catalog).read(resourceName(key))

    fun resourceName(key: String): String = if (key == "app") {
        "app_name"
    } else {
        buildString {
            append("copy_")
            key.forEach { c ->
                if (c.isUpperCase()) {
                    append('_')
                    append(c.lowercaseChar())
                } else {
                    append(c)
                }
            }
        }
    }
}
