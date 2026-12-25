package com.xuanshi.mtk.protocol

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.Closeable
import java.io.IOException

class UsbTimeoutException(message: String) : IOException(message)
class ProtocolException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Small, synchronous USB bulk transport shared by the MTK, Fastboot and ADB engines.
 * Every call is blocking and must be executed on an IO dispatcher.
 */
class UsbTransport(
    private val manager: UsbManager,
    val device: UsbDevice,
) : Closeable {
    private var connection: UsbDeviceConnection? = null
    private var intf: UsbInterface? = null
    private var epIn: UsbEndpoint? = null
    private var epOut: UsbEndpoint? = null

    var inPacketSize: Int = 512
        private set
    var outPacketSize: Int = 512
        private set
    var claimedInterface: UsbInterface? = null
        private set

    val isOpen: Boolean get() = connection != null

    fun open(interfaceMatcher: (UsbInterface) -> Boolean = { true }) {
        if (connection != null) return
        val c = manager.openDevice(device)
            ?: throw IOException("无法打开 USB 设备。请确认已授予 USB 访问权限，且设备未被其他应用占用")
        var found: UsbInterface? = null
        var inEp: UsbEndpoint? = null
        var outEp: UsbEndpoint? = null
        for (idx in 0 until device.interfaceCount) {
            val candidate = device.getInterface(idx)
            if (!interfaceMatcher(candidate)) continue
            var i: UsbEndpoint? = null
            var o: UsbEndpoint? = null
            for (e in 0 until candidate.endpointCount) {
                val ep = candidate.getEndpoint(e)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (ep.direction == UsbConstants.USB_DIR_IN && i == null) i = ep
                if (ep.direction == UsbConstants.USB_DIR_OUT && o == null) o = ep
            }
            if (i != null && o != null) {
                found = candidate
                inEp = i
                outEp = o
                break
            }
        }
        if (found == null || inEp == null || outEp == null) {
            runCatching { c.close() }
            throw IOException("该 USB 接口没有可用的双向 Bulk 端点")
        }
        if (!c.claimInterface(found, true)) {
            runCatching { c.close() }
            throw IOException("无法声明 USB 接口，可能被系统或其他应用占用")
        }
        connection = c
        intf = found
        claimedInterface = found
        epIn = inEp
        epOut = outEp
        inPacketSize = inEp.maxPacketSize.coerceAtLeast(64)
        outPacketSize = outEp.maxPacketSize.coerceAtLeast(64)
        configureCdcAcmIfPresent(c)
    }

    /**
     * MediaTek Preloader often enumerates as a CDC-ACM VCOM port (PID 0x2000). On Windows
     * usbser.sys performs SET_LINE_CODING / SET_CONTROL_LINE_STATE for it; Android's raw
     * UsbDeviceConnection does not. Without these optional class requests the data interface
     * can stay silent. BROM vendor interfaces simply ignore the failed requests.
     */
    private fun configureCdcAcmIfPresent(c: UsbDeviceConnection) {
        if (device.vendorId != 0x0E8D) return
        var commId = -1
        for (i in 0 until device.interfaceCount) {
            val itf = device.getInterface(i)
            if (itf.interfaceClass == UsbConstants.USB_CLASS_COMM) {
                commId = itf.id
                break
            }
        }
        if (commId < 0 && claimedInterface?.interfaceClass == 0x0A) {
            commId = claimedInterface?.id ?: 0
        }
        if (commId < 0) return
        val line = ByteArray(7)
        val baud = 115200 // GeekFlashCore uses 115200 8N1 for MediaTek Preloader CDC-ACM.
        line[0] = (baud and 0xFF).toByte()
        line[1] = ((baud ushr 8) and 0xFF).toByte()
        line[2] = ((baud ushr 16) and 0xFF).toByte()
        line[3] = ((baud ushr 24) and 0xFF).toByte()
        line[4] = 0 // one stop bit
        line[5] = 0 // no parity
        line[6] = 8 // eight data bits
        // Preloader only waits a short time for a download command before continuing to boot.
        // Keep these optional class requests very short so a stalling request cannot consume
        // the whole preloader window (the 36% EMI timeout logs showed the device detaching
        // ~1 s after USB permission was granted).
        runCatching { c.controlTransfer(0x21, 0x20, 0, commId, line, line.size, 80) }
        runCatching { c.controlTransfer(0x21, 0x22, 0x03, commId, null, 0, 80) } // DTR | RTS
    }

    fun write(data: ByteArray, timeoutMs: Int = 3000) {
        if (data.isEmpty()) {
            writeZeroLength(timeoutMs)
            return
        }
        val c = connection ?: throw IOException("USB 尚未打开")
        val ep = epOut ?: throw IOException("USB OUT 端点不可用")
        var offset = 0
        while (offset < data.size) {
            val n = minOf(16 * 1024, data.size - offset)
            val r = try {
                c.bulkTransfer(ep, data, offset, n, timeoutMs)
            } catch (e: IllegalArgumentException) {
                throw IOException("USB 写入参数错误: ${e.message}", e)
            }
            if (r <= 0) throw IOException("USB 写入失败（设备断开或端点被拒绝）")
            offset += r
        }
    }

    /** Sends a zero-length Bulk OUT packet. Some BROM loaders need it as a transfer terminator. */
    fun writeZeroLength(timeoutMs: Int = 1000) {
        val c = connection ?: throw IOException("USB 尚未打开")
        val ep = epOut ?: throw IOException("USB OUT 端点不可用")
        val r = c.bulkTransfer(ep, ByteArray(0), 0, 0, timeoutMs)
        if (r < 0) {
            // A few Android USB stacks reject a zero-length bulkTransfer call but accept it on the
            // three-argument overload. Try once; a real ZLP is still required by the wire protocol.
            val r2 = c.bulkTransfer(ep, ByteArray(0), 0, timeoutMs)
            if (r2 < 0) throw IOException("设备未接受零长度 USB 包（ZLP）")
        }
    }

    fun readExact(length: Int, timeoutMs: Int = 2000): ByteArray {
        if (length < 0) throw IllegalArgumentException("length < 0")
        val c = connection ?: throw IOException("USB 尚未打开")
        val ep = epIn ?: throw IOException("USB IN 端点不可用")
        val out = ByteArray(length)
        var offset = 0
        val deadline = System.currentTimeMillis() + timeoutMs
        val scratchSize = minOf(16 * 1024, maxOf(length, 1))
        val scratch = ByteArray(scratchSize)
        while (offset < length) {
            val want = minOf(length - offset, scratch.size)
            val remaining = (deadline - System.currentTimeMillis()).toInt()
            if (remaining <= 0) throw UsbTimeoutException("USB 读取超时（已等待 ${timeoutMs} ms）")
            val r = c.bulkTransfer(ep, scratch, 0, want, remaining.coerceAtLeast(20))
            if (r > 0) {
                System.arraycopy(scratch, 0, out, offset, r)
                offset += r
            } else if (System.currentTimeMillis() >= deadline) {
                throw UsbTimeoutException("USB 读取超时（已等待 ${timeoutMs} ms，收到 $offset/$length 字节）")
            } else {
                Thread.sleep(4)
            }
        }
        return out
    }

    /** Reads one USB Bulk packet (at most [maxLength] bytes). Returns an empty array on timeout. */
    fun readPacket(maxLength: Int = inPacketSize, timeoutMs: Int = 2000): ByteArray {
        val c = connection ?: throw IOException("USB 尚未打开")
        val ep = epIn ?: throw IOException("USB IN 端点不可用")
        val buf = ByteArray(maxLength.coerceAtLeast(1))
        val r = c.bulkTransfer(ep, buf, 0, buf.size, timeoutMs)
        return if (r > 0) buf.copyOf(r) else ByteArray(0)
    }

    /** Drops any stale bytes left in the IN endpoint. */
    fun drain(timeoutMs: Int = 20) {
        val c = connection ?: return
        val ep = epIn ?: return
        val scratch = ByteArray(maxOf(inPacketSize, 64))
        var guard = 0
        while (guard++ < 16) {
            val r = c.bulkTransfer(ep, scratch, 0, scratch.size, timeoutMs)
            if (r <= 0) break
        }
    }

    override fun close() {
        val c = connection
        connection = null
        val i = claimedInterface
        claimedInterface = null
        if (c != null) {
            if (i != null) runCatching { c.releaseInterface(i) }
            runCatching { c.close() }
        }
        intf = null
        epIn = null
        epOut = null
    }
}
