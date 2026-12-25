package com.xuanshi.mtk.protocol

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

class AdbException(message: String) : IOException(message)

data class AdbMessage(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

/**
 * Minimal ADB host over Android USB Host:
 * CNXN -> optional AUTH (RSA token signature / public key) -> OPEN shell:<cmd> -> WRTE/OKAY -> CLSE.
 * It is a command console, not a multiplexed file-sync implementation.
 */
class AdbSession(
    manager: UsbManager,
    device: UsbDevice,
    private val key: AdbKey,
) : AdbClient {
    val transport = UsbTransport(manager, device)
    override val deviceName: String get() = transport.device.deviceName
    var maxData: Int = 256 * 1024
        private set
    var banner: String = ""
        private set
    private var nextLocalId = 0

    companion object {
        const val A_CNXN = 0x4E584E43
        const val A_AUTH = 0x48545541
        const val A_OPEN = 0x4E45504F
        const val A_OKAY = 0x59414B4F
        const val A_CLSE = 0x45534C43
        const val A_WRTE = 0x45545257
        const val AUTH_TOKEN = 1
        const val AUTH_SIGNATURE = 2
        const val AUTH_RSAPUBLICKEY = 3
        const val VERSION = 0x01000000
    }

    fun open() {
        transport.open {
            it.interfaceClass == 0xFF && it.interfaceSubclass == 0x42 && it.interfaceProtocol == 0x01
        }
    }

    override fun connect(onStatus: (String) -> Unit): String {
        // This legacy implementation parses plain shell output only, so do not advertise
        // shell_v2/cmd. Advertising them made adbd prepend binary shell-v2 packets to stdout.
        // The app now uses KadbAdbClient; this class remains as a minimal protocol fallback.
        sendMessage(A_CNXN, VERSION, maxData, "host::\u0000".toByteArray())
        var signatureSent = false
        var pubKeySent = 0
        val deadline = System.currentTimeMillis() + 60000
        while (System.currentTimeMillis() < deadline) {
            val m = try {
                readMessage(((deadline - System.currentTimeMillis()).coerceAtMost(25000L)).coerceAtLeast(100L).toInt())
            } catch (e: UsbTimeoutException) {
                if (System.currentTimeMillis() < deadline) {
                    if (pubKeySent > 0) onStatus("等待设备上的 USB 调试授权，请查看屏幕并点击允许")
                    continue
                }
                throw AdbException("ADB 握手超时，请确认已允许本机 USB 调试授权")
            }
            when (m.command) {
                A_CNXN -> {
                    maxData = m.arg1.coerceIn(4096, 1024 * 1024)
                    banner = String(m.data, StandardCharsets.UTF_8).trimEnd('\u0000')
                    return banner
                }
                A_AUTH -> {
                    when (m.arg0) {
                        AUTH_TOKEN -> {
                            if (!signatureSent) {
                                if (m.data.size != 20) throw AdbException("ADB AUTH token 长度异常（${m.data.size}）")
                                sendMessage(A_AUTH, AUTH_SIGNATURE, 0, key.signToken(m.data))
                                signatureSent = true
                                onStatus("正在验证 ADB 主机密钥")
                            } else {
                                sendMessage(A_AUTH, AUTH_RSAPUBLICKEY, 0, key.publicKeyText.toByteArray())
                                pubKeySent++
                                onStatus("等待设备上的 USB 调试授权，请查看屏幕并点击允许")
                            }
                        }
                        AUTH_SIGNATURE -> {
                            sendMessage(A_AUTH, AUTH_RSAPUBLICKEY, 0, key.publicKeyText.toByteArray())
                            pubKeySent++
                            onStatus("等待设备上的 USB 调试授权，请查看屏幕并点击允许")
                        }
                        AUTH_RSAPUBLICKEY -> {
                            // Device asks for the public key explicitly.
                            sendMessage(A_AUTH, AUTH_RSAPUBLICKEY, 0, key.publicKeyText.toByteArray())
                            pubKeySent++
                        }
                    }
                    if (pubKeySent > 6) throw AdbException("ADB 授权被拒绝或超时")
                }
                else -> Unit // ignore unrelated transport packets while authenticating
            }
        }
        throw AdbException("ADB 握手超时，请确认已允许本机 USB 调试授权")
    }

    private fun sendMessage(command: Int, arg0: Int, arg1: Int, payload: ByteArray) {
        if (payload.size > maxData) throw AdbException("ADB 数据包超过协商的最大长度")
        var checksum = 0L
        for (b in payload) checksum += (b.toInt() and 0xFF)
        val header = join(
            p32le(command), p32le(arg0), p32le(arg1), p32le(payload.size),
            p32le(checksum.toInt()), p32le(command.inv()),
        )
        transport.write(header, 3000)
        if (payload.isNotEmpty()) transport.write(payload, 5000)
    }

    private fun sendMessage(command: Int, arg0: Int, arg1: Int, text: String) =
        sendMessage(command, arg0, arg1, text.toByteArray(StandardCharsets.UTF_8))

    private fun readMessage(timeoutMs: Int): AdbMessage {
        val header = transport.readExact(24, timeoutMs)
        val command = i32le(header, 0)
        val arg0 = i32le(header, 4)
        val arg1 = i32le(header, 8)
        val length = i32le(header, 12)
        val magic = i32le(header, 20)
        if (magic != command.inv()) throw ProtocolException("ADB 数据包 magic 不匹配")
        if (length < 0 || length > 32 * 1024 * 1024) throw ProtocolException("ADB 数据包长度异常（$length）")
        val data = if (length > 0) transport.readExact(length, maxOf(timeoutMs, 5000)) else ByteArray(0)
        return AdbMessage(command, arg0, arg1, data)
    }

    private fun nextId(): Int {
        nextLocalId += 1
        if (nextLocalId <= 0) nextLocalId = 1
        return nextLocalId
    }

    /**
     * Runs a non-interactive shell command and collects stdout+stderr until CLSE.
     * Shell v2 exit-status packets are not enabled; output is decoded as UTF-8.
     */
    @Synchronized
    override fun shell(command: String, timeoutMs: Int, maxOutputBytes: Int): String {
        val local = nextId()
        sendMessage(A_OPEN, local, 0, "shell:$command\u0000")
        var remote = -1
        val out = ByteArrayOutputStream()
        val deadline = System.currentTimeMillis() + timeoutMs
        var sawClose = false
        while (!sawClose && System.currentTimeMillis() < deadline) {
            val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(50).toInt()
            val m = try {
                readMessage(minOf(remaining, 8000))
            } catch (e: UsbTimeoutException) {
                // A command can be silent for longer than one read slice. Keep waiting unless
                // the overall deadline has expired.
                if (System.currentTimeMillis() < deadline) continue else throw AdbException("ADB 命令执行超时（$timeoutMs ms）")
            }
            when (m.command) {
                A_OKAY -> {
                    if (m.arg1 == local && remote == -1) remote = m.arg0
                }
                A_WRTE -> {
                    if (m.arg1 == local) {
                        if (out.size() < maxOutputBytes) {
                            val room = maxOutputBytes - out.size()
                            out.write(m.data, 0, minOf(room, m.data.size))
                        }
                        if (remote >= 0) sendMessage(A_OKAY, local, remote, ByteArray(0))
                    }
                }
                A_CLSE -> {
                    if (m.arg1 == local) {
                        sawClose = true
                        if (remote < 0) remote = m.arg0
                        if (remote < 0) throw AdbException("设备拒绝打开 ADB shell 服务，请确认 USB 调试已启用")
                        runCatching { sendMessage(A_CLSE, local, remote, ByteArray(0)) }
                    }
                }
                A_AUTH -> {
                    // Do not re-authenticate inside a shell stream; surface a useful error.
                    throw AdbException("ADB 会话已失效，需要重新连接并授权")
                }
            }
        }
        if (!sawClose) throw AdbException("ADB 命令执行超时（$timeoutMs ms）")
        return out.toString(Charsets.UTF_8.name())
    }

    override fun reboot(target: String) {
        val cmd = when (target.lowercase()) {
            "bootloader", "bl" -> "reboot bootloader"
            "recovery" -> "reboot recovery"
            "fastboot", "fastbootd" -> "reboot fastboot"
            else -> "reboot"
        }
        // The device normally drops USB before CLSE can be exchanged for reboot commands.
        runCatching { shell(cmd, timeoutMs = 2500) }
    }

    override fun close() = transport.close()
}
