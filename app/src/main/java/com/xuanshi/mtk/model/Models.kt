package com.xuanshi.mtk.model

import android.net.Uri

enum class ConnectionMode(val title: String, val short: String) {
    BROM("BROM 模式", "BROM"),
    PRELOADER("Preloader 模式", "PL"),
    DA("DA 深刷模式", "DA"),
    FASTBOOT("Fastboot 模式", "FB"),
    ADB("ADB 调试模式", "ADB"),
    OTHER("普通 USB 设备", "USB"),
    DEMO("演示设备", "DEMO"),
    UNKNOWN("等待识别", "?"),
}

enum class ProtocolKind(val title: String) {
    MTK("MTK BROM / DA"),
    FASTBOOT("Fastboot"),
    ADB("ADB Shell"),
    OTHER("普通 USB"),
    DEMO("演示"),
}

enum class RebootTarget(val label: String) {
    SYSTEM("系统"),
    FASTBOOT("Fastboot"),
    FASTBOOTD("Fastbootd"),
    RECOVERY("Recovery"),
    POWER_OFF("关机"),
}

enum class LogLevel { INFO, OK, WARN, ERROR, RX, TX }

enum class AdbInstallMode(val label: String, val description: String) {
    AUTO("自动", "优先标准流式安装；失败后依次回退推送 pm、Shell 静默代理"),
    STREAM("流式", "直接通过 ADB 流式交给包管理器，等同于 adb install"),
    PM("推送 + pm", "先推送到 /data/local/tmp，再执行 pm install，兼容老设备"),
    AGENT("静默代理", "以 shell 身份运行 app_process 安装代理，绕过部分 ROM 的确认界面"),
}

data class LogEntry(
    val id: Long,
    val timestamp: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
)

data class UsbDeviceUi(
    val deviceName: String,
    val displayName: String,
    val vendorId: Int,
    val productId: Int,
    val mode: ConnectionMode,
    val protocol: ProtocolKind,
    val granted: Boolean,
    val note: String = "",
)

data class SecurityFlags(
    val sbc: Boolean = false,
    val sla: Boolean = false,
    val daa: Boolean = false,
    val swjtag: Boolean = false,
    val epp: Boolean = false,
    val cert: Boolean = false,
    val memRead: Boolean = false,
    val memWrite: Boolean = false,
    val cmdC8: Boolean = false,
) {
    val hasModernProtection: Boolean get() = sbc || sla || daa || cert
}

data class MtkInfo(
    val hwCode: Int,
    val hwSubCode: Int,
    val hwVer: Int,
    val swVer: Int,
    val bromVer: Int,
    val blVer: Int,
    val isBrom: Boolean,
    val targetConfig: Long,
    val security: SecurityFlags,
    val chipName: String,
)

data class ConnectedUi(
    val deviceName: String,
    val displayName: String,
    val mode: ConnectionMode,
    val demo: Boolean = false,
    val attributes: List<Pair<String, String>> = emptyList(),
    val mtkInfo: MtkInfo? = null,
    val security: SecurityFlags? = null,
    val canEnterDa: Boolean = false,
    val hasDa: Boolean = false,
    val fastbootVars: Map<String, String> = emptyMap(),
    val adbProps: Map<String, String> = emptyMap(),
)

enum class PartitionCategory(val label: String) {
    BOOT("引导"),
    SYSTEM("系统"),
    RADIO("基带"),
    SECURITY("安全"),
    USER("数据"),
    OTHER("其他"),
}

data class PartitionInfo(
    val name: String,
    val offsetBytes: Long,
    val sizeBytes: Long,
    val flags: Long = 0,
    val typeGuid: String = "",
    val category: PartitionCategory = PartitionCategory.OTHER,
    val critical: Boolean = false,
    val index: Int = 0,
    val custom: Boolean = false,
) {
    val sizeText: String get() = formatBytes(sizeBytes)
    val offsetText: String get() = "0x%09X".format(offsetBytes)
}

enum class StorageKind(val title: String, val code: Int, val partCode: Int) {
    EMMC("eMMC", 1, 8),
    UFS("UFS", 0x30, 3),
}

data class StorageSummary(
    val kind: StorageKind,
    val label: String,
    val capacityBytes: Long,
    val blockSize: Int,
    val scheme: String = "GPT",
    /** First 8 bytes of the eMMC CID / UFS device identifier, uppercase hex. Used to match bundled preloaders. */
    val fingerprintHex: String = "",
)

data class OperationState(
    val title: String,
    val detail: String,
    val progress: Float? = null,
    val metrics: String? = null,
)

/** One queued DA write: raw image URI -> named GPT partition, flushed in list order. */
data class DaFlashQueueItem(
    val id: Long,
    val partitionName: String,
    val uri: String,
    val fileName: String,
    val size: Long,
)

data class UiNotice(
    val id: Long,
    val text: String,
    val error: Boolean = false,
)

data class BackupEntry(
    val partition: String,
    val file: String,
    val size: Long,
    val storedSize: Long,
    val sha256: String,
    val offset: Long = 0,
)

data class BackupSummary(
    val dir: String,
    val title: String,
    val createdAt: Long,
    val demo: Boolean,
    val kind: String,
    val device: String,
    val entries: List<BackupEntry>,
) {
    val totalBytes: Long get() = entries.sumOf { it.size }
}

data class UnlockInspection(
    val partitionFound: Boolean = false,
    val version: String = "—",
    val hashMode: String = "—",
    val lockState: Int? = null,
    val hashVerified: Boolean = false,
    val canUnlock: Boolean = false,
    val alreadyUnlocked: Boolean = false,
    val sizeBytes: Int = 0,
    val message: String = "",
    val backupPath: String? = null,
    /** null = frp partition/flag unavailable; true/false = last byte of frp partition == 1/0 */
    val oemUnlockAllowed: Boolean? = null,
)

val UnlockInspection.lockStateLabel: String
    get() = when (lockState) {
        1 -> "LOCKED"
        3 -> "UNLOCKED"
        null -> "未知"
        else -> "0x%X".format(lockState)
    }

data class TerminalEntry(
    val id: Long,
    val protocol: ProtocolKind,
    val command: String,
    val output: String,
    val isError: Boolean = false,
)

data class PickedFile(
    val uri: Uri,
    val name: String,
    val size: Long,
)

data class MemoryDebugState(
    val running: Boolean = false,
    val result: String = "",
    val error: Boolean = false,
    val requestId: Long = 0,
)

fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "—"
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        bytes >= gb * 1024 -> "%.2f TB".format(bytes / (gb * 1024))
        bytes >= gb -> "%.2f GB".format(bytes / gb)
        bytes >= mb -> "%.1f MB".format(bytes / mb)
        bytes >= kb -> "%.1f KB".format(bytes / kb)
        else -> "$bytes B"
    }
}

fun formatBytesCompact(bytes: Long): String {
    val gb = 1024.0 * 1024 * 1024
    val mb = 1024.0 * 1024
    return when {
        bytes >= gb -> "%.1f GB".format(bytes / gb)
        bytes >= mb -> "%.0f MB".format(bytes / mb)
        else -> "%.0f KB".format(bytes / 1024.0)
    }
}
