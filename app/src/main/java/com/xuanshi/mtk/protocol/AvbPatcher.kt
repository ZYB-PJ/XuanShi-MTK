package com.xuanshi.mtk.protocol

/**
 * Android Verified Boot 1.0 vbmeta header patching.
 *
 * The AVB0 header stores big-endian flags at offset 0x78:
 *   bit 0 = disable dm-verity
 *   bit 1 = disable verification
 * 3 therefore disables both checks, matching mtkclient's patch_vbmeta(vbmode=3).
 */
object AvbPatcher {
    const val MAGIC = "AVB0"
    const val MIN_HEADER_SIZE = 0x100
    const val FLAGS_OFFSET = 0x78
    const val DISABLE_VERITY = 1
    const val DISABLE_VERIFICATION = 2
    const val DISABLE_ALL = DISABLE_VERITY or DISABLE_VERIFICATION

    data class Header(
        val majorVersion: Int,
        val minorVersion: Int,
        val authenticationSize: Int,
        val auxiliarySize: Int,
        val algorithmType: Int,
        val flags: Int,
        val metadataSize: Int,
    )

    data class Result(
        val original: ByteArray,
        val patched: ByteArray,
        val oldFlags: Int,
        val newFlags: Int,
        val changed: Boolean,
        val headerSize: Int,
    )

    /**
     * Parses the fixed AVB0 header and checks that every authentication/auxiliary block lies
     * inside the supplied window.  The previous implementation accepted any 124-byte buffer
     * beginning with "AVB0", which could modify unrelated data whose first four bytes happened
     * to match.  The complete AVB metadata (header + auth + aux blocks) is required.
     */
    fun parseHeader(data: ByteArray): Header? {
        if (data.size < MIN_HEADER_SIZE || !hasMagic(data)) return null
        if (u32be(data, 4).toInt() != 1) return null
        val auth = readU64(data, 12) ?: return null
        val aux = readU64(data, 20) ?: return null
        if (auth < 0 || aux < 0 || auth > Int.MAX_VALUE || aux > Int.MAX_VALUE) return null
        val total = MIN_HEADER_SIZE.toLong() + auth + aux
        if (total > data.size.toLong()) return null
        val authSize = auth.toInt()
        val auxSize = aux.toInt()
        // hash + signature live in the authentication block; key/descriptors in the aux block.
        if (!inside(authSize, readU64(data, 32), readU64(data, 40))) return null
        if (!inside(authSize, readU64(data, 48), readU64(data, 56))) return null
        if (!inside(auxSize, readU64(data, 64), readU64(data, 72))) return null
        if (!inside(auxSize, readU64(data, 80), readU64(data, 88))) return null
        if (!inside(auxSize, readU64(data, 96), readU64(data, 104))) return null
        return Header(
            majorVersion = 1,
            minorVersion = u32be(data, 8).toInt(),
            authenticationSize = authSize,
            auxiliarySize = auxSize,
            algorithmType = u32be(data, 28).toInt(),
            flags = u32be(data, FLAGS_OFFSET).toInt(),
            metadataSize = total.toInt(),
        )
    }

    fun isAvb0(data: ByteArray): Boolean = parseHeader(data) != null

    /**
     * Validates the complete AVB metadata and returns a patched copy.  `flags` are OR-ed into
     * the existing value: unknown/vendor flag bits are preserved instead of being overwritten
     * with a literal 3.  [changed] is false when both requested bits were already set.
     *
     * This deliberately does not claim to re-sign vbmeta.  It is the same raw header edit used
     * by mtkclient; it is useful only on a bootloader/unlocked policy that accepts it.
     */
    fun patch(data: ByteArray, flags: Int = DISABLE_ALL): Result? {
        val header = parseHeader(data) ?: return null
        val mask = flags and DISABLE_ALL
        val newFlags = header.flags or mask
        val out = data.copyOf()
        p32be(newFlags).copyInto(out, FLAGS_OFFSET)
        return Result(
            original = data.copyOf(),
            patched = out,
            oldFlags = header.flags,
            newFlags = newFlags,
            changed = newFlags != header.flags,
            headerSize = header.metadataSize,
        )
    }

    private fun hasMagic(data: ByteArray): Boolean =
        data[0] == 'A'.code.toByte() && data[1] == 'V'.code.toByte() &&
            data[2] == 'B'.code.toByte() && data[3] == '0'.code.toByte()

    private fun readU64(data: ByteArray, offset: Int): Long? {
        if (offset < 0 || offset + 8 > data.size) return null
        var value = 0L
        for (i in 0 until 8) value = (value shl 8) or (data[offset + i].toLong() and 0xFF)
        return if (value < 0) null else value
    }

    private fun inside(blockSize: Int, offset: Long?, size: Long?): Boolean {
        if (offset == null || size == null || offset < 0 || size < 0) return false
        return offset <= blockSize.toLong() && size <= blockSize.toLong() - offset
    }
}
