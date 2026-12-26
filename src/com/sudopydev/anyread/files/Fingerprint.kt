package com.sudopydev.anyread

/**
 * Pure-JVM reliability rules (unit-tested). Everything here is
 * Android-free so the save/dirty/caps/state decisions are proven by
 * tests, not by hope. UI files only wire these rules to views.
 */

/** Order-sensitive text fingerprint (pair/triple mixes,
 *  position-weighted rolling hash): length + multiset mixes
 *  + adjacent-pair/triple mixes + rolling = sum of mix(c_i) * BASE^i.
 *  Pair/triple mixes miss an adjacency-preserving reorder (swap two
 *  equal-length blocks between identical boundary chars: same
 *  characters, same adjacencies, new order), and the exact-baseline
 *  compare that used to catch it was capped at 4M chars, so a big
 *  file reorder could skip the unsaved-changes warning. The rolling
 *  hash weights every character by its position, so ANY reorder
 *  changes it, at any size; the fingerprint alone is the gate now
 *  (exact compare is only belt-and-suspenders when retained).
 *  Maintained incrementally: DirtyTracker keeps per-chunk polynomial
 *  hashes, an edit re-chunks only the watcher-supplied window around
 *  it, and the total is recombined in O(chunks) per edit. */
data class Fingerprint(val length: Int, val sum: Long, val xor: Long,
                       val pair: Long = 0L, val triple: Long = 0L,
                       val rolling: Long = 0L) {
    /** One sequence segment: polynomial hash sum of mix(c_t)*BASE^t. */
    data class Chunk(val length: Int, val hash: Long)
    companion object {
        const val BASE = 1099511628211L // FNV prime, odd
        const val CHUNK_CHARS = 8192
        fun mix(c: Char): Long {
            var x = c.code.toLong() - 7046029254386353131L // splitmix64 gamma
            x = (x xor (x ushr 30)) * -4658895280553007687L
            x = (x xor (x ushr 27)) * -7723592293110705685L
            return x xor (x ushr 31)
        }
        fun mixPair(a: Char, b: Char): Long =
            mix(a) * 1000003L + mix(b) * 9176L + 2685821657736338717L
        fun mixTriple(a: Char, b: Char, c: Char): Long =
            mix(a) * 1000033L + mix(b) * 9176L + mix(c) * 131L -
                7046029254386353131L
        /** Pair+triple contribution of one window of text. */
        fun windowOrder(text: CharSequence): Pair<Long, Long> {
            var pair = 0L; var triple = 0L
            for (i in 0 until text.length - 1)
                pair += mixPair(text[i], text[i + 1])
            for (i in 0 until text.length - 2)
                triple += mixTriple(text[i], text[i + 1], text[i + 2])
            return pair to triple
        }
        fun powBase(exp: Int): Long {
            var result = 1L; var base = BASE; var e = exp
            while (e > 0) {
                if (e and 1 == 1) result *= base
                base *= base; e = e ushr 1
            }
            return result
        }
        /** Polynomial hash of text[from, to), positions relative to from. */
        fun poly(text: CharSequence, from: Int = 0,
                 to: Int = text.length): Long {
            var hash = 0L; var pow = 1L
            for (i in from until to) { hash += mix(text[i]) * pow; pow *= BASE }
            return hash
        }
        fun chunkify(text: CharSequence): MutableList<Chunk> {
            val chunks = mutableListOf<Chunk>()
            var i = 0
            while (i < text.length) {
                val end = minOf(i + CHUNK_CHARS, text.length)
                chunks.add(Chunk(end - i, poly(text, i, end)))
                i = end
            }
            return chunks
        }
        /** Whole-sequence rolling hash recombined from chunk hashes:
         *  chunk j sits at offset sum of previous lengths, so its
         *  contribution is BASE^offset * chunk.hash. */
        fun totalRolling(chunks: List<Chunk>): Long {
            var total = 0L; var pow = 1L
            for (chunk in chunks) {
                total += pow * chunk.hash
                pow *= powBase(chunk.length)
            }
            return total
        }
        fun of(text: CharSequence): Fingerprint {
            var sum = 0L; var xor = 0L
            for (i in text.indices) { val m = mix(text[i]); sum += m; xor = xor xor m }
            val (pair, triple) = windowOrder(text)
            return Fingerprint(text.length, sum, xor, pair, triple,
                poly(text))
        }
    }
}
