package com.xuanshi.mtk

import com.xuanshi.mtk.protocol.AvbPatcher
import com.xuanshi.mtk.protocol.BootImagePatcher
import com.xuanshi.mtk.protocol.BootInitPatcher
import com.xuanshi.mtk.protocol.BootPatchMode
import com.xuanshi.mtk.protocol.CpioArchive
import com.xuanshi.mtk.protocol.ConnectionRecovery
import com.xuanshi.mtk.protocol.LkPatcher
import com.xuanshi.mtk.protocol.MagiskPayload
import com.xuanshi.mtk.protocol.SeccfgCodec
import com.xuanshi.mtk.protocol.sha256Hex
import com.xuanshi.mtk.protocol.p32le
import com.xuanshi.mtk.model.ConnectionMode
import com.xuanshi.mtk.model.ProtocolKind
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NewPatchCoreTest {
    @Test
    fun lkRulesApplyOnlyToMatchingFunctionsAndKeepUpstreamReplacementSemantics() {
        val source = ByteArray(4096) { 0x5A }
        var cursor = 0x100
        for (rule in LkPatcher.defaultRules) {
            rule.needle.copyInto(source, cursor)
            rule.needle.copyInto(source, cursor + 0x300) // duplicate must stay untouched
            cursor += 0x40
        }
        val result = LkPatcher.patch(source)
        assertEquals(6, result.appliedCount)
        assertEquals(0, result.skippedCount)
        assertArrayEquals(source, result.original)
        cursor = 0x100
        for (rule in LkPatcher.defaultRules) {
            rule.replacement.copyInto(result.patched, cursor)
            // Only the first four bytes are replaced; the rest of the signature is left as-is.
            for (i in rule.replacement.size until rule.needle.size) {
                assertEquals(rule.needle[i], result.patched[cursor + i])
            }
            for (i in rule.needle.indices) {
                assertEquals(rule.needle[i], result.patched[cursor + 0x300 + i])
            }
            cursor += 0x40
        }
        assertEquals(source.size, result.patched.size)
    }

    @Test
    fun lkMatchesTheSuppliedReferencePatchedImageByteForByte() {
        val input = File(System.getenv("XUANSHI_LK_TEST_IMAGE").orEmpty())
        val expectedFile = File(System.getenv("XUANSHI_LK_EXPECTED_IMAGE").orEmpty())
        assumeTrue(input.isFile && expectedFile.isFile)
        val original = input.readBytes()
        val result = LkPatcher.patch(original)
        assertEquals(setOf("orange_state", "red_state"), result.appliedCategories.toSet())
        assertEquals(2, result.appliedCount)
        assertEquals("08B50E4B7B441B681B68022B".lowercase(), result.results.first { it.found && it.rule.category == "orange_state" }.rule.needleHex)
        assertArrayEquals(expectedFile.readBytes(), result.patched)
        assertEquals("d7dd15ecec315c74daab721220ba0e381a00bf36cd115ebde2ec6f48b3fecc46", sha256Hex(result.patched))
    }

    @Test
    fun avbValidationRejectsWrongMagicVersionAndOutOfBoundsBlocks() {
        val valid = syntheticAvb(flags = 0)
        assertNotNull(AvbPatcher.parseHeader(valid))
        assertNull(AvbPatcher.patch(ByteArray(500) { 'A'.code.toByte() }))
        assertNull(AvbPatcher.patch(ByteArray(256)))

        val wrongVersion = valid.copyOf().also { it[7] = 2 }
        assertNull(AvbPatcher.parseHeader(wrongVersion))

        val hugeAuth = valid.copyOf().also { it[12 + 5] = 0x0F } // auth size far beyond window
        assertNull(AvbPatcher.parseHeader(hugeAuth))

        val badHash = valid.copyOf().also { it[32 + 9] = 0x20 } // hash extends past auth block
        assertNull(AvbPatcher.parseHeader(badHash))
    }

    @Test
    fun avbSetsBothDisableBitsWithoutClearingUnknownFlags() {
        val source = syntheticAvb(flags = 0x100)
        val result = AvbPatcher.patch(source)!!
        assertEquals(0x100, result.oldFlags)
        assertEquals(0x103, result.newFlags)
        assertTrue(result.changed)
        assertArrayEquals(source, result.original)
        assertEquals(0x100 or 3, result.newFlags)
        // Only the four flag bytes changed.
        for (i in source.indices) {
            if (i !in 0x78..0x7B) assertEquals(source[i], result.patched[i])
        }
        val again = AvbPatcher.patch(result.patched)!!
        assertFalse(again.changed)
        assertEquals(0x103, again.newFlags)
    }

    @Test
    fun suppliedRealVbmetaPassesFullMetadataValidation() {
        val file = File(System.getenv("XUANSHI_AVB_TEST_IMAGE").orEmpty())
        assumeTrue(file.isFile)
        val bytes = file.readBytes()
        val header = AvbPatcher.parseHeader(bytes)
        assertNotNull(header)
        header!!
        assertEquals(1, header.majorVersion)
        assertEquals(320, header.authenticationSize)
        assertTrue(header.auxiliarySize > 0)
        assertEquals(0, header.flags)
        val patched = AvbPatcher.patch(bytes)!!
        assertTrue(patched.changed)
        assertEquals(3, patched.newFlags)
        assertNotNull(AvbPatcher.parseHeader(patched.patched))
    }

    @Test
    fun initPatchIsIdempotentAndForcesAdbAndTcp5555() {
        val original = "import /vendor/etc/init/hw/init.rc\n\non early-init\n    start ueventd\n"
        val once = BootInitPatcher.appendInit(original)
        assertTrue(once.contains(BootInitPatcher.START_MARKER))
        assertTrue(once.contains("persist.sys.usb.config adb"))
        assertTrue(once.contains("persist.adb.tcp.port 5555"))
        assertTrue(once.contains("service.adb.tcp.port 5555"))
        assertTrue(once.contains("start adbd"))
        assertTrue(once.startsWith(original))
        assertEquals(once, BootInitPatcher.appendInit(once))
        assertEquals(1, Regex(Regex.escape(BootInitPatcher.START_MARKER)).findAll(once).count())
    }

    @Test
    fun propertyPatchReplacesKnownKeysPreservesCommentsAndAddsMissingDefaults() {
        val text = "# keep\nro.secure=1\nro.adb.secure=1\nro.debuggable=0\npersist.sys.usb.config=none\nro.product.model=Test\n"
        val patched = BootInitPatcher.patchProperties(text, ensureDefaults = true)
        assertTrue(patched.contains("# keep"))
        assertTrue(patched.contains("ro.product.model=Test"))
        assertTrue(patched.contains("ro.secure=1"))
        assertTrue(patched.contains("ro.adb.secure=0"))
        assertTrue(patched.contains("ro.debuggable=0"))
        assertTrue(patched.contains("persist.sys.usb.config=adb"))
        assertTrue(patched.contains("persist.adb.tcp.port=5555"))
        assertTrue(patched.contains("service.adb.tcp.port=5555"))
        assertEquals(patched, BootInitPatcher.patchProperties(patched, true))
    }

    @Test
    fun ramdiskPlanFindsHardwareInitAndVerifiesMergedEntries() {
        val init = CpioArchive.Entry("system/etc/init/hw/init.rc", 0x81A4, "on boot\n    start ueventd\n".toByteArray())
        val prop = CpioArchive.Entry("prop.default", 0x81A4, "ro.debuggable=0\nro.adb.secure=1\npersist.sys.usb.config=none\n".toByteArray())
        val build = CpioArchive.Entry("system/etc/ramdisk/build.prop", 0x81A4, "persist.sys.usb.config=none\nro.product.model=A\n".toByteArray())
        val other = CpioArchive.Entry("vendor/bin/foo", 0x81ED, byteArrayOf(1, 2, 3))
        val entries = listOf(other, init, prop, build, CpioArchive.Entry("init.recovery.mt6771.rc", 0x81ED, "on init\n".toByteArray()))
        val plan = BootInitPatcher.plan(entries)
        assertEquals("system/etc/init/hw/init.rc", plan.initEntry?.normalizedName)
        assertTrue(plan.changed)
        assertEquals(3, plan.modifications.size)
        assertTrue(plan.modifications.none { it.entry.name == "init.recovery.mt6771.rc" })
        val merged = entries.map { e -> plan.modifications.firstOrNull { it.entry === e }?.let { CpioArchive.Entry(e.name, e.mode, it.data) } ?: e }
        assertTrue(BootInitPatcher.verify(merged))
        assertTrue(BootInitPatcher.hasInitMarker(merged))
        assertFalse(BootInitPatcher.plan(merged).changed)
    }

    @Test
    fun bundledExecutablePayloadsAndInstallAgentArePresent() {
        val candidates = listOf(File("src/main"), File("app/src/main"))
        fun asset(path: String): File = candidates.map { File(it, path) }.firstOrNull { it.isFile }
            ?: error("missing bundled asset $path")

        for (abi in listOf("arm64-v8a", "armeabi-v7a")) {
            for (name in listOf("libmagiskboot.so", "libmagiskinit.so", "libmagisk.so", "libinit-ld.so")) {
                val bytes = asset("jniLibs/$abi/$name").readBytes()
                assertTrue("$abi/$name must be ELF", bytes.size > 4 && bytes[0] == 0x7F.toByte() &&
                    bytes[1] == 'E'.code.toByte() && bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte())
            }
        }
        val agent = asset("assets/adb/install-agent.dex").readBytes()
        assertTrue(agent.size in 1000..200_000)
        assertEquals("dex\n", String(agent, 0, 4, Charsets.US_ASCII))
        val asText = String(agent, Charsets.ISO_8859_1)
        assertTrue(asText.contains("XUANSHI_INSTALL_OK"))
        assertTrue(asText.contains("com/xuanshi/mtk/install/InstallAgent"))
        assertTrue(asset("assets/magisk/stub.apk").isFile)
        assertTrue(asset("assets/magisk/LICENSE").isFile)
    }

    @Test
    fun recoveryAndFastbootSessionsStayListeningAndTolerateOneHeartbeatMiss() {
        assertTrue(ConnectionRecovery.keepsListening(ConnectionMode.ADB))
        assertTrue(ConnectionRecovery.keepsListening(ConnectionMode.FASTBOOT))
        assertFalse(ConnectionRecovery.keepsListening(ConnectionMode.BROM))
        assertFalse(ConnectionRecovery.keepsListening(ConnectionMode.PRELOADER))
        assertTrue(ConnectionRecovery.keepsListeningAfterFailure(true, ProtocolKind.ADB))
        assertTrue(ConnectionRecovery.keepsListeningAfterFailure(true, ProtocolKind.FASTBOOT))
        assertTrue(ConnectionRecovery.keepsListeningAfterFailure(false, ProtocolKind.FASTBOOT))
        assertTrue(ConnectionRecovery.keepsListeningAfterFailure(false, ProtocolKind.ADB))
        assertFalse(ConnectionRecovery.keepsListeningAfterFailure(true, ProtocolKind.MTK))

        assertEquals(ConnectionRecovery.HeartbeatAction.RESET, ConnectionRecovery.heartbeatAction(1, true))
        assertEquals(ConnectionRecovery.HeartbeatAction.RETRY, ConnectionRecovery.heartbeatAction(1, false))
        assertEquals(ConnectionRecovery.HeartbeatAction.RECONNECT, ConnectionRecovery.heartbeatAction(2, false))
        assertEquals(ConnectionRecovery.HeartbeatAction.RECONNECT, ConnectionRecovery.heartbeatAction(4, false))
        assertTrue(ConnectionRecovery.isBackingOff(2_000L, 1_000L))
        assertFalse(ConnectionRecovery.isBackingOff(2_000L, 2_000L))
        assertTrue(ConnectionRecovery.isWirelessAdbSession("wireless:192.168.1.20:5555"))
        assertFalse(ConnectionRecovery.isWirelessAdbSession("usb:1-1:1.2"))
        assertFalse(ConnectionRecovery.isWirelessAdbSession("192.168.1.20:5555"))
        assertTrue(ConnectionRecovery.ADB_HEARTBEAT_INTERVAL_MS <= 3_000L)
        assertTrue(ConnectionRecovery.ADB_HEARTBEAT_TIMEOUT_MS <= 3_000)

        assertEquals(ProtocolKind.ADB, ConnectionRecovery.interfaceKind(0xFF, 0x42, 0x01))
        assertEquals(ProtocolKind.FASTBOOT, ConnectionRecovery.interfaceKind(0xFF, 0x42, 0x03))
        assertEquals(ProtocolKind.FASTBOOT, ConnectionRecovery.interfaceKind(0xFF, 0x42, 0x00))
        assertEquals(ProtocolKind.FASTBOOT, ConnectionRecovery.interfaceKind(0xFF, 0x42, 0x02))
        assertNull(ConnectionRecovery.interfaceKind(0x08, 0x06, 0x50))
    }

    @Test
    fun realLogDerivedP30AndZpd1201ProfilesVerifyAndUnlockExactly() {
        val profiles = SeccfgCodec.knownSejProfiles
        assertTrue(profiles.size >= 3)
        for (profile in profiles) {
            val locked = knownProfileWindow(SeccfgCodec.LOCKED, profile.lockedHash)
            val before = SeccfgCodec.inspect(locked)
            assertTrue("${profile.id} locked must verify", before.hashVerified)
            assertTrue(before.canUnlock)
            assertFalse(before.alreadyUnlocked)
            assertEquals(profile.label, before.hashMode)
            assertEquals("V4 (4)", before.version)
            assertEquals(0, before.dmVerityState)

            val unlocked = SeccfgCodec.buildChange(locked, before, unlock = true)
            assertNotNull("${profile.id} unlock image", unlocked)
            unlocked!!
            assertEquals(512, unlocked.size)
            val expected = knownProfileWindow(SeccfgCodec.UNLOCKED, profile.unlockedHash)
            assertArrayEquals("${profile.id} must reproduce the real logged 512-byte write", expected, unlocked)
            val after = SeccfgCodec.inspect(unlocked)
            assertTrue(after.hashVerified)
            assertTrue(after.alreadyUnlocked)
            assertFalse(after.canUnlock)
            assertEquals(profile.label, after.hashMode)

            val tampered = locked.copyOf().also { it[28] = (it[28].toInt() xor 0x55).toByte() }
            assertFalse("${profile.id} tampered hash must not match", SeccfgCodec.inspect(tampered).hashVerified)
        }
    }

    @Test
    fun magiskRootAndForceAdbIntegrationOnOptionalRealImage() {
        val bootExe = File((System.getenv("MAGISKBOOT_TEST_EXE") ?: System.getenv("MAGISKBOT_TEST_EXE")).orEmpty()
            .ifBlank { "C:\\Users\\29811\\Desktop\\TIK\\bin\\Windows\\AMD64\\magiskboot.exe" })
        val payloadDir = File(System.getenv("MAGISK_PAYLOAD_DIR").orEmpty().ifBlank { File(System.getProperty("java.io.tmpdir"), "magisk31").absolutePath })
        val bootImage = File(System.getenv("XUANSHI_BOOT_TEST_IMAGE").orEmpty())
        val preinit = System.getenv("XUANSHI_BOOT_TEST_PREINIT").orEmpty()
        assumeTrue(bootExe.isFile && bootImage.isFile)
        val assetRoot = listOf(File("src/main/assets"), File("app/src/main/assets"))
            .first { File(it, "adb/xuanshi_adb_guard.zip").isFile }
        val payload = MagiskPayload(
            magiskboot = bootExe,
            magiskinit = File(payloadDir, "libmagiskinit.so"),
            magisk = File(payloadDir, "libmagisk.so"),
            initLd = File(payloadDir, "libinit-ld.so"),
            stubApk = File(payloadDir, "stub.apk"),
            adbGuardRc = File(assetRoot, "boot/xuanshi_adb_guard.rc"),
            adbGuardBootScript = File(assetRoot, "boot/xuanshi_adb_boot.sh"),
            adbGuardZip = File(assetRoot, "adb/xuanshi_adb_guard.zip"),
        )
        assumeTrue(payload.magiskinit.isFile && payload.magisk.isFile && payload.initLd.isFile && payload.stubApk.isFile)
        val work = Files.createTempDirectory("xuanshi-boot-it-").toFile()
        try {
            val patcher = BootImagePatcher(payload, File(work, "work"))

            if (System.getenv("XUANSHI_BOOT_TEST_NO_ADB") == "1") {
                // GKI boot image with no init rc in its tiny ramdisk (real Gitee P50 V4/LZ4 sample).
                // Since v1.27 it must use the early build.prop property-only path and keep Magisk.
                val rootOnly = patcher.patch(
                    bootImage, File(work, "root-only.img"), BootPatchMode.MAGISK_ROOT,
                    preinitDevice = preinit,
                )
                assertTrue(rootOnly.changed)
                assertFalse(rootOnly.forcedAdb)
                assertTrue(rootOnly.operations.any { it.contains("magiskinit") || it.contains(".backup/.magisk") })
                assertTrue(rootOnly.patchedSize in 1..bootImage.length())
                val again = patcher.patch(
                    rootOnly.output, File(work, "root-again.img"), BootPatchMode.MAGISK_ROOT,
                    preinitDevice = preinit,
                )
                assertTrue(again.alreadyMagisk)
                assertFalse(again.forcedAdb)
                val force = patcher.patch(rootOnly.output, File(work, "force-adb.img"), BootPatchMode.FORCE_ADB)
                assertTrue(force.changed)
                assertTrue(force.forcedAdb)
                assertTrue(force.alreadyMagisk)
                assertTrue(force.warnings.any { it.contains("属性文件模式") })
                val forceAgain = patcher.patch(force.output, File(work, "force-again.img"), BootPatchMode.FORCE_ADB)
                assertFalse(forceAgain.changed)
                assertTrue(forceAgain.forcedAdb)
                assertArrayEquals(force.output.readBytes(), forceAgain.output.readBytes())
            } else {
                val adbOnly = patcher.patch(bootImage, File(work, "force-adb.img"), BootPatchMode.FORCE_ADB)
                assertTrue(adbOnly.changed)
                assertTrue(adbOnly.forcedAdb)
                assertTrue(adbOnly.patchedSize in 1..bootImage.length())
                // The supplied ZPD1202 boot_a is a recovery-as-boot ramdisk. Normal one-click
                // Root must refuse it before write; ViewModel then falls back to vendor_boot.
                val recoveryBlocked = File(work, "root-recovery-refused.img")
                val blocked = runCatching {
                    patcher.patch(bootImage, recoveryBlocked, BootPatchMode.MAGISK_ROOT)
                }.exceptionOrNull()
                assertTrue(blocked is com.xuanshi.mtk.protocol.RecoveryStyleBootException)
                assertFalse(recoveryBlocked.exists())

                val rootAndAdb = patcher.patch(
                    bootImage, File(work, "root-adb.img"), BootPatchMode.MAGISK_ROOT,
                    alsoForceAdb = true, allowRecoveryStyleRoot = true, preinitDevice = preinit,
                )
                assertTrue(rootAndAdb.changed)
                assertTrue(rootAndAdb.forcedAdb)
                assertTrue(rootAndAdb.operations.any { it.contains("magiskinit") || it.contains(".backup/.magisk") })
                assertTrue(rootAndAdb.operations.any { it.contains("由 APK 补齐运行环境") })
                assertTrue(rootAndAdb.patchedSize in 1..bootImage.length())
                assertTrue(rootAndAdb.warnings.isNotEmpty())
                val requestedOutput = System.getenv("XUANSHI_BOOT_TEST_OUTPUT").orEmpty()
                if (requestedOutput.isNotBlank()) {
                    rootAndAdb.output.copyTo(File(requestedOutput), overwrite = true)
                }

                // Re-running on an already Magisk-patched image must restore the stock ramdisk first.
                val again = patcher.patch(
                    rootAndAdb.output, File(work, "root-again.img"), BootPatchMode.MAGISK_ROOT,
                    alsoForceAdb = true, allowRecoveryStyleRoot = true, preinitDevice = preinit,
                )
                assertTrue(again.alreadyMagisk)
                assertTrue(again.forcedAdb)

                val adbAgain = patcher.patch(rootAndAdb.output, File(work, "adb-again.img"), BootPatchMode.FORCE_ADB)
                assertFalse(adbAgain.changed)
                assertArrayEquals(rootAndAdb.output.readBytes(), adbAgain.output.readBytes())
            }
        } finally {
            work.deleteRecursively()
        }
    }

    private fun syntheticAvb(flags: Int): ByteArray {
        // Header 256 bytes, 384-byte authentication block, 1024-byte auxiliary block.
        val data = ByteArray(256 + 384 + 1024)
        "AVB0".toByteArray().copyInto(data, 0)
        putBe32(data, 4, 1)
        putBe64(data, 12, 384) // authentication block
        putBe64(data, 20, 1024) // auxiliary block
        putBe32(data, 28, 1) // RSA-2048
        putBe64(data, 32, 0) // hash offset
        putBe64(data, 40, 32) // hash size
        putBe64(data, 48, 64) // signature offset
        putBe64(data, 56, 256) // signature size
        putBe64(data, 64, 0) // public key offset
        putBe64(data, 72, 300) // public key size
        putBe64(data, 80, 300) // public key metadata offset
        putBe64(data, 88, 0)
        putBe64(data, 96, 300) // descriptors offset
        putBe64(data, 104, 64) // descriptors size
        putBe32(data, AvbPatcher.FLAGS_OFFSET, flags)
        return data
    }

    private fun knownProfileWindow(lockState: Int, hash: ByteArray): ByteArray {
        val out = ByteArray(512)
        p32le(SeccfgCodec.MAGIC).copyInto(out, 0)
        p32le(SeccfgCodec.V4_VERSION).copyInto(out, 4)
        p32le(SeccfgCodec.MIN_V4_SIZE).copyInto(out, 8)
        p32le(lockState).copyInto(out, 12)
        p32le(0).copyInto(out, 16) // dm_verity_state preserved as 0 by the real 刷机匣 write
        p32le(0).copyInto(out, 20)
        p32le(SeccfgCodec.END_FLAG).copyInto(out, 24)
        hash.copyInto(out, 28)
        return out
    }

    private fun putBe32(data: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) data[offset + i] = (value ushr (24 - i * 8)).toByte()
    }

    private fun putBe64(data: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) data[offset + i] = (value ushr (56 - i * 8)).toByte()
    }
}
