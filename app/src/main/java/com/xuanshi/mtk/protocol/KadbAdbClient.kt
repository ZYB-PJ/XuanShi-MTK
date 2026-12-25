package com.xuanshi.mtk.protocol

import com.flyfishxu.kadb.Kadb

/**
 * Adapter from Kadb's KMP ADB client to the small [AdbClient] surface used by the UI.
 * Kadb is only responsible for the adbd transport/ADB protocol; flashing continues to use the
 * independent MTK BROM/DA implementation in this project.
 */
class KadbAdbClient(
    private val kadb: Kadb,
    override val deviceName: String,
) : AdbClient {
    fun raw(): Kadb = kadb

    override fun connect(onStatus: (String) -> Unit): String {
        onStatus("ADB 握手与主机密钥认证…")
        val out = kadb.shell("echo __xuanshi_adb_ready__").allOutput
        if (!out.contains("__xuanshi_adb_ready__")) {
            throw AdbException("ADB shell 自检失败：${out.take(240).ifBlank { "无输出" }}")
        }
        onStatus("ADB shell 已就绪")
        return "Kadb"
    }

    override fun shell(command: String, timeoutMs: Int, maxOutputBytes: Int): String {
        val result = kadb.shell(command)
        val all = result.allOutput
        return if (all.length > maxOutputBytes) all.take(maxOutputBytes) else all
    }

    override fun reboot(target: String) {
        val cmd = when (target.lowercase()) {
            "bootloader", "bl" -> "reboot bootloader"
            "recovery" -> "reboot recovery"
            "fastboot", "fastbootd" -> "reboot fastboot"
            else -> "reboot"
        }
        runCatching { kadb.shell(cmd) }
    }

    fun shellExitCode(command: String): Int = kadb.shell(command).exitCode

    /** Ask adbd to restart with uid 0. Requires ro.debuggable=1 (or ro.secure=0). */
    fun requestRoot(): String = kadb.root()

    fun resetConnection() = kadb.resetConnection()

    override fun close() = kadb.close()
}
