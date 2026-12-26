package com.xuanshi.mtk.protocol

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Safe inspector/extractor for image-based OTA or generic flash ZIPs.
 *
 * Supported directly: ZIPs containing raw `.img`/`.bin` partition images, optionally paired
 * with a MediaTek scatter file mapping an arbitrary source filename to `partition_name`.
 * ZIPs are recognized by magic, never by `.zip` suffix. A/B `payload.bin`, payload-diff and
 * recovery-script/block-OTA packages are detected and refused rather than treated as a full raw
 * package. No code from a ZIP is executed.
 */
object OtaPackage {
    enum class Kind {
        FULL_IMAGE,
        INCREMENTAL_UNSUPPORTED,
        PAYLOAD_AB_UNSUPPORTED,
        RECOVERY_SCRIPT_UNSUPPORTED,
        UNKNOWN,
    }

    data class ImageEntry(val entryName: String, val fileName: String, val size: Long)

    data class Inspection(
        val kind: Kind,
        val entryCount: Int,
        val images: List<ImageEntry>,
        val scatterMap: Map<String, String>,
        val scatterEntry: String?,
        val reason: String,
        val notes: List<String>,
    ) {
        val hasUserdataImage: Boolean get() = images.any { it.fileName.substringBeforeLast('.').equals("userdata", true) }
        val canFlashDirectly: Boolean get() = kind == Kind.FULL_IMAGE
    }

    enum class PlanStatus { READY, SKIP }

    data class PlanRow(
        val entryName: String,
        val partitionName: String?,
        val size: Long,
        val status: PlanStatus,
        val reason: String,
    )

    data class StagedImage(val partitionName: String, val file: File, val zipEntry: String, val size: Long)

    data class ExtractResult(
        val destDir: File,
        val staged: List<StagedImage>,
        val skipped: List<PlanRow>,
        val inspection: Inspection,
    )

    fun looksLikeZip(file: File): Boolean {
        if (!file.isFile || file.length() < 4) return false
        val head = ByteArray(4)
        file.inputStream().use { if (it.read(head) != 4) return false }
        return (head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) &&
            ((head[2] == 3.toByte() && head[3] == 4.toByte()) ||
                (head[2] == 5.toByte() && head[3] == 6.toByte()) ||
                (head[2] == 7.toByte() && head[3] == 8.toByte()))
    }

    fun inspect(file: File): Inspection {
        if (!file.isFile || file.length() == 0L) throw ProtocolException("OTA/ZIP 文件不存在或为空")
        if (!looksLikeZip(file)) {
            throw ProtocolException("不是 ZIP：文件头不是 PK\\x03\\x04 / PK\\x05\\x06；扩展名不能作为判断依据")
        }
        val zip = try {
            ZipFile(file)
        } catch (e: IOException) {
            throw ProtocolException("ZIP 中央目录损坏，无法打开：${e.message ?: e.javaClass.simpleName}")
        }
        zip.use { z ->
            val all = z.entries().asSequence().toList()
            if (all.size > 200_000) throw ProtocolException("ZIP 条目过多（${all.size}），已拒绝当作 OTA 解包")
            val files = all.filter { !it.isDirectory }
            val names = files.map { it.name.replace('\\', '/').trimStart('.', '/') }
            val lowerNames = names.map { it.lowercase() }
            val notes = ArrayList<String>()
            val images = files.mapNotNull { e ->
                val n = e.name.replace('\\', '/').trimStart('.', '/')
                val base = n.substringAfterLast('/')
                val metadataBinary = base.equals("payload.bin", true) ||
                    n.startsWith("META-INF/com/google/android/", true)
                if (base.endsWith(".img", true) || base.endsWith(".bin", true)) {
                    if (!metadataBinary) ImageEntry(n, base, e.size.coerceAtLeast(0L)) else null
                } else null
            }

            var scatterMap = emptyMap<String, String>()
            var scatterEntry: String? = null
            val candidates = files.filter {
                val n = it.name.replace('\\', '/')
                !n.endsWith("/") && n.lowercase().endsWith(".txt") && it.size in 1..2_097_152
            }.sortedByDescending { it.name.lowercase().contains("scatter") }
            for (entry in candidates) {
                val text = z.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val parsed = parseScatter(text)
                if (parsed.isNotEmpty() && text.contains("partition", true)) {
                    scatterMap = parsed
                    scatterEntry = entry.name
                    notes += "发现 scatter：${entry.name}（${parsed.size} 个文件→分区映射）"
                    break
                }
            }

            val updater = files.firstOrNull {
                val n = it.name.lowercase()
                n.endsWith("meta-inf/com/google/android/updater-script") || n.endsWith("meta-inf/com/google/android/update-binary")
            }
            val updaterText = updater?.let { e ->
                z.getInputStream(e).bufferedReader(Charsets.UTF_8).use { reader ->
                    val b = CharArray(131_072)
                    val n = reader.read(b)
                    if (n <= 0) "" else String(b, 0, n)
                }
            }.orEmpty()
            val patchFiles = lowerNames.any {
                it.endsWith(".patch") || it.endsWith(".p") || it.endsWith(".bsdiff") ||
                    it.endsWith(".img.p") || it.contains("payload_diff")
            }
            val patchScript = updaterText.contains("apply_patch_check") || updaterText.contains("apply_patch(") ||
                updaterText.contains("bsdiff")
            val payload = lowerNames.any { it == "payload.bin" || it.endsWith("/payload.bin") }
            val blockOta = lowerNames.any {
                it.endsWith(".new.dat") || it.endsWith(".new.dat.br") || it.endsWith(".new.dat.gz") ||
                    it.endsWith(".transfer.list") || it.endsWith(".new.dat.xz")
            }
            val kind: Kind
            val reason: String
            when {
                patchFiles || patchScript -> {
                    kind = Kind.INCREMENTAL_UNSUPPORTED
                    reason = "检测到差分包/补丁标志（.patch/.p 或 updater-script apply_patch），不能当作完整 raw 镜像直接刷入"
                }
                images.isNotEmpty() -> {
                    kind = Kind.FULL_IMAGE
                    reason = "检测到 ${images.size} 个 raw .img/.bin 镜像，可按 scatter 或分区名匹配后完整写入；不执行 ZIP 内脚本"
                }
                payload -> {
                    kind = Kind.PAYLOAD_AB_UNSUPPORTED
                    reason = "检测到 A/B payload.bin OTA；当前不会执行 update_engine/payload 差分，也不会把整包盲刷。请提取 raw 分区镜像或使用完整 image-based 包"
                }
                updater != null || blockOta -> {
                    kind = Kind.RECOVERY_SCRIPT_UNSUPPORTED
                    reason = "这是依赖 recovery updater/block-OTA（.new.dat / transfer.list）的包；没有可直接写入的 raw 分区镜像，当前不执行包内脚本"
                }
                else -> {
                    kind = Kind.UNKNOWN
                    reason = "ZIP 中没有检测到可刷写的 raw .img/.bin 镜像或 scatter 映射"
                }
            }
            if (payload && kind == Kind.FULL_IMAGE) notes += "ZIP 同时含 payload.bin 与 raw 镜像：仅使用 raw 镜像，忽略 payload.bin"
            if (blockOta && kind == Kind.FULL_IMAGE) notes += "ZIP 同时含 block-OTA 数据文件：仅使用 raw 镜像，不执行脚本"
            if (updater != null && kind == Kind.FULL_IMAGE) notes += "ZIP 含 updater-script：不会执行；仅按分区名刷 raw 镜像"
            if (images.any { it.fileName.substringBeforeLast('.').equals("userdata", true) }) {
                notes += "ZIP 含 userdata 镜像；默认跳过，只有明确勾选清空用户数据才会写入"
            }
            if (scatterEntry == null) notes += "未发现 scatter；使用镜像文件名与设备分区名匹配"
            return Inspection(kind, files.size, images, scatterMap, scatterEntry, reason, notes)
        }
    }

    /** Pure mapping planner. It never extracts and reports why an image is skipped. */
    fun plan(inspection: Inspection, partitionSizes: Map<String, Long>, includeUserdata: Boolean): List<PlanRow> {
        val rows = ArrayList<PlanRow>()
        val used = HashSet<String>()
        val byLower = partitionSizes.keys.associateBy { it.lowercase() }
        for (img in inspection.images) {
            val baseLower = img.fileName.lowercase()
            val stem = img.fileName.substringBeforeLast('.').lowercase()
            val target = inspection.scatterMap[baseLower]
                ?: inspection.scatterMap[img.entryName.lowercase()]
                ?: byLower[stem]
            if (target == null) {
                rows += PlanRow(img.entryName, null, img.size, PlanStatus.SKIP, "设备分区表中没有匹配的分区名（未提供 scatter 或文件名不匹配）")
                continue
            }
            val canonical = partitionSizes.keys.firstOrNull { it.equals(target, true) } ?: target
            if (canonical.equals("userdata", true) && !includeUserdata) {
                rows += PlanRow(img.entryName, canonical, img.size, PlanStatus.SKIP, "已选择保留 userdata，不清空用户数据")
                continue
            }
            if (canonical.lowercase() in used) {
                rows += PlanRow(img.entryName, canonical, img.size, PlanStatus.SKIP, "同一分区已有先匹配的镜像，跳过重复项")
                continue
            }
            val limit = partitionSizes[canonical] ?: partitionSizes.entries.firstOrNull { it.key.equals(canonical, true) }?.value ?: 0L
            if (img.size <= 0) {
                rows += PlanRow(img.entryName, canonical, img.size, PlanStatus.SKIP, "镜像大小未知/为空")
                continue
            }
            if (img.size > limit) {
                rows += PlanRow(img.entryName, canonical, img.size, PlanStatus.SKIP, "镜像 ${formatBytes(img.size)} 大于目标分区 ${formatBytes(limit)}")
                continue
            }
            used += canonical.lowercase()
            rows += PlanRow(img.entryName, canonical, img.size, PlanStatus.READY, "按${if (inspection.scatterMap.containsKey(baseLower) || inspection.scatterMap.containsKey(img.entryName.lowercase())) " scatter" else "分区名"}匹配")
        }
        return rows
    }

    /**
     * Extracts only READY raw images, flattening names into destDir and never trusting ZIP
     * paths as output paths. Existing destination files are removed first.
     */
    fun extract(
        file: File,
        inspection: Inspection,
        partitionSizes: Map<String, Long>,
        includeUserdata: Boolean,
        destDir: File,
    ): ExtractResult {
        if (!inspection.canFlashDirectly) throw ProtocolException(inspection.reason)
        if (!destDir.exists() && !destDir.mkdirs()) throw IOException("无法创建 OTA 解包目录：${destDir.absolutePath}")
        val rows = plan(inspection, partitionSizes, includeUserdata)
        val ready = rows.filter { it.status == PlanStatus.READY }
        if (ready.isEmpty()) throw ProtocolException("ZIP 中的镜像没有任何一项匹配当前设备分区（或全部被跳过）")
        val staged = ArrayList<StagedImage>()
        ZipFile(file).use { z ->
            for ((index, row) in ready.withIndex()) {
                val entry = z.getEntry(row.entryName) ?: continue
                val safePart = row.partitionName.orEmpty().replace(Regex("[^A-Za-z0-9_.-]"), "_").take(64)
                val out = File(destDir, "%03d-%s.img".format(index, safePart))
                out.delete()
                z.getInputStream(entry).use { input ->
                    FileOutputStream(out).use { output -> input.copyTo(output, 256 * 1024) }
                }
                if (out.length() != entry.size) {
                    out.delete()
                    throw IOException("解包后大小不一致：${entry.name}（期望 ${entry.size}，实际 ${out.length()}）")
                }
                staged += StagedImage(row.partitionName!!, out, row.entryName, out.length())
            }
        }
        if (staged.size != ready.size) throw IOException("ZIP 条目在规划后发生变化，解包数量不一致")
        return ExtractResult(destDir, staged, rows.filter { it.status == PlanStatus.SKIP }, inspection)
    }

    /** Parses MTK scatter `partition_name` / `file_name` pairs. Only names are used, never offsets. */
    fun parseScatter(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var partition: String? = null
        for (raw in text.lineSequence()) {
            val m = Regex("^\\s*-?\\s*(partition_name|file_name)\\s*:\\s*(.+?)\\s*$", RegexOption.IGNORE_CASE).find(raw) ?: continue
            val key = m.groupValues[1].lowercase()
            val value = m.groupValues[2].trim().trim('"', '\'')
            if (key == "partition_name") partition = value
            else if (partition != null && value.isNotBlank() && !value.equals("NONE", true)) {
                out[value.replace('\\', '/').substringAfterLast('/').lowercase()] = partition
                out[value.replace('\\', '/').lowercase()] = partition
            }
        }
        return out
    }

    private fun formatBytes(v: Long): String = when {
        v >= 1L shl 30 -> "%.2f GiB".format(v / (1024.0 * 1024 * 1024))
        v >= 1L shl 20 -> "%.1f MiB".format(v / (1024.0 * 1024))
        else -> "$v B"
    }
}
