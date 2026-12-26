package com.sudopydev.anyread

/** Incremental operations on the fixed-size chunks of the rolling fingerprint. */
internal object FingerprintChunks {
    /** Old-text range [start, end) of the chunks an edit at [pos]
     *  removing [removedLen] chars touches. The watcher extracts the
     *  same range from the NEW text (end shifted by the length
     *  delta) and passes it as the edit window, so only those chunks
     *  are re-hashed: O(window + chunks), never O(file). */
    fun range(chunks: List<Fingerprint.Chunk>, length: Int, pos: Int, removedLen: Int): Pair<Int, Int> {
        if (chunks.isEmpty()) return 0 to 0
        var offset = 0; var start = 0; var end = length
        var foundStart = false
        for (chunk in chunks) {
            val chunkEnd = offset + chunk.length
            if (!foundStart && pos < chunkEnd) { start = offset; foundStart = true }
            if (pos + removedLen <= chunkEnd) { end = chunkEnd; break }
            offset = chunkEnd
        }
        if (!foundStart) start = offset // pos at/past end: last chunk
        if (pos + removedLen > length) end = length
        return start to end
    }

    /** Replace chunks overlapping old range [windowStart, endOld)
     *  with chunks of the new-text [window] and recombine rolling. */
    fun replace(chunks: List<Fingerprint.Chunk>, window: CharSequence, windowStart: Int,
                endOld: Int): MutableList<Fingerprint.Chunk> {
        val kept = mutableListOf<Fingerprint.Chunk>()
        var offset = 0; var inserted = false
        for (chunk in chunks) {
            val chunkEnd = offset + chunk.length
            when {
                chunkEnd <= windowStart -> kept.add(chunk)
                offset >= endOld -> {
                    if (!inserted) { kept.addAll(Fingerprint.chunkify(window)); inserted = true }
                    kept.add(chunk)
                }
                // overlapping chunk: dropped, window replaces it
            }
            offset = chunkEnd
        }
        if (!inserted) kept.addAll(Fingerprint.chunkify(window))
        return kept
    }

    /** Append [seg] to a chunk list (streaming), merging into the
     *  last chunk via its polynomial hash; no content needed. */
    fun append(list: MutableList<Fingerprint.Chunk>,
                             seg: CharSequence) {
        var i = 0
        val last = list.lastOrNull()
        if (last != null && last.length < Fingerprint.CHUNK_CHARS &&
            seg.isNotEmpty()) {
            val take = minOf(Fingerprint.CHUNK_CHARS - last.length, seg.length)
            list[list.lastIndex] = Fingerprint.Chunk(
                last.length + take,
                last.hash + Fingerprint.powBase(last.length) *
                    Fingerprint.poly(seg, 0, take))
            i = take
        }
        while (i < seg.length) {
            val end = minOf(i + Fingerprint.CHUNK_CHARS, seg.length)
            list.add(Fingerprint.Chunk(end - i, Fingerprint.poly(seg, i, end)))
            i = end
        }
    }
}
