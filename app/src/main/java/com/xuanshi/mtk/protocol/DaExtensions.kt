package com.xuanshi.mtk.protocol

import java.io.ByteArrayOutputStream

/**
 * Port of mtkclient-rs / mtkclient's DA-extension template patching (da_x.bin).
 * The template has placeholder pointers which must be resolved against the DA2 image
 * that is actually running in RAM. Only the pieces needed by the generic SEJ/HACC
 * signer are required, but the optional eMMC/UFS helpers are filled too when present.
 */
internal object DaExtensions {
    const val DA_EXT_ADDRESS: Long = 0x4FFF0000L
    const val CUSTOM_ACK: Int = 0x0F0000
    /** XFlash DA extension control: set Meta Boot mode (payload for USB = 01 02 00). */
    const val SET_META_BOOT_MODE: Int = 0x020006
    const val CUSTOM_READREGISTER: Int = 0x0F0002
    const val CUSTOM_WRITEREGISTER: Int = 0x0F0004
    const val CUSTOM_SET_STORAGE: Int = 0x0F0005

    fun efuseAddressFor(hwCode: Int): Int = when (hwCode) {
        0x0788, 0x6771 -> 0x11F10000
        0x6768, 0x0707 -> 0x11CE0000
        else -> 0x11CE0000
    }

    fun generate(template: ByteArray, da2: ByteArray, da2Address: Long, efuseAddr: Int): ByteArray? {
        val register = find(da2, byteArrayOf(0x38, 0xB5.toByte(), 0x05, 0x46, 0x0C, 0x20))
        var mmcGetCard = find(da2, byteArrayOf(0x4B, 0x4F, 0xF4.toByte(), 0x3C, 0x72))
        if (mmcGetCard >= 0) mmcGetCard -= 1 else {
            mmcGetCard = find(da2, byteArrayOf(0xA3.toByte(), 0xEB.toByte(), 0x00, 0x13, 0x18, 0x1A, 0x02, 0xEB.toByte(), 0x00, 0x10))
            if (mmcGetCard >= 0) mmcGetCard -= 10
        }
        var mmcSetPart = -1
        var pos = 0
        while (true) {
            val f = find(da2, byteArrayOf(0xC3.toByte(), 0x69, 0x0A, 0x46, 0x10, 0xB5.toByte()), pos)
            if (f < 0) break
            if (f + 21 < da2.size && (da2[f + 20].toInt() and 0xFF) == 0xB3 && (da2[f + 21].toInt() and 0xFF) == 0x21) {
                mmcSetPart = f
                break
            }
            pos = f + 1
        }
        if (mmcSetPart < 0) mmcSetPart = find(da2, byteArrayOf(0xC3.toByte(), 0x69, 0x13, 0xF0.toByte(), 0x01, 0x03))
        var mmcRpmb = find(da2, byteArrayOf(0xF8.toByte(), 0xB5.toByte(), 0x06, 0x46, 0x9D.toByte(), 0xF8.toByte(), 0x18, 0x50))
        if (mmcRpmb < 0) mmcRpmb = find(da2, byteArrayOf(0x2D, 0xE9.toByte(), 0xF0.toByte(), 0x41, 0x4F, 0xF6.toByte(), 0xFD.toByte(), 0x74))

        var gUfsHba = -1
        var ufsQueue = -1
        var ufsTag = -1
        val up1 = find(da2, byteArrayOf(0x20, 0x46, 0x0B, 0xB0.toByte(), 0xBD.toByte(), 0xE8.toByte(), 0xF0.toByte(), 0x83.toByte(), 0x00, 0xBF.toByte()))
        if (up1 >= 0 && up1 + 14 <= da2.size) gUfsHba = i32le(da2, up1 + 10)
        if (gUfsHba == -1) {
            val up2 = find(da2, byteArrayOf(0x20, 0x46, 0x0D, 0xB0.toByte(), 0xBD.toByte(), 0xE8.toByte(), 0xF0.toByte(), 0x83.toByte()))
            if (up2 >= 0 && up2 + 12 <= da2.size) gUfsHba = i32le(da2, up2 + 8)
        }
        if (gUfsHba == -1) {
            val up3 = find(da2, byteArrayOf(0x21, 0x46, 0x02, 0xF0.toByte(), 0x02, 0xFB.toByte(), 0x1B, 0xE6.toByte(), 0x00, 0xBF.toByte()))
            if (up3 >= 0 && up3 + 22 <= da2.size) gUfsHba = i32le(da2, up3 + 18)
        }
        if (gUfsHba != -1) {
            val tag = find(da2, byteArrayOf(0xB5.toByte(), 0x00, 0xB1.toByte(), 0x90.toByte(), 0xF8.toByte()), 0, 1)
            if (tag >= 0) ufsTag = tag
            val q = find(da2, byteArrayOf(0x2D, 0xE9.toByte(), 0xF8.toByte(), 0x43, 0x01, 0x27))
            if (q >= 0) ufsQueue = q
        }
        if (register < 0 || mmcGetCard < 0) return null

        val out = template.copyOf()
        fun fill(marker: ByteArray, value: Int): Boolean {
            val i = find(out, marker)
            if (i < 0) return false
            p32le(value).copyInto(out, i)
            return true
        }
        val base = da2Address.toInt()
        fill(byteArrayOf(0x11, 0x11, 0x11, 0x11), (register + base) or 1)
        fill(byteArrayOf(0x22, 0x22, 0x22, 0x22), (mmcGetCard + base) or 1)
        fill(byteArrayOf(0x33, 0x33, 0x33, 0x33), if (mmcSetPart >= 0) (mmcSetPart + base) or 1 else 0)
        fill(byteArrayOf(0x44, 0x44, 0x44, 0x44), if (mmcRpmb >= 0) (mmcRpmb + base) or 1 else 0)
        fill(byteArrayOf(0x55, 0x55, 0x55, 0x55), if (ufsQueue >= 0) (ufsQueue + base) or 1 else 0)
        fill(byteArrayOf(0x66, 0x66, 0x66, 0x66), if (ufsTag >= 0) (ufsTag + base - 1) or 1 else 0)
        fill(byteArrayOf(0x77, 0x77, 0x77, 0x77), if (gUfsHba != -1) gUfsHba else 0)
        fill(byteArrayOf(0x88.toByte(), 0x88.toByte(), 0x88.toByte(), 0x88.toByte()), efuseAddr)
        return out
    }

    private fun find(data: ByteArray, pattern: ByteArray, start: Int = 0, wildcard: Int = -1): Int {
        if (pattern.isEmpty() || start < 0 || start > data.size - pattern.size) return -1
        var i = start
        while (i <= data.size - pattern.size) {
            var ok = true
            for (j in pattern.indices) {
                if (j == wildcard) continue
                if (data[i + j] != pattern[j]) { ok = false; break }
            }
            if (ok) return i
            i++
        }
        return -1
    }
}

/**
 * SEJ/HACC register-level signer. Port of mtkclient-rs security/sej.rs and Python's
 * SEJ_V3_Init/HACC_V3_Run. The hardware derives the AES key from HUID/HUK; the host only
 * writes data to HACC and reads back the 32-byte result. This is deliberately not replaced
 * by a software AES key: that is what makes SEJ-hardware unlocking device specific.
 */
internal class HaccSej(
    private val readRegister: (Int) -> Int,
    private val writeRegister: (Int, Int) -> Unit,
    private val sejBase: Int = 0x1000A000,
) {
    private fun w(offset: Int, value: Int) = writeRegister(sejBase + offset, value)
    private fun r(offset: Int): Int = readRegister(sejBase + offset)

    private fun waitAesReady(timeoutMs: Long = 400) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            if ((r(0x8) and 0x8000) != 0) return
            if (System.currentTimeMillis() >= deadline) throw ProtocolException("HACC 超时：等待 AES_RDY 失败")
            Thread.sleep(2)
        }
    }

    private fun clearKeys() {
        for (i in 0 until 8) w(0x20 + i * 4, 0)
    }

    /** Terminates a partially initialized HACC operation; safe to call repeatedly. */
    fun terminate() {
        runCatching { w(0x08, 0x02) }
        runCatching { clearKeys() }
        runCatching { w(0x0C, 0) }
        for (i in 0 until 4) runCatching { w(0x40 + i * 4, 0) }
    }

    /**
     * AES-128-CBC through the MediaTek HACC engine.  The key is derived by the chip from
     * HUID/HUK and never leaves the hardware.  The register sequence matches
     * GeekFlashCore's MtkSej.TransformCore (which itself follows mtkclient hwcrypto_sej.py)
     * including HACC_SECINIT0=1 and the legacy/non-legacy key-feedback branches.
     */
    @Synchronized
    fun aes128Cbc(data: ByteArray, encrypt: Boolean, legacy: Boolean): ByteArray {
        val padded = data.copyOf(((data.size + 15) / 16) * 16)
        val config = 0x02 or (if (encrypt) 0x01 else 0) // CBC | encrypt/decrypt
        val iv = intArrayOf(0x9ED40400.toInt(), 0x00E884A1, 0xE3F083BD.toInt(), 0x2F4E6D8A)
        val pattern = intArrayOf(
            0x2D44BB70, 0xA744D227.toInt(), 0xD0A9864B.toInt(), 0x83FFC244.toInt(),
            0x7EC8266B, 0x43E80FB2, 0x01A6348A, 0x2067F9A0,
            0x54536405, 0xD546A6B1.toInt(), 0x1CC3EC3A, 0xDE377A83.toInt(),
        )
        try {
            clearKeys()
            // GeekFlashCore writes HACC_SECINIT0=1 before the V3 key-feedback init.
            w(0x80, 1)
            w(0x04, 0x02) // ACON: CBC for meta-key generation
            w(0x0C, 0x110) // ACONK: BK2C | R2K (bind HUID/HUK)
            w(0x08, 0x02) // ACON2: clear
            for (i in iv.indices) w(0x40 + i * 4, iv[i])

            if (legacy) {
                val unk = r(0xBC)
                w(0xBC, unk or 2)
                w(0x08, r(0x08) or 0x40000000)
                val deadline = System.currentTimeMillis() + 400
                while (System.currentTimeMillis() < deadline) {
                    val v = r(0x08).toLong() and 0xFFFFFFFFL
                    if (v > 0x80000000L) break
                    Thread.sleep(1)
                }
                w(0xBC, r(0xBC) and 0xFFFFFFFE.toInt())
                w(0x0C, 0x10)
            } else {
                w(0xBC, 1)
                for (i in 0 until 3) {
                    for (j in 0..3) w(0x10 + j * 4, pattern[i * 4 + j])
                    w(0x08, 0x01)
                    waitAesReady()
                }
                w(0x08, 0x02)
                for (i in iv.indices) w(0x40 + i * 4, iv[i])
                w(0x0C, 0)
            }
            // ACON must be written after ACONK/ACON2 have been configured, matching the
            // reference implementation.  Writing it earlier caused HACC to return garbage.
            w(0x04, config)

            val out = java.io.ByteArrayOutputStream(padded.size)
            for (off in 0 until padded.size step 16) {
                for (j in 0..3) w(0x10 + j * 4, i32le(padded, off + j * 4))
                w(0x08, 0x01)
                waitAesReady()
                for (j in 0..3) out.write(p32le(r(0x50 + j * 4)))
            }
            return out.toByteArray()
        } catch (e: Throwable) {
            terminate()
            throw if (e is Exception) e else ProtocolException("HACC 操作失败：${e.message ?: e.javaClass.simpleName}")
        } finally {
            terminate()
        }
    }
}
