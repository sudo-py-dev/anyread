package com.sudopydev.glassreader

import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class Recent(val uri: String, val name: String, val kind: String, val time: Long)

fun MainActivity.recents(): List<Recent> {
    recentsCache?.let { return it }
    val raw = prefs.getString("recents", "[]") ?: "[]"
    val arr = try { JSONArray(raw) } catch (e: Exception) { JSONArray() }
    val out = ArrayList<Recent>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        out.add(Recent(o.optString("uri"), o.optString("name"),
            o.optString("kind"), o.optLong("time")))
    }
    recentsCache = out
    return out
}

fun MainActivity.clearRecents() {
    recentsCache = emptyList()
    prefs.edit().remove("recents").apply()
    releaseStaleGrants()
}

/** Called ONLY after a file actually opened (never on failure). */
fun MainActivity.addRecent(uri: Uri, name: String, kind: Detect.Kind) {
    val list = recents().filter { it.uri != uri.toString() }.toMutableList()
    list.add(0, Recent(uri.toString(), name, kind.name, System.currentTimeMillis()))
    val arr = JSONArray()
    list.take(30).forEach {
        arr.put(JSONObject().put("uri", it.uri).put("name", it.name)
            .put("kind", it.kind).put("time", it.time))
    }
    recentsCache = list.take(30)
    prefs.edit().putString("recents", arr.toString()).apply()
    releaseStaleGrants()
}

fun MainActivity.removeRecent(uri: String) {
    val kept = recents().filter { it.uri != uri }
    val arr = JSONArray()
    kept.forEach {
        arr.put(JSONObject().put("uri", it.uri).put("name", it.name)
            .put("kind", it.kind).put("time", it.time))
    }
    recentsCache = kept
    prefs.edit().putString("recents", arr.toString()).apply()
    releaseStaleGrants()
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
