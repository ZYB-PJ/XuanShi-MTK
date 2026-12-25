package com.xuanshi.mtk.protocol

import com.xuanshi.mtk.model.PartitionCategory
import com.xuanshi.mtk.model.PartitionInfo
import java.nio.charset.StandardCharsets

data class ParsedTable(
    val scheme: String,
    val partitions: List<PartitionInfo>,
)

object PartitionTables {
    /**
     * Reads the primary GPT, and falls back to MediaTek's legacy PMT table near the end
     * of userdata. [reader] reads absolute byte ranges from the active LUN.
     */
    fun read(
        userSize: Long,
        blockSize: Int,
        reader: (offset: Long, length: Int) -> ByteArray,
    ): ParsedTable {
        val head = reader(0, blockSize * 2)
        val headerOffset = when {
            head.size >= blockSize + 0x5C && head.ascii(blockSize, 8) == "EFI PART" -> blockSize
            head.size >= 0x5C && head.ascii(0, 8) == "EFI PART" -> 0
            else -> -1
        }
        if (headerOffset >= 0) {
            runCatching { parseGpt(head, headerOffset, blockSize, reader) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
                return ParsedTable("GPT", it)
            }
        }
        // MediaTek PMT v3 ("PTv3") / mirror ("MPT3"): header (8 bytes) + up to 128 × 96-byte
        // resident entries. It is normally placed at the final 8 KB of userdata.
        val probes = listOf(
            userSize - 2L * blockSize,
            userSize - 0x2000L,
            userSize - 0x10000L,
            userSize - 0x100000L,
        ).filter { it >= 0 }.distinct()
        for (off in probes) {
            val data = runCatching { reader(off, 0x10000) }.getOrNull() ?: continue
            parsePmt(data)?.takeIf { it.isNotEmpty() }?.let { return ParsedTable("PMT", it) }
        }
        return ParsedTable("未知", emptyList())
    }

    private fun parseGpt(
        head: ByteArray,
        headerOffset: Int,
        blockSize: Int,
        reader: (Long, Int) -> ByteArray,
    ): List<PartitionInfo> {
        if (head.size < headerOffset + 0x5C) return emptyList()
        val revision = u32le(head, headerOffset + 8)
        if (revision != 0x10000L) return emptyList()
        val headerSize = u32le(head, headerOffset + 12).toInt()
        if (headerSize !in 0x5C..blockSize) return emptyList()
        val entriesLba = u64le(head, headerOffset + 72)
        val entryCount = u32le(head, headerOffset + 80).toInt()
        val entrySize = u32le(head, headerOffset + 84).toInt()
        if (entryCount !in 1..8192 || entrySize !in 128..4096) return emptyList()
        val entriesOffset = entriesLba * blockSize
        val entriesBytes = entryCount.toLong() * entrySize
        if (entriesOffset < 0 || entriesBytes <= 0 || entriesBytes > 32L * 1024 * 1024) return emptyList()
        val raw = reader(entriesOffset, entriesBytes.toInt())
        val out = ArrayList<PartitionInfo>()
        for (i in 0 until entryCount) {
            val o = i * entrySize
            if (o + 128 > raw.size) break
            var typeEmpty = true
            for (j in 0 until 16) if (raw[o + j].toInt() != 0) {
                typeEmpty = false
                break
            }
            if (typeEmpty) continue
            val firstLba = u64le(raw, o + 32)
            val lastLba = u64le(raw, o + 40)
            if (lastLba < firstLba) continue
            val nameBytes = raw.copyOfRange(o + 56, o + 128)
            val name = decodeUtf16Le(nameBytes).trim().ifBlank { "partition_$i" }
            val typeId = "0x%08X".format(u32le(raw, o))
            val offset = firstLba * blockSize
            val size = (lastLba - firstLba + 1) * blockSize
            out += PartitionInfo(
                name = name,
                offsetBytes = offset,
                sizeBytes = size,
                flags = u64le(raw, o + 48),
                typeGuid = typeId,
                category = PartitionClassifier.categoryOf(name),
                critical = PartitionClassifier.isRecommended(name),
                index = out.size,
            )
        }
        return out
    }

    private fun parsePmt(data: ByteArray): List<PartitionInfo>? {
        if (data.size < 8 + 96) return null
        val magic = data.ascii(0, 4)
        if (magic != "PTv3" && magic != "MPT3") return null
        val out = ArrayList<PartitionInfo>()
        val max = minOf(128, (data.size - 8) / 96)
        for (i in 0 until max) {
            val o = 8 + i * 96
            val nameRaw = data.copyOfRange(o, o + 64)
            var allZero = true
            for (b in nameRaw) if (b.toInt() != 0) {
                allZero = false
                break
            }
            if (allZero) break
            val name = String(nameRaw, StandardCharsets.UTF_8).substringBefore('\u0000').trim()
            if (name.isEmpty()) continue
            val size = u64le(data, o + 64)
            val offset = u64le(data, o + 80)
            val flags = u64le(data, o + 88)
            if (size <= 0 || offset < 0) continue
            out += PartitionInfo(
                name = name,
                offsetBytes = offset,
                sizeBytes = size,
                flags = flags,
                typeGuid = "PMT",
                category = PartitionClassifier.categoryOf(name),
                critical = PartitionClassifier.isRecommended(name),
                index = out.size,
            )
        }
        return out
    }

    private fun decodeUtf16Le(bytes: ByteArray): String {
        val sb = StringBuilder()
        var i = 0
        while (i + 1 < bytes.size) {
            val c = (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
            if (c == 0) break
            sb.append(c.toChar())
            i += 2
        }
        return sb.toString()
    }
}

private fun ByteArray.ascii(offset: Int, length: Int): String {
    if (offset < 0 || offset + length > size) return ""
    return String(this, offset, length, StandardCharsets.US_ASCII)
}

object PartitionClassifier {
    private val bootPrefixes = listOf(
        "preloader", "boot", "init_boot", "vendor_boot", "recovery", "dtbo", "vbmeta",
        "misc", "expdb", "logo", "para", "lk", "uefi", "tee", "scp", "sspm", "mcupm", "spmfw",
    )
    private val systemPrefixes = listOf(
        "super", "system", "vendor", "product", "odm", "my_", "cust", "vendor_dlkm", "odm_dlkm",
        "system_dlkm", "mi_ext", "carrier", "oem", "recovery",
    )
    private val radioPrefixes = listOf(
        "nvram", "nvdata", "nvcfg", "md1img", "md1dsp", "md_udc", "modem", "ccci", "radio",
        "mddb", "lte", "nr", "gsm", "protect1", "protect2", "proinfo",
    )
    private val securityPrefixes = listOf(
        "seccfg", "frp", "persist", "protect", "tee", "keymaster", "gatekeeper", "trustkernel",
        "seccfg", "attestation", "otp", "sec", "avb", "devinfo",
    )
    private val dataNames = setOf(
        "userdata", "metadata", "cache", "data", "internal", "sdcard", "storage",
    )
    private val recommended = setOf(
        "preloader", "preloader_backup", "proinfo", "nvram", "nvdata", "nvcfg", "persist",
        "protect1", "protect2", "seccfg", "frp", "boot_a", "boot_b", "boot", "recovery",
        "vbmeta_a", "vbmeta_b", "vbmeta", "init_boot_a", "init_boot_b", "vendor_boot_a", "vendor_boot_b",
        "md1img", "tee1", "tee2", "misc",
    )

    private fun baseName(name: String): String {
        val n = name.lowercase()
        val suffixes = listOf("_a", "_b", "-a", "-b", "_slot1", "_slot2")
        for (s in suffixes) if (n.endsWith(s)) return n.dropLast(s.length)
        return n
    }

    fun categoryOf(name: String): PartitionCategory {
        val n = baseName(name)
        return when {
            n in dataNames || n.startsWith("userdata") || n.startsWith("cache") -> PartitionCategory.USER
            securityPrefixes.any { n.startsWith(it) } -> PartitionCategory.SECURITY
            radioPrefixes.any { n.startsWith(it) } -> PartitionCategory.RADIO
            systemPrefixes.any { n.startsWith(it) } -> PartitionCategory.SYSTEM
            bootPrefixes.any { n.startsWith(it) } -> PartitionCategory.BOOT
            else -> PartitionCategory.OTHER
        }
    }

    fun isRecommended(name: String): Boolean {
        val n = name.lowercase()
        return n in recommended || baseName(name) in recommended || n.startsWith("preloader") ||
            n.startsWith("protect") || n.startsWith("nvram") || n.startsWith("nvdata")
    }
}
