package com.xuanshi.mtk.protocol

import java.io.File
import java.math.BigInteger
import java.security.MessageDigest
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64

/**
 * Software ADB RSA key. The key lives in the app's private directory and is deliberately
 * generated on-device. The ADB handshake signs the 20-byte token directly with PKCS#1 v1.5
 * over the SHA-1 DigestInfo (the token is the digest, it is not hashed a second time).
 */
class AdbKey(
    val n: BigInteger,
    val d: BigInteger,
    val e: BigInteger,
) {
    val publicKeyText: String by lazy { encodeAndroidPublicKey() }

    fun signToken(token: ByteArray): ByteArray {
        require(token.size == 20) { "ADB AUTH token 必须为 20 字节" }
        val digestInfo = SHA1_DIGEST_INFO + token
        val em = ByteArray(256)
        em[0] = 0x00
        em[1] = 0x01
        val psEnd = 256 - digestInfo.size - 1
        for (i in 2 until psEnd) em[i] = 0xFF.toByte()
        em[psEnd] = 0x00
        digestInfo.copyInto(em, psEnd + 1)
        val m = BigInteger(1, em)
        return fixedUnsigned(m.modPow(d, n), 256)
    }

    private fun encodeAndroidPublicKey(): String {
        val modulus = fixedUnsigned(n, 256)
        val mod32 = BigInteger.ONE.shiftLeft(32)
        val inv = n.mod(mod32).modInverse(mod32)
        val n0inv = mod32.subtract(inv).mod(mod32).toLong().toInt()
        val rr = BigInteger.ONE.shiftLeft(4096).mod(n)
        val struct = ByteArray(4 + 4 + 256 + 256 + 4)
        p32le(64).copyInto(struct, 0)
        p32le(n0inv).copyInto(struct, 4)
        reverseInto(modulus, struct, 8)
        reverseInto(fixedUnsigned(rr, 256), struct, 8 + 256)
        p32le(e.toInt()).copyInto(struct, 8 + 256 + 256)
        return Base64.getEncoder().encodeToString(struct) + " xuanshi@android\u0000"
    }

    companion object {
        private val SHA1_DIGEST_INFO = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E, 0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14,
        )

        fun generate(): AdbKey {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val pub = pair.public as RSAPublicKey
            val priv = pair.private as RSAPrivateCrtKey
            return AdbKey(pub.modulus, priv.privateExponent, pub.publicExponent)
        }

        fun loadOrCreate(dir: File): AdbKey {
            val file = File(dir, "adb_host_key.txt")
            runCatching {
                if (file.exists()) {
                    val props = file.readLines().associate {
                        val i = it.indexOf('=')
                        if (i <= 0) "" to "" else it.substring(0, i).trim() to it.substring(i + 1).trim()
                    }
                    val n = props["n"]?.let { BigInteger(it, 16) }
                    val d = props["d"]?.let { BigInteger(it, 16) }
                    val e = props["e"]?.let { BigInteger(it, 16) }
                    if (n != null && d != null && e != null && n.bitLength() == 2048) {
                        return AdbKey(n, d, e)
                    }
                }
            }
            val key = generate()
            runCatching {
                dir.mkdirs()
                file.writeText("n=${key.n.toString(16)}\nd=${key.d.toString(16)}\ne=${key.e.toString(16)}\n")
            }
            return key
        }

        fun fixedUnsigned(value: BigInteger, length: Int): ByteArray {
            val raw = value.toByteArray()
            val out = ByteArray(length)
            val copy = minOf(raw.size, length)
            System.arraycopy(raw, raw.size - copy, out, length - copy, copy)
            return out
        }

        private fun reverseInto(be: ByteArray, dest: ByteArray, offset: Int) {
            for (i in be.indices) dest[offset + i] = be[be.size - 1 - i]
        }

        fun sha1(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(data)
    }
}
