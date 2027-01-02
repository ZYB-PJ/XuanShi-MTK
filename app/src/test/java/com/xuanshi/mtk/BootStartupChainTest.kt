package com.xuanshi.mtk

import com.xuanshi.mtk.protocol.BootImagePatcher
import com.xuanshi.mtk.protocol.BootInitPatcher
import com.xuanshi.mtk.protocol.BootPatchMode
import com.xuanshi.mtk.protocol.BootPreinitDevice
import com.xuanshi.mtk.protocol.CpioArchive
import com.xuanshi.mtk.protocol.MagiskPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

class BootStartupChainTest {
    @Test
    fun preinitDeviceFallsBackAcrossGenericPartitionNames() {
        assertEquals("cache", BootPreinitDevice.infer(listOf("boot_a", "cache", "metadata", "persist")))
        assertEquals("metadata", BootPreinitDevice.infer(listOf("boot_a", "metadata", "persist")))
        assertEquals("persist", BootPreinitDevice.infer(listOf("boot_a", "persist")))
        assertEquals("", BootPreinitDevice.infer(listOf("boot_a", "userdata")))
    }

    @Test
    fun ramdiskWithoutInitUsesEarlyBuildPropHookInsteadOfFailing() {
        val original = "ro.bootimage.build.fingerprint=test\npersist.sys.usb.config=none\n"
        val entry = CpioArchive.Entry("system/etc/ramdisk/build.prop", 0x81A4, original.toByteArray())
        val init = CpioArchive.Entry("init", 0x81ED, byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))
        val plan = BootInitPatcher.plan(listOf(entry, init))
        assertNull(plan.initEntry)
        assertTrue(plan.changed)
        assertTrue(plan.warnings.any { it.contains("属性文件模式") })
        val patched = String(plan.modifications.single().data)
        for (line in listOf(
            "ro.adb.secure=0",
            "persist.sys.usb.config=adb", "persist.adb.tcp.port=5555", "service.adb.tcp.port=5555",
        )) assertTrue("missing $line", patched.lines().contains(line))
        assertFalse(patched.lines().contains("ro.debuggable=1"))
        assertFalse(patched.lines().contains("ro.secure=0"))
        val merged = listOf(CpioArchive.Entry(entry.name, entry.mode, plan.modifications.single().data), init)
        assertTrue(BootInitPatcher.verify(merged))
        assertFalse(BootInitPatcher.plan(merged).changed)

        val unchanged = listOf(CpioArchive.Entry("init", 0x81ED, byteArrayOf(1, 2, 3)))
        val impossible = BootInitPatcher.plan(unchanged)
        assertNull(impossible.initEntry)
        assertFalse(impossible.changed)
        assertFalse(BootInitPatcher.verify(unchanged))
    }

    @Test
    fun v2InitBlockUpgradesV1AndReassertsAfterBootCompleted() {
        val old = "on boot\n    start ueventd\n\n" +
            "# >>> XUANSHI_ADB_PATCH_START v1 >>>\n" +
            "on boot\n    setprop sys.usb.config adb\n" +
            "# <<< XUANSHI_ADB_PATCH_END v1 <<<\n"
        val upgraded = BootInitPatcher.appendInit(old)
        assertTrue(upgraded.contains(BootInitPatcher.START_MARKER))
        assertFalse(upgraded.contains("XUANSHI_ADB_PATCH_START v1"))
        assertEquals(1, Regex(Regex.escape(BootInitPatcher.START_MARKER)).findAll(upgraded).count())
        assertTrue(upgraded.contains("on property:sys.usb.config=none && property:sys.boot_completed=1"))
        assertTrue(upgraded.contains("    setprop persist.sys.usb.config adb\n    setprop service.adb.tcp.port 5555"))
        assertTrue(upgraded.startsWith("on boot\n    start ueventd\n"))
        assertEquals(upgraded, BootInitPatcher.appendInit(upgraded))
        assertTrue(BootInitPatcher.hasInitMarker(listOf(CpioArchive.Entry("init.rc", 0x81A4, upgraded.toByteArray()))))
    }

    @Test
    fun syntheticVendorBootWithOnlyBuildPropIsPatchedAndRepacked() {
        val exe = File((System.getenv("MAGISKBOOT_TEST_EXE") ?: System.getenv("MAGISKBOT_TEST_EXE")).orEmpty()
            .ifBlank { "C:\\Users\\29811\\Desktop\\TIK\\bin\\Windows\\AMD64\\magiskboot.exe" })
        val payloadDir = File(System.getenv("MAGISK_PAYLOAD_DIR").orEmpty().ifBlank { File(System.getProperty("java.io.tmpdir"), "magisk31").absolutePath })
        assumeTrue(exe.isFile)
        val work = Files.createTempDirectory("xuanshi-vendor-it-").toFile()
        val helper = File(work, "libxuanshi-root-helper.so")
        helper.writeBytes(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 1, 2, 3))
        val assetRoot = listOf(File("src/main/assets"), File("app/src/main/assets"))
            .first { File(it, "adb/xuanshi_adb_guard.zip").isFile }
        val payload = MagiskPayload(
            magiskboot = exe,
            magiskinit = File(payloadDir, "libmagiskinit.so"),
            magisk = File(payloadDir, "libmagisk.so"),
            initLd = File(payloadDir, "libinit-ld.so"),
            stubApk = File(payloadDir, "stub.apk"),
            adbGuardRc = File(assetRoot, "boot/xuanshi_adb_guard.rc"),
            adbGuardBootScript = File(assetRoot, "boot/xuanshi_adb_boot.sh"),
            adbGuardZip = File(assetRoot, "adb/xuanshi_adb_guard.zip"),
            adbKeepScript = helper,
        )
        try {
            val prop = "ro.bootimage.build.fingerprint=test\npersist.sys.usb.config=none\n".toByteArray()
            val init = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 1, 2, 3, 4)
            val cpio = newc("system/etc/ramdisk/build.prop", prop, 0x81A4, 1) +
                newc("init", init, 0x81ED, 2) + newc("TRAILER!!!", ByteArray(0), 0, 3)
            val gz = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(cpio) } }.toByteArray()
            val header = ByteArray(2112)
            "VNDRBOOT".toByteArray().copyInto(header, 0)
            putLe32(header, 8, 3); putLe32(header, 12, 4096); putLe32(header, 16, 0x10000000)
            putLe32(header, 20, 0x20000000); putLe32(header, 24, gz.size)
            putLe32(header, 2076, 0x100); "testvendor".toByteArray().copyInto(header, 2080)
            putLe32(header, 2096, header.size); putLe32(header, 2100, 0)
            val vendor = File(work, "vendor_boot.img")
            vendor.outputStream().use { out ->
                out.write(padded(header, 4096)); out.write(padded(gz, 4096))
            }
            val patcher = BootImagePatcher(payload, File(work, "native"))
            val result = patcher.patch(vendor, File(work, "vendor_patched.img"), BootPatchMode.FORCE_ADB)
            assertTrue(result.changed)
            assertTrue(result.forcedAdb)
            assertFalse(result.alreadyMagisk)
            assertTrue(result.operations.any { it.contains("vendor_boot") })
            assertTrue(result.warnings.any { it.contains("属性文件模式") })
            assertTrue(result.patchedSize in 1..vendor.length())
            val again = patcher.patch(result.output, File(work, "vendor_again.img"), BootPatchMode.FORCE_ADB)
            assertFalse(again.changed)
            assertTrue(again.forcedAdb)
            // Official Magisk v31 supports VENDORBOOT=true. Rooting the normal vendor_boot
            // ramdisk must inject magiskinit/overlay and repack successfully.
            val rootVendor = patcher.patch(vendor, File(work, "vendor_root.img"), BootPatchMode.MAGISK_ROOT)
            assertTrue(rootVendor.changed)
            assertTrue(rootVendor.operations.any { it.contains("magiskinit") || it.contains(".backup/.magisk") })
            assertTrue(rootVendor.operations.any { it.contains("由 APK 补齐运行环境") })
            // Root adds magiskinit/overlay; a real vendor_boot partition is tens of MB. The
            // synthetic image is only 8 KiB, so allow growth within a realistic partition cap.
            assertTrue(rootVendor.patchedSize in vendor.length()..(64L * 1024 * 1024))
        } finally {
            work.deleteRecursively()
        }
    }

    @Test
    fun upgradingLegacyPatchRestoresRiskyRoValuesAndDoesNotReintroduceThem() {
        val rc = "# >>> XUANSHI_ADB_PATCH_START v2 >>>\non early-init\n    setprop ro.debuggable 1\n    setprop ro.secure 0\n# <<< XUANSHI_ADB_PATCH_END v2 <<<\n"
        val prop = "ro.debuggable=1\nro.secure=0\nro.adb.secure=0\npersist.sys.usb.config=adb\n"
        val plan = BootInitPatcher.plan(listOf(
            CpioArchive.Entry("system/etc/init/hw/init.rc", 0x81A4, rc.toByteArray()),
            CpioArchive.Entry("prop.default", 0x81A4, prop.toByteArray()),
        ))
        val rcOut = String(plan.modifications.first { it.kind == "init-rc" }.data)
        val propOut = String(plan.modifications.first { it.kind.startsWith("prop:") }.data)
        assertTrue(rcOut.contains(BootInitPatcher.START_MARKER))
        assertFalse(rcOut.contains("setprop ro.debuggable 1"))
        assertFalse(rcOut.contains("setprop ro.secure 0"))
        assertTrue(propOut.lines().contains("ro.debuggable=0"))
        assertTrue(propOut.lines().contains("ro.secure=1"))
        val merged = listOf(
            CpioArchive.Entry("system/etc/init/hw/init.rc", 0x81A4, plan.modifications.first { it.kind == "init-rc" }.data),
            CpioArchive.Entry("prop.default", 0x81A4, plan.modifications.first { it.kind.startsWith("prop:") }.data),
        )
        assertTrue(BootInitPatcher.verify(merged))
    }

    private fun newc(name: String, data: ByteArray, mode: Int, ino: Int): ByteArray {
        val nb = name.toByteArray(Charsets.UTF_8) + 0
        val fields = intArrayOf(ino, mode, 0, 0, 1, 0, data.size, 0, 0, 0, 0, nb.size, 0)
        val out = ByteArrayOutputStream()
        out.write("070701".toByteArray())
        for (v in fields) out.write("%08x".format(v).toByteArray(Charsets.US_ASCII))
        out.write(nb)
        while (out.size() % 4 != 0) out.write(0)
        out.write(data)
        while (out.size() % 4 != 0) out.write(0)
        return out.toByteArray()
    }

    private fun putLe32(data: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) data[offset + i] = (value ushr (i * 8)).toByte()
    }

    private fun padded(data: ByteArray, page: Int): ByteArray {
        val out = ByteArray(((data.size + page - 1) / page) * page)
        data.copyInto(out)
        return out
    }
}
