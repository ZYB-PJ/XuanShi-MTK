package com.xuanshi.mtk

import com.xuanshi.mtk.protocol.XmlDaFrames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XmlDaFramesTest {
    @Test
    fun flowHeaderRoundTripsAndRejectsBadMagicTruncationAndOversize() {
        val h = XmlDaFrames.flow(0x1234)
        val bytes = XmlDaFrames.toBytes(h)
        assertEquals(12, bytes.size)
        assertEquals(h, XmlDaFrames.parse(bytes))
        assertEquals(0x1234, h.length)
        assertFalse(h.isMessage)
        assertTrue(XmlDaFrames.Header(XmlDaFrames.CMD_MAGIC, XmlDaFrames.DATA_TYPE_MESSAGE, 2).isMessage)
        val bad = bytes.copyOf().also { it[0] = 0 }
        assertNull(XmlDaFrames.parse(bad))
        assertNull(XmlDaFrames.parse(ByteArray(4)))
        val huge = bytes.copyOf().also { it[8] = 0; it[9] = 0; it[10] = 0x10; it[11] = 0x04 } // 0x04100000 > 64MiB
        assertNull(XmlDaFrames.parse(huge))
        assertEquals(h, XmlDaFrames.parse(byteArrayOf(9, 9) + bytes, 2))
    }

    @Test
    fun nestedTagAndHexAndOkAckMatchPortedProtocolRules() {
        val xml = "<da><command>CMD:UPLOAD-FILE</command><arg><packet_length>0x10000</packet_length><info>hello</info></arg></da>"
        assertEquals("CMD:UPLOAD-FILE", XmlDaFrames.extractTag(xml, "command"))
        assertEquals("hello", XmlDaFrames.extractTag(xml, "arg/info"))
        assertEquals(0x10000L, XmlDaFrames.tagHex(xml, "arg/packet_length"))
        assertNull(XmlDaFrames.extractTag(xml, "arg/missing"))
        assertNull(XmlDaFrames.tagHex(xml, "arg/info"))
        assertEquals(0L, XmlDaFrames.parseOkHexAck("OK@0x0\u0000"))
        assertEquals(0x10000L, XmlDaFrames.parseOkHexAck("OK@0x10000"))
        assertNull(XmlDaFrames.parseOkHexAck("ERR!nope"))
        assertNull(XmlDaFrames.parseOkHexAck("OK@0xzz"))
        assertNull(XmlDaFrames.parseOkHexAck("OK@0x"))
    }
}
