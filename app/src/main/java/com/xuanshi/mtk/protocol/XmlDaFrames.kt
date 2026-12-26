package com.xuanshi.mtk.protocol

/**
 * Read-only DA6/XML protocol framing foundation, ported from mtkclient-rs ff62f1c
 * `src/da/xml/protocol/{mod.rs,frames.rs}` (Apache-2.0). This is deliberately NOT wired to
 * USB/DA writes yet: real DA6 handshake/ack/session/encryption and hardware samples still need
 * to be implemented and verified before any read/write could be enabled safely.
 */
object XmlDaFrames {
    const val CMD_MAGIC: Int = 0xFEEEEEEF.toInt()
    const val DATA_TYPE_FLOW: Int = 1
    const val DATA_TYPE_MESSAGE: Int = 2
    const val HEADER_SIZE: Int = 12
    const val MAX_PACKET_LEN: Int = 64 * 1024 * 1024

    data class Header(val magic: Int, val dataType: Int, val length: Int) {
        val isMessage: Boolean get() = dataType == DATA_TYPE_MESSAGE
    }

    fun flow(length: Int): Header {
        require(length in 0..MAX_PACKET_LEN) { "XML flow 长度越界：$length" }
        return Header(CMD_MAGIC, DATA_TYPE_FLOW, length)
    }

    fun toBytes(header: Header): ByteArray {
        require(header.length in 0..MAX_PACKET_LEN) { "XML header 长度越界" }
        return ByteArray(HEADER_SIZE).apply {
            putLe32(this, 0, header.magic)
            putLe32(this, 4, header.dataType)
            putLe32(this, 8, header.length)
        }
    }

    /** Returns null for truncated/bad-magic/over-limit headers; callers must not consume payload. */
    fun parse(bytes: ByteArray, offset: Int = 0): Header? {
        if (offset < 0 || bytes.size - offset < HEADER_SIZE) return null
        val magic = readLe32(bytes, offset)
        if (magic != CMD_MAGIC) return null
        val type = readLe32(bytes, offset + 4)
        val lenUnsigned = readLe32(bytes, offset + 8).toLong() and 0xFFFFFFFFL
        if (lenUnsigned > MAX_PACKET_LEN) return null
        return Header(magic, type, lenUnsigned.toInt())
    }

    /** Mirrors Rust get_tag(): first literal `<tag>...</tag>` at each nested path segment. */
    fun extractTag(xml: String, path: String): String? {
        var current = xml
        for (seg in path.split('/')) {
            val open = "<$seg>"
            val close = "</$seg>"
            val start = current.indexOf(open).takeIf { it >= 0 } ?: return null
            val from = start + open.length
            val end = current.indexOf(close, from).takeIf { it >= 0 } ?: return null
            current = current.substring(from, end)
        }
        return current.trim()
    }

    /** DA XML hex values accept a lowercase `0x` prefix; returns null when invalid/overflow. */
    fun tagHex(xml: String, path: String): Long? {
        val raw = extractTag(xml, path)?.removePrefix("0x") ?: return null
        if (raw.isEmpty() || raw.length > 16) return null
        return raw.toLongOrNull(16)
    }

    /** `OK@0x<hex>\\0` size report. Returns null for any other form. */
    fun parseOkHexAck(raw: String): Long? {
        val t = raw.trimEnd('\u0000').trim()
        if (!t.startsWith("OK@0x") || t.length <= 5 || t.length > 21) return null
        return t.substring(5).toLongOrNull(16)
    }

    private fun putLe32(b: ByteArray, o: Int, v: Int) {
        for (i in 0 until 4) b[o + i] = (v ushr (i * 8)).toByte()
    }

    private fun readLe32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
}
