package com.xuanshi.mtk.protocol

import com.xuanshi.mtk.model.RebootTarget
import java.nio.charset.StandardCharsets

/**
 * Android bootloader_message (BCB). It is stored at the start of misc, or at the start of
 * para on MTK devices whose LK loads its recovery BCB from para (e.g. ZPD1202).
 *
 * Layout used by MTK LK and AOSP recovery:
 *   command[32], status[32], recovery[...], stage[32], ...
 *
 * A DA SHUTDOWN with bootmode=2 is not honoured by the MTK8788 DA V5 used by
 * this device (it boots Android instead). The reliable way to select the next
 * boot target is to write the BCB command and then use the already verified
 * DA-V5 shutdown-to-system frame.
 */
object BootloaderMessage {
    const val COMMAND_BYTES = 32
    const val STATUS_BYTES = 32
    const val HEADER_BYTES = COMMAND_BYTES + STATUS_BYTES
    const val WRITE_BYTES = 512

    fun commandFor(target: RebootTarget): String? = when (target) {
        RebootTarget.SYSTEM, RebootTarget.POWER_OFF -> null
        // This MTK8788 LK only recognizes boot-fastboot / boot-recovery in the
        // BCB parser (no bootonce-bootloader string). Bootloader Fastboot is
        // reached in two steps: BCB boot-fastboot -> Fastbootd -> reboot-bootloader.
        RebootTarget.FASTBOOT, RebootTarget.FASTBOOTD -> "boot-fastboot"
        RebootTarget.RECOVERY -> "boot-recovery"
    }

    /**
     * Returns a copy of the first 512 BCB bytes with command and status reset.
     * bytes 64..511 (recovery/stage/reserved) are preserved verbatim.
     */
    fun patch(original: ByteArray, command: String?): ByteArray {
        require(original.size >= WRITE_BYTES) { "BCB 窗口至少需要 $WRITE_BYTES 字节" }
        val text = command.orEmpty().trim()
        val raw = text.toByteArray(StandardCharsets.US_ASCII)
        require(raw.size < COMMAND_BYTES) { "bootloader_message command 过长：$text" }
        val out = original.copyOf()
        out.fill(0, 0, HEADER_BYTES)
        raw.copyInto(out, 0)
        return out
    }
}
