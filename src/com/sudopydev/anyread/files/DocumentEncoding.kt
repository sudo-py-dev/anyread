package com.sudopydev.anyread

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Strict-decode check: bytes the charset can't represent show up as
 *  U+FFFD, and saving would write that replacement over the original
 *  bytes for good. A lossy document may only be saved as a copy. */
object LossyDecode {
    private const val REPLACEMENT = '\uFFFD'
    fun isLossy(bytes: ByteArray, charsetName: String, decoded: String): Boolean {
        // Cheap path: nothing was replaced. A genuine U+FFFD in the
        // file decodes strictly, so it is not mistaken for damage.
        if (decoded.indexOf(REPLACEMENT) < 0) return false
        return try {
            Charset.forName(charsetName).newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
            false
        } catch (e: java.nio.charset.CharacterCodingException) { true }
    }
}

/** Strict encode: unmappable characters are an ERROR, never '?'
 *  silently written over the original (e.g. emoji into windows-1255). */
object StrictEncode {
    class UnmappableException(val charset: String) :
        Exception("Text cannot be encoded as $charset")

    fun encode(text: String, charsetName: String, bom: Boolean): ByteArray {
        val cs = Charset.forName(charsetName)
        val encoder = cs.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val buf: ByteBuffer = try {
            encoder.encode(CharBuffer.wrap(text))
        } catch (e: Exception) {
            throw UnmappableException(charsetName)
        }
        val body = ByteArray(buf.remaining()).also { buf.get(it) }
        if (!bom) return body
        val bomBytes = when (charsetName.uppercase()) {
            "UTF-8" -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
            "UTF-16LE" -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
            "UTF-16BE" -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
            "UTF-32LE" -> byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0)
            "UTF-32BE" -> byteArrayOf(0, 0, 0xFE.toByte(), 0xFF.toByte())
            else -> ByteArray(0)
        }
        // UTF-16/32 encoders may already emit BOM; avoid doubling.
        return if (bomBytes.isNotEmpty() && body.size >= bomBytes.size &&
            bomBytes.indices.all { body[it] == bomBytes[it] }) body
        else bomBytes + body
    }
}
