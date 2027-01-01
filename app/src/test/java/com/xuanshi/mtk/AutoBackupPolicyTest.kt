package com.xuanshi.mtk

import com.xuanshi.mtk.data.AutoBackupPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBackupPolicyTest {
    @Test
    fun backsUpBootSecurityAndBootloaderPartitions() {
        for (name in listOf(
            "boot", "boot_a", "boot_b", "init_boot_a", "vendor_boot_b",
            "vbmeta", "vbmeta_system_a", "dtbo_b", "lk_a", "lk_b",
            "preloader_a", "seccfg", "frp", "para", "misc", "nvram", "nvdata",
        )) {
            assertTrue("$name should be auto-backed-up", AutoBackupPolicy.shouldAutoBackup(name))
        }
    }

    @Test
    fun skipsLargeDataContainersAndRawBlockDevices() {
        for (name in listOf("userdata", "userdata_a", "super", "super_a", "cache", "mmcblk0", "mmcblk0boot0")) {
            assertFalse("$name must not be auto-backed-up", AutoBackupPolicy.shouldAutoBackup(name))
        }
    }

    @Test
    fun normalizesSlotSuffixes() {
        assertTrue(AutoBackupPolicy.normalize("BOOT_B") == "boot")
        assertTrue(AutoBackupPolicy.normalize("vendor_boot_slot1") == "vendor_boot")
        assertTrue(AutoBackupPolicy.normalize("para") == "para")
    }

    @Test
    fun fastbootImportantCoversEveryBootAndSecurityPartition() {
        for (name in listOf(
            "boot_a", "init_boot_b", "vendor_boot_a", "vbmeta_a", "vbmeta_system_b",
            "dtbo_a", "lk_a", "lk2", "bootloader1", "preloader_a", "seccfg", "frp", "para", "misc",
        )) {
            assertTrue("$name should block unbacked Fastboot writes", AutoBackupPolicy.isImportantFastboot(name))
        }
        for (name in listOf("userdata", "super", "cache", "system_a", "vendor_a")) {
            assertFalse("$name is not an unbacked-Fastboot blocker", AutoBackupPolicy.isImportantFastboot(name))
        }
    }
}
