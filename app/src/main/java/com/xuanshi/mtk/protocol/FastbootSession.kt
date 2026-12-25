package com.xuanshi.mtk.protocol

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import kotlin.math.min

class FastbootException(message: String) : IOException(message)

data class FastbootReply(
    val info: List<String>,
    val result: String,
    val dataSize: Long? = null,
)

/**
 * Fastboot USB protocol (class 0xff / subclass 0x42 / protocol 0x03).
 * Commands are ASCII; responses are INFO / TEXT / DATA / OKAY / FAIL packets.
 */
class FastbootSession(
    manager: UsbManager,
    device: UsbDevice,
    private val timeoutMs: Int = 8000,
) : AutoCloseable {
    val transport = UsbTransport(manager, device)
    val deviceName: String get() = transport.device.deviceName

    fun open() {
        try {
            transport.open {
                it.interfaceClass == 0xFF && it.interfaceSubclass == 0x42 && it.interfaceProtocol == 0x03
            }
        } catch (first: IOException) {
            // Fastbootd (userspace fastboot) builds may omit/alter the protocol byte while
            // still using the standard Fastboot bulk interface. After classification already
            // chose FASTBOOT, retry the same vendor subclass with either protocol value.
            transport.open {
                it.interfaceClass == 0xFF && it.interfaceSubclass == 0x42
            }
        }
    }

    private fun writeAscii(text: String) {
        transport.write(text.toByteArray(StandardCharsets.US_ASCII), timeoutMs)
    }

    private fun readOneResponse(timeout: Int = timeoutMs, allowData: Boolean = false): FastbootReply {
        val infos = ArrayList<String>()
        val deadline = System.currentTimeMillis() + timeout + 500
        while (System.currentTimeMillis() < deadline) {
            val pkt = transport.readPacket(transport.inPacketSize.coerceAtLeast(64), timeout)
            if (pkt.isEmpty()) {
                continue
            }
            val text = String(pkt, StandardCharsets.US_ASCII).trimEnd('\u0000')
            when {
                text.startsWith("INFO") -> infos += text.substring(4).trimEnd('\r', '\n')
                text.startsWith("TEXT") -> infos += text.substring(4).trimEnd('\r', '\n')
                text.startsWith("DATA") && allowData -> {
                    val size = text.substring(4).trim().toLongOrNull(16)
                        ?: throw FastbootException("Fastboot DATA 响应无法解析：${text.take(32)}")
                    return FastbootReply(infos, "", size)
                }
                text.startsWith("OKAY") -> return FastbootReply(infos, text.substring(4).trimEnd('\r', '\n'))
                text.startsWith("FAIL") -> throw FastbootException(text.substring(4).trim().ifBlank { "装置返回 FAIL" })
                else -> {
                    // Some bootloaders split a long INFO line across bulk packets. Keep a
                    // readable diagnostic instead of silently dropping it.
                    infos += text
                }
            }
        }
        throw FastbootException("等待 Fastboot 响应超时")
    }

    fun command(command: String, timeout: Int = timeoutMs): FastbootReply {
        writeAscii(command)
        return readOneResponse(timeout)
    }

    fun getvar(name: String): String {
        val reply = command("getvar:$name")
        if (reply.result.isNotBlank()) return reply.result
        return reply.info.joinToString("\n").trim()
    }

    fun getvarAll(): LinkedHashMap<String, String> {
        val reply = command("getvar:all", maxOf(timeoutMs, 8000))
        val lines = ArrayList<String>()
        lines += reply.info
        if (reply.result.isNotBlank()) lines += reply.result.lines()
        val out = LinkedHashMap<String, String>()
        var lastKey: String? = null
        for (raw in lines) {
            for (line0 in raw.lines()) {
                var line = line0.trim().removePrefix("(bootloader)").trim()
                if (line.isEmpty()) continue
                val colon = line.indexOf(':')
                if (colon > 0 && colon < 64) {
                    val k = line.substring(0, colon).trim()
                    val v = line.substring(colon + 1).trim()
                    out[k] = v
                    lastKey = k
                } else if (lastKey != null && line.isNotBlank()) {
                    out[lastKey!!] = (out[lastKey!!].orEmpty() + " " + line).trim()
                } else {
                    out["_line_${out.size}"] = line
                }
            }
        }
        return out
    }

    fun getvarValue(vars: Map<String, String>, key: String): String =
        vars[key] ?: vars[key.lowercase()] ?: ""

    fun reboot(target: String = "system") {
        val cmd = when (target.lowercase()) {
            "bootloader", "bl" -> "reboot-bootloader"
            "recovery" -> "reboot-recovery"
            "fastboot", "fastbootd" -> "reboot-fastboot"
            "system", "normal" -> "reboot"
            else -> "reboot"
        }
        writeAscii(cmd)
        // Many bootloaders close USB before sending the final OKAY. The command has been
        // dispatched; treat a missing/broken response as a normal reboot rather than an error.
        try {
            readOneResponse(4000)
        } catch (e: FastbootException) {
            // A real FAIL response means the bootloader rejected the command. A response
            // timeout usually just means it reset USB before replying.
            if (!(e.message ?: "").contains("超时")) throw e
        } catch (_: IOException) {
            // device reset / USB disconnect after the command is expected
        }
    }

    fun erase(partition: String) {
        validatePartition(partition)
        command("erase:$partition", 20000)
    }

    /**
     * Raw Fastboot download + flash. Sparse images are rejected because they need a
     * different host-side expansion/strategy. Progress runs from 0 to 1.
     */
    fun flash(partition: String, input: InputStream, size: Long, onProgress: (Float) -> Unit) {
        validatePartition(partition)
        if (size <= 0) throw FastbootException("镜像文件为空")
        val src = BufferedInputStream(input, 128 * 1024)
        src.mark(4)
        val magic = ByteArray(4)
        val got = src.read(magic)
        src.reset()
        if (got == 4 && u32le(magic, 0) == 0xED26FF3AL) {
            throw FastbootException("检测到 Android sparse 镜像。本版本的 Fastboot 快速刷写仅支持 raw 镜像")
        }
        writeAscii("download:${size.toString(16).padStart(8, '0')}")
        val downloadReply = readOneResponse(maxOf(timeoutMs, 10000), allowData = true)
        val maxChunkRaw = downloadReply.dataSize ?: throw FastbootException("Fastboot 没有返回下载窗口大小")
        val maxChunk = maxChunkRaw.coerceAtMost(64L * 1024 * 1024)
        if (maxChunk <= 0) throw FastbootException("Fastboot 下载窗口为 0")
        onProgress(0.03f)
        var remaining = size
        var sent = 0L
        val buffer = ByteArray(min(maxChunk, 64L * 1024L).toInt().coerceAtLeast(512))
        while (remaining > 0) {
            val n = min(buffer.size.toLong(), remaining).toInt()
            var filled = 0
            while (filled < n) {
                val r = src.read(buffer, filled, n - filled)
                if (r < 0) break
                filled += r
            }
            if (filled == 0) throw FastbootException("镜像在发送完成前提前结束")
            transport.write(buffer.copyOf(filled), 15000)
            sent += filled
            remaining -= filled
            onProgress((0.03 + 0.80 * sent.toDouble() / size.toDouble()).toFloat())
            if (remaining > 0 && filled < n) {
                throw FastbootException("镜像读取不完整")
            }
        }
        val dlAck = readOneResponse(maxOf(timeoutMs, 120000))
        // A few loaders return OKAY and then accept flash; the normal path immediately continues.
        onProgress(0.86f)
        writeAscii("flash:$partition")
        val flashReply = readOneResponse(maxOf(timeoutMs, 180000))
        onProgress(1f)
        // Keep the reply text for diagnostics; callers can inspect logs if needed.
        if (flashReply.info.isNotEmpty() && flashReply.result.isNotBlank()) {
            // no-op: do not spam; the caller logs completion
        }
    }

    /**
     * Terminal-style convenience wrapper used by the Fastboot console.
     * It accepts the same simple syntax as the PC fastboot CLI for common commands.
     */
    fun terminalCommand(raw: String): String {
        var cmd = raw.trim().removePrefix("fastboot ").trim()
        if (cmd.isEmpty()) return ""
        if (cmd == "devices" || cmd == "list") return "${transport.device.deviceName} (fastboot)"
        if (cmd == "getvar all" || cmd == "getvar:all") {
            val vars = getvarAll()
            return vars.entries.joinToString("\n") { (k, v) -> "$k: $v" }
        }
        if (cmd.startsWith("getvar ")) {
            val key = cmd.substringAfter("getvar ").trim()
            val value = getvar(key)
            return "$key: ${value.ifBlank { "<empty>" }}"
        }
        if (cmd.startsWith("flash")) {
            throw FastbootException("终端不支持直接 flash 文件。请使用「刷写」页的 Fastboot 快速刷写并选择 raw .img")
        }
        val mapped = when (cmd) {
            "reboot bootloader" -> "reboot-bootloader"
            "reboot recovery" -> "reboot-recovery"
            "reboot fastboot" -> "reboot-fastboot"
            "reboot system" -> "reboot"
            else -> if (cmd.startsWith("reboot")) cmd.replace(' ', '-')
            else cmd.replaceFirst(' ', ':')
        }
        val reply = command(mapped, 30000)
        return buildString {
            append("OKAY")
            if (reply.result.isNotBlank()) append(" ").append(reply.result)
            if (reply.info.isNotEmpty()) append("\n").append(reply.info.joinToString("\n"))
        }
    }

    override fun close() = transport.close()

    private fun validatePartition(name: String) {
        if (name.isBlank() || !name.matches(Regex("[A-Za-z0-9_.-]+"))) {
            throw FastbootException("分区名只能包含字母、数字、下划线、点和连字符")
        }
    }

    companion object {
        private val dangerousRegex = Regex(
            "(^|\\s|:)(flash|erase|flashing|oem|format|wipe|unlock|lock|set_active|reboot)(:|\\s|$)",
            RegexOption.IGNORE_CASE,
        )

        fun looksDangerous(raw: String): Boolean = dangerousRegex.containsMatchIn(raw.trim())
    }
}
