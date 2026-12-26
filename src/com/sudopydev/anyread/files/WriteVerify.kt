package com.sudopydev.anyread

/** Post-write verification: SAF gives no atomic replace, so we write
 *  chunked, flush/close, then verify. The provider SIZE column is NOT
 *  proof: newly created SAF documents commonly report 0 or a stale
 *  size until the provider rescans (false "Couldn't save" on a
 *  16-byte Untitled). Content read-back is the proof; SIZE is only a
 *  fallback when read-back is unavailable, and unknown size (-1) is
 *  tolerated. Never fail a save whose bytes read back identical. */
object WriteVerify {
    enum class Result { OK, UNKNOWN, MISMATCH }
    enum class ReadBack { MATCH, DIFFER, UNAVAILABLE }

    /** Legacy size-only check (fallback path). */
    fun check(writtenBytes: Long, reportedSize: Long): Result = when {
        reportedSize < 0 -> Result.UNKNOWN // provider won't say: not proof
        reportedSize == writtenBytes -> Result.OK
        else -> Result.MISMATCH
    }

    /** One verification attempt's verdict. Read-back MATCH wins over
     *  any reported size (stale/0/-1); DIFFER is a real mismatch;
     *  UNAVAILABLE falls back to the size check. */
    fun decide(writtenBytes: Long, reportedSize: Long,
               readBack: ReadBack): Result = when (readBack) {
        ReadBack.MATCH -> Result.OK
        ReadBack.DIFFER -> Result.MISMATCH
        ReadBack.UNAVAILABLE -> check(writtenBytes, reportedSize)
    }

    /** Stream-compare [data] against everything readable from [input]
     *  (exact bytes + exact EOF; shorter, longer or different content
     *  all DIFFER). Bounded memory: one 64KB buffer regardless of
     *  file size. Throws on IO error; caller maps to UNAVAILABLE. */
    fun compareStream(data: ByteArray,
                      input: java.io.InputStream): ReadBack {
        val buf = ByteArray(64 * 1024)
        var off = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (off + n > data.size) return ReadBack.DIFFER
            for (i in 0 until n)
                if (buf[i] != data[off + i]) return ReadBack.DIFFER
            off += n
        }
        return if (off == data.size) ReadBack.MATCH else ReadBack.DIFFER
    }

    /** Delays before attempts 2..n: providers settle asynchronously. */
    val RETRY_DELAYS_MS = longArrayOf(150, 400, 900)

    /**
     * Verify with retries. [attempt] returns (reportedSize, readBack)
     * for one try; [sleep] is injected so tests run instantly.
     * Stops at the first OK. A DIFFER read-back is retried too (the
     * provider may still be flushing its own copy), but only a final
     * non-OK verdict fails the save. UNKNOWN (no read-back, provider
     * won't report size) is accepted after retries: no evidence of
     * loss is not a failure.
     */
    fun verifyWithRetries(writtenBytes: Long,
                          sleep: (Long) -> Unit,
                          attempt: () -> Pair<Long, ReadBack>): Result {
        var verdict = Result.MISMATCH
        for (i in 0..RETRY_DELAYS_MS.size) {
            if (i > 0) sleep(RETRY_DELAYS_MS[i - 1])
            val (reported, readBack) = attempt()
            verdict = decide(writtenBytes, reported, readBack)
            if (verdict == Result.OK) return Result.OK
        }
        return if (verdict == Result.UNKNOWN) Result.OK else verdict
    }
}
