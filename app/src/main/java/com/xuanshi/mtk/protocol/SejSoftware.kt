package com.xuanshi.mtk.protocol

import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * mtkclient's software SEJ variants:
 *  - SW: AES-256-CBC(key, IV) over the 32-byte SHA-256 digest.
 *  - V2: AES-128-CBC with a zero key, IV = g_HACC_CFG_1, plus XOR of the first block
 *        with g_HACC_CFG_1.
 *
 * The SW key is either the public default or a per-preloader key.  MediaTek preloaders
 * carry an "MMM\x01" section table; the key material lives in the 0x30-type section.
 */
object SejSoftware {
    private val DEFAULT_KEY = "25A1763A21BC854CD569DC23B4782B63".hexToBytes()
    private val IV = "57325A5A125497661254976657325A5A".hexToBytes()
    private val HACC_CFG = byteArrayOf(
        0x00, 0x04, 0xD4.toByte(), 0x9E.toByte(), 0xA1.toByte(), 0x84.toByte(), 0xE8.toByte(), 0x00,
        0xBD.toByte(), 0x83.toByte(), 0xF0.toByte(), 0xE3.toByte(), 0x8A.toByte(), 0x6D, 0x4E, 0x2F,
    )

    /** g_HACC_CFG_1 first sixteen bytes; mtkclient's SEJ V2/HW XOR variant XORs these in. */
    val HACC_CFG_1: ByteArray get() = HACC_CFG.copyOf()

    fun xorHaccCfg1(data: ByteArray): ByteArray {
        val out = data.copyOf()
        for (i in 0 until minOf(16, out.size)) out[i] = (out[i].toInt() xor HACC_CFG[i].toInt()).toByte()
        return out
    }

    /**
     * Extracts the candidate 32-byte SEJ key from a preloader image.  Depending on the
     * preloader revision the key section sits at different offsets inside the MMM\x01
     * descriptor, so a handful of adjacent 32-byte windows are returned; AES-CBC
     * verification is the final arbiter, making false candidates harmless.
     */
    fun extractPreloaderKeys(preloader: ByteArray?): List<ByteArray> {
        if (preloader == null) return emptyList()
        val out = ArrayList<ByteArray>()
        var from = 0
        while (from <= preloader.size - 5) {
            val idx = indexOf(preloader, byteArrayOf(0x4D, 0x4D, 0x4D, 0x01, 0x30.toByte()), from)
            if (idx < 0) break
            for (delta in intArrayOf(0x0C, 0x08, 0x10, 0x14)) {
                val start = idx + delta
                if (start + 32 > preloader.size) continue
                val candidate = preloader.copyOfRange(start, start + 32)
                if (candidate.any { it.toInt() != 0 }) out += candidate
            }
            from = idx + 5
        }
        return out.distinctBy { it.joinToString("") { b -> "%02X".format(b) } }
    }

    /** Plain forward byte-pattern search (the stdlib overload has no start index). */
    private fun indexOf(data: ByteArray, needle: ByteArray, from: Int): Int {
        if (needle.isEmpty()) return from.coerceIn(0, data.size)
        var i = from.coerceAtLeast(0)
        val last = data.size - needle.size
        while (i <= last) {
            var ok = true
            for (j in needle.indices) {
                if (data[i + j] != needle[j]) {
                    ok = false
                    break
                }
            }
            if (ok) return i
            i++
        }
        return -1
    }

    /** Backwards-compatible single key parser (default mtkclient offset +0x0C). */
    fun extractPreloaderKey(preloader: ByteArray?): ByteArray? = extractPreloaderKeys(preloader).firstOrNull()

    fun candidateKeys(preloader: ByteArray?): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        out += DEFAULT_KEY
        out += extractPreloaderKeys(preloader)
        return out.distinctBy { it.joinToString("") { b -> "%02X".format(b) } }
    }

    fun candidateKeys(preloaders: List<ByteArray>): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        out += DEFAULT_KEY
        for (p in preloaders) out += extractPreloaderKeys(p)
        return out.distinctBy { it.joinToString("") { b -> "%02X".format(b) } }
    }

    fun cbc(data: ByteArray, key: ByteArray, encrypt: Boolean): ByteArray {
        require(key.size == 32) { "SEJ SW key must be 32 bytes" }
        val input = if (encrypt) {
            data.copyOf(((data.size + 15) / 16) * 16)
        } else {
            require(data.size % 16 == 0) { "SEJ SW decrypt length must be multiple of 16" }
            data
        }
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(IV))
        return cipher.doFinal(input)
    }

    /** mtkclient's type "V2" (sej_sec_cfg_hw): XOR first block with g_HACC_CFG_1 + AES-128-CBC key=0. */
    fun v2Decrypt(data: ByteArray): ByteArray {
        require(data.size % 16 == 0) { "SEJ V2 decrypt length must be multiple of 16" }
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(ByteArray(16), "AES"), IvParameterSpec(HACC_CFG))
        val out = cipher.doFinal(data)
        for (i in 0 until minOf(16, out.size)) out[i] = (out[i].toInt() xor HACC_CFG[i].toInt()).toByte()
        return out
    }

    fun v2Encrypt(data: ByteArray): ByteArray {
        val buf = data.copyOf(((data.size + 15) / 16) * 16)
        for (i in 0 until minOf(16, data.size)) buf[i] = (buf[i].toInt() xor HACC_CFG[i].toInt()).toByte()
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(ByteArray(16), "AES"), IvParameterSpec(HACC_CFG))
        return cipher.doFinal(buf)
    }
}
