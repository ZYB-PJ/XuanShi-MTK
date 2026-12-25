package com.xuanshi.mtk.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

fun u16le(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
fun u16be(b: ByteArray, o: Int): Int = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
fun u32le(b: ByteArray, o: Int): Long =
    (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or
        ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24)

fun i32le(b: ByteArray, o: Int): Int = u32le(b, o).toInt()
fun u32be(b: ByteArray, o: Int): Long =
    ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or
        ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)

fun i32be(b: ByteArray, o: Int): Int = u32be(b, o).toInt()
fun u64le(b: ByteArray, o: Int): Long {
    val v = u32le(b, o)
    val hi = u32le(b, o + 4)
    return v or (hi shl 32)
}

fun p16le(v: Int): ByteArray = byteArrayOf((v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte())
fun p16be(v: Int): ByteArray = byteArrayOf(((v ushr 8) and 0xFF).toByte(), (v and 0xFF).toByte())
fun p32le(v: Int): ByteArray = p32le(v.toLong())
fun p32le(v: Long): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt()).array()
fun p32be(v: Int): ByteArray = p32be(v.toLong())
fun p32be(v: Long): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v.toInt()).array()
fun p64le(v: Long): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()
fun p64be(v: Long): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(v).array()
fun p16le(v: List<Int>): ByteArray = v.map { (it and 0xFFFF).toByte() }.toByteArray()

fun ByteArray.toHex(upper: Boolean = true): String {
    val table = if (upper) "0123456789ABCDEF" else "0123456789abcdef"
    val out = StringBuilder(size * 2)
    for (b in this) {
        val v = b.toInt() and 0xFF
        out.append(table[v ushr 4]).append(table[v and 0x0F])
    }
    return out.toString()
}

fun String.hexToBytes(strict: Boolean = true): ByteArray {
    var s = trim().removePrefix("0x").removePrefix("0X").replace(" ", "").replace(",", "").replace(":", "")
    if (s.length % 2 == 1) s = "0$s"
    require(s.length % 2 == 0) { "十六进制字符数量无效" }
    val out = ByteArray(s.length / 2)
    for (i in out.indices) {
        val hi = Character.digit(s[i * 2], 16)
        val lo = Character.digit(s[i * 2 + 1], 16)
        if (hi < 0 || lo < 0) {
            if (strict) throw IllegalArgumentException("包含非十六进制字符")
            out[i] = 0
        } else {
            out[i] = ((hi shl 4) or lo).toByte()
        }
    }
    return out
}

fun alignUp(value: Long, align: Long): Long = ((value + align - 1) / align) * align
fun alignUp(value: Int, align: Int): Int = ((value + align - 1) / align) * align

fun parseHexLong(text: String): Long? {
    val t = text.trim().removePrefix("0x").removePrefix("0X").replace("_", "")
    if (t.isEmpty() || t.length > 16) return null
    return t.toLongOrNull(16)
}

fun sha256Hex(data: ByteArray): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

fun join(vararg parts: ByteArray): ByteArray {
    val total = parts.sumOf { it.size }
    val out = ByteArray(total)
    var p = 0
    for (part in parts) {
        part.copyInto(out, p)
        p += part.size
    }
    return out
}
