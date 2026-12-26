package com.sudopydev.anyread

/** Parse or sanitize off the UI thread; a newer render wins. */
internal fun <T> MainActivity.preparePreview(active: () -> Boolean, work: () -> T, done: (T) -> Unit) {
    fun post(action: () -> Unit) = ui.post {
        if (active()) action()
    }
    fun tooLarge() = post {
        showDialog(Strings["tooLarge"], Strings["tooLargeBody"],
            Strings["ok"], {}, null)
    }
    io.execute {
        try {
            val value = work()
            post { done(value) }
        } catch (e: OutOfMemoryError) { tooLarge() }
        catch (e: StackOverflowError) { tooLarge() }
    }
}
