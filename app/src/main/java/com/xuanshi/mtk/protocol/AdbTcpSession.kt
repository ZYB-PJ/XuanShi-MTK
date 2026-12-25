package com.xuanshi.mtk.protocol

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets

/**
 * ADB host over a plain TCP socket (wireless ADB / `adb tcpip <port>`).
 *
 * This speaks the exact CNXN/AUTH/OPEN/WRTE/OKAY/CLSE protocol used by [AdbSession], so the
 * Legacy plain-TCP fallback. Android 11+ pairing-code TLS/SPAKE2, sync push and streamed
 * install are handled by KadbAdbClient; this session must not advertise shell_v2 because its
 * parser returns raw shell bytes only.
 */
class AdbTcpSession(
    private val host: String,
    private val port: Int,
    private val key: AdbKey,
) : AdbClient {
    override val deviceName: String = "wireless:$host:$port"
    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private var maxData: Int = 256 * 1024
    private var banner: String = ""
    private var nextLocalId = 0

    private companion object {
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

    private fun openSocket(connectTimeoutMs: Int = 8000) {
        val s = Socket()
        s.tcpNoDelay = true
        s.connect(InetSocketAddress(host, port), connectTimeoutMs)
        s.soTimeout = 8000
        socket = s
        input = s.getInputStream()
        output = s.getOutputStream()
    }

    private fun readExact(n: Int, timeoutMs: Int): ByteArray {
        if (n <= 0) return ByteArray(0)
        val s = socket ?: throw IOException("无线 ADB 尚未连接")
        val src = input ?: throw IOException("无线 ADB 输入流不可用")
        val out = ByteArray(n)
        var off = 0
        while (off < n) {
            try {
                s.soTimeout = timeoutMs.coerceAtLeast(1)
                val r = src.read(out, off, n - off)
                if (r < 0) throw IOException("无线 ADB 连接已关闭")
                off += r
            } catch (e: SocketTimeoutException) {
                throw UsbTimeoutException("无线 ADB 读取超时（等待 ${timeoutMs} ms）")
            }
        }
        return out
    }

    private fun writeAll(data: ByteArray) {
        val dst = output ?: throw IOException("无线 ADB 输出流不可用")
        dst.write(data)
        dst.flush()
    }

    private fun sendMessage(command: Int, arg0: Int, arg1: Int, payload: ByteArray) {
        if (payload.size > maxData) throw AdbException("ADB 数据包超过协商的最大长度")
        var checksum = 0L
        for (b in payload) checksum += (b.toInt() and 0xFF)
        writeAll(
            join(
                p32le(command), p32le(arg0), p32le(arg1), p32le(payload.size),
                p32le(checksum.toInt()), p32le(command.inv()),
            ),
        )
        if (payload.isNotEmpty()) writeAll(payload)
    }

    private fun readMessage(timeoutMs: Int): AdbMessage {
        val header = readExact(24, timeoutMs)
        val command = i32le(header, 0)
        val arg0 = i32le(header, 4)
        val arg1 = i32le(header, 8)
        val length = i32le(header, 12)
        val magic = i32le(header, 20)
        if (magic != command.inv()) throw ProtocolException("ADB 数据包 magic 不匹配")
        if (length < 0 || length > 32 * 1024 * 1024) throw ProtocolException("ADB 数据包长度异常（$length）")
        val data = if (length > 0) readExact(length, maxOf(timeoutMs, 5000)) else ByteArray(0)
        return AdbMessage(command, arg0, arg1, data)
    }

    private fun nextId(): Int {
        nextLocalId += 1
        if (nextLocalId <= 0) nextLocalId = 1
        return nextLocalId
    }

    override fun connect(onStatus: (String) -> Unit): String {
        if (socket == null) openSocket()
        sendMessage(A_CNXN, VERSION, maxData, "host::\u0000".toByteArray())
        var signatureSent = false
        var pubKeySent = 0
        val deadline = System.currentTimeMillis() + 60000
        while (System.currentTimeMillis() < deadline) {
            val m = try {
                readMessage(((deadline - System.currentTimeMillis()).coerceAtMost(25000L)).coerceAtLeast(100L).toInt())
            } catch (e: UsbTimeoutException) {
                if (System.currentTimeMillis() < deadline) continue
                throw AdbException("无线 ADB 握手超时")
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
                                onStatus("等待设备上的 ADB 授权，请查看屏幕并点击允许")
                            }
                        }
                        AUTH_SIGNATURE -> {
                            sendMessage(A_AUTH, AUTH_RSAPUBLICKEY, 0, key.publicKeyText.toByteArray())
                            pubKeySent++
                            onStatus("等待设备上的 ADB 授权，请查看屏幕并点击允许")
                        }
                        AUTH_RSAPUBLICKEY -> {
                            sendMessage(A_AUTH, AUTH_RSAPUBLICKEY, 0, key.publicKeyText.toByteArray())
                            pubKeySent++
                        }
                    }
                    if (pubKeySent > 6) throw AdbException("无线 ADB 授权被拒绝或超时")
                }
                else -> Unit
            }
        }
        throw AdbException("无线 ADB 握手超时")
    }

    @Synchronized
    override fun shell(command: String, timeoutMs: Int, maxOutputBytes: Int): String {
        val local = nextId()
        sendMessage(A_OPEN, local, 0, "shell:$command\u0000".toByteArray())
        var remote = -1
        val out = ByteArrayOutputStream()
        val deadline = System.currentTimeMillis() + timeoutMs
        var sawClose = false
        while (!sawClose && System.currentTimeMillis() < deadline) {
            val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(50).toInt()
            val m = try {
                readMessage(minOf(remaining, 8000))
            } catch (e: UsbTimeoutException) {
                if (System.currentTimeMillis() < deadline) continue else throw AdbException("ADB 命令执行超时（$timeoutMs ms）")
            }
            when (m.command) {
                A_OKAY -> if (m.arg1 == local && remote == -1) remote = m.arg0
                A_WRTE -> if (m.arg1 == local) {
                    if (out.size() < maxOutputBytes) {
                        val room = maxOutputBytes - out.size()
                        out.write(m.data, 0, minOf(room, m.data.size))
                    }
                    if (remote >= 0) sendMessage(A_OKAY, local, remote, ByteArray(0))
                }
                A_CLSE -> if (m.arg1 == local) {
                    sawClose = true
                    if (remote < 0) remote = m.arg0
                    if (remote < 0) throw AdbException("设备拒绝打开 ADB shell 服务，请确认无线调试已启用")
                    runCatching { sendMessage(A_CLSE, local, remote, ByteArray(0)) }
                }
                A_AUTH -> throw AdbException("ADB 会话已失效，需要重新连接并授权")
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
        runCatching { shell(cmd, 2500, 1024 * 1024) }
    }

    override fun close() {
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { socket?.close() }
        input = null
        output = null
        socket = null
    }
}
