package com.xuanshi.mtk.data

import com.xuanshi.mtk.model.ConnectedUi
import com.xuanshi.mtk.model.ConnectionMode
import com.xuanshi.mtk.model.MtkInfo
import com.xuanshi.mtk.model.PartitionInfo
import com.xuanshi.mtk.model.SecurityFlags
import com.xuanshi.mtk.model.StorageKind
import com.xuanshi.mtk.model.StorageSummary
import com.xuanshi.mtk.protocol.PartitionClassifier
import com.xuanshi.mtk.protocol.SeccfgV4
import com.xuanshi.mtk.protocol.alignUp

object DemoData {
    const val DEMO_CAPACITY = 128L * 1024 * 1024 * 1024
    const val DEMO_DEVICE = "演示设备 · MT6765 / Helio P35"
    const val DEMO_STORAGE_LABEL = "eMMC 5.1 · 128 GB"

    val storage = StorageSummary(StorageKind.EMMC, DEMO_STORAGE_LABEL, DEMO_CAPACITY, 512, "GPT")

    val mtkInfo = MtkInfo(
        hwCode = 0x6765,
        hwSubCode = 0x8A00,
        hwVer = 0xCA00,
        swVer = 0x0000,
        bromVer = 1,
        blVer = 3,
        isBrom = false,
        targetConfig = 0x0,
        security = SecurityFlags(),
        chipName = "MT6765 / Helio P35 · G35",
    )

    val connected = ConnectedUi(
        deviceName = "demo",
        displayName = DEMO_DEVICE,
        mode = ConnectionMode.DEMO,
        demo = true,
        attributes = listOf(
            "芯片平台" to "MT6765 / Helio P35",
            "启动模式" to "Preloader → XFlash DA",
            "存储介质" to "eMMC 5.1 · 128 GB",
            "分区方案" to "GPT · 28 个分区",
            "DA 版本" to "XFlash V5 (演示)",
            "连接状态" to "已就绪 · 仅模拟",
        ),
        mtkInfo = mtkInfo,
        canEnterDa = false,
        hasDa = true,
    )

    val partitions: List<PartitionInfo> by lazy { buildPartitions() }

    private fun buildPartitions(): List<PartitionInfo> {
        val specs = listOf(
            "preloader" to 0x80000L,
            "preloader_backup" to 0x80000L,
            "proinfo" to 0x300000L,
            "nvram" to 0x400000L,
            "nvcfg" to 0x200000L,
            "nvdata" to 0x2000000L,
            "persist" to 0x2000000L,
            "protect1" to 0x800000L,
            "protect2" to 0x800000L,
            "seccfg" to 0x20000L,
            "frp" to 0x100000L,
            "boot_a" to 0x2000000L,
            "boot_b" to 0x2000000L,
            "init_boot_a" to 0x800000L,
            "init_boot_b" to 0x800000L,
            "dtbo_a" to 0x800000L,
            "dtbo_b" to 0x800000L,
            "vbmeta_a" to 0x10000L,
            "vbmeta_b" to 0x10000L,
            "super" to 6L * 1024 * 1024 * 1024,
            "userdata" to 112L * 1024 * 1024 * 1024,
            "metadata" to 0x2000000L,
            "misc" to 0x300000L,
            "expdb" to 0x800000L,
            "tee1" to 0x400000L,
            "tee2" to 0x400000L,
            "md1img" to 0x4000000L,
            "logo" to 0xC00000L,
        )
        var offset = 0L
        val out = ArrayList<PartitionInfo>(specs.size)
        for ((idx, spec) in specs.withIndex()) {
            if (idx > 0) offset = alignUp(offset, 0x100000L)
            out += PartitionInfo(
                name = spec.first,
                offsetBytes = offset,
                sizeBytes = spec.second,
                flags = 0,
                typeGuid = "DEMO",
                category = PartitionClassifier.categoryOf(spec.first),
                critical = PartitionClassifier.isRecommended(spec.first),
                index = idx,
            )
            offset += spec.second
        }
        return out
    }

    val initialSeccfg: ByteArray get() = SeccfgV4.createSample(SeccfgV4.LOCKED)

    fun demoFileContent(partition: String, originalSize: Long, maxBytes: Int = 65536): ByteArray {
        val header = "XUANSHI-MTK-DEMO-BACKUP\npartition=$partition\noriginalSize=$originalSize\n".toByteArray()
        val size = maxOf(maxBytes, header.size)
        val out = ByteArray(size)
        header.copyInto(out)
        for (i in header.size until out.size) out[i] = ((i * 31 + 7) and 0xFF).toByte()
        return out
    }

    fun fakeTerminal(protocolName: String, command: String): String {
        val cmd = command.trim()
        if (protocolName.equals("FASTBOOT", true)) {
            val vars = linkedMapOf(
                "product" to "xuan_shi_demo",
                "variant" to "demo",
                "bootloader" to "xuanshi-demo-1.0",
                "baseband" to "MT6765_DEMO",
                "serialno" to "XS-DEMO-0001",
                "secure" to "no",
                "unlocked" to "no",
                "current-slot" to "a",
                "slot-count" to "2",
                "max-download-size" to "0x4000000",
                "battery-voltage" to "4210mV",
                "is-userspace" to "no",
            )
            return when {
                cmd == "getvar all" || cmd == "getvar:all" ->
                    vars.entries.joinToString("\n") { "${it.key}: ${it.value}" } + "\n\n[演示输出 · 未连接真实设备]"
                cmd.startsWith("getvar ") || cmd.startsWith("getvar:") -> {
                    val key = cmd.substringAfter("getvar").trimStart(' ', ':')
                    "$key: ${vars[key] ?: "<empty>"}\n\n[演示输出 · 未连接真实设备]"
                }
                cmd.startsWith("reboot") -> "OKAY\n\n[演示] 已模拟重启指令，设备不会真的重启。"
                cmd.contains("unlock", true) -> "OKAY\n\n[演示] 已模拟解锁指令。真实操作前请备份并确认 BL 解锁状态。"
                cmd.contains("flash") || cmd.contains("erase") -> "OKAY\n\n[演示] 已模拟写入/擦除指令，没有数据被改动。"
                cmd.isBlank() -> ""
                else -> "OKAY\n\n[演示] 已模拟 Fastboot 指令：$cmd"
            }
        }
        val props = listOf(
            "ro.product.manufacturer" to "XuanShi",
            "ro.product.model" to "mtkclient-android 演示机",
            "ro.product.device" to "xuan_shi_demo",
            "ro.build.version.release" to "14",
            "ro.build.version.sdk" to "34",
            "ro.build.display.id" to "UP1A.231005.007.DEMO",
            "ro.bootloader" to "unknown",
            "ro.boot.verifiedbootstate" to "orange",
            "ro.boot.flash.locked" to "0",
            "ro.debuggable" to "0",
            "ro.secure" to "1",
        )
        return when {
            cmd.startsWith("getprop ") -> {
                val key = cmd.substringAfter("getprop ").trim()
                "${props.toMap()[key].orEmpty()}\n\n[演示输出 · 未连接真实设备]"
            }
            cmd == "getprop" -> props.joinToString("\n") { "[${it.first}]: [${it.second}]" } + "\n\n[演示输出 · 未连接真实设备]"
            cmd == "id" -> "uid=2000(shell) gid=2000(shell) groups=2000(shell),1004(input),1007(log),1011(adb),1015(sdcard_rw),1028(sdcard_r),3003(inet),3009(bluetooth),9997(everybody) context=u:r:shell:s0\n\n[演示输出]"
            cmd.startsWith("uname") -> "Linux localhost 5.10.101-android12-9-gdemo #1 SMP PREEMPT Thu Dec 18 23:59:00 CST 2026 aarch64 Toybox\n\n[演示输出]"
            cmd.startsWith("wm size") -> "Physical size: 1080x2400\n\n[演示输出]"
            cmd.startsWith("pm list packages") -> "package:com.xuanshi.mtk\npackage:com.android.settings\npackage:com.android.chrome\npackage:com.demo.camera\n\n[演示输出]"
            cmd.startsWith("reboot") -> "[演示] 已模拟重启指令，设备不会真的重启。"
            cmd.isBlank() -> ""
            else -> "[演示输出] 已模拟 shell 执行：$cmd\n未连接真实设备，不会产生任何实际影响。"
        }
    }
}
