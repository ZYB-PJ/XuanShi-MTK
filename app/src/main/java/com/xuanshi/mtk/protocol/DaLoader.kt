package com.xuanshi.mtk.protocol

/**
 * Parser for the combined "AllInOne" Download Agent loader (MTK_DA_V5.bin).
 * A loader file contains one header per SoC and points at DA1 / DA2 blobs.
 *
 * The binary layout follows mtkclient's daconfig.py DA reader.
 */
class DaLoader private constructor(
    val entries: List<Entry>,
    val data: ByteArray,
    val sourceName: String,
    val isV6: Boolean,
) {
    data class Region(
        val buffer: Int,
        val length: Int,
        val startAddress: Long,
        val startOffset: Long,
        val sigLength: Int,
    )

    data class Entry(
        val magic: Int,
        val hwCode: Int,
        val hwSubCode: Int,
        val hwVersion: Int,
        val swVersion: Int,
        val pageSize: Int,
        val entryRegionIndex: Int,
        val regions: List<Region>,
    ) {
        val label: String
            get() = "MT${"%04X".format(hwCode)} · HW ${"0x%04X".format(hwVersion)} · SW ${"0x%04X".format(swVersion)}"
    }

    val chipCount: Int get() = entries.map { it.hwCode }.distinct().size

    fun candidatesFor(hwCode: Int): List<Entry> = entries.filter { it.hwCode == hwCode }

    /**
     * Mirrors mtkclient's selection rule: prefer a loader whose HW/SW versions do not exceed
     * the device values. Some AllInOne tables store a sentinel HW version, so a fallback to
     * the first entry for the same SoC is intentional.
     */
    fun select(hwCode: Int, hwVersion: Int, swVersion: Int): Entry? {
        val same = candidatesFor(hwCode)
        if (same.isEmpty()) return null
        return same.firstOrNull {
            (it.hwVersion == 0 || it.hwVersion <= hwVersion) &&
                (it.swVersion == 0 || it.swVersion <= swVersion)
        } ?: same.firstOrNull { it.hwVersion == hwVersion && it.swVersion == swVersion }
            ?: same.first()
    }

    fun slice(region: Region): ByteArray {
        val start = region.buffer
        val end = start + region.length
        if (start < 0 || end > data.size || end < start) {
            throw ProtocolException("DA 载荷区域越界（0x${start.toString(16)} + 0x${region.length.toString(16)}）")
        }
        return data.copyOfRange(start, end)
    }

    /**
     * AllInOne containers store a raw entry-region-index of 0 even though region 0 is file
     * metadata and the actually executed images are region 1 (DA1) and region 2 (DA2).
     * GeekFlashCore's MtkDaParser.Select and mtkclient both normalise that value to 1.
     */
    fun normalizedRegionIndex(entry: Entry): Int =
        if (entry.entryRegionIndex == 0 && entry.regions.size >= 3) 1 else entry.entryRegionIndex

    fun da1(entry: Entry): Region = entry.regions.getOrNull(normalizedRegionIndex(entry))
        ?: entry.regions.getOrNull(1)
        ?: throw ProtocolException("当前 DA 缺少 DA1 区域")

    fun da2(entry: Entry): Region {
        val da1Index = normalizedRegionIndex(entry)
        return entry.regions.getOrNull(da1Index + 1)
            ?: entry.regions.getOrNull(2)
            ?: throw ProtocolException("当前 DA 缺少 DA2 区域")
    }

    companion object {
        fun parse(data: ByteArray, sourceName: String = "MTK_DA_V5.bin"): DaLoader {
            if (data.size < 0x100) throw ProtocolException("DA 文件过短，无法解析")
            val v6 = data.copyOfRange(0, minOf(0x68, data.size)).toString(Charsets.ISO_8859_1).contains("MTK_DA_v6")
            val count = u32le(data, 0x68).toInt()
            if (count <= 0 || count > 4096) throw ProtocolException("DA 头中的条目数量无效（$count）")
            val oldLdr = data.size > 0x6C + 0xD8 + 1 && u16le(data, 0x6C + 0xD8) == 0xDADA
            val stride = if (oldLdr) 0xD8 else 0xDC
            val list = ArrayList<Entry>(count)
            for (i in 0 until count) {
                val base = 0x6C + i * stride
                if (base + stride > data.size) break
                val magic = u16le(data, base)
                val hwCode = u16le(data, base + 2)
                val hwSub = u16le(data, base + 4)
                val hwVersion = u16le(data, base + 6)
                val swVersion = if (oldLdr) 0 else u16le(data, base + 8)
                val pageSize = u16le(data, base + if (oldLdr) 8 else 12)
                val regionIndex = u16le(data, base + if (oldLdr) 12 else 16)
                val regionCount = u16le(data, base + if (oldLdr) 14 else 18)
                val regBase = base + if (oldLdr) 16 else 20
                val regions = ArrayList<Region>(regionCount.coerceAtMost(8))
                for (r in 0 until regionCount.coerceAtMost(8)) {
                    val rp = regBase + r * 20
                    if (rp + 20 > data.size) break
                    regions += Region(
                        buffer = u32le(data, rp).toInt(),
                        length = u32le(data, rp + 4).toInt(),
                        startAddress = u32le(data, rp + 8),
                        startOffset = u32le(data, rp + 12),
                        sigLength = u32le(data, rp + 16).toInt(),
                    )
                }
                if (hwCode != 0 && regions.isNotEmpty()) {
                    list += Entry(magic, hwCode, hwSub, hwVersion, swVersion, pageSize, regionIndex, regions)
                }
            }
            if (list.isEmpty()) throw ProtocolException("DA 文件中没有可用的芯片条目")
            return DaLoader(list, data, sourceName, v6)
        }
    }
}

/**
 * Extracts the DRAM/EMI initialisation blob from a matching preloader image.
 * Only needed when the connection was made in BootROM mode; Preloader mode has already
 * initialised DRAM and normally reports connection agent "preloader".
 */
fun extractEmi(preloader: ByteArray): ByteArray? {
    var data = preloader
    val magic = byteArrayOf(0x4D, 0x4D, 0x4D, 0x01, 0x38, 0, 0, 0)
    val idx = data.indexOf(magic)
    if (idx >= 0) {
        data = data.copyOfRange(idx, data.size)
        if (data.size < 0x30) return null
        val mlen = u32le(data, 0x20).toInt()
        val siglen = u32le(data, 0x2C).toInt()
        var end = mlen - siglen
        if (end <= 0 || end > data.size) return null
        data = data.copyOfRange(0, end)
        if (data.size < 4) return null
        var dramSize = u32le(data, data.size - 4).toInt()
        if (dramSize == 0) {
            if (data.size <= 0x800) return null
            data = data.copyOfRange(0, data.size - 0x800)
            dramSize = u32le(data, data.size - 4).toInt()
        }
        if (dramSize <= 0 || dramSize + 4 > data.size) return null
        data = data.copyOfRange(data.size - dramSize - 4, data.size - 4)
    }
    val bldr = "MTK_BLOADER_INFO_v".toByteArray(Charsets.ISO_8859_1)
    val bidx = data.indexOf(bldr)
    if (bidx < 0) return null
    val bin = data.indexOf("MTK_BIN".toByteArray(Charsets.ISO_8859_1))
    return when {
        bidx == 0 -> data
        bin >= 0 && bin + 0xC < data.size -> data.copyOfRange(bin + 0xC, data.size)
        else -> null
    }
}

fun ByteArray.indexOf(needle: ByteArray): Int {
    if (needle.isEmpty()) return 0
    outer@ for (i in 0..(size - needle.size)) {
        for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
        return i
    }
    return -1
}
