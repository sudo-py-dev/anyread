package com.sudopydev.anyread

internal object FileMagic {
    fun isZip(head: ByteArray): Boolean =
        head.size >= 4 && head[0] == 0x50.toByte() && head[1] == 0x4B.toByte() &&
            (head[2] == 3.toByte() || head[2] == 5.toByte() || head[2] == 7.toByte())

    fun isPdf(head: ByteArray): Boolean {
        // %PDF- may appear within first 1024 bytes per spec tolerance
        val limit = minOf(head.size - 5, 1024)
        if (limit < 0) return false
        for (i in 0..limit) {
            if (head[i] == '%'.code.toByte() && head[i + 1] == 'P'.code.toByte() &&
                head[i + 2] == 'D'.code.toByte() && head[i + 3] == 'F'.code.toByte() &&
                head[i + 4] == '-'.code.toByte()) return true
        }
        return false
    }

    fun isOle2(head: ByteArray): Boolean {
        val magic = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte())
        if (head.size < magic.size) return false
        return magic.indices.all { head[it] == magic[it] }
    }

    fun isRtf(head: ByteArray): Boolean {
        var i = 0
        while (i < head.size && (head[i] == 0xEF.toByte() || head[i] == 0xBB.toByte() ||
                head[i] == 0xBF.toByte() || head[i] == ' '.code.toByte() ||
                head[i] == '\n'.code.toByte() || head[i] == '\r'.code.toByte())) i++
        val sig = "{\\rtf"
        if (head.size - i < sig.length) return false
        return sig.indices.all { head[i + it] == sig[it].code.toByte() }
    }
}
