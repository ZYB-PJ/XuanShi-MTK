package com.xuanshi.mtk

import com.xuanshi.mtk.protocol.OtaPackage
import com.xuanshi.mtk.protocol.ProtocolException
import com.xuanshi.mtk.protocol.UsbAttachmentClassifier
import com.xuanshi.mtk.protocol.UsbAttachmentClassifier.InterfaceInfo
import com.xuanshi.mtk.protocol.UsbAttachmentClassifier.LinkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Feature126Test {
    @Test
    fun ordinaryMediaTekUsbIsNeverMisclassifiedAsBromOrPreloader() {
        val mtp = InterfaceInfo(0x06, 0x01, 0x01)
        val cdc = InterfaceInfo(0x0A, 0x00, 0x00)
        assertEquals(LinkKind.OTHER, UsbAttachmentClassifier.classify(0x0E8D, 0x201C, listOf(mtp, cdc)))
        assertEquals(LinkKind.OTHER, UsbAttachmentClassifier.classify(0x0E8D, 0x2008, listOf(mtp)))
        assertFalse(UsbAttachmentClassifier.isAutoConnectable(LinkKind.OTHER))
        assertTrue(UsbAttachmentClassifier.ordinaryMediaTekGuidance().contains("USB 调试"))

        assertEquals(LinkKind.PRELOADER, UsbAttachmentClassifier.classify(0x0E8D, 0x2000, emptyList()))
        assertEquals(LinkKind.BROM, UsbAttachmentClassifier.classify(0x0E8D, 0x0003, emptyList()))
        assertEquals(LinkKind.DA_RECOVERY, UsbAttachmentClassifier.classify(0x0E8D, 0x2001, emptyList()))
        assertTrue(UsbAttachmentClassifier.isAutoConnectable(LinkKind.PRELOADER))
        assertFalse(UsbAttachmentClassifier.isAutoConnectable(LinkKind.DA_RECOVERY))
    }

    @Test
    fun adbAndFastbootInterfacesWinBeforeVendorPidHeuristicsAndSortFirst() {
        val adb = InterfaceInfo(0xFF, 0x42, 0x01)
        val fastboot = InterfaceInfo(0xFF, 0x42, 0x03)
        // Even when product IDs look like normal MediaTek PIDs, the real interface decides.
        assertEquals(LinkKind.ADB, UsbAttachmentClassifier.classify(0x0E8D, 0x201C, listOf(InterfaceInfo(6, 1, 1), adb)))
        assertEquals(LinkKind.FASTBOOT, UsbAttachmentClassifier.classify(0x18D1, 0x4EE0, listOf(fastboot)))
        assertEquals(LinkKind.ADB, UsbAttachmentClassifier.classify(0x18D1, 0xD001, listOf(adb)))
        assertTrue(UsbAttachmentClassifier.displayPriority(LinkKind.ADB) < UsbAttachmentClassifier.displayPriority(LinkKind.BROM))
        assertTrue(UsbAttachmentClassifier.displayPriority(LinkKind.FASTBOOT) < UsbAttachmentClassifier.displayPriority(LinkKind.PRELOADER))
        assertTrue(UsbAttachmentClassifier.displayPriority(LinkKind.BROM) < UsbAttachmentClassifier.displayPriority(LinkKind.OTHER))
    }

    @Test
    fun extensionlessZipWithScatterIsDetectedAndExtractsOnlyReadyImages() {
        val dir = Files.createTempDirectory("ota126-").toFile()
        try {
            val zip = zipFile(dir, "firmware_no_extension", linkedMapOf(
                "scatter.txt" to "- partition_index: SYS0\r\n  partition_name: boot\r\n  file_name: boot_payload.bin\r\n" +
                    "  partition_size: 0x100\r\n- partition_index: SYS1\r\n  partition_name: userdata\r\n  file_name: userdata.img\r\n",
                "boot_payload.bin" to "BOOT_IMAGE_DATA",
                "userdata.img" to "USER_DATA_IMAGE",
                "system.img" to "SYS_IMAGE",
            ))
            assertTrue(OtaPackage.looksLikeZip(zip))
            val inspection = OtaPackage.inspect(zip)
            assertEquals(OtaPackage.Kind.FULL_IMAGE, inspection.kind)
            assertEquals("boot", inspection.scatterMap["boot_payload.bin"])
            assertEquals("userdata", inspection.scatterMap["userdata.img"])
            assertTrue(inspection.hasUserdataImage)

            val sizes = mapOf("boot" to 0x100L, "userdata" to 0x100L, "system" to 5L)
            val keepData = OtaPackage.plan(inspection, sizes, includeUserdata = false)
            assertEquals(OtaPackage.PlanStatus.READY, keepData.first { it.entryName == "boot_payload.bin" }.status)
            assertTrue(keepData.first { it.entryName == "userdata.img" }.reason.contains("保留 userdata"))
            assertTrue(keepData.first { it.entryName == "system.img" }.reason.contains("大于目标分区"))
            val out = File(dir, "keep")
            val result = OtaPackage.extract(zip, inspection, sizes, includeUserdata = false, destDir = out)
            assertEquals(listOf("boot"), result.staged.map { it.partitionName })
            assertEquals("BOOT_IMAGE_DATA", result.staged.single().file.readText())

            val withData = OtaPackage.extract(zip, inspection, sizes, includeUserdata = true, destDir = File(dir, "wipe"))
            assertEquals(setOf("boot", "userdata"), withData.staged.map { it.partitionName }.toSet())
            assertEquals("USER_DATA_IMAGE", withData.staged.first { it.partitionName == "userdata" }.file.readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun incrementalPayloadAndRecoveryScriptPackagesAreClearlyRejected() {
        val dir = Files.createTempDirectory("ota126-").toFile()
        try {
            val incremental = zipFile(dir, "delta.zip", linkedMapOf(
                "boot.img" to "NEW_BOOT",
                "boot.img.p" to "PATCH",
                "META-INF/com/google/android/updater-script" to "apply_patch_check(\"/boot\")",
            ))
            val inc = OtaPackage.inspect(incremental)
            assertEquals(OtaPackage.Kind.INCREMENTAL_UNSUPPORTED, inc.kind)
            assertFalse(inc.canFlashDirectly)
            var failed = false
            try {
                OtaPackage.extract(incremental, inc, mapOf("boot" to 100L), false, File(dir, "x"))
            } catch (e: ProtocolException) {
                failed = e.message!!.contains("差分包")
            }
            assertTrue(failed)

            val payload = zipFile(dir, "payload_ota.bin", linkedMapOf(
                "payload.bin" to "FAKE_PAYLOAD",
                "payload_properties.txt" to "FILE_HASH=x",
            ))
            assertEquals(OtaPackage.Kind.PAYLOAD_AB_UNSUPPORTED, OtaPackage.inspect(payload).kind)
            assertFalse(OtaPackage.inspect(payload).canFlashDirectly)

            val script = zipFile(dir, "block_ota.zip", linkedMapOf(
                "META-INF/com/google/android/updater-script" to "block_image_update(\"/system\")",
                "system.new.dat.br" to "BROTLI",
                "system.transfer.list" to "4\n0\n",
            ))
            assertEquals(OtaPackage.Kind.RECOVERY_SCRIPT_UNSUPPORTED, OtaPackage.inspect(script).kind)
            assertEquals(OtaPackage.Kind.UNKNOWN, OtaPackage.inspect(zipFile(dir, "random.zip", linkedMapOf("readme.txt" to "hello"))).kind)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun nonZipIsRejectedEvenWhenExtensionSaysZip() {
        val dir = Files.createTempDirectory("ota126bad-").toFile()
        try {
            val fake = File(dir, "pretends.zip").also { it.writeText("not a zip at all") }
            assertFalse(OtaPackage.looksLikeZip(fake))
            var threw = false
            try { OtaPackage.inspect(fake) } catch (e: ProtocolException) { threw = e.message!!.contains("不是 ZIP") }
            assertTrue(threw)
            assertNotNull(OtaPackage.parseScatter("- partition_name: boot\n  file_name: arbitrary_name.bin\n").also {
                assertEquals("boot", it["arbitrary_name.bin"])
            })
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun zipFile(dir: File, name: String, entries: Map<String, String>): File {
        val out = File(dir, name)
        ZipOutputStream(out.outputStream()).use { zip ->
            for ((entryName, text) in entries) {
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out
    }
}
