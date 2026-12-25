package com.xuanshi.mtk.protocol

import com.xuanshi.mtk.model.MtkInfo
import com.xuanshi.mtk.model.SecurityFlags
import kotlin.math.min

/**
 * MediaTek BootROM / Preloader protocol (the BROM "command" protocol).
 *
 * Reference: mtkclient's Port.py and mtk_preloader.py (GPL-3.0). This is an independent
 * Kotlin implementation for Android USB Host. It intentionally contains no chip-specific
 * exploit payloads and never writes to SoC registers.
 */
class MtkBromSession(val transport: UsbTransport) {

    fun open() {
        transport.open()
    }

    /**
     * Performs the 4-byte 0xA0 0x0A 0x50 0x05 sync exchange.
     * The BootROM answers each byte with its bitwise complement.
     */
    fun handshake(maxAttempts: Int = 14) {
        val start = byteArrayOf(0xA0.toByte(), 0x0A, 0x50, 0x05)
        var lastError: Exception? = null
        for (attempt in 1..maxAttempts) {
            try {
                transport.drain(12)
                for (b in start) {
                    transport.write(byteArrayOf(b), 400)
                    val echo = transport.readExact(1, 350)
                    val expected = (b.toInt().inv() and 0xFF).toByte()
                    if (echo[0] != expected) {
                        throw ProtocolException("握手回显不匹配：期望 ${"%02X".format(expected)}，收到 ${echo.toHex()}")
                    }
                }
                return
            } catch (e: Exception) {
                lastError = e
                runCatching { transport.drain(20) }
                Thread.sleep(70)
            }
        }
        throw ProtocolException(
            "设备没有回应 BROM 握手。请断电后重新进入 BROM / Preloader 模式，" +
                "确认使用支持 OTG 的数据线，并在弹窗中允许 USB 访问。" +
                (lastError?.let { "（${it.message}）" } ?: ""),
        )
    }

    fun echo(data: ByteArray, timeoutMs: Int = 1600) {
        transport.write(data, timeoutMs)
        val received = transport.readExact(data.size, timeoutMs)
        if (!received.contentEquals(data)) {
            throw ProtocolException("BROM 回显不匹配：${received.toHex()}")
        }
    }

    /** Echoes the command byte, then reads [responseLength] bytes. */
    fun sendCommand(command: Int, responseLength: Int, timeoutMs: Int = 1600): ByteArray {
        echo(byteArrayOf(command.toByte()), timeoutMs)
        return transport.readExact(responseLength, timeoutMs)
    }

    fun readDeviceInfo(): MtkInfo {
        val hw = sendCommand(0xFD, 4)
        var hwCode = u16be(hw, 0)
        var hwVer = u16be(hw, 2)
        var hwSub = 0
        var swVer = 0

        // 0xFC is optional on very old BootROMs. When present it gives the real HW/SW version
        // fields that the DA loader table is keyed against.
        runCatching { sendCommand(0xFC, 8) }.getOrNull()?.let { v ->
            hwSub = u16be(v, 0)
            hwVer = u16be(v, 2)
            swVer = u16be(v, 4)
        }

        var targetConfig = 0L
        runCatching {
            echo(byteArrayOf(0xD8.toByte()), 1200)
            val raw = transport.readExact(6, 1200)
            targetConfig = u32be(raw, 0)
        }

        val blResponse = runCatching {
            transport.write(byteArrayOf(0xFE.toByte()))
            transport.readExact(1, 1200)[0].toInt() and 0xFF
        }.getOrNull()
        val isBrom = blResponse == 0xFE
        val blVer = blResponse ?: 0

        val bromVer = runCatching {
            transport.write(byteArrayOf(0xFF.toByte()))
            transport.readExact(1, 1200)[0].toInt() and 0xFF
        }.getOrNull() ?: 0

        val bits = targetConfig
        val flags = SecurityFlags(
            sbc = bits and 0x1L != 0L,
            sla = bits and 0x2L != 0L,
            daa = bits and 0x4L != 0L,
            swjtag = bits and 0x8L != 0L,
            epp = bits and 0x10L != 0L,
            cert = bits and 0x20L != 0L,
            memRead = bits and 0x40L != 0L,
            memWrite = bits and 0x80L != 0L,
            cmdC8 = bits and 0x100L != 0L,
        )
        return MtkInfo(
            hwCode = hwCode,
            hwSubCode = hwSub,
            hwVer = hwVer,
            swVer = swVer,
            bromVer = bromVer,
            blVer = blVer,
            isBrom = isBrom,
            targetConfig = targetConfig,
            security = flags,
            chipName = chipName(hwCode),
        )
    }

    /** Reads 32-bit words. The address must be word-aligned. */
    fun readMemory32(address: Long, dwords: Int): ByteArray {
        require(dwords in 1..512) { "单次最多读取 512 个字（2 KB）" }
        require(address and 3L == 0L) { "地址必须 4 字节对齐" }
        echo(byteArrayOf(0xD1.toByte()))
        echo(p32be(address))
        echo(p32be(dwords))
        val status = u16be(transport.readExact(2, 1600), 0)
        if (status > 0xFF) throw ProtocolException("BROM 拒绝读取，状态 0x${status.toString(16)}")
        val data = transport.readExact(dwords * 4, 3000)
        val finalStatus = u16be(transport.readExact(2, 1600), 0)
        if (finalStatus > 0xFF) throw ProtocolException("BROM 读取结束状态异常 0x${finalStatus.toString(16)}")
        return data
    }

    /** Writes 32-bit words, each acknowledged by the BootROM. */
    fun writeMemory32(address: Long, words: IntArray) {
        require(words.size in 1..128) { "单次最多写入 128 个字（512 B）" }
        require(address and 3L == 0L) { "地址必须 4 字节对齐" }
        echo(byteArrayOf(0xD4.toByte()))
        echo(p32be(address))
        echo(p32be(words.size))
        val status = u16be(transport.readExact(2, 1600), 0)
        if (status > 0xFF) throw ProtocolException("BROM 拒绝写入，状态 0x${status.toString(16)}")
        for (w in words) echo(p32be(w))
        val finalStatus = u16be(transport.readExact(2, 1600), 0)
        if (finalStatus > 0xFF) throw ProtocolException("BROM 写入结束状态异常 0x${finalStatus.toString(16)}")
    }

    /**
     * Uploads a signed DA1 blob to SRAM. The last [signatureLength] bytes are treated as
     * the signature. No SLA/DAA bypass is attempted: if the BootROM asks for either, the
     * call fails with a readable error and the caller falls back safely.
     */
    fun sendDa(address: Long, blob: ByteArray, signatureLength: Int) {
        require(blob.size >= signatureLength) { "DA1 镜像长度小于签名长度" }
        val plain = blob.copyOfRange(0, blob.size - signatureLength)
        val signature = blob.copyOfRange(blob.size - signatureLength, blob.size)
        val (checksum, payload) = prepareDaTransfer(plain, signature, blob.size)
        echo(byteArrayOf(0xD7.toByte()))
        echo(p32be(address))
        echo(p32be(payload.size))
        echo(p32be(signatureLength))
        val status = u16be(transport.readExact(2, 2500), 0)
        if (status == 0x1D0D) {
            throw ProtocolException("BootROM 要求 SLA 签名认证（0x1D0D）。本版本不包含 SLA 绕过，无法继续发送 DA")
        }
        if (status > 0xFF) throw ProtocolException("BootROM 拒绝 SEND_DA，状态 0x${status.toString(16)}")
        uploadPayload(payload, checksum)
    }

    private fun uploadPayload(data: ByteArray, expectedChecksum: Int) {
        // The BootROM expects a sequence of packets matching the IN endpoint's packet size.
        // A ZLP terminates transfers at 0x2000-byte boundaries and at the end.
        val packet = transport.inPacketSize.coerceAtLeast(64)
        var pos = 0
        while (pos < data.size) {
            val n = min(packet, data.size - pos)
            transport.write(data.copyOfRange(pos, pos + n), 1200)
            pos += n
            if (pos % 0x2000 == 0) transport.writeZeroLength(1200)
        }
        transport.writeZeroLength(1200)
        Thread.sleep(130)
        val ack = transport.readExact(4, 6000)
        val checksum = u16be(ack, 0)
        val status = u16be(ack, 2)
        if (status > 0xFF) throw ProtocolException("DA 数据上传被拒绝，状态 0x${status.toString(16)}")
        if (checksum != 0 && expectedChecksum != checksum) {
            // mtkclient treats a non-zero checksum difference as a warning only. Some loader
            // versions report the checksum over a slightly different byte range but still
            // execute the DA correctly, so the device's status remains authoritative here.
        }
    }

    fun jumpDa(address: Long) {
        echo(byteArrayOf(0xD5.toByte()))
        transport.write(p32be(address), 2000)
        val resAddress = u32be(transport.readExact(4, 2500), 0)
        if (resAddress != address) {
            throw ProtocolException("JUMP_DA 地址回显不匹配（0x${resAddress.toString(16)}）")
        }
        val status = u16be(transport.readExact(2, 2500), 0)
        if (status != 0) throw ProtocolException("JUMP_DA 失败，状态 0x${status.toString(16)}")
        Thread.sleep(120)
    }

    companion object {
        val START_COMMAND = byteArrayOf(0xA0.toByte(), 0x0A, 0x50, 0x05)

        /** XOR over little-endian 16-bit words, exactly as expected by SEND_DA. */
        fun prepareDaTransfer(plain: ByteArray, signature: ByteArray, maxSize: Int): Pair<Int, ByteArray> {
            val body = if (plain.size + signature.size > maxSize) plain.copyOf(maxSize - signature.size) else plain
            val out = join(body, signature)
            val even = if (out.size % 2 == 0) out else out + 0
            var checksum = 0
            var i = 0
            while (i + 1 < even.size) {
                checksum = checksum xor u16le(even, i)
                i += 2
            }
            return (checksum and 0xFFFF) to even
        }

        /**
         * BootROM sometimes reports a marketing/SoC hardware code that differs from the
         * Download Agent table's hardware code. Examples: MT8788/MT6771 reports 0x0788 while
         * the DA table is keyed by 0x6771; MT6765/MT8768T reports 0x0766 -> 0x6765.
         * Mapping is derived from the catalog in GeekFlashCore's MtkChipCatalog.cs.
         */
        fun daHardwareCode(hwCode: Int): Int = when (hwCode) {
            0x633 -> 0x6570
            0x321, 0x335, 0x337 -> 0x6735
            0x699 -> 0x6739
            0x601, 0x326 -> 0x6755
            0x551 -> 0x6757
            0x688, 0x507 -> 0x6758
            0x717 -> 0x6761
            0x690 -> 0x6763
            0x766 -> 0x6765
            0x707 -> 0x6768
            0x788 -> 0x6771
            0x725 -> 0x6779
            0x1066 -> 0x6781
            0x813 -> 0x6785
            0x279 -> 0x6797
            0x562 -> 0x6799
            0x989 -> 0x6833
            0x996 -> 0x6853
            0x886 -> 0x6873
            0x959 -> 0x6877
            0x816 -> 0x6885
            0x950 -> 0x6893
            0x930 -> 0x8195
            0x8172, 0x8176 -> 0x8173
            0x908 -> 0x8696
            else -> hwCode
        }

        fun chipName(hwCode: Int): String = when (hwCode) {
            0x633 -> "MT6570 / MT8321"
            0x6580 -> "MT6580"
            0x6582 -> "MT6582"
            0x6583 -> "MT6583 / MT6589"
            0x6592 -> "MT6592"
            0x6595 -> "MT6595"
            0x321, 0x335, 0x337 -> "MT6735 / MT6737 / MT6753"
            0x6735 -> "MT6735"
            0x6739 -> "MT6739"
            0x699 -> "MT6739 / MT6731 / MT8765"
            0x6752 -> "MT6752"
            0x601 -> "MT6750"
            0x6755 -> "MT6755 / Helio P10"
            0x326 -> "MT6750 / MT6755 · Helio P10/P15/P18"
            0x6757 -> "MT6757 / Helio P20"
            0x551 -> "MT6757 · Helio P20"
            0x6758 -> "MT6758 / Helio P30"
            0x688, 0x507 -> "MT6758 · Helio P30"
            0x717 -> "MT6761 / MT6762 · Helio A22/P22"
            0x6761 -> "MT6761 / Helio A22"
            0x690 -> "MT6763 · Helio P23"
            0x6763 -> "MT6763 / Helio P23"
            0x766 -> "MT8768T / MT6765 · Helio P35/G35"
            0x6765 -> "MT6765 / Helio P35 · G35"
            0x707 -> "MT6768 / MT6769 · Helio P65/G85"
            0x6768 -> "MT6768 / Helio P65 · G70"
            0x788 -> "MT8788 / MT6771 · Helio P60/P70"
            0x6771 -> "MT6771 / Helio P60 · P70"
            0x725 -> "MT6779 · Helio P90"
            0x6779 -> "MT6779 / Helio P90"
            0x1066 -> "MT6781 · Helio G96"
            0x6781 -> "MT6781 / Helio G96"
            0x813 -> "MT6785 · Helio G90"
            0x6785 -> "MT6785 / Helio G90"
            0x1208 -> "MT6789 / MT8781V · Helio G99"
            0x6789 -> "MT6789 / Helio G99"
            0x279 -> "MT6797 · Helio X20/X23/X25/X27"
            0x6795 -> "MT6795 / Helio X10"
            0x6797 -> "MT6797 / Helio X20"
            0x562 -> "MT6799 · Helio X30/X35"
            0x6799 -> "MT6799 / Helio X30"
            0x992 -> "MT6880 / MT6890"
            0x989 -> "MT6833 · Dimensity 700"
            0x6833 -> "MT6833 / Dimensity 700"
            0x996 -> "MT6853 · Dimensity 720"
            0x6853 -> "MT6853 / Dimensity 720"
            0x886 -> "MT6873 · Dimensity 800/820"
            0x6873 -> "MT6873 / Dimensity 800"
            0x959 -> "MT6877 · Dimensity 900/1080"
            0x6877 -> "MT6877 / Dimensity 900"
            0x816 -> "MT6885 / MT6883 / MT6889 · Dimensity 1000"
            0x6885 -> "MT6885 / Dimensity 1000"
            0x950 -> "MT6893 · Dimensity 1200"
            0x6893 -> "MT6893 / Dimensity 1200"
            0x907 -> "MT6983 · Dimensity 9000/9000+"
            0x1129 -> "MT6855 · Dimensity 8100"
            0x1172 -> "MT6895 · Dimensity 8200"
            0x1203 -> "MT6897 · Dimensity 8300"
            0x1229 -> "MT6886 · Dimensity 7200"
            0x1296 -> "MT6985 · Dimensity 9200/9200+"
            0x1471 -> "MT6993 · Dimensity 9500"
            0x930 -> "MT8195 · Kompanio 1200"
            0x8163 -> "MT8163"
            0x8167 -> "MT8167"
            0x8168 -> "MT8168"
            0x8173 -> "MT8173"
            0x908 -> "MT8696"
            0x8512 -> "MT8512"
            else -> "MT${"%04X".format(hwCode)}"
        }

        /** Hardware codes whose stock loader is the newer XML/v6 protocol. */
        fun isXmlOnlyHardware(hwCode: Int): Boolean = hwCode in setOf(
            0x907, 0x992, 0x1129, 0x1172, 0x1229, 0x1296, 0x1471,
        )
    }
}
