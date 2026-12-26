package com.sudopydev.anyread

import com.sudopydev.anyread.Office.ParseException
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

internal fun Office.unzip(bytes: ByteArray, maxEntryBytes: Int = OfficeCaps.MAX_ENTRY_BYTES,
          cancelled: () -> Boolean = { false }): Map<String, ByteArray> {
    val out = LinkedHashMap<String, ByteArray>()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
        var entry = zis.nextEntry
        var total = 0L
        var count = 0
        while (entry != null) {
            if (cancelled()) throw InterruptedException()
            if (++count > OfficeCaps.MAX_ENTRIES)
                throw ParseException("Document has too many parts to open safely")
            // Media/embeddings/fonts are never inflated: only the
            // XML parts the parsers read enter memory.
            if (!entry.isDirectory && OfficeCaps.keepEntry(entry.name)) {
                val data = zis.readBytesCapped(maxEntryBytes)
                total += data.size
                if (total > OfficeCaps.MAX_TOTAL_BYTES)
                    throw ParseException("Document too large to open safely")
                out[entry.name.replace('\\', '/')] = data
            }
            entry = zis.nextEntry
        }
    }
    if (out.isEmpty()) throw ParseException("Not a valid office document (empty archive)")
    return out
}

private fun ZipInputStream.readBytesCapped(cap: Int): ByteArray {
    val buf = ByteArray(8192)
    val acc = java.io.ByteArrayOutputStream()
    while (true) {
        val n = read(buf)
        if (n < 0) break
        acc.write(buf, 0, n)
        if (acc.size() > cap) throw ParseException("Document part too large")
    }
    return acc.toByteArray()
}

internal fun Office.zipEntryNamesAndOdfMime(bytes: ByteArray): Pair<List<String>, String?> {
    val names = ArrayList<String>()
    var odf: String? = null
    try {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (names.size >= OfficeCaps.MAX_ENTRIES) break
                names.add(entry.name)
                if (entry.name == "mimetype") {
                    odf = String(zis.readBytesCapped(256), Charsets.UTF_8).trim()
                }
                entry = zis.nextEntry
            }
        }
    } catch (e: Exception) { /* detection falls back */ }
    return names to odf
}
