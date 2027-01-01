package com.xuanshi.mtk

import com.xuanshi.mtk.model.PartitionCategory
import com.xuanshi.mtk.model.RebootTarget
import com.xuanshi.mtk.protocol.AdbKey
import com.xuanshi.mtk.protocol.DaLoader
import com.xuanshi.mtk.protocol.FastbootSession
import com.xuanshi.mtk.protocol.MtkBromSession
import com.xuanshi.mtk.protocol.PartitionClassifier
import com.xuanshi.mtk.protocol.PartitionTables
import com.xuanshi.mtk.protocol.SeccfgV4
import com.xuanshi.mtk.protocol.extractEmi
import com.xuanshi.mtk.protocol.alignUp
import com.xuanshi.mtk.protocol.hexToBytes
import com.xuanshi.mtk.protocol.p16le
import com.xuanshi.mtk.protocol.p32le
import com.xuanshi.mtk.protocol.toHex
import com.xuanshi.mtk.protocol.u16le
import com.xuanshi.mtk.protocol.u32le
import com.xuanshi.mtk.protocol.XFlashDaSession
import com.xuanshi.mtk.protocol.XFlashDaPatcher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.io.File
import java.util.Base64

class ProtocolCoreTest {
    @Test
    fun daLoaderParsesHeaderAndSelectsMatchingChip() {
        val file = buildSyntheticLoader()
        val loader = DaLoader.parse(file, "fixture.bin")
        assertEquals(1, loader.entries.size)
        assertEquals(1, loader.chipCount)
        assertFalse(loader.isV6)
        val entry = loader.select(0x6765, 0xCA00, 0)
        assertNotNull(entry)
        assertEquals(0x6765, entry!!.hwCode)
        assertEquals(0, entry.entryRegionIndex)
        assertEquals(0x8A00, entry.hwSubCode)
        assertEquals(0xCA00, entry.hwVersion)
        assertNull(loader.select(0x9999, 0xCA00, 0))
        val da1 = loader.da1(entry)
        assertEquals(0x200000L, da1.startAddress)
        assertEquals(0x100, da1.sigLength)
        assertEquals(0x1000, loader.slice(da1).size)
        val da2 = loader.da2(entry)
        assertEquals(0x800, da2.length)
        assertEquals(0x80, da2.sigLength)
    }

    @Test
    fun mt8788BromCodeResolvesToMt6771DaEntry() {
        // MT8788 / MT6771 BootROM reports 0x0788, while the AllInOne DA table uses 0x6771.
        assertEquals(0x6771, MtkBromSession.daHardwareCode(0x0788))
        assertEquals(0x6765, MtkBromSession.daHardwareCode(0x0766))
        assertEquals(0x6768, MtkBromSession.daHardwareCode(0x0707))
        assertEquals(0x6833, MtkBromSession.daHardwareCode(0x0989))
        assertEquals(0x6893, MtkBromSession.daHardwareCode(0x0950))
        assertEquals(0x8696, MtkBromSession.daHardwareCode(0x0908))
        assertTrue(MtkBromSession.chipName(0x0788).contains("MT8788"))
        val loader = DaLoader.parse(buildSyntheticLoader())
        // The fixture table contains the MT6765 entry; check the same alias path with 0x0766.
        val resolved = MtkBromSession.daHardwareCode(0x0766)
        assertEquals(0x6765, resolved)
        assertNull(loader.select(0x0766, 0xCA00, 0))
        assertNotNull(loader.select(resolved, 0xCA00, 0))
        assertTrue(MtkBromSession.isXmlOnlyHardware(0x1172))
        assertFalse(MtkBromSession.isXmlOnlyHardware(0x0788))
    }

    @Test
    fun bundledV5LoaderHasValidMt6771RegionsAndNormalisesRawZero() {
        val asset = listOf(
            File("src/main/assets/MTK_DA_V5.bin"),
            File("app/src/main/assets/MTK_DA_V5.bin"),
        ).firstOrNull { it.exists() }
        assertNotNull("MTK_DA_V5.bin asset not found from unit-test working directory", asset)
        val loader = DaLoader.parse(asset!!.readBytes(), "MTK_DA_V5.bin")
        assertEquals(50, loader.chipCount)
        val entry = loader.select(MtkBromSession.daHardwareCode(0x0788), 0xCA00, 0)
        assertNotNull(entry)
        assertEquals(0x6771, entry!!.hwCode)
        assertEquals(3, entry.regions.size)
        // Raw index is zero in the real file: region 0 is file-info, DA1 is region 1.
        assertEquals(0, entry.entryRegionIndex)
        val r1 = loader.da1(entry)
        val r2 = loader.da2(entry)
        assertEquals(r1, entry.regions[1])
        assertEquals(r2, entry.regions[2])
        assertEquals(0x200000L, r1.startAddress)
        assertEquals(0x40000000L, r2.startAddress)
        assertEquals(0x100, r1.sigLength)
        assertEquals(0x100, r2.sigLength)
        assertTrue(r1.length > 0x20000)
        assertTrue(r2.length > 0x40000)
        assertEquals(r1.length, loader.slice(r1).size)
        assertEquals(r2.length, loader.slice(r2).size)
        // Every real entry must expose valid, in-file DA1/DA2 windows.
        for (e in loader.entries) {
            val a = loader.da1(e)
            val b = loader.da2(e)
            assertTrue(a.length > 0)
            assertTrue(b.length > 0)
            assertEquals(a.length, loader.slice(a).size)
            assertEquals(b.length, loader.slice(b).size)
        }
    }

    @Test
    fun xflashDaPatcherUpdatesMt6771HashAndAppliesKnownRules() {
        val asset = listOf(
            File("src/main/assets/MTK_DA_V5.bin"),
            File("app/src/main/assets/MTK_DA_V5.bin"),
        ).firstOrNull { it.exists() }
        assertNotNull(asset)
        val loader = DaLoader.parse(asset!!.readBytes(), "MTK_DA_V5.bin")
        val entry = loader.select(0x6771, 0xCA00, 0)!!
        val r1 = loader.da1(entry)
        val r2 = loader.da2(entry)
        val da1 = loader.slice(r1)
        val da2 = loader.slice(r2)
        val messages = ArrayList<String>()
        val result = XFlashDaPatcher.patch(da1, da2, r2.sigLength) { messages += it }
        assertNotNull(result)
        result!!
        // The successful 刷机匣 log sent the complete 0x5021C region for this entry.
        assertEquals(0x5021CL.toInt(), result.da2SendLength)
        assertEquals(da2.size, result.da2SendLength)
        assertEquals(0x2BA5CL.toInt(), result.hashOffset)
        // The stock slot holds SHA1(DA2 without its 256-byte signature).
        val sha1 = java.security.MessageDigest.getInstance("SHA-1")
        assertArrayEquals(sha1.digest(da2.copyOfRange(0, da2.size - r2.sigLength)),
            da1.copyOfRange(result.hashOffset, result.hashOffset + 20))
        // After patching, the slot must cover the full patched DA2 that we actually send.
        assertArrayEquals(sha1.digest(result.da2),
            result.da1.copyOfRange(result.hashOffset, result.hashOffset + 20))
        // Byte-identical to the reference (mtkclient-derived) patched pair + full-length hash rewrite.
        val sha256 = java.security.MessageDigest.getInstance("SHA-256")
        assertEquals("FC0E50B668CDC51779059B72E4F1A7C06A6B5E525C3160472AA30861A251369F",
            sha256.digest(result.da1).joinToString("") { "%02X".format(it) })
        assertEquals("C35CA7A3189FE25090F7BBAA1AC164899B5D91BF2E7CE2BE7F1020F6048E83E5",
            sha256.digest(result.da2).joinToString("") { "%02X".format(it) })
        assertFalse(da1.contentEquals(result.da1))
        assertFalse(da2.contentEquals(result.da2))
        val joined = messages.joinToString("\n")
        assertTrue(joined, joined.contains("Security check patched"))
        assertTrue(joined, joined.contains("anti-rollback"))
        assertTrue(joined, joined.contains("SBC disabled"))
        assertTrue(joined, joined.contains("register read/write"))
        assertTrue(joined, joined.contains("get_vfy_policy") || joined.contains("FFC0F3400008BD".take(12)))
    }

    @Test
    fun seccfgV4SoftHashRoundTrip() {
        val locked = SeccfgV4.createSample(SeccfgV4.LOCKED)
        val before = SeccfgV4.inspect(locked)
        assertTrue(before.partitionFound)
        assertTrue(before.hashVerified)
        assertTrue(before.canUnlock)
        assertEquals(1, before.lockState)
        assertEquals("SW · SHA-256", before.hashMode)
        val unlocked = SeccfgV4.buildUnlocked(locked)
        assertNotNull(unlocked)
        assertEquals(512, unlocked!!.size)
        val after = SeccfgV4.inspect(unlocked)
        assertTrue(after.hashVerified)
        assertTrue(after.alreadyUnlocked)
        assertFalse(after.canUnlock)
        assertEquals(3, after.lockState)
        // A full unlock sets dm_verity_state to 1 (as mtkclient critical unlock does) while
        // preserving sboot_runtime and the rest of the seccfg image.
        assertEquals(1, u32le(unlocked, 16))
        assertArrayEquals(locked.copyOfRange(20, 28), unlocked.copyOfRange(20, 28))
        assertArrayEquals(locked.copyOfRange(60, 512), unlocked.copyOfRange(60, 512))
        assertNull(SeccfgV4.buildUnlocked(unlocked))

        // Non-compact V4 software-hash layout (declared size 128, digest at size-32) is valid too.
        val wide = ByteArray(512)
        locked.copyInto(wide, 0, 0, 28)
        p32le(128).copyInto(wide, 8)
        val wideHash = java.security.MessageDigest.getInstance("SHA-256").digest(wide.copyOfRange(0, 28))
        wideHash.copyInto(wide, 128 - 32)
        val wideReport = SeccfgV4.inspect(wide)
        assertTrue(wideReport.hashVerified)
        assertTrue(wideReport.canUnlock)
        val wideUnlocked = SeccfgV4.buildUnlocked(wide)
        assertNotNull(wideUnlocked)
        assertEquals(512, wideUnlocked!!.size)
        assertTrue(SeccfgV4.inspect(wideUnlocked).alreadyUnlocked)

        // Device-specific SEJ-hardware profile captured from 刷机匣's successful lock/unlock log.
        val hw = ByteArray(512)
        ("4D4D4D4D040000003C00000001000000000000000000000045454545" +
            "8EFF69EF9314B76E260D7AD8264ADE17C97A08D946F3F3A7247DF7A7C565AB01").hexToBytes().copyInto(hw, 0)
        val hwReport = SeccfgV4.inspect(hw)
        assertTrue(hwReport.hashVerified)
        assertTrue(hwReport.canUnlock)
        assertEquals("SEJ-HW · 刷机匣本机配置", hwReport.hashMode)
        val hwUnlocked = SeccfgV4.buildUnlocked(hw)
        assertNotNull(hwUnlocked)
        assertEquals("8F222D47000C2D453739D5CC009B4A3A2896350BF8E05E2D4CBEED841CB126CC",
            hwUnlocked!!.copyOfRange(28, 60).joinToString("") { "%02X".format(it) })
        val hwAfter = SeccfgV4.inspect(hwUnlocked)
        assertTrue(hwAfter.hashVerified)
        assertTrue(hwAfter.alreadyUnlocked)
        // Locking back with the logged locked header/hash is recognized too (no SHA-256).
        assertTrue(SeccfgV4.inspect(hw).canUnlock)
    }

    @Test
    fun seccfgRejectsTamperedV3AndHardwareHash() {
        val tampered = SeccfgV4.createSample().also { it[20] = (it[20].toInt() xor 1).toByte() }
        val report = SeccfgV4.inspect(tampered)
        assertFalse(report.hashVerified)
        assertFalse(report.canUnlock)
        assertNull(SeccfgV4.buildUnlocked(tampered))

        val v3 = ByteArray(512)
        "AND_SECCFG_v3".toByteArray().copyInto(v3)
        val r3 = SeccfgV4.inspect(v3)
        assertEquals("V3", r3.version)
        assertFalse(r3.canUnlock)
        assertFalse(r3.hashVerified)
        assertNull(SeccfgV4.buildUnlocked(v3))

        // A zeroed hash for a valid V4 header simulates a hardware-protected hash branch.
        val hw = SeccfgV4.createSample()
        for (i in 28 until 60) hw[i] = 0
        val hwReport = SeccfgV4.inspect(hw)
        assertTrue(hwReport.partitionFound)
        assertFalse(hwReport.hashVerified)
        assertFalse(hwReport.canUnlock)
    }

    @Test
    fun gptParserReadsNamesSizesAndCategories() {
        val block = 512
        val userSize = 2048L * block
        val disk = ByteArray(userSize.toInt())
        val header = block
        "EFI PART".toByteArray().copyInto(disk, header)
        p32le(0x10000).copyInto(disk, header + 8)
        p32le(92).copyInto(disk, header + 12)
        p32le(2).copyInto(disk, header + 72) // entries LBA
        p32le(4).copyInto(disk, header + 80)
        p32le(128).copyInto(disk, header + 84)
        val entries = 2 * block
        writeGptEntry(disk, entries, "boot_a", 10, 19)
        writeGptEntry(disk, entries + 128, "userdata", 20, 100)
        val table = PartitionTables.read(userSize, block) { off, len ->
            val start = off.toInt().coerceAtLeast(0)
            if (start >= disk.size) ByteArray(0) else disk.copyOfRange(start, minOf(disk.size, start + len))
        }
        assertEquals("GPT", table.scheme)
        assertEquals(2, table.partitions.size)
        val boot = table.partitions[0]
        assertEquals("boot_a", boot.name)
        assertEquals(10L * block, boot.offsetBytes)
        assertEquals(10L * block, boot.sizeBytes)
        assertEquals(PartitionCategory.BOOT, boot.category)
        assertTrue(boot.critical)
        val data = table.partitions[1]
        assertEquals("userdata", data.name)
        assertEquals(PartitionCategory.USER, data.category)
        assertFalse(data.critical)
    }

    @Test
    fun daTransferChecksumIsXorOfLittleEndianWords() {
        val plain = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06)
        val (checksum, payload) = MtkBromSession.prepareDaTransfer(plain, ByteArray(0), plain.size)
        assertArrayEquals(plain, payload)
        assertEquals(0x0201 xor 0x0403 xor 0x0605, checksum)
        val (sigChecksum, signed) = MtkBromSession.prepareDaTransfer(
            plain.copyOfRange(0, 2), byteArrayOf(0x11, 0x22, 0x33), 5,
        )
        assertArrayEquals(byteArrayOf(0x01, 0x02, 0x11, 0x22, 0x33, 0x00), signed)
        assertEquals(0x0201 xor 0x2211 xor 0x0033, sigChecksum)
    }

    @Test
    fun fastbootCommandRiskHeuristics() {
        assertFalse(FastbootSession.looksDangerous("getvar all"))
        assertFalse(FastbootSession.looksDangerous("getvar unlocked"))
        assertFalse(FastbootSession.looksDangerous("devices"))
        assertTrue(FastbootSession.looksDangerous("reboot bootloader"))
        assertTrue(FastbootSession.looksDangerous("erase boot"))
        assertTrue(FastbootSession.looksDangerous("flashing unlock"))
        assertTrue(FastbootSession.looksDangerous("oem unlock"))
        assertTrue(FastbootSession.looksDangerous("flashing:lock"))
    }

    @Test
    fun xflashShutdownLayoutUsesKnownBootModeFields() {
        val system = XFlashDaSession.xflashRebootParams(RebootTarget.SYSTEM)
        assertEquals(28, system.size)
        assertEquals(1, u32le(system, 0).toInt()) // hasFlags
        assertEquals(100, u32le(system, 4).toInt()) // enablewdt=100, observed in GeekFlashTool logs
        assertEquals(0, u32le(system, 8).toInt()) // async_mode=0
        assertEquals(0, u32le(system, 12).toInt()) // bootMode 0 = system on the DA V5 format
        assertEquals(0, u32le(system, 16).toInt()) // dl_bit=0
        assertEquals(0, u32le(system, 20).toInt()) // dont_resetrtc=0
        assertEquals(0, u32le(system, 24).toInt()) // leaveusb=0 so USB re-enumerates
        assertEquals(
            "01000000640000000000000000000000000000000000000000000000",
            system.joinToString("") { "%02X".format(it) },
        )
        val fastboot = XFlashDaSession.xflashRebootParams(RebootTarget.FASTBOOT)
        assertEquals(28, fastboot.size)
        assertEquals(1, u32le(fastboot, 0).toInt())
        assertEquals(100, u32le(fastboot, 4).toInt())
        assertEquals(2, u32le(fastboot, 12).toInt()) // bootMode 2 = fastboot
        val powerOff = XFlashDaSession.xflashRebootParams(RebootTarget.POWER_OFF)
        assertEquals(28, powerOff.size)
        assertEquals(0, u32le(powerOff, 0).toInt())
        assertEquals(0, u32le(powerOff, 4).toInt())
        assertEquals(0, u32le(powerOff, 12).toInt())
        for (i in listOf(8, 16, 20, 24)) assertEquals(0, u32le(system, i).toInt())
        assertTrue(runCatching {
            XFlashDaSession.xflashRebootParams(RebootTarget.FASTBOOTD)
        }.isFailure)
    }

    @Test
    fun bundledMt8788PreloaderYieldsEmi() {
        val candidates = listOf(
            File("src/main/assets/preloaders/ZPD1201_preloader_tb8788p1_64_bsp_k419.bin"),
            File("app/src/main/assets/preloaders/ZPD1201_preloader_tb8788p1_64_bsp_k419.bin"),
        )
        val asset = candidates.firstOrNull { it.exists() }
        assertNotNull("bundled MT8788 preloader asset not found", asset)
        val emi = extractEmi(asset!!.readBytes())
        assertNotNull("bundled MT8788 preloader did not yield EMI data", emi)
        assertTrue((emi?.size ?: 0) > 0)
    }

    @Test
    fun adbKeySignsRawSha1DigestInfoAndExportsAndroidPublicKey() {
        val key = AdbKey.generate()
        assertEquals(2048, key.n.bitLength())
        val token = ByteArray(20) { i -> (i * 7 + 3).toByte() }
        val signature = key.signToken(token)
        assertEquals(256, signature.size)
        val decoded = BigInteger(1, signature).modPow(key.e, key.n)
        val em = AdbKey.fixedUnsigned(decoded, 256)
        val info = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E, 0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14,
        ) + token
        val expected = ByteArray(256)
        expected[0] = 0
        expected[1] = 1
        for (i in 2 until 256 - info.size - 1) expected[i] = 0xFF.toByte()
        expected[256 - info.size - 1] = 0
        info.copyInto(expected, 256 - info.size)
        assertArrayEquals(expected, em)

        val text = key.publicKeyText
        assertTrue(text.endsWith(" xuanshi@android\u0000"))
        val struct = Base64.getDecoder().decode(text.substringBefore(" "))
        assertEquals(524, struct.size)
        assertEquals(64L, u32le(struct, 0))
        assertEquals(65537L, u32le(struct, 520))
        val modulusLE = struct.copyOfRange(8, 264)
        assertArrayEquals(AdbKey.fixedUnsigned(key.n, 256).reversedArray(), modulusLE)
    }

    @Test
    fun partitionClassifierAndHexHelpers() {
        assertEquals(PartitionCategory.SECURITY, PartitionClassifier.categoryOf("seccfg"))
        assertEquals(PartitionCategory.SECURITY, PartitionClassifier.categoryOf("frp"))
        assertEquals(PartitionCategory.RADIO, PartitionClassifier.categoryOf("nvram"))
        assertEquals(PartitionCategory.BOOT, PartitionClassifier.categoryOf("boot_b"))
        assertEquals(PartitionCategory.SYSTEM, PartitionClassifier.categoryOf("super"))
        assertTrue(PartitionClassifier.isRecommended("preloader"))
        assertTrue(PartitionClassifier.isRecommended("protect1"))
        assertFalse(PartitionClassifier.isRecommended("userdata"))
        assertEquals("0AFF", byteArrayOf(0x0A, 0xFF.toByte()).toHex())
        assertEquals(0x2000, alignUp(0x1001, 0x2000))
        assertArrayEquals(byteArrayOf(0x34, 0x12), p16le(0x1234))
        assertEquals(0x1234, u16le(p16le(0x1234), 0))
    }

    private fun writeGptEntry(disk: ByteArray, offset: Int, name: String, firstLba: Long, lastLba: Long) {
        // Non-zero type GUID (first four bytes are enough for the parser's emptiness check).
        p32le(0x0FC63DAF).copyInto(disk, offset)
        for (i in 4 until 16) disk[offset + i] = 0x11
        for (i in 16 until 32) disk[offset + i] = (i * 3).toByte()
        val first = p64(firstLba)
        val last = p64(lastLba)
        first.copyInto(disk, offset + 32)
        last.copyInto(disk, offset + 40)
        val nameBytes = name.toByteArray(StandardCharsets.UTF_16LE)
        nameBytes.copyInto(disk, offset + 56)
    }

    private fun p64(v: Long): ByteArray {
        val out = ByteArray(8)
        for (i in 0 until 8) out[i] = ((v ushr (i * 8)) and 0xFF).toByte()
        return out
    }

    private fun buildSyntheticLoader(): ByteArray {
        val out = ByteArray(0x4000)
        p32le(1).copyInto(out, 0x68)
        val b = 0x6C
        p16le(0xDADA).copyInto(out, b)
        p16le(0x6765).copyInto(out, b + 2)
        p16le(0x8A00).copyInto(out, b + 4)
        p16le(0xCA00).copyInto(out, b + 6)
        p16le(0).copyInto(out, b + 8)
        p16le(0).copyInto(out, b + 10)
        p16le(0x1000).copyInto(out, b + 12)
        p16le(0).copyInto(out, b + 14)
        // Real AllInOne V5 entries store raw index 0; region 0 is metadata and the executed
        // DA1/DA2 are region 1 / 2. The parser must normalise 0 -> 1.
        p16le(0).copyInto(out, b + 16)
        p16le(3).copyInto(out, b + 18)
        // region 0: metadata
        p32le(0x100).copyInto(out, b + 20)
        p32le(0x270).copyInto(out, b + 24)
        p32le(0x50000000).copyInto(out, b + 28)
        p32le(0).copyInto(out, b + 32)
        p32le(0).copyInto(out, b + 36)
        // region 1: DA1
        p32le(0x1000).copyInto(out, b + 40)
        p32le(0x1000).copyInto(out, b + 44)
        p32le(0x200000).copyInto(out, b + 48)
        p32le(0).copyInto(out, b + 52)
        p32le(0x100).copyInto(out, b + 56)
        // region 2: DA2
        p32le(0x2000).copyInto(out, b + 60)
        p32le(0x800).copyInto(out, b + 64)
        p32le(0x40000000).copyInto(out, b + 68)
        p32le(0).copyInto(out, b + 72)
        p32le(0x80).copyInto(out, b + 76)
        return out
    }
}
