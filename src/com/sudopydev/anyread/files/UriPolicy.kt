package com.sudopydev.anyread

/**
 * Which URIs from outside may be opened. The activity is exported, so
 * any app can hand it a URI and it opens with OUR identity: a file://
 * path into our own storage would show, share or overwrite drafts and
 * settings on that app's behalf (confused deputy).
 */
object UriPolicy {
    /** [canonicalPath] resolves symlinks and "..", file:// only. */
    fun allowed(scheme: String?, canonicalPath: String?,
                privateDirs: List<String>): Boolean = when (scheme?.lowercase()) {
        "content" -> true
        "file" -> canonicalPath != null &&
            !canonicalPath.startsWith("/proc/") &&
            privateDirs.none {
                canonicalPath == it || canonicalPath.startsWith("$it/")
            }
        else -> false
    }
}
