package com.sudopydev.anyread

internal object CharsetSniff {
    /** Charset from BOM, else UTF-8 validity, else windows-1255 (Hebrew) fallback. */
    fun detectCharset(head: ByteArray): Pair<String, Boolean> {
        fun b(i: Int) = head[i].toInt() and 0xFF
        if (head.size >= 4 && b(0) == 0xFF && b(1) == 0xFE && b(2) == 0 && b(3) == 0) return "UTF-32LE" to true
        if (head.size >= 4 && b(0) == 0 && b(1) == 0 && b(2) == 0xFE && b(3) == 0xFF) return "UTF-32BE" to true
        if (head.size >= 3 && b(0) == 0xEF && b(1) == 0xBB && b(2) == 0xBF) return "UTF-8" to true
        if (head.size >= 2 && b(0) == 0xFF && b(1) == 0xFE) return "UTF-16LE" to true
        if (head.size >= 2 && b(0) == 0xFE && b(1) == 0xFF) return "UTF-16BE" to true
        // UTF-16 without BOM: NUL pattern
        if (head.size >= 8) {
            var evenNul = 0; var oddNul = 0; val n = minOf(head.size, 512) / 2
            for (i in 0 until n) {
                if (head[2 * i] == 0.toByte()) evenNul++
                if (head[2 * i + 1] == 0.toByte()) oddNul++
            }
            if (oddNul > n * 3 / 4 && evenNul < n / 8) return "UTF-16LE" to false
            if (evenNul > n * 3 / 4 && oddNul < n / 8) return "UTF-16BE" to false
            // UTF-16 Hebrew/Arabic/Cyrillic: high byte is a small constant (0x05/0x06/0x04)
            var oddSmall = 0; var evenSmall = 0
            for (i in 0 until n) {
                if ((head[2 * i + 1].toInt() and 0xFF) in 1..0x07) oddSmall++
                if ((head[2 * i].toInt() and 0xFF) in 1..0x07) evenSmall++
            }
            if (oddSmall > n * 3 / 4 && evenSmall < n / 4) return "UTF-16LE" to false
            if (evenSmall > n * 3 / 4 && oddSmall < n / 4) return "UTF-16BE" to false
        }
        return if (isValidUtf8(head)) "UTF-8" to false else "windows-1255" to false
    }

    fun isValidUtf8(bytes: ByteArray): Boolean {
        var i = 0
        val end = bytes.size
        while (i < end) {
            val c = bytes[i].toInt() and 0xFF
            when {
                c < 0x80 -> i++
                c in 0xC2..0xDF -> { if (!cont(bytes, i + 1, end)) return truncatedOk(i, end, 2); i += 2 }
                c in 0xE0..0xEF -> { if (!cont(bytes, i + 1, end) || !cont(bytes, i + 2, end)) return truncatedOk(i, end, 3); i += 3 }
                c in 0xF0..0xF4 -> { if (!cont(bytes, i + 1, end) || !cont(bytes, i + 2, end) || !cont(bytes, i + 3, end)) return truncatedOk(i, end, 4); i += 4 }
                else -> return false
            }
        }
        return true
    }

    private fun cont(b: ByteArray, i: Int, end: Int): Boolean =
        i < end && (b[i].toInt() and 0xC0) == 0x80

    private fun truncatedOk(i: Int, end: Int, need: Int): Boolean = end - i < need
}
