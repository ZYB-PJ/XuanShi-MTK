package com.xuanshi.mtk.protocol

import com.xuanshi.mtk.model.ProtocolKind

/**
 * Pure USB-mode classification.  Only interfaces and the small set of known MediaTek
 * download-mode product IDs are used; an arbitrary MediaTek MTP / charging / RNDIS device
 * must never be guessed to be a Preloader merely because it has a bulk endpoint.
 */
object UsbAttachmentClassifier {
    enum class LinkKind { ADB, FASTBOOT, BROM, PRELOADER, DA_RECOVERY, OTHER }

    data class InterfaceInfo(
        val interfaceClass: Int,
        val interfaceSubclass: Int,
        val interfaceProtocol: Int,
    )

    private val altBromProductIds = setOf(0xF200, 0xD1E9, 0xD1E2, 0xD1EC, 0xD1DD)

    fun classify(vendorId: Int, productId: Int, interfaces: List<InterfaceInfo>): LinkKind {
        val kinds = interfaces.mapNotNull {
            ConnectionRecovery.interfaceKind(it.interfaceClass, it.interfaceSubclass, it.interfaceProtocol)
        }
        // A device may expose both in an unusual transitional descriptor; preserve fastboot's
        // existing precedence, but always classify ADB before vendor/product heuristics.
        if (ProtocolKind.FASTBOOT in kinds) return LinkKind.FASTBOOT
        if (ProtocolKind.ADB in kinds) return LinkKind.ADB
        if (vendorId != 0x0E8D) return LinkKind.OTHER
        return when (productId) {
            0x0003 -> LinkKind.BROM
            0x2000 -> LinkKind.PRELOADER
            0x2001 -> LinkKind.DA_RECOVERY
            in altBromProductIds -> LinkKind.BROM
            else -> LinkKind.OTHER
        }
    }

    fun isAutoConnectable(kind: LinkKind): Boolean =
        kind == LinkKind.ADB || kind == LinkKind.FASTBOOT || kind == LinkKind.BROM || kind == LinkKind.PRELOADER

    /** Wire/normal devices are offered before arbitrary MediaTek MTP-like devices. */
    fun displayPriority(kind: LinkKind): Int = when (kind) {
        LinkKind.ADB -> 0
        LinkKind.FASTBOOT -> 1
        LinkKind.BROM -> 2
        LinkKind.PRELOADER -> 3
        LinkKind.DA_RECOVERY -> 4
        LinkKind.OTHER -> 5
    }

    fun ordinaryMediaTekGuidance(): String =
        "检测到普通 MediaTek USB 设备，但接口不是 ADB/Fastboot，也不是已知下载模式 PID；已拒绝当作 BROM/Preloader 握手。" +
            "请确认目标手机已开机进入系统、开发者选项 USB 调试已开启，并在手机屏幕上允许本应用的调试授权。"
}
