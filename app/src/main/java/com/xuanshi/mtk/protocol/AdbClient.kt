package com.xuanshi.mtk.protocol

/**
 * Common ADB host operations implemented by USB ADB ([AdbSession]) and TCP wireless ADB
 * ([AdbTcpSession]). Only the byte transport differs; the wire protocol is identical.
 */
interface AdbClient : AutoCloseable {
    val deviceName: String

    /** Performs CNXN/AUTH and returns the device banner. */
    fun connect(onStatus: (String) -> Unit = {}): String

    /** Runs a non-interactive shell command and returns stdout+stderr. */
    fun shell(command: String, timeoutMs: Int = 30000, maxOutputBytes: Int = 4 * 1024 * 1024): String

    fun reboot(target: String = "system")
}
