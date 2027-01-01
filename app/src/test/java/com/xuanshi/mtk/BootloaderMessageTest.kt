package com.xuanshi.mtk

import com.xuanshi.mtk.model.RebootTarget
import com.xuanshi.mtk.protocol.BootloaderMessage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootloaderMessageTest {
    @Test
    fun mapsTargetsToAndroidBootloaderMessageCommands() {
        assertEquals(null, BootloaderMessage.commandFor(RebootTarget.SYSTEM))
        assertEquals(null, BootloaderMessage.commandFor(RebootTarget.POWER_OFF))
        // LK has no bootonce-bootloader parser; Fastboot bootloader is reached
        // through Fastbootd + reboot-bootloader.
        assertEquals("boot-fastboot", BootloaderMessage.commandFor(RebootTarget.FASTBOOT))
        assertEquals("boot-fastboot", BootloaderMessage.commandFor(RebootTarget.FASTBOOTD))
        assertEquals("boot-recovery", BootloaderMessage.commandFor(RebootTarget.RECOVERY))
    }

    @Test
    fun patchWritesCommandAndClearsStatusWithoutTouchingRecoveryStage() {
        val original = ByteArray(512) { 0x5A }
        val patched = BootloaderMessage.patch(original, "boot-fastboot")
        assertArrayEquals("boot-fastboot".toByteArray(Charsets.US_ASCII), patched.copyOfRange(0, 13))
        for (i in 13 until 64) assertEquals(0, patched[i].toInt())
        for (i in 64 until 512) assertEquals(0x5A, patched[i].toInt())
        // Source buffer stays untouched.
        for (b in original) assertEquals(0x5A, b.toInt())
    }

    @Test
    fun clearRemovesStaleCommandAndRejectsOverlongCommand() {
        val stale = ByteArray(512)
        "boot-recovery".toByteArray(Charsets.US_ASCII).copyInto(stale, 0)
        stale[40] = 1
        val cleared = BootloaderMessage.patch(stale, null)
        for (i in 0 until 64) assertEquals(0, cleared[i].toInt())
        for (i in 64 until 512) assertEquals(0, cleared[i].toInt())
        assertFalse(cleared.contentEquals(stale))
        assertTrue(BootloaderMessage.patch(cleared, null).contentEquals(cleared))
        assertTrue(runCatching {
            BootloaderMessage.patch(cleared, "x".repeat(32))
        }.isFailure)
    }
}
