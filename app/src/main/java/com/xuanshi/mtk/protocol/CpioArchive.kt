package com.xuanshi.mtk.protocol

import java.nio.charset.StandardCharsets

/**
 * Read-only parser for the uncompressed newc CPIO archives produced by `magiskboot unpack`.
 * It is used only to find ramdisk entries and their Unix modes before asking magiskboot to
 * replace those entries; magiskboot remains responsible for writing all archives.
 */
object CpioArchive {
    data class Entry(val name: String, val mode: Int, val data: ByteArray) {
        val isRegularFile: Boolean get() = (mode and 0xF000) == 0x8000
        val normalizedName: String get() = name.removePrefix("./").trimStart('/')
        val permissionOctal: String get() = Integer.toOctalString(mode and 0xFFF).padStart(4, '0')
    }

    fun parse(bytes: ByteArray): List<Entry> {
        val entries = ArrayList<Entry>()
        var offset = 0
        while (offset + 110 <= bytes.size) {
            val magic = bytes.asciiAt(offset, 6)
            if (magic != "070701" && magic != "070702") {
                throw ProtocolException("ramdisk CPIO 头无效（offset=0x${offset.toString(16)}）")
            }
            val mode = hexField(bytes, offset + 14)
            val fileSize = hexField(bytes, offset + 54)
            val nameSize = hexField(bytes, offset + 94)
            if (nameSize <= 0 || nameSize > 65536) throw ProtocolException("ramdisk CPIO 文件名长度异常")
            if (fileSize < 0 || fileSize > bytes.size) throw ProtocolException("ramdisk CPIO 文件长度异常")
            if (offset + 110L + nameSize > bytes.size) throw ProtocolException("ramdisk CPIO 条目越界")
            val name = String(bytes, offset + 110, nameSize.toInt() - 1, StandardCharsets.UTF_8)
            val dataStart = ((offset + 110L + nameSize + 3L) / 4L * 4L).toInt()
            val size = fileSize.toInt()
            if (dataStart < 0 || dataStart.toLong() + size > bytes.size) {
                throw ProtocolException("ramdisk CPIO 数据越界：$name")
            }
            if (name == "TRAILER!!!") break
            entries += Entry(name, mode.toInt(), bytes.copyOfRange(dataStart, dataStart + size))
            offset = ((dataStart.toLong() + size + 3L) / 4L * 4L).toInt()
        }
        if (entries.isEmpty()) throw ProtocolException("ramdisk CPIO 中没有条目")
        return entries
    }

    private fun hexField(bytes: ByteArray, start: Int): Long {
        if (start < 0 || start + 8 > bytes.size) throw ProtocolException("ramdisk CPIO 字段越界")
        var value = 0L
        for (i in 0 until 8) {
            val c = bytes[start + i].toInt() and 0xFF
            val digit = when (c) {
                in '0'.code..'9'.code -> c - '0'.code
                in 'a'.code..'f'.code -> c - 'a'.code + 10
                in 'A'.code..'F'.code -> c - 'A'.code + 10
                else -> throw ProtocolException("ramdisk CPIO 十六进制字段无效")
            }
            value = (value shl 4) or digit.toLong()
        }
        return value
    }

    private fun ByteArray.asciiAt(start: Int, length: Int): String =
        String(this, start, length, StandardCharsets.US_ASCII)
}
