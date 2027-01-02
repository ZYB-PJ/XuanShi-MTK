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
        val dist = File(root, "dist/XuanShi-ADB-Guard-v3.2.0.zip")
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
            "install-agent.dex",
        )
        ZipFile(zipFile).use { zip ->
            assertEquals(expected.toSet(), zip.entries().asSequence().map { it.name }.toSet())
            val binary = setOf("frameworkguard-module.zip", "lsposed-downloader.dex", "install-agent.dex")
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
            assertTrue(prop.contains("version=v3.2.0"))
            assertTrue(prop.contains("versionCode=8"))
            val payload = zip.getInputStream(zip.getEntry("boot_payload.sh")).bufferedReader().use { it.readText() }
            for (required in listOf(
                "adb_enabled", "development_settings_enabled", "adb_wifi_enabled",
                "service.adb.tcp.port", "persist.adb.tcp.port", "PORT=5555",
                "settings put global adb_enabled 0", "adb_enabled 0->1",
                "RESTART_ATTEMPTS", "port_listening", "acquire_lock",
                "stage_framework_guard", "frameworkguard-module.zip",
                "provision_lsposed_once", "provision_magisk_once", "provision_loop",
                "lsposed-downloader.dex", "install-agent.dex",
                "com.xuanshi.mtk.install.InstallAgent", "cleanup_legacy_system_manager",
                "extract_runtime_from_apk", "runtime_env_complete", "RUNTIME_DIR=/data/adb/magisk",
                "MAGISK_APK=\"/data/local/tmp/xuanshi_provision/Magisk-v31.0.apk\"",
                "lib/arm64-v8a/libbusybox.so", "lib/arm64-v8a/libmagiskpolicy.so",
                "lib/arm64-v8a/libbootctl.so",
                "lib/armeabi-v7a/libmagisk.so", "assets/module_installer.sh",
                "ensure_zygisk_enabled", "INSERT OR REPLACE INTO settings (key,value) VALUES('zygisk',1)",
                "installed_cache_pending",
                "provision_installerx_once", "INSTALLERX_PACKAGE=com.rosan.installer.x.revived",
                "InstallerX-Revived-online-26.09.apk", "FE7AC4737885A0426042222E27ED0A637E481E72C742EBE09142FD51448AE85B",
                "https://github.com/topjohnwu/Magisk/releases/download/v31.0/Magisk-v31.0.apk",
                "2C8A488B9A5293E578E95AE4F07E3C57ABA4FEEC4A52CA4DD852A2692D6DD4E8",
                "MAGISK_APK_SIZE=11248935",
                "https://lsposed.cn/lsposed-down/LSPosed-v2.2.1-7912-release.zip",
                "ED37DE2D2097AA6BA871377E7BF4AC719B708484F9468928E6ABAE10AB311E74",
            )) assertTrue("payload missing $required", payload.contains(required))
            assertFalse("payload must not force ro.debuggable", payload.contains("setprop ro.debuggable 1"))
            assertFalse("payload must not force ro.secure", payload.contains("setprop ro.secure 0"))
            assertFalse("payload must not depend on denied ctl.restart writes", payload.contains("setprop ctl.restart adbd"))
            assertFalse("payload must not use toolbox start as the runtime recovery path", payload.contains("/system/bin/start adbd"))
            assertFalse("Magisk provisioning must not depend on the legacy /system_ext/bin/magisk path",
                payload.contains("magisk_bin=/system_ext/bin/magisk"))
            assertTrue("provisioning must run for the whole uptime", payload.contains("while true; do"))
            assertTrue("download attempts must continue after failures", payload.contains("download_pending"))
            assertFalse("Magisk APP must be installed as a normal user application, never via a system-app module",
                payload.contains("stage_magisk_manager_module"))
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
        assertFalse("Boot must stay lean: no pre-installed Magisk runtime payload may bloat the ramdisk",
            rc.contains("xuanshi_magisk_env.sh"))
        assertFalse(File(root, "boot/xuanshi_magisk_env.sh").exists())
        assertFalse(File(root, "magisk/magisk-core.zip").exists())

        val boot = File(root, "boot/xuanshi_adb_boot.sh").readText()
        assertTrue(boot.contains("unzip"))
        assertTrue(boot.contains("boot_payload.sh"))
        assertTrue(boot.contains("/data/adb/xuanshi_adb_guard"))
        assertTrue(boot.contains("sys.boot_completed"))
        assertTrue(boot.contains("export XUANSHI_MAGISKTMP=\"\$BOOT_DIR\""))
        assertFalse(boot.contains("svc power"))
    }

    @Test
    fun downloaderDexSupportsResumeAndLongRunningProvisioningIsPresent() {
        val root = assetRoot()
        val dex = File(root, "adb/lsposed-downloader.dex")
        val strings = String(dex.readBytes(), Charsets.ISO_8859_1)
        assertTrue("resumable downloader must keep incomplete .part", strings.contains("INCOMPLETE"))
        assertTrue("resumable downloader must report failures", strings.contains("DOWNLOAD_FAILED"))
        assertTrue("resumable downloader must send Range requests", strings.contains("Range"))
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
