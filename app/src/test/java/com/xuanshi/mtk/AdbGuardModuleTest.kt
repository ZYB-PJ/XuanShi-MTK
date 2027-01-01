package com.xuanshi.mtk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class AdbGuardModuleTest {
    private fun assetRoot(): File = listOf(File("src/main/assets"), File("app/src/main/assets"))
        .first { File(it, "adb/xuanshi_adb_guard.zip").isFile }

    private fun repoRoot(): File = listOf(File(".."), File("."))
        .first { File(it, "tools/adb-guard-module/module.prop").isFile }

    @Test
    fun embeddedModuleZipMatchesSourcesAndHasBootPayload() {
        val root = repoRoot()
        val sourceDir = File(root, "tools/adb-guard-module")
        val zipFile = File(assetRoot(), "adb/xuanshi_adb_guard.zip")
        val dist = File(root, "dist/XuanShi-ADB-Guard-v2.3.0.zip")
        // dist/ is a local release artifact (ignored by git). When present, make sure the
        // published ZIP is byte-identical; a clean source checkout must still pass.
        if (dist.isFile) {
            assertTrue("APK asset and release ZIP must be identical", zipFile.readBytes().contentEquals(dist.readBytes()))
        }
        val header = zipFile.readBytes().copyOfRange(0, 4)
        assertTrue(header.contentEquals(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)))

        val expected = listOf(
            "module.prop", "boot_payload.sh", "post-fs-data.sh", "service.sh", "customize.sh",
            "README.md", "frameworkguard-module.zip", "lsposed-downloader.dex",
        )
        ZipFile(zipFile).use { zip ->
            assertEquals(expected.toSet(), zip.entries().asSequence().map { it.name }.toSet())
            val binary = setOf("frameworkguard-module.zip", "lsposed-downloader.dex")
            for (name in expected) {
                val entry = zip.getEntry(name) ?: error("ZIP missing $name")
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                assertTrue("$name must match its source", bytes.contentEquals(File(sourceDir, name).readBytes()))
                if (name !in binary) {
                    assertFalse("$name must use LF", bytes.containsBytes("\r\n".toByteArray()))
                }
                if (name !in binary && name.endsWith(".sh")) {
                    assertTrue("$name must start with a shebang", bytes.startsWith("#!".toByteArray()))
                }
            }
            val prop = zip.getInputStream(zip.getEntry("module.prop")).bufferedReader().use { it.readText() }
            assertTrue(prop.contains("id=xuanshi_adb_guard"))
            assertTrue(prop.contains("version=v2.3.0"))
            assertTrue(prop.contains("versionCode=5"))
            val payload = zip.getInputStream(zip.getEntry("boot_payload.sh")).bufferedReader().use { it.readText() }
            for (required in listOf(
                "adb_enabled", "development_settings_enabled", "adb_wifi_enabled",
                "service.adb.tcp.port", "persist.adb.tcp.port", "PORT=5555",
                "settings put global adb_enabled 0", "adb_enabled 0->1",
                "RESTART_ATTEMPTS", "port_listening", "acquire_lock",
                "stage_framework_guard", "frameworkguard-module.zip",
                "stage_lsposed_from_network", "lsposed-downloader.dex",
                "https://lsposed.cn/lsposed-down/LSPosed-v2.2.1-7912-release.zip",
                "ED37DE2D2097AA6BA871377E7BF4AC719B708484F9468928E6ABAE10AB311E74",
            )) assertTrue("payload missing $required", payload.contains(required))
            assertFalse("payload must not force ro.debuggable", payload.contains("setprop ro.debuggable 1"))
            assertFalse("payload must not force ro.secure", payload.contains("setprop ro.secure 0"))
            assertFalse("payload must not depend on denied ctl.restart writes", payload.contains("setprop ctl.restart adbd"))
            assertFalse("payload must not use toolbox start as the runtime recovery path", payload.contains("/system/bin/start adbd"))
            val service = zip.getInputStream(zip.getEntry("service.sh")).bufferedReader().use { it.readText() }
            assertTrue(service.contains("boot_payload.sh"))
        }
    }

    @Test
    fun overlayRcUsesMagiskTmpAndTheVerifiedRootContext() {
        val root = assetRoot()
        val rc = File(root, "boot/xuanshi_adb_guard.rc").readText()
        assertTrue(rc.contains("service xuanshi_adb_guard_boot /system/bin/sh \${MAGISKTMP}/xuanshi_adb_boot.sh"))
        assertTrue(rc.contains("user root"))
        assertTrue(rc.contains("group root system"))
        assertTrue(rc.contains("class late_start"))
        assertTrue(rc.contains("disabled"))
        assertTrue(rc.contains("oneshot"))
        assertTrue(rc.contains("seclabel u:r:magisk:s0"))
        assertTrue(rc.contains("on property:sys.boot_completed=1"))
        assertTrue(rc.contains("start xuanshi_adb_guard_boot"))
        assertFalse("must not guess the nonexistent legacy /system/bin helper path", rc.contains("/system/bin/xuanshi_root_helper"))
        assertFalse("must not launch a protected shell context", rc.contains("u:r:shell:s0"))

        val boot = File(root, "boot/xuanshi_adb_boot.sh").readText()
        assertTrue(boot.contains("unzip"))
        assertTrue(boot.contains("boot_payload.sh"))
        assertTrue(boot.contains("/data/adb/xuanshi_adb_guard"))
        assertTrue(boot.contains("sys.boot_completed"))
        assertFalse(boot.contains("svc power"))
    }

    @Test
    fun frameworkGuardMagiskModuleCarriesLibXposedSystemApp() {
        val root = repoRoot()
        val zipFile = File(root, "tools/adb-guard-module/frameworkguard-module.zip")
        ZipFile(zipFile).use { zip ->
            val prop = zip.getInputStream(zip.getEntry("module.prop")).bufferedReader().use { it.readText() }
            assertTrue(prop.contains("id=xuanshi_framework_guard"))
            val apk = zip.getEntry("system/priv-app/XuanShiFrameworkGuard/XuanShiFrameworkGuard.apk")
            assertTrue("framework guard APK must be the system-app payload", apk != null && apk.size > 10_000)
            val action = zip.getInputStream(zip.getEntry("action.sh")).bufferedReader().use { it.readText() }
            assertTrue(action.contains("android_secret_code://5776733"))
            assertTrue(zip.getEntry("system/priv-app/OpenLSP/OpenLSP.apk") == null)
        }
    }

    private fun ByteArray.containsBytes(needle: ByteArray): Boolean {
        if (needle.isEmpty()) return true
        return (0..size - needle.size).any { start -> needle.indices.all { this[start + it] == needle[it] } }
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
}
