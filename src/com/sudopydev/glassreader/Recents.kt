package com.sudopydev.glassreader

import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** [position] is where a PDF was left, as page + fraction of it. */
data class Recent(val uri: String, val name: String, val kind: String,
                  val time: Long, val position: Double = 0.0)

fun MainActivity.recents(): List<Recent> {
    recentsCache?.let { return it }
    val raw = prefs.getString("recents", "[]") ?: "[]"
    val arr = try { JSONArray(raw) } catch (e: Exception) { JSONArray() }
    val out = ArrayList<Recent>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        out.add(Recent(o.optString("uri"), o.optString("name"),
            o.optString("kind"), o.optLong("time"), o.optDouble("position", 0.0)))
    }
    recentsCache = out
    return out
}

fun MainActivity.clearRecents() {
    recentsCache = emptyList()
    prefs.edit().remove("recents").apply()
    releaseStaleGrants()
}

private fun MainActivity.storeRecents(list: List<Recent>) {
    val arr = JSONArray()
    for (r in list) {
        val o = JSONObject().put("uri", r.uri).put("name", r.name)
            .put("kind", r.kind).put("time", r.time)
        if (r.position > 0) o.put("position", r.position)
        arr.put(o)
    }
    recentsCache = list
    prefs.edit().putString("recents", arr.toString()).apply()
}

/** Called ONLY after a file actually opened (never on failure). */
fun MainActivity.addRecent(uri: Uri, name: String, kind: Detect.Kind) {
    val key = uri.toString()
    val entry = Recent(key, name, kind.name, System.currentTimeMillis(), recentPosition(uri))
    storeRecents((listOf(entry) + recents().filter { it.uri != key }).take(30))
    releaseStaleGrants()
}

fun MainActivity.removeRecent(uri: String) {
    storeRecents(recents().filter { it.uri != uri })
    releaseStaleGrants()
}

fun MainActivity.recentPosition(uri: Uri): Double =
    recents().firstOrNull { it.uri == uri.toString() }?.position ?: 0.0

/** Reopening a PDF continues here. Forgotten with the recent entry. */
fun MainActivity.rememberPosition(uri: Uri, position: Double) {
    val key = uri.toString()
    if (recents().none { it.uri == key && it.position != position }) return
    storeRecents(recents().map { if (it.uri == key) it.copy(position = position) else it })
}

/** Persistable grants are a finite system resource: release any
 *  we hold for files no longer in recents. Off the UI thread. */
fun MainActivity.releaseStaleGrants() {
    val keep = recents().map { it.uri }.toSet()
    io.execute {
        try {
            for (perm in contentResolver.persistedUriPermissions) {
                if (perm.uri.toString() !in keep) {
                    val flags = (if (perm.isReadPermission)
                        Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                        (if (perm.isWritePermission)
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                    if (flags != 0) try {
                        contentResolver.releasePersistableUriPermission(perm.uri, flags)
                    } catch (e: Exception) { }
                }
            }
        } catch (e: Exception) { }
    }
}
