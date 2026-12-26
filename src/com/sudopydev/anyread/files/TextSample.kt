package com.sudopydev.anyread

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset

/** Recognize text from a bounded sample, not from the filename or declared MIME. */
internal object TextSample {
    private const val SAMPLE_BYTES = 262_144

    private val binarySignatures = listOf(
        byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a), // PNG
        byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte()), // JPEG
        byteArrayOf(0x1f, 0x8b.toByte(), 0x08), // gzip
        byteArrayOf(0x7f, 0x45, 0x4c, 0x46) // ELF
    )

    fun looksLikeText(head: ByteArray, charset: String): Boolean {
        if (head.isEmpty()) return true
        if (binarySignatures.any { sig ->
            head.size >= sig.size && sig.indices.all { head[it] == sig[it] }
        }) return false
        val count = minOf(head.size, SAMPLE_BYTES)
        if (!charset.startsWith("UTF-16") && !charset.startsWith("UTF-32")) {
            return textCharacters(count) { head[it].toInt() and 0xff }
        }
        // A BOM or NUL pattern is a charset hint, not proof of text. Decode first
        // so a real NUL is rejected without rejecting the padding of wide characters.
        val chars = CharBuffer.allocate(count / 2)
        val input = ByteBuffer.wrap(head, 0, count)
        val decoder = Charset.forName(charset).newDecoder()
        // A bounded sample can stop in the middle of the final character.
        if (decoder.decode(input, chars, false).isError) return false
        return textCharacters(chars.position()) { chars[it].code }
    }

    private inline fun textCharacters(count: Int, charAt: (Int) -> Int): Boolean {
        var controls = 0 // why: count in one pass without allocating a list
        for (i in 0 until count) {
            val c = charAt(i)
            if (c == 0) return false
            // Keep whitespace and ESC (terminal logs) out of the binary score.
            if (c < 0x09 || c in 0x0e..0x1a || c in 0x1c..0x1f || c == 0x7f) controls++
        }
        return controls * 20 < maxOf(count, 1)
    }
}
