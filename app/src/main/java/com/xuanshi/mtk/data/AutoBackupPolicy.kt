package com.xuanshi.mtk.data

/**
 * Decides which partitions get an automatic original-image backup before a write.
 *
 * The large data containers are deliberately excluded: copying multi-gigabyte userdata or
 * super on a phone is not a safety feature, and the same operation is usually an explicit
 * data wipe. Every boot, security, radio or GPT-visible partition is included.
 */
object AutoBackupPolicy {
    private val excludedDataContainers = setOf(
        "userdata", "super", "cache", "sdcard", "storage", "data",
    )

    private val importantNames = setOf(
        "boot", "init_boot", "vendor_boot", "vendor_kernel_boot", "recovery",
        "vbmeta", "vbmeta_system", "vbmeta_vendor", "dtbo", "dtb", "lk", "lk2",
        "bootloader", "bootloader1", "bootloader2",
        "preloader", "preloader_raw", "preloader_emmc", "preloader_ufs",
        "seccfg", "frp", "persist", "proinfo", "nvram", "nvdata", "nvcfg",
        "para", "misc", "misc_info", "boot_para", "metadata", "tee", "protect1",
        "protect2", "md1img", "spmfw", "sspm", "scp", "gz", "logo", "otp",
    )

    fun normalize(name: String): String {
        val n = name.trim().lowercase()
        val suffixes = listOf("_a", "_b", "-a", "-b", "_slot1", "_slot2")
        for (suffix in suffixes) {
            if (n.endsWith(suffix) && n.length > suffix.length) return n.dropLast(suffix.length)
        }
        return n
    }

    /** False for raw block devices and multi-gigabyte data containers. */
    fun shouldAutoBackup(name: String): Boolean {
        val n = normalize(name)
        if (n.startsWith("mmcblk") || n.startsWith("sd") && n.length <= 3) return false
        return n !in excludedDataContainers && !n.startsWith("userdata_")
    }

    fun skipReason(name: String): String =
        if (normalize(name).startsWith("mmcblk")) "整块存储设备" else "大型数据分区"

    /**
     * Partitions for which a Fastboot write must never proceed without a successful
     * original-image backup. Bootloader Fastboot on older MTK LK often has no fetch/upload
     * command; in that case these writes abort and the user is directed to DA deep flash.
     */
    fun isImportantFastboot(name: String): Boolean {
        val n = normalize(name)
        return n in importantNames || n.startsWith("preloader") || n.startsWith("vbmeta") ||
            n.startsWith("protect")
    }
}
