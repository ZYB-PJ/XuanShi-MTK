package com.xuanshi.mtk.protocol

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Executable files needed for Magisk's official boot-image patch flow (Magisk v31 layout).
 * On Android these live in ApplicationInfo.nativeLibraryDir because files in writable app
 * data are not executable on modern Android releases.
 */
data class MagiskPayload(
    val magiskboot: File,
    val magiskinit: File,
    val magisk: File,
    val initLd: File,
    val stubApk: File,
    /** overlay.d rc file loaded by Magisk init; starts the narrow uid-0 boot guard. */
    val adbGuardRc: File? = null,
    /** Bootstrap that unpacks the embedded ZIP from ${MAGISKTMP} and runs it. */
    val adbGuardBootScript: File? = null,
    /** The same deterministic module ZIP exposed to the standard Magisk installer. */
    val adbGuardZip: File? = null,
    /** Optional shell script for the legacy non-Magisk ADB-keeper compatibility mode. */
    val adbKeepScript: File? = null,
) {
    fun validate(requireRootFiles: Boolean) {
        require(magiskboot.isFile) { "缺少可执行的 MagiskBoot：${magiskboot.absolutePath}" }
        if (requireRootFiles) {
            for ((label, file) in listOf(
                "magiskinit" to magiskinit, "magisk" to magisk,
                "init-ld" to initLd, "stub.apk" to stubApk,
            )) require(file.isFile) { "缺少 Root 载荷 $label：${file.absolutePath}" }
            for ((label, file) in listOf(
                "boot ADB guard rc" to adbGuardRc,
                "boot ADB guard bootstrap" to adbGuardBootScript,
                "boot ADB guard ZIP" to adbGuardZip,
            )) {
                require(file != null) { "缺少 $label 载荷" }
                require(file.isFile) { "缺少 $label：${file.absolutePath}" }
            }
            adbKeepScript?.let { require(it.isFile) { "缺少 adbkeepd.sh：${it.absolutePath}" } }
        }
    }
}

enum class BootPatchMode { MAGISK_ROOT, FORCE_ADB }

/**
 * Offline selection for Magisk's PREINITDEVICE. The official Magisk app asks
 * the running device (`magisk --preinit-device`) because it can inspect mount
 * types. When patching another device from DA/fastboot we cannot know whether
 * /data is FBE/file-encrypted, so use only conventional, dedicated small
 * partitions that Magisk supports as preinit stores. An existing
 * PREINITDEVICE in a Magisk-patched image is always preserved first.
 */
object BootPreinitDevice {
    private val candidates = listOf("cache", "metadata", "persist")

    fun infer(partitionNames: Collection<String>): String {
        val present = partitionNames.toSet()
        return candidates.firstOrNull { it in present }.orEmpty()
    }
}

data class BootPatchResult(
    val output: File,
    val changed: Boolean,
    val alreadyMagisk: Boolean,
    val forcedAdb: Boolean,
    val operations: List<String>,
    val warnings: List<String>,
    val originalSize: Long,
    val patchedSize: Long,
) {
    val outputSha256: String
        get() {
            val digest = MessageDigest.getInstance("SHA-256")
            output.inputStream().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
}

/**
 * Boot image orchestrator, a Kotlin port of Magisk v31's assets/boot_patch.sh.  MagiskBoot does
 * all format-specific parsing/repacking; this class only supplies the documented transformation
 * sequence.  It supports classic boot images and GKI init_boot images that contain a ramdisk.
 *
 * `FORCE_ADB` only edits init/property files inside an existing ramdisk.  `MAGISK_ROOT` also
 * detects/restores an existing Magisk installation, embeds magiskinit/magisk/stub/init-ld,
 * writes .backup/.magisk, repacks, and verifies the repacked ramdisk is detected as Magisk.
 */
class RecoveryStyleBootException(message: String) : Exception(message)

class BootImagePatcher(
    private val payload: MagiskPayload,
    private val workRoot: File,
) {
    private data class ExecResult(val exitCode: Int, val output: String) {
        fun tail(limit: Int = 1200): String = output.trim().takeLast(limit).ifBlank { "(无输出)" }
    }

    private data class RootConfig(
        val sha1: String = "",
        val preinitDevice: String = "",
    )

    fun patch(
        input: File,
        output: File,
        mode: BootPatchMode,
        alsoForceAdb: Boolean = false,
        allowRecoveryStyleRoot: Boolean = false,
        preinitDevice: String = "",
    ): BootPatchResult {
        payload.validate(requireRootFiles = mode == BootPatchMode.MAGISK_ROOT)
        require(input.isFile) { "Boot 输入文件不存在：${input.absolutePath}" }
        require(input.length() > 0) { "Boot 输入文件为空" }
        if (mode == BootPatchMode.FORCE_ADB && alsoForceAdb) {
            throw IllegalArgumentException("FORCE_ADB 模式无需 alsoForceAdb")
        }
        if (!workRoot.exists() && !workRoot.mkdirs()) throw IOException("无法创建修补工作目录：${workRoot.absolutePath}")
        val job = Files.createTempDirectory(workRoot.toPath(), "xsboot-").toFile()
        val operations = ArrayList<String>()
        val warnings = ArrayList<String>()
        try {
            val original = File(job, "boot.img")
            input.copyTo(original, overwrite = true)
            val unpack = run(job, "unpack", "boot.img")
            if (unpack.exitCode != 0 && unpack.exitCode != 3) {
                throw ProtocolException("MagiskBoot 无法解包该镜像（退出码 ${unpack.exitCode}）：${unpack.tail()}")
            }
            val imageKind = if (unpack.exitCode == 3 || unpack.output.contains("VENDOR_BOOT_HDR")) "vendor_boot" else "boot/init_boot"
            val ramdisk = locateRamdisk(job)
            if (!ramdisk.isFile || ramdisk.length() == 0L) {
                throw ProtocolException("该镜像解包后没有可修改的 ramdisk.cpio（$imageKind）。可能选错分区或无 ramdisk，请选择正常开机实际加载的 boot/init_boot/vendor_boot 分区。")
            }
            operations += "解包 ${input.name}（$imageKind）"
            var alreadyMagisk = false
            var forcedAdb = false
            var changed = false
            var operationMode = mode
            var doForceAdb = alsoForceAdb
            var adbKeepInjected = false
            var bootGuardInjected = false
            val initialEntries = CpioArchive.parse(ramdisk.readBytes())
            val hasBootGuard = initialEntries.any {
                it.normalizedName == "overlay.d/xuanshi_adb_guard.rc" ||
                    it.normalizedName == "overlay.d/sbin/xuanshi_adb_guard.zip"
            }
            var forcePlan: BootInitPatcher.Plan? = null

            if (mode == BootPatchMode.FORCE_ADB) {
                forcePlan = BootInitPatcher.plan(
                    initialEntries,
                    includeAdbKeep = payload.adbKeepScript?.isFile == true && !hasBootGuard,
                )
                if (forcePlan.initEntry == null) {
                    val status = run(job, "cpio", "ramdisk.cpio", "test")
                    if (status.exitCode == 1) alreadyMagisk = true
                    if (!forcePlan.changed && BootInitPatcher.verify(initialEntries)) {
                        operations += "检测到正常启动 ramdisk 已包含强制 ADB/5555 属性（纯属性模式），不重复改写"
                    } else if (!forcePlan.changed && status.exitCode == 1) {
                        // No visible init.rc and no writable property file in the Magisk overlay;
                        // restore through the Magisk flow and re-apply root + ADB. This is the
                        // fallback for unusual ramdisks, not the normal property-only path.
                        operations += "输入是已 Root 的 Magisk ramdisk（原始 init.rc 在 Magisk 备份中）；改为还原后重新注入 Root + ADB"
                        operationMode = BootPatchMode.MAGISK_ROOT
                        doForceAdb = true
                    } else if (!forcePlan.changed) {
                        throw ProtocolException("ramdisk 中既没有 init.rc，也没有可写属性文件，已拒绝生成一个无法确认有效的镜像")
                    }
                }
            }

            if (operationMode == BootPatchMode.FORCE_ADB) {
                val plan = forcePlan ?: BootInitPatcher.plan(initialEntries)
                warnings += plan.warnings
                if (plan.initEntry == null && !plan.changed && !BootInitPatcher.verify(initialEntries)) {
                    throw ProtocolException("ramdisk 中既没有 init.rc，也没有可写属性文件，无法强制 ADB/5555")
                }
                if (plan.changed) {
                    applyModifications(job, ramdisk, plan.modifications)
                    operations += "写入 USB ADB / 5555 强制配置（${plan.modifications.joinToString { it.entry.normalizedName }}）"
                    changed = true
                } else {
                    operations += "检测到 USB ADB / 5555 配置已存在"
                }
                val keepScript = payload.adbKeepScript
                if (plan.initEntry != null && keepScript != null && keepScript.isFile && !hasBootGuard) {
                    val cpioPath = ramdisk.relativeTo(job).path.replace('\\', '/')
                    val result = run(
                        job, "cpio", cpioPath,
                        "mkdir 0755 system", "mkdir 0755 system/bin",
                        "add 0755 system/bin/adbkeepd.sh ${keepScript.absolutePath}",
                    )
                    if (result.exitCode != 0) {
                        throw ProtocolException("MagiskBoot 注入 adbkeepd.sh 失败：${result.tail()}")
                    }
                    adbKeepInjected = true
                    changed = true
                    operations += "加入 stock-init 兼容 adbkeepd.sh（u:r:shell:s0，无 Magisk 也可启动）"
                }
                forcedAdb = true
                if (!changed) {
                    output.parentFile?.mkdirs()
                    input.copyTo(output, overwrite = true)
                    return BootPatchResult(
                        output, changed = false, alreadyMagisk = alreadyMagisk, forcedAdb = true,
                        operations = operations, warnings = warnings,
                        originalSize = input.length(), patchedSize = output.length(),
                    )
                }
            } else {
                val entries = initialEntries
                if (!allowRecoveryStyleRoot && BootInitPatcher.isRecoveryStyle(entries)) {
                    throw RecoveryStyleBootException(
                        "检测到 recovery-as-boot 风格 ramdisk（服务 recovery / recovery adbd banner）；它不是已确认的正常启动 Root 目标。已拒绝写入，避免只把 Root 写进 recovery 却误报成功。",
                    )
                }
                val hadAdbMarker = BootInitPatcher.hasInitMarker(entries)
                val ramdiskArg = ramdisk.relativeTo(job).path.replace('\\', '/')
                val test = run(job, "cpio", ramdiskArg, "test")
                var rootConfig = RootConfig()
                when (test.exitCode) {
                    0 -> {
                        ramdisk.copyTo(File(job, "ramdisk.cpio.orig"), overwrite = true)
                        val sha = run(job, "sha1", "boot.img")
                        rootConfig = RootConfig(sha1 = sha.output.trim().lineSequence().firstOrNull().orEmpty())
                    }
                    1 -> {
                        alreadyMagisk = true
                        val backup = entries.firstOrNull {
                            it.normalizedName == ".backup/.magisk" && it.isRegularFile
                        }
                        rootConfig = parseRootConfig(backup?.data?.toString(StandardCharsets.UTF_8).orEmpty())
                        val restore = run(job, "cpio", ramdiskArg, "restore")
                        if (restore.exitCode != 0) {
                            throw ProtocolException("检测到旧 Magisk 修补，但还原原始 ramdisk 失败：${restore.tail()}")
                        }
                        ramdisk.copyTo(File(job, "ramdisk.cpio.orig"), overwrite = true)
                        operations += "检测到已有 Magisk，先还原原始 ramdisk 再重新修补"
                    }
                    else -> throw ProtocolException(
                        "ramdisk 被不支持的第三方工具修改过，MagiskBoot test=${test.exitCode}。请先恢复官方原版 Boot/init_boot：${test.tail()}",
                    )
                }

                compressXz(job, payload.magisk, "magisk.xz")
                compressXz(job, payload.stubApk, "stub.xz")
                compressXz(job, payload.initLd, "init-ld.xz")
                operations += "压缩 magisk / stub / init-ld"

                val config = ArrayList<String>()
                config += "KEEPVERITY=false"
                config += "KEEPFORCEENCRYPT=false"
                config += "RECOVERYMODE=false"
                config += "VENDORBOOT=${imageKind == "vendor_boot"}"
                val preinit = rootConfig.preinitDevice.ifBlank { preinitDevice.trim() }
                if (preinit.isNotBlank()) config += "PREINITDEVICE=$preinit"
                if (rootConfig.sha1.isNotBlank()) config += "SHA1=${rootConfig.sha1}"
                File(job, "config").writeText(config.joinToString("\n") + "\n", StandardCharsets.UTF_8)

                val cpioArgs = mutableListOf(
                    "add 0750 init ${payload.magiskinit.absolutePath}",
                    "mkdir 0750 overlay.d",
                    "mkdir 0750 overlay.d/sbin",
                    "add 0644 overlay.d/sbin/magisk.xz magisk.xz",
                    "add 0644 overlay.d/sbin/stub.xz stub.xz",
                    "add 0644 overlay.d/sbin/init-ld.xz init-ld.xz",
                    "patch",
                    "backup ramdisk.cpio.orig",
                    "mkdir 000 .backup",
                    "add 000 .backup/.magisk config",
                )
                val cpio = run(
                    job, "cpio", ramdiskArg, *cpioArgs.toTypedArray(),
                    env = mapOf("KEEPVERITY" to "false", "KEEPFORCEENCRYPT" to "false"),
                )
                if (cpio.exitCode != 0) {
                    throw ProtocolException("MagiskBoot 修补 ramdisk 失败（退出码 ${cpio.exitCode}）：${cpio.tail()}")
                }
                operations += "替换 init 为 magiskinit 并注入 overlay.d 载荷"
                operations += "写入 .backup/.magisk 策略配置"

                injectBootAdbGuard(job, ramdiskArg, payload)
                bootGuardInjected = true
                operations += "内置开机 ADB 守护（下载官方 Magisk APK 并由 APK 补齐运行环境）+ overlay.d 根服务"

                for (name in listOf("dtb", "kernel_dtb", "extra")) {
                    if (!File(job, name).isFile) continue
                    val t = run(job, "dtb", name, "test")
                    if (t.exitCode != 0) {
                        // The bundled Magisk v31 supports dtb; an older host magiskboot used for
                        // offline compatibility tests may not know the action at all.
                        if (t.output.contains("Usage:")) continue
                        throw ProtocolException("$name 被旧版不支持的 Magisk 修补过，请换回未修改的 Boot：${t.tail()}")
                    }
                    // Upstream ignores the patch command's "changed" return value and continues.
                    run(job, "dtb", name, "patch")
                }

                if (doForceAdb || hadAdbMarker) {
                    val plan = BootInitPatcher.plan(CpioArchive.parse(ramdisk.readBytes()))
                    warnings += plan.warnings
                    if (plan.initEntry == null && !plan.changed) {
                        throw ProtocolException(
                            "该 Boot 的 ramdisk 既没有 init.rc，也没有可写的 build.prop/prop.default；无法在该分区强制 ADB/5555。请关闭“同时强制 ADB”后单独 Root，并针对正常开机实际加载的 vendor_boot/init_boot 使用强制 ADB 功能。未写入设备。",
                        )
                    }
                    if (plan.changed) {
                        applyModifications(job, ramdisk, plan.modifications)
                        operations += "附加 USB ADB / 5555 强制配置"
                    }
                    forcedAdb = true
                }
                changed = true
            }

            val outTmp = File(job, "new-boot.img")
            val repack = run(job, "repack", "boot.img", outTmp.absolutePath, env = mapOf("PATCHVBMETAFLAG" to "false"))
            if (repack.exitCode != 0 || !outTmp.isFile || outTmp.length() == 0L) {
                throw ProtocolException("MagiskBoot 重新打包失败（退出码 ${repack.exitCode}）：${repack.tail()}")
            }
            operations += "重新打包为 ${outTmp.length()} 字节"

            verifyRepacked(job, outTmp, operationMode, forcedAdb, alreadyMagisk, bootGuardInjected, adbKeepInjected)
            output.parentFile?.mkdirs()
            outTmp.copyTo(output, overwrite = true)
            return BootPatchResult(
                output = output,
                changed = changed,
                alreadyMagisk = alreadyMagisk,
                forcedAdb = forcedAdb,
                operations = operations,
                warnings = warnings.distinct(),
                originalSize = input.length(),
                patchedSize = output.length(),
            )
        } finally {
            job.deleteRecursively()
        }
    }

    private fun parseRootConfig(text: String): RootConfig {
        val map = text.lineSequence().mapNotNull { line ->
            val i = line.indexOf('=')
            if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
        }.toMap()
        return RootConfig(sha1 = map["SHA1"].orEmpty(), preinitDevice = map["PREINITDEVICE"].orEmpty())
    }

    private fun applyModifications(job: File, ramdisk: File, modifications: List<BootInitPatcher.Modification>) {
        val replacementDir = File(job, "modified").apply { mkdirs() }
        val commands = ArrayList<String>()
        for ((index, mod) in modifications.withIndex()) {
            val temp = File(replacementDir, "entry-$index")
            temp.writeBytes(mod.data)
            commands += "add ${mod.entry.permissionOctal} ${mod.entry.normalizedName} ${temp.absolutePath}"
        }
        val cpioPath = ramdisk.relativeTo(job).path.replace('\\', '/')
        val result = run(job, "cpio", cpioPath, *commands.toTypedArray())
        if (result.exitCode != 0) {
            throw ProtocolException("MagiskBoot 更新 ramdisk 条目失败：${result.tail()}")
        }
    }

    /**
     * Magisk init loads every root-level overlay.d rc file and moves `overlay.d/sbin`
     * contents into ${MAGISKTMP}; this is Magisk's standard root-service mechanism.
     * The guard therefore lives in overlay.d/sbin and is started by its own rc,
     * not by guessing a /system/bin path in init.rc.
     */
    private fun injectBootAdbGuard(job: File, ramdiskArg: String, payload: MagiskPayload) {
        val rc = payload.adbGuardRc ?: throw ProtocolException("缺少 boot ADB guard rc")
        val boot = payload.adbGuardBootScript ?: throw ProtocolException("缺少 boot ADB guard bootstrap")
        val zip = payload.adbGuardZip ?: throw ProtocolException("缺少 boot ADB guard ZIP")
        val result = run(
            job, "cpio", ramdiskArg,
            "add 0644 overlay.d/xuanshi_adb_guard.rc ${rc.absolutePath}",
            "add 0755 overlay.d/sbin/xuanshi_adb_boot.sh ${boot.absolutePath}",
            "add 0644 overlay.d/sbin/xuanshi_adb_guard.zip ${zip.absolutePath}",
        )
        if (result.exitCode != 0) {
            throw ProtocolException("MagiskBoot 注入 boot ADB guard 失败：${result.tail()}")
        }
    }

    private fun compressXz(job: File, source: File, outputName: String) {
        val result = run(job, "compress=xz", source.absolutePath, outputName)
        if (result.exitCode != 0 || !File(job, outputName).isFile) {
            throw ProtocolException("无法用 MagiskBoot 压缩 ${source.name}：${result.tail()}")
        }
    }

    private fun verifyRepacked(
        job: File, image: File, mode: BootPatchMode, forcedAdb: Boolean, alreadyMagisk: Boolean,
        bootGuardInjected: Boolean = false, adbKeepInjected: Boolean = false,
    ) {
        val dir = File(job, "verify").apply { mkdirs() }
        image.copyTo(File(dir, "boot.img"), overwrite = true)
        val unpack = run(dir, "unpack", "boot.img")
        if (unpack.exitCode != 0 && unpack.exitCode != 3) {
            throw ProtocolException("修补后镜像无法再次解包，已放弃写入：${unpack.tail()}")
        }
        val ramdisk = locateRamdisk(dir)
        if (!ramdisk.isFile) throw ProtocolException("修补后镜像缺少 ramdisk，已放弃写入")
        val entries = CpioArchive.parse(ramdisk.readBytes())
        if (mode == BootPatchMode.MAGISK_ROOT) {
            val ramdiskArg = ramdisk.relativeTo(dir).path.replace('\\', '/')
            val test = run(dir, "cpio", ramdiskArg, "test")
            if (test.exitCode != 1) {
                throw ProtocolException("修补后镜像未被识别为 Magisk（test=${test.exitCode}），已放弃写入：${test.tail()}")
            }
            if (!entries.any { it.normalizedName == "overlay.d/sbin/magisk.xz" } ||
                !entries.any { it.normalizedName == ".backup/.magisk" }
            ) {
                throw ProtocolException("修补后镜像缺少 Magisk 载荷或备份配置，已放弃写入")
            }
        }
        if (forcedAdb && !BootInitPatcher.verify(entries)) {
            throw ProtocolException("修补后镜像校验不到 USB ADB / 5555 配置，已放弃写入")
        }
        if (adbKeepInjected && !entries.any { it.normalizedName == "system/bin/adbkeepd.sh" }) {
            throw ProtocolException("修补后镜像缺少 adbkeepd.sh，已放弃写入")
        }
        if (bootGuardInjected) {
            val rc = entries.firstOrNull { it.normalizedName == "overlay.d/xuanshi_adb_guard.rc" }
                ?: throw ProtocolException("修补后镜像缺少 overlay.d/xuanshi_adb_guard.rc，已放弃写入")
            val boot = entries.firstOrNull { it.normalizedName == "overlay.d/sbin/xuanshi_adb_boot.sh" }
                ?: throw ProtocolException("修补后镜像缺少 overlay.d/sbin/xuanshi_adb_boot.sh，已放弃写入")
            val zip = entries.firstOrNull { it.normalizedName == "overlay.d/sbin/xuanshi_adb_guard.zip" }
                ?: throw ProtocolException("修补后镜像缺少 overlay.d/sbin/xuanshi_adb_guard.zip，已放弃写入")
            val rcText = String(rc.data, StandardCharsets.UTF_8)
            if (!rcText.contains("service xuanshi_adb_guard_boot ") ||
                !rcText.contains("\${MAGISKTMP}/xuanshi_adb_boot.sh") ||
                !rcText.contains("user root") ||
                !rcText.contains("seclabel u:r:magisk:s0") ||
                !rcText.contains("on property:sys.boot_completed=1") ||
                !rcText.contains("start xuanshi_adb_guard_boot")
            ) {
                throw ProtocolException("boot ADB guard rc 未通过根服务/启动触发校验，已放弃写入")
            }
            val bootText = String(boot.data, StandardCharsets.UTF_8)
            if (!bootText.contains("unzip") || !bootText.contains("boot_payload.sh") ||
                !bootText.contains("XUANSHI_MAGISKTMP")
            ) {
                throw ProtocolException("boot ADB guard bootstrap 不是有效的 ZIP 引导脚本，已放弃写入")
            }
            if (zip.data.size < 4 || zip.data[0] != 'P'.code.toByte() || zip.data[1] != 'K'.code.toByte() ||
                zip.data[2] != 3.toByte() || zip.data[3] != 4.toByte()
            ) {
                throw ProtocolException("boot ADB guard 内置模块不是有效 ZIP，已放弃写入")
            }
        }
    }

    private fun run(
        directory: File,
        vararg args: String,
        env: Map<String, String> = emptyMap(),
    ): ExecResult {
        val command = ArrayList<String>(args.size + 1)
        command += payload.magiskboot.absolutePath
        command += args
        val builder = ProcessBuilder(command).directory(directory).redirectErrorStream(true)
        builder.environment().putAll(env)
        val process = try {
            builder.start()
        } catch (e: IOException) {
            throw ProtocolException("无法执行 MagiskBoot（${payload.magiskboot.absolutePath}）：${e.message ?: e.javaClass.simpleName}")
        }
        val buffer = ByteArrayOutputStream()
        val reader = Thread {
            runCatching { process.inputStream.use { it.copyTo(buffer) } }
        }.apply { isDaemon = true; start() }
        try {
            if (!process.waitFor(240, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw ProtocolException("MagiskBoot 执行超时：magiskboot ${args.firstOrNull().orEmpty()}")
            }
            reader.join(1500)
            return ExecResult(process.exitValue(), buffer.toString(StandardCharsets.UTF_8.name()))
        } catch (e: InterruptedException) {
            process.destroyForcibly()
            Thread.currentThread().interrupt()
            throw ProtocolException("MagiskBoot 执行被中断")
        }
    }

    /**
     * MagiskBoot writes vendor_boot v3 ramdisk as `ramdisk.cpio`; newer v4 layouts can use
     * `vendor_ramdisk/init_boot.cpio` or `vendor_ramdisk/ramdisk.cpio`. Prefer a fragment that
     * actually contains init/property files; uncompressed cpio fragments are inspectable.
     */
    private fun locateRamdisk(job: File): File {
        val candidates = listOf(
            File(job, "ramdisk.cpio"),
            File(job, "vendor_ramdisk/init_boot.cpio"),
            File(job, "vendor_ramdisk/ramdisk.cpio"),
        ).filter { it.isFile && it.length() > 0 }
        if (candidates.isNotEmpty()) return candidates.first()
        val dir = File(job, "vendor_ramdisk")
        if (dir.isDirectory) {
            val fragments = dir.walkTopDown().filter { it.isFile && it.name.endsWith(".cpio", true) }.toList()
            for (f in fragments) {
                val entries = runCatching { CpioArchive.parse(f.readBytes()) }.getOrNull() ?: continue
                if (BootInitPatcher.plan(entries).changed) return f
            }
            if (fragments.isNotEmpty()) return fragments.first()
        }
        return File(job, "ramdisk.cpio")
    }
}
