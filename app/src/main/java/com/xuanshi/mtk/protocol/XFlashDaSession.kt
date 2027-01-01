package com.xuanshi.mtk.protocol

import com.xuanshi.mtk.model.MtkInfo
import com.xuanshi.mtk.model.RebootTarget
import com.xuanshi.mtk.model.StorageKind
import com.xuanshi.mtk.model.StorageSummary
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.min

private const val XF_MAGIC = 0xFEEEEEEFL
private const val XF_SYNC = 0x434E5953L
private const val XF_DATA_PROTOCOL = 1L

private object XCmd {
    const val FORMAT = 0x010003
    const val SHUTDOWN = 0x010007
    const val WRITE_DATA = 0x010004
    const val READ_DATA = 0x010005
    const val BOOT_TO = 0x010008
    const val DEVICE_CTRL = 0x010009
    const val INIT_EXT_RAM = 0x01000A
    const val SETUP_ENVIRONMENT = 0x010100
    const val SETUP_HW_INIT_PARAMS = 0x010101
    const val SET_CHECKSUM_LEVEL = 0x020003
    const val SET_RESET_KEY = 0x020004
    const val GET_EMMC_INFO = 0x040001
    const val GET_UFS_INFO = 0x040004
    const val GET_DA_VERSION = 0x040005
    const val GET_EXPIRE_DATE = 0x040011
    const val GET_PACKET_LENGTH = 0x040007
    const val GET_RAM_INFO = 0x04000C
    const val GET_CONNECTION_AGENT = 0x04000A
    const val SLA_ENABLED_STATUS = 0x040016
}

private class XFlashWire(val transport: UsbTransport) {
    var trace: ((String) -> Unit)? = null

    private fun preview(data: ByteArray, max: Int = 40): String =
        data.copyOfRange(0, minOf(max, data.size)).joinToString("") { "%02X".format(it) }

    fun note(message: String) {
        runCatching { trace?.invoke(message) }
    }

    fun xsend(payload: ByteArray) {
        note("TX flow ${payload.size}B ${preview(payload)}")
        // Keep the 12-byte flow header and the payload in two separate USB transfers, exactly
        // like mtkclient's xsend() and 刷机匣's serial log (写:LEN 12, then 写:LEN 4).
        // BROM-derived DA1 tolerates header+payload in one bulk transfer (it is a byte stream),
        // but the DA2 USB stack used by this MT6771 does not: after the DA2 SYNC, combined
        // 16-byte DEVICE_CTRL writes got no reply at all, while every earlier frame type that
        // was written header-then-payload worked. This boundary matters on DA2.
        transport.write(join(p32le(XF_MAGIC), p32le(XF_DATA_PROTOCOL), p32le(payload.size)), 3000)
        transport.write(payload, 3000)
    }

    fun xsendInt(value: Int) = xsend(p32le(value))

    fun xread(timeoutMs: Int = 8000): ByteArray {
        while (true) {
            val hdr = transport.readExact(12, timeoutMs)
            val magic = u32le(hdr, 0)
            if (magic != XF_MAGIC) throw ProtocolException("DA 响应魔数错误 0x${magic.toString(16)}")
            val dataType = i32le(hdr, 4)
            val len = i32le(hdr, 8)
            if (len < 0 || len > 64 * 1024 * 1024) throw ProtocolException("DA 响应长度异常（$len）")
            val payload = transport.readExact(len, maxOf(timeoutMs, 8000))
            when (dataType) {
                2 -> {
                    // DT_MESSAGE: asynchronous DA log/USB message; skip without misaligning the flow.
                    note("RX message ${payload.size}B ${String(payload, Charsets.UTF_8).take(100).replace("\n", " ")}")
                    continue
                }
                1 -> {
                    note("RX flow ${payload.size}B ${if (payload.size <= 64) preview(payload) else preview(payload, 16) + "…"}")
                    return payload
                }
                else -> throw ProtocolException("DA 返回了未知的数据帧类型 $dataType")
            }
        }
    }

    /** Reads a status frame. Returns 0 on success, otherwise the DA status code. */
    fun status(timeoutMs: Int = 8000): Long {
        val payload = xread(timeoutMs)
        val value = if (payload.isEmpty()) 0L else when {
            payload.size >= 4 -> {
                val v = u32le(payload, 0)
                if (v == 0L || v == 0xFEEEEEEFL) 0L else v
            }
            payload.size >= 2 -> u16le(payload, 0).toLong()
            else -> 0L
        }
        note("STATUS 0x${value.toString(16)}")
        return value
    }

    fun statusError(status: Long): String = when (status) {
        0xc0020053L -> "DA 拒绝：Anti-rollback 版本校验失败"
        0xc0020004L -> "DA 拒绝：下载被安全策略禁止"
        0xc0040050L -> "DA 拒绝：当前操作或参数不受支持"
        0xc0070004L -> "DA 写入数据失败"
        else -> "DA 返回错误状态 0x${status.toString(16)}"
    }

    fun ensureOk(status: Long, what: String) {
        if (status != 0L) throw ProtocolException("$what：${statusError(status)}")
    }

    /** Writes one parameter frame without consuming a status. */
    // DA expects large parameter/data payloads in 512-byte USB transfers (mtkclient
    // send_param uses min(length, 0x200)). 4KB chunks made every large WRITE_DATA
    // (OEM frp / vbmeta / seccfg) cause the device to disconnect.
    fun writeParamNoStatus(param: ByteArray, chunkSize: Int = 512) {
        note("TX param ${param.size}B ${if (param.size <= 64) preview(param) else preview(param, 16) + "…"}")
        transport.write(join(p32le(XF_MAGIC), p32le(XF_DATA_PROTOCOL), p32le(param.size)))
        var p = 0
        while (p < param.size) {
            val n = min(chunkSize, param.size - p)
            transport.write(param.copyOfRange(p, p + n))
            p += n
        }
    }

    /** write_param(s): writes all frames, then reads exactly one status. */
    fun sendParams(params: List<ByteArray>): Long {
        for (param in params) writeParamNoStatus(param)
        return status()
    }

    /** send_data: header + raw bytes + one status. */
    fun sendDataFrame(data: ByteArray): Long {
        note("TX data ${data.size}B ${preview(data, 16)}")
        transport.write(join(p32le(XF_MAGIC), p32le(XF_DATA_PROTOCOL), p32le(data.size)))
        transport.write(data, 5000)
        return status()
    }

    fun deviceCtrlHeader(command: Int): Boolean {
        xsendInt(XCmd.DEVICE_CTRL)
        val s0 = status()
        if (s0 != 0L) {
            ensureOk(s0, "DEVICE_CTRL")
            return false
        }
        xsendInt(command)
        val s1 = status()
        if (s1 != 0L) {
            ensureOk(s1, "设备控制 0x${command.toString(16)}")
            return false
        }
        return true
    }

    /** send_devctrl(param=None) + caller-side trailing status. */
    fun devCtrlData(command: Int): ByteArray {
        deviceCtrlHeader(command)
        val data = xread()
        val st = status()
        ensureOk(st, "设备控制 0x${command.toString(16)}")
        return data
    }

    /** send_devctrl(param=bytes): ack is consumed inside send_param. */
    fun devCtrlParam(command: Int, param: ByteArray): Boolean {
        deviceCtrlHeader(command)
        val st = sendParams(listOf(param))
        if (st != 0L) {
            ensureOk(st, "设备参数 0x${command.toString(16)}")
            return false
        }
        return true
    }
}

/**
 * XFlash DA stage 2 client. It uses the legacy binary XFlash protocol (MTK_DA_V5).
 * XML / DA v6 and per-chip security bypasses (DAA, SLA, SBC patch, SEJ key derivation)
 * are out of scope for this build.
 */
class XFlashDaSession private constructor(
    val transport: UsbTransport,
    val info: MtkInfo,
    val storage: StorageSummary,
    val daVersion: String,
    val readPacketLength: Int,
    val writePacketLength: Int,
    private val wire: XFlashWire,
    val da2Image: ByteArray,
    private val da2Address: Long,
    private val daHwCode: Int,
) {
    private val haccByBase = HashMap<Int, HaccSej>()
    val daExtEnabled: Boolean get() = haccByBase.isNotEmpty()
    private val preferredSejBase: Int get() = when (daHwCode) {
        0x1172 -> 0x1C009000
        else -> 0x1000A000
    }

    fun close() = transport.close()

    /**
     * Load the MTK DA extension (da_x.bin) after DA2 is running. The template is patched with
     * DA2-internal function addresses, uploaded at the fixed extension address, then claimed
     * with CUSTOM_ACK. Once this succeeds, CUSTOM_READREGISTER/WRITEREGISTER and HACC become
     * available. This is the same mechanism 刷机匣 and mtkclient-rs use.
     */
    private fun enableDaExtensions(template: ByteArray, report: (String) -> Unit): Boolean {
        val ext = DaExtensions.generate(template, da2Image, da2Address, DaExtensions.efuseAddressFor(daHwCode)) ?: return false
        report("INFO DA Extensions template patched (${ext.size}B) at 0x${DaExtensions.DA_EXT_ADDRESS.toString(16)}")
        wire.xsendInt(XCmd.BOOT_TO)
        wire.ensureOk(wire.status(), "BOOT_TO DA Extensions")
        wire.writeParamNoStatus(join(p64le(DaExtensions.DA_EXT_ADDRESS), p64le(ext.size.toLong())))
        wire.ensureOk(wire.sendDataFrame(ext), "发送 DA Extensions")
        Thread.sleep(500)
        val boot = wire.status(15000)
        report("INFO DA Extensions boot status=0x${boot.toString(16)}")
        if (boot != 0L && boot != XF_SYNC) return false
        val ret = wire.devCtrlData(DaExtensions.CUSTOM_ACK)
        report("INFO DA Extensions CUSTOM_ACK=${ret.joinToString("") { "%02X".format(it) }}")
        if (ret.size < 4 || u32le(ret, 0) != 0xA1A2A3A4L) return false
        // The extension replaces the device-control dispatcher. Tell it whether this is UFS.
        runCatching { wire.devCtrlParam(DaExtensions.CUSTOM_SET_STORAGE, p32le(if (storage.kind == StorageKind.UFS) 1 else 0)) }
        haccByBase[preferredSejBase] = HaccSej({ customReadHaccRegister(it) }, { addr, value -> customWriteHaccRegister(addr, value) }, preferredSejBase)
        report("INFO DA Extensions enabled: HACC register access ready (sejBase=0x${preferredSejBase.toString(16)})")
        return true
    }

    private fun customReadHaccRegister(address: Int): Int {
        if (!wire.deviceCtrlHeader(DaExtensions.CUSTOM_READREGISTER)) throw ProtocolException("DA Extensions 读寄存器命令被拒绝")
        // da_x.bin's 0x0F0002 handler reads exactly one FLOW parameter (the address),
        // loads the 32-bit word and sends it back as a 4-byte data frame.  Sending an
        // extra count frame here left one unread FLOW on the wire and shifted every
        // following HACC register write, producing garbage signatures.
        wire.xsend(p32le(address))
        val data = wire.xread()
        wire.ensureOk(wire.status(), "CUSTOM_READREGISTER")
        if (data.size < 4) throw ProtocolException("DA Extensions 读寄存器返回长度不足（${data.size}B）")
        return i32le(data, 0)
    }

    private fun customWriteHaccRegister(address: Int, value: Int) {
        if (!wire.deviceCtrlHeader(DaExtensions.CUSTOM_WRITEREGISTER)) throw ProtocolException("DA Extensions 写寄存器命令被拒绝")
        wire.xsend(p32le(address))
        wire.xsend(p32le(value))
        wire.ensureOk(wire.status(), "CUSTOM_WRITEREGISTER")
    }

    /**
     * Encrypt (for building a new hash) or decrypt (for verifying an existing hash) via
     * the on-chip HACC engine.  [base] selects the chip's SEJ register window; both the
     * MT6771/MT6768-era 0x1000A000 and MT6895's 0x1C009000 are supported.
     */
    @Synchronized
    fun haccAes128Cbc(
        data: ByteArray,
        legacy: Boolean,
        encrypt: Boolean,
        base: Int = preferredSejBase,
    ): ByteArray {
        if (haccByBase.isEmpty()) throw ProtocolException("DA Extensions 未启用，HACC/SEJ 硬件签名不可用")
        val signer = haccByBase.getOrPut(base) {
            HaccSej({ customReadHaccRegister(it) }, { addr, value -> customWriteHaccRegister(addr, value) }, base)
        }
        return signer.aes128Cbc(data, encrypt, legacy)
    }

    /**
     * XFlash SHUTDOWN command. GeekFlashCore and mtkclient both send an 8 × uint32
     * parameter block: hasFlags, enableWDT, asyncMode, bootMode (0 system/shutdown,
     * 2 fastboot), downloadBit, dontResetRtc, leaveUsb, reserved.
     * Only SYSTEM, FASTBOOT and POWER_OFF are native XFlash targets. Fastbootd is reached
     * by a staged Fastboot → "reboot-fastboot" command handled in the ViewModel.
     */
    fun reboot(target: RebootTarget) {
        if (target == RebootTarget.RECOVERY || target == RebootTarget.FASTBOOTD) {
            throw ProtocolException("XFlash DA 不能直接重启到 ${target.label}")
        }
        try {
            wire.xsendInt(XCmd.SHUTDOWN)
            wire.ensureOk(wire.status(), "SHUTDOWN")
            wire.ensureOk(wire.sendParams(listOf(xflashRebootParams(target))), "发送重启参数")
        } finally {
            // mtkclient closes/reset the USB handle immediately after SHUTDOWN. Keeping the
            // old DA interface open made MTK DA jump back to Preloader and then wait in
            // download mode because the host was still holding the USB session.
            transport.close()
        }
    }

    fun loadPartitionTable(): ParsedTable =
        PartitionTables.read(storage.capacityBytes, storage.blockSize) { offset, length ->
            readBytes(offset, length)
        }

    /** Stop per-frame XF tracing after the startup + partition-table phase. */
    fun stopTracing() {
        wire.trace = null
    }

    /**
     * Reads [length] bytes starting at [offset] and streams chunks to [onChunk].
     * [onProgress] receives a fraction in 0..1 (nullable when total is zero).
     */
    fun readToSink(
        offset: Long,
        length: Long,
        onChunk: (ByteArray) -> Unit,
        partCode: Int = storage.kind.partCode,
        onProgress: (Float) -> Unit = {},
    ) {
        if (offset < 0 || length <= 0 || offset + length > storage.capacityBytes) {
            throw ProtocolException("读取范围超出存储容量：offset=$offset, length=$length")
        }
        wire.note("INFO READ_DATA offset=$offset length=$length storage=${storage.kind}")
        wire.xsendInt(XCmd.READ_DATA)
        wire.ensureOk(wire.status(), "开始读取")
        val param = dataParam(offset, length, partCode)
        wire.ensureOk(wire.sendParams(listOf(param)), "发送读取参数")
        wire.ensureOk(wire.status(), "等待 DA 准备数据")

        var remaining = length
        var done = 0L
        while (remaining > 0) {
            val hdr = transport.readExact(12, 15000)
            val magic = u32le(hdr, 0)
            if (magic != XF_MAGIC) throw ProtocolException("读取数据包魔数错误 0x${magic.toString(16)}")
            val len = i32le(hdr, 8)
            if (len < 0 || len > 64 * 1024 * 1024) throw ProtocolException("读取数据包长度异常（$len）")
            val payload = transport.readExact(len, 20000)
            if (len > 4) {
                if (payload.size.toLong() > remaining + 4) throw ProtocolException("DA 返回的数据超出请求长度")
                if (payload.size + done.toLong() > length) throw ProtocolException("DA 返回的数据超出分区范围")
                onChunk(payload)
                done += payload.size
                remaining -= payload.size
                ackReadData()
                onProgress((done.toDouble() / length.toDouble()).coerceIn(0.0, 1.0).toFloat())
            } else {
                val flag = if (len == 4) u32le(payload, 0) else if (len >= 2) u16le(payload, 0).toLong() else 0L
                if (flag != 0L && flag != XF_MAGIC) throw ProtocolException("DA 报告读取错误：0x${flag.toString(16)}")
                break
            }
        }
        onProgress(1f)
    }

    /**
     * Acknowledge each READ_DATA chunk. Both the 12-byte header and the 4-byte zero payload
     * are written as separate USB transfers, and the DA's status frame must be consumed before
     * reading the next chunk (刷机匣: 写:LEN 12, 写:LEN 4, 读:LEN 12, 读:LEN 4 = 0).
     */
    private fun ackReadData() {
        wire.xsendInt(0)
        wire.ensureOk(wire.status(), "确认接收数据")
    }

    fun readBytes(offset: Long, length: Int, partCode: Int = storage.kind.partCode): ByteArray {
        if (length < 0 || length > 32 * 1024 * 1024) throw ProtocolException("单次内存读取长度非法：$length")
        if (length == 0) return ByteArray(0)
        val out = ByteArrayOutputStream(length)
        readToSink(offset, length.toLong(), { out.write(it) }, partCode = partCode)
        return out.toByteArray()
    }

    /**
     * Read-modify-write Android bootloader_message at the start of misc, then
     * verify it. Only the first 512 bytes are written; recovery/stage/reserved
     * bytes outside command[32]+status[32] are preserved. A null/blank command
     * clears a stale BCB command before a normal reboot-to-system.
     */
    fun updateBootloaderMessage(miscOffset: Long, miscSize: Long, command: String?): Boolean {
        if (miscSize < BootloaderMessage.WRITE_BYTES) {
            throw ProtocolException("misc 分区过小（$miscSize 字节），无法写入 bootloader_message")
        }
        val original = readBytes(miscOffset, BootloaderMessage.WRITE_BYTES)
        val patched = BootloaderMessage.patch(original, command)
        if (original.contentEquals(patched)) return false
        writeFrom(miscOffset, ByteArrayInputStream(patched), BootloaderMessage.WRITE_BYTES.toLong()) {}
        val readback = readBytes(miscOffset, BootloaderMessage.WRITE_BYTES)
        if (!readback.contentEquals(patched)) {
            throw ProtocolException("misc bootloader_message 回读校验失败")
        }
        return true
    }

    /**
     * Writes [size] bytes from [input] to [offset]. [size] is padded to a 512-byte boundary
     * with zeros. If the stream ends early, the remainder is also padded with zeros.
     */
    /**
     * XFlash FORMAT (erase) range. Parameter is 56 bytes: storage kind, section (parttype),
     * offset, length and 8 zero NAND-extension dwords. DA sends 0x40040004 CONTINUE with a
     * delay in ms (read by status()) until it finally reports 0x40040005 COMPLETE.
     */
    fun erase(offset: Long, length: Long, partCode: Int = storage.kind.partCode) {
        if (offset < 0 || length <= 0 || offset + length > storage.capacityBytes) {
            throw ProtocolException("擦除范围超出存储容量：offset=$offset, length=$length")
        }
        val storageCode = when (storage.kind) {
            StorageKind.EMMC -> 0x1
            StorageKind.UFS -> 0x30
            else -> 0x1
        }
        wire.xsendInt(XCmd.FORMAT)
        wire.ensureOk(wire.status(), "FORMAT 准备")
        val param = join(
            p32le(storageCode), p32le(partCode), p64le(offset), p64le(length), ByteArray(32),
        )
        wire.ensureOk(wire.sendParams(listOf(param)), "FORMAT 参数")
        var status = wire.status(15000)
        var guard = 0
        while (status == 0x40040004L) {
            if (++guard > 20000) throw ProtocolException("擦除超时：DA 连续返回 CONTINUE")
            val delayMs = wire.status(8000).coerceIn(0L, 5000L)
            if (delayMs > 0) Thread.sleep(delayMs)
            // ack(): flow frame with a zero uint32, then DA returns the next status.
            wire.xsend(p32le(0))
            status = wire.status(15000)
        }
        if (status != 0x40040005L) {
            throw ProtocolException("擦除失败：DA 返回状态 0x${status.toString(16)}")
        }
    }

    fun writeFrom(offset: Long, input: InputStream, size: Long, onProgress: (Float) -> Unit) {
        if (size <= 0) throw ProtocolException("镜像文件为空")
        val alignedSize = alignUp(size, 512)
        if (offset < 0 || offset + alignedSize > storage.capacityBytes) {
            throw ProtocolException("写入范围超出存储容量：offset=$offset, length=$alignedSize")
        }
        wire.xsendInt(XCmd.WRITE_DATA)
        wire.ensureOk(wire.status(), "开始写入")
        wire.ensureOk(wire.sendParams(listOf(dataParam(offset, alignedSize))), "发送写入参数")

        var written = 0L
        var read = 0L
        while (written < alignedSize) {
            val want = min(writePacketLength.toLong(), alignedSize - written).toInt().coerceAtLeast(512)
            val chunk = ByteArray(want)
            var filled = 0
            while (filled < want && read < size) {
                val toRead = min(want - filled, (size - read).toInt())
                val r = input.read(chunk, filled, toRead)
                if (r < 0) break
                filled += r
                read += r
            }
            while (read < size && filled < want) {
                val r = input.read(chunk, filled, want - filled)
                if (r < 0) break
                filled += r
                read += r
            }
            // Anything left in this chunk is already zero. If the source ended early, subsequent
            // chunks are all zero as well.
            var checksum = 0
            for (b in chunk) checksum += (b.toInt() and 0xFF)
            checksum = checksum and 0xFFFF
            wire.ensureOk(
                wire.sendParams(listOf(p32le(0), p32le(checksum), chunk)),
                "写入数据块（offset=${offset + written}）",
            )
            written += want
            onProgress((written.toDouble() / alignedSize.toDouble()).coerceIn(0.0, 1.0).toFloat())
        }
        wire.ensureOk(wire.status(12000), "完成写入")
        // CC_OPTIONAL_DOWNLOAD_ACT is an optional finalize notification. mtkclient ignores its
        // response, and skipping it avoids leaving an unread frame on some loader versions.
        onProgress(1f)
    }

    private fun dataParam(offset: Long, length: Long, partCode: Int = storage.kind.partCode): ByteArray {
        // XFlash READ_DATA/WRITE_DATA parameters are 56 bytes: <storage, part, addr, size>
        // followed by eight NAND-extension u32 fields. The old 48-byte layout omitted the last
        // 8 bytes. 刷机匣's successful READ_DATA log sends a 0x38-byte parameter frame.
        val out = ByteArray(56)
        p32le(storage.kind.code).copyInto(out, 0)
        p32le(partCode).copyInto(out, 4)
        p64le(offset).copyInto(out, 8)
        p64le(length).copyInto(out, 16)
        // Remaining 24 bytes are the NAND extension fields, zero for eMMC/UFS.
        return out
    }

    private fun getRamInfo64(cmd: Int): ByteArray? = runCatching { wire.devCtrlData(cmd) }.getOrNull()

    /**
     * Friend's open-source mtkclient-rs (windows branch, src/da/ext/cmd.rs) implements
     * `enable_adb_and_reboot`: ask the loaded DA extension to enter Meta Boot over USB with
     * `SET_META_BOOT_MODE(01 02 00)`, then BOOT_TO the extension entry with a zero-length
     * payload. This does not modify boot/vendor_boot and is independent of ro.debuggable.
     * Some DA variants/SoCs do not implement Meta ADB, so callers must treat transport/status
     * errors as unsupported instead of claiming success.
     */
    fun enableMetaAdbAndReboot() {
        if (!daExtEnabled) throw ProtocolException("DA Extensions 未启用：当前 DA 不支持 Meta Boot USB / ADB 控制")
        if (!wire.devCtrlParam(DaExtensions.SET_META_BOOT_MODE, byteArrayOf(1, 2, 0))) {
            throw ProtocolException("DA 拒绝进入 Meta Boot USB 模式")
        }
        wire.xsendInt(XCmd.BOOT_TO)
        wire.ensureOk(wire.status(), "BOOT_TO Meta ADB")
        wire.writeParamNoStatus(join(p64le(DaExtensions.DA_EXT_ADDRESS), p64le(0L)))
        val boot = wire.sendDataFrame(ByteArray(0))
        if (boot != 0L && boot != XF_SYNC) throw ProtocolException("Meta Boot 启动状态 0x${boot.toString(16)}")
        transport.close()
    }

    companion object {
        fun xflashRebootParams(target: RebootTarget): ByteArray {
            // Ground truth from GeekFlashTool/刷机匣 logs on this MTK8788 DA V5:
            //
            //   write flow len=12: EFEEEEFE 01000000 1C000000
            //   write flow len=28: 01000000 64000000 00000000 00000000 ...
            //
            // That is a 28-byte shutdown parameter block with hasflags=1,
            // enablewdt=0x64 (100 ms) and bootmode=0 for "reboot to system".
            // mtkclient's current 32-byte HOME_SCREEN=1 variant is not accepted by
            // this older DA: it returned status 0 but the device stayed in download
            // mode. Keep the exact legacy 28-byte layout used by the working desktop
            // flasher; bootmode=2 is the matching FASTBOOT value.
            val p = ByteArray(28)
            val powerOff = target == RebootTarget.POWER_OFF
            val bootMode = when (target) {
                RebootTarget.SYSTEM, RebootTarget.POWER_OFF -> 0
                RebootTarget.FASTBOOT -> 2
                else -> throw ProtocolException("XFlash DA 不支持重启到 ${target.label}")
            }
            p32le(if (powerOff) 0 else 1).copyInto(p, 0)
            p32le(if (powerOff) 0 else 100).copyInto(p, 4)
            p32le(bootMode).copyInto(p, 12)
            return p
        }

        /**
         * Recovery helper for a device already sitting in XFlash DA VCOM mode (PID 0x2001).
         * No BROM handshake is needed: XFlash SHUTDOWN is sent directly over the DA data
         * interface. Returns true only after the DA accepts both command and parameters.
         */
        fun tryShutdownDa(transport: UsbTransport, target: RebootTarget = RebootTarget.POWER_OFF): Boolean {
            return try {
                val wire = XFlashWire(transport)
                wire.xsendInt(XCmd.SHUTDOWN)
                if (wire.status(2500) != 0L) return false
                wire.sendParams(listOf(xflashRebootParams(target))) == 0L
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Executes the complete BootROM -> DA1 -> XFlash environment -> DA2 handoff.
         * On any exception the caller must close [MtkBromSession.transport].
         */
        fun enter(
            brom: MtkBromSession,
            info: MtkInfo,
            loader: DaLoader,
            preloaderBytes: ByteArray?,
            findEmiByFingerprint: (String) -> ByteArray? = { null },
            trace: ((String) -> Unit)? = null,
            progress: (String, Float?) -> Unit,
            daExtensionTemplate: ByteArray? = null,
        ): XFlashDaSession {
            if (loader.isV6) throw ProtocolException("检测到 DA v6（XML 协议），当前版本仅实现 XFlash V5 二进制协议")
            // BootROM hardware code and DA-table hardware code are not always the same.
            // MT8788, for example, reports 0x0788 but its XFlash DA is keyed by 0x6771.
            val daHwCode = MtkBromSession.daHardwareCode(info.hwCode)
            val entry = loader.select(daHwCode, info.hwVer, info.swVer)
                ?: (if (daHwCode != info.hwCode) loader.select(info.hwCode, info.hwVer, info.swVer) else null)
                ?: throw ProtocolException(
                    if (MtkBromSession.isXmlOnlyHardware(info.hwCode) || daHwCode in setOf(0x907, 0x1129, 0x1172, 0x1229, 0x1296, 0x1471, 0x992))
                        "检测到 ${info.chipName}：该平台使用 DA v6 / XML 协议，当前版本仅实现了 XFlash V5 二进制协议，因此无法加载 DA。"
                    else
                        "内置 DA V5 中没有与 ${info.chipName} 匹配的条目（BROM 硬件码 0x${"%04X".format(info.hwCode)} → DA 码 0x${"%04X".format(daHwCode)}）。",
                )
            val r1 = loader.da1(entry)
            val r2 = loader.da2(entry)
            val da1 = loader.slice(r1)
            val da2 = loader.slice(r2)
            val report: (String) -> Unit = { message ->
                runCatching { trace?.invoke(message) }
                Unit
            }
            report("INFO DA entry hw=0x${daHwCode.toString(16)} DA1=0x${r1.startAddress.toString(16)}/${da1.size}B DA2=0x${r2.startAddress.toString(16)}/${da2.size}B sig=${r2.sigLength}B")
            if (r1.sigLength !in 0..da1.size || r2.sigLength !in 0..da2.size) {
                throw ProtocolException("DA 签名长度超出镜像范围")
            }
            val patched = runCatching {
                XFlashDaPatcher.patch(da1, da2, r2.sigLength) { message -> report("PATCH $message") }
            }.getOrNull()
            val sendDa1 = patched?.da1 ?: da1
            val da2Body = if (patched != null) {
                report("INFO DA2 patched full region=${patched.da2SendLength}B (hash @0x${patched.hashOffset.toString(16)})")
                patched.da2.copyOf(patched.da2SendLength)
            } else {
                report("INFO DA2 patch unavailable; using stock body=${da2.size - r2.sigLength}B (no signature)")
                da2.copyOfRange(0, da2.size - r2.sigLength)
            }
            val transport = brom.transport
            progress("发送 DA1 到 SRAM", 0.04f)
            brom.sendDa(r1.startAddress, sendDa1, r1.sigLength)
            progress("跳转到 DA1", 0.16f)
            brom.jumpDa(r1.startAddress)
            val c0 = transport.readExact(1, 6000)[0].toInt() and 0xFF
            if (c0 != 0xC0) throw ProtocolException("DA1 启动响应异常（期望 0xC0，实际 0x${c0.toString(16)}）")

            progress("建立 XFlash 环境", 0.24f)
            val wire = XFlashWire(transport)
            wire.trace = { message -> report(message) }
            wire.xsendInt(XF_SYNC.toInt())
            wire.xsendInt(XCmd.SETUP_ENVIRONMENT)
            val env = join(p32le(2), p32le(1), p32le(1), p32le(0), p32le(0)) // UART log level 2, channel UART, Linux
            wire.ensureOk(wire.sendParams(listOf(env)), "SETUP_ENVIRONMENT")
            wire.xsendInt(XCmd.SETUP_HW_INIT_PARAMS)
            wire.ensureOk(wire.sendParams(listOf(p32le(0))), "SETUP_HW_INIT_PARAMS")
            val syncSignal = wire.xread(10000)
            if (syncSignal.size < 4 || u32le(syncSignal, 0) != XF_SYNC) {
                throw ProtocolException("DA 同步信号不匹配，DA1 未正常运行")
            }

            // Optional handshake extras, mirroring mtkclient's upload_da().
            runCatching { wire.devCtrlData(XCmd.GET_EXPIRE_DATE) }
            runCatching { wire.devCtrlParam(XCmd.SET_RESET_KEY, p32le(0x68)) }
            runCatching { wire.devCtrlParam(XCmd.SET_CHECKSUM_LEVEL, p32le(0)) }
            progress("查询连接代理", 0.32f)
            val agent = wire.devCtrlData(XCmd.GET_CONNECTION_AGENT)
                .toString(Charsets.ISO_8859_1).trim('\u0000', ' ', '\r', '\n')
            report("INFO connection agent=$agent")
            if (agent != "brom" && agent != "preloader") {
                throw ProtocolException("未知的 DA 连接代理：${agent.ifBlank { "空" }}")
            }

            if (agent == "brom") {
                var emi: ByteArray? = null
                if (preloaderBytes != null) {
                    emi = runCatching { extractEmi(preloaderBytes) }.getOrNull()
                }
                if (emi == null) {
                    // No preloader supplied. DA1 can report the storage CID; use it to select
                    // a matching preloader from the bundled library, like mtkclient's CID search.
                    progress("BROM 模式：尝试按存储指纹匹配内置 Preloader", 0.38f)
                    val da1Storage = runCatching { readStorage(wire) }.getOrNull()
                    val fingerprint = da1Storage?.fingerprintHex.orEmpty()
                    if (fingerprint.length >= 16) {
                        emi = runCatching { findEmiByFingerprint(fingerprint) }.getOrNull()
                    }
                }
                if (emi == null) {
                    // GeekFlashCore treats missing EMI in BROM mode as a hard error. Continuing
                    // usually makes the DA2 boot fail and can leave the USB device in a bad state;
                    // stop here and give the user a clear, recoverable instruction instead.
                    // Power the DA1 down first so it does not remain stuck as a PID 0x2001 VCOM.
                    runCatching {
                        wire.xsendInt(XCmd.SHUTDOWN)
                        if (wire.status(2500) == 0L) {
                            wire.sendParams(listOf(xflashRebootParams(RebootTarget.POWER_OFF)))
                        }
                    }
                    throw ProtocolException(
                        "BROM 模式需要 EMI / DRAM 初始化数据，但没有找到匹配的 Preloader。" +
                            "内置 Preloader 库没有匹配到本机的存储指纹；请在对话框中选择匹配的 preloader.bin，" +
                            "或关机后不按任何键直接插入 USB，改用 Preloader 模式重试。",
                    )
                }
                progress("发送 EMI / DRAM 初始化参数", 0.40f)
                wire.xsendInt(XCmd.INIT_EXT_RAM)
                wire.ensureOk(wire.status(), "INIT_EXT_RAM")
                wire.writeParamNoStatus(p32le(emi.size))
                wire.ensureOk(wire.sendParams(listOf(emi)), "发送 EMI")
                report("INFO EMI accepted size=${emi.size}")
                // GeekFlashCore re-applies these two settings after the EMI transfer. Do the
                // same in BROM mode; mtkclient's early set_checksum alone is not enough on
                // every DA1 variant. Both commands are harmless in Preloader mode.
                runCatching { wire.devCtrlParam(XCmd.SET_CHECKSUM_LEVEL, p32le(0)) }
                runCatching { wire.devCtrlData(XCmd.GET_PACKET_LENGTH) }
            }

            progress("上传 DA2 并启动", 0.55f)
            wire.xsendInt(XCmd.BOOT_TO)
            wire.ensureOk(wire.status(), "BOOT_TO")
            wire.writeParamNoStatus(join(p64le(r2.startAddress), p64le(da2Body.size.toLong())))
            wire.ensureOk(wire.sendDataFrame(da2Body), "发送 DA2")
            Thread.sleep(500)
            val bootStatus = wire.status(15000)
            report("INFO DA2 boot status=0x${bootStatus.toString(16)}")
            if (bootStatus != 0L && bootStatus != XF_SYNC) {
                wire.ensureOk(bootStatus, "DA2 启动")
            }

            val sla = runCatching { wire.devCtrlData(XCmd.SLA_ENABLED_STATUS) }.getOrNull()
            report("INFO SLA data=${sla?.size ?: -1}B ${sla?.take(8)?.joinToString("") { "%02X".format(it) } ?: ""}")
            if (sla != null && sla.size >= 4 && u32le(sla, 0) != 0L) {
                throw ProtocolException("DA 启用了 SLA 签名认证，当前版本不包含 SLA 绕过，已停止")
            }

            progress("读取存储与 DA 信息", 0.80f)
            // The 刷机匣 success log reads RAM info before eMMC info after DA2 boots. This
            // is also the order used by mtkclient's reinit(). Log any failure but continue.
            runCatching { wire.devCtrlData(XCmd.GET_RAM_INFO) }
            val storage = readStorage(wire)
            val packetRaw = runCatching { wire.devCtrlData(XCmd.GET_PACKET_LENGTH) }.getOrNull()
            var readPacket = if (packetRaw != null && packetRaw.size >= 8) u32le(packetRaw, 4).toInt() else 0x100000
            var writePacket = if (packetRaw != null && packetRaw.size >= 8) u32le(packetRaw, 0).toInt() else 0x80000
            if (readPacket !in 512..(8 * 1024 * 1024)) readPacket = 0x100000
            if (writePacket !in 512..(8 * 1024 * 1024)) writePacket = 0x80000
            writePacket = (writePacket / 512) * 512
            val daVersion = runCatching { wire.devCtrlData(XCmd.GET_DA_VERSION) }.getOrNull()
                ?.toString(Charsets.UTF_8)?.trim('\u0000', ' ', '\r', '\n') ?: "未知"
            progress("DA 已就绪", 0.92f)
            report("INFO DA ready version=$daVersion storage=${storage.kind} ${storage.capacityBytes}B readPacket=$readPacket writePacket=$writePacket")
            val session = XFlashDaSession(
                transport, info, storage, daVersion, readPacket, writePacket, wire,
                da2Image = patched?.da2 ?: da2Body,
                da2Address = r2.startAddress,
                daHwCode = daHwCode,
            )
            if (daExtensionTemplate != null) {
                progress("加载 DA Extensions / 初始化 SEJ HACC", 0.97f)
                runCatching { session.enableDaExtensions(daExtensionTemplate, report) }
                    .onFailure { report("WARN DA Extensions 加载失败：${it.message ?: it.javaClass.simpleName}") }
            }
            return session
        }

        private fun readStorage(wire: XFlashWire): StorageSummary {
            val eRes = runCatching { wire.devCtrlData(XCmd.GET_EMMC_INFO) }
            val eRaw = eRes.getOrNull()
            wire.note("INFO GET_EMMC_INFO ${describeStorageReply(eRes)}")
            if (eRaw != null && eRaw.size >= 88) {
                val type = u32le(eRaw, 0)
                val blockSize = u32le(eRaw, 4).toInt()
                if (type != 0L && blockSize in 512..8192) {
                    val boot1 = u64le(eRaw, 8)
                    val boot2 = u64le(eRaw, 16)
                    val rpmb = u64le(eRaw, 24)
                    val gp1 = u64le(eRaw, 32)
                    val gp2 = u64le(eRaw, 40)
                    val gp3 = u64le(eRaw, 48)
                    val gp4 = u64le(eRaw, 56)
                    val user = u64le(eRaw, 64)
                    val cid = eRaw.copyOfRange(72, 88)
                    val fingerprint = cid.copyOfRange(0, 8).toHex()
                    val cidShort = cid.take(8).toByteArray().toString(Charsets.ISO_8859_1).trim('\u0000', ' ')
                    val label = buildString {
                        append("eMMC")
                        if (cidShort.isNotBlank() && cidShort.all { it.code in 0x20..0x7E }) append(" · ").append(cidShort)
                    }
                    if (user > 0) {
                        return StorageSummary(StorageKind.EMMC, label, user, blockSize, "GPT", fingerprint)
                    }
                }
            }
            val uRes = runCatching { wire.devCtrlData(XCmd.GET_UFS_INFO) }
            val uRaw = uRes.getOrNull()
            wire.note("INFO GET_UFS_INFO ${describeStorageReply(uRes)}")
            if (uRaw != null && uRaw.size >= 40) {
                val type = u32le(uRaw, 0)
                val blockSize = u32le(uRaw, 4).toInt()
                val lu2 = u64le(uRaw, 8)
                val lu1 = u64le(uRaw, 16)
                val lu0 = u64le(uRaw, 24)
                if (type != 0L && blockSize in 512..8192 && lu0 > 0) {
                    val cid = uRaw.copyOfRange(32, minOf(48, uRaw.size))
                    val fingerprint = if (cid.size >= 8) cid.copyOfRange(0, 8).toHex() else ""
                    return StorageSummary(StorageKind.UFS, "UFS · LU0", lu0, blockSize, "GPT", fingerprint)
                }
            }
            throw ProtocolException(
                "未检测到受支持的 eMMC / UFS 存储（NAND / NOR 尚未实现）。" +
                    "诊断：GET_EMMC_INFO ${describeStorageReply(eRes)}；GET_UFS_INFO ${describeStorageReply(uRes)}",
            )
        }

        private fun describeStorageReply(result: Result<ByteArray>): String {
            val raw = result.getOrNull()
            if (raw == null) {
                return "失败=${result.exceptionOrNull()?.message ?: "未知错误"}"
            }
            val head = raw.copyOfRange(0, minOf(32, raw.size)).joinToString("") { "%02X".format(it) }
            val fields = if (raw.size >= 8) {
                val type = u32le(raw, 0)
                val block = u32le(raw, 4)
                val user = if (raw.size >= 72) u64le(raw, 64) else 0L
                val cid = if (raw.size >= 88) raw.copyOfRange(72, 88).joinToString("") { "%02X".format(it) } else ""
                " type=$type block=$block user=$user cid=$cid"
            } else ""
            return "长度=${raw.size} 头32B=[$head]$fields"
        }
    }
}
