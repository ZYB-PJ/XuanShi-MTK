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
) {
    fun validate(requireRootFiles: Boolean) {
        require(magiskboot.isFile) { "缺少可执行的 MagiskBoot：${magiskboot.absolutePath}" }
        if (requireRootFiles) {
            for ((label, file) in listOf(
                "magiskinit" to magiskinit, "magisk" to magisk,
                "init-ld" to initLd, "stub.apk" to stubApk,
            )) require(file.isFile) { "缺少 Root 载荷 $label：${file.absolutePath}" }
        }
    }
}

enum class BootPatchMode { MAGISK_ROOT, FORCE_ADB }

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
            if (unpack.exitCode != 0) {
                throw ProtocolException("MagiskBoot 无法解包该镜像（退出码 ${unpack.exitCode}）：${unpack.tail()}")
            }
            val ramdisk = File(job, "ramdisk.cpio")
            if (!ramdisk.isFile || ramdisk.length() == 0L) {
                throw ProtocolException("该镜像解包后没有 ramdisk.cpio。GKI 设备请选择 init_boot 分区；vendor_boot/无 ramdisk 镜像不在本修补器的范围。")
            }
            operations += "解包 boot.img"
            var alreadyMagisk = false
            var forcedAdb = false
            var changed = false
            var operationMode = mode
            var doForceAdb = alsoForceAdb
            val initialEntries = CpioArchive.parse(ramdisk.readBytes())
            var forcePlan: BootInitPatcher.Plan? = null

            if (mode == BootPatchMode.FORCE_ADB) {
                forcePlan = BootInitPatcher.plan(initialEntries)
                if (forcePlan.initEntry == null) {
                    // A Magisk-patched ramdisk replaces init and moves the original init scripts
                    // into its compressed/restorable backup, so no init.rc is visible at top level.
                    // Restore that stock ramdisk via the normal Magisk flow and re-apply both the
                    // root payload and the ADB configuration; never abort merely because the input
                    // was already rooted (for example the supplied Zyb boot_b images are).
                    val status = run(job, "cpio", "ramdisk.cpio", "test")
                    if (status.exitCode == 1) {
                        operations += "输入是已 Root 的 Magisk ramdisk（原始 init.rc 在 Magisk 备份中）；改为还原后重新注入 Root + ADB"
                        operationMode = BootPatchMode.MAGISK_ROOT
                        doForceAdb = true
                    } else {
                        throw ProtocolException("ramdisk 中找不到可注入的 init.rc，已拒绝生成一个无法确认有效的镜像")
                    }
                }
            }

            if (operationMode == BootPatchMode.FORCE_ADB) {
                val plan = forcePlan ?: BootInitPatcher.plan(initialEntries)
                warnings += plan.warnings
                if (plan.initEntry == null) {
                    throw ProtocolException("ramdisk 中找不到可注入的 init.rc，已拒绝生成一个无法确认有效的镜像")
                }
                if (plan.changed) {
                    applyModifications(job, ramdisk, plan.modifications)
                    operations += "写入 USB ADB / 5555 强制配置（${plan.modifications.joinToString { it.entry.normalizedName }}）"
                    changed = true
                } else {
                    operations += "检测到 USB ADB / 5555 配置已存在"
                }
                forcedAdb = true
                if (!changed) {
                    output.parentFile?.mkdirs()
                    input.copyTo(output, overwrite = true)
                    return BootPatchResult(
                        output, changed = false, alreadyMagisk = false, forcedAdb = true,
                        operations = operations, warnings = warnings,
                        originalSize = input.length(), patchedSize = output.length(),
                    )
                }
            } else {
                val entries = initialEntries
                val hadAdbMarker = BootInitPatcher.hasInitMarker(entries)
                val test = run(job, "cpio", "ramdisk.cpio", "test")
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
                        val restore = run(job, "cpio", "ramdisk.cpio", "restore")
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
                config += "VENDORBOOT=false"
                if (rootConfig.preinitDevice.isNotBlank()) config += "PREINITDEVICE=${rootConfig.preinitDevice}"
                if (rootConfig.sha1.isNotBlank()) config += "SHA1=${rootConfig.sha1}"
                File(job, "config").writeText(config.joinToString("\n") + "\n", StandardCharsets.UTF_8)

                val cpio = run(
                    job, "cpio", "ramdisk.cpio",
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
                    env = mapOf("KEEPVERITY" to "false", "KEEPFORCEENCRYPT" to "false"),
                )
                if (cpio.exitCode != 0) {
                    throw ProtocolException("MagiskBoot 修补 ramdisk 失败（退出码 ${cpio.exitCode}）：${cpio.tail()}")
                }
                operations += "替换 init 为 magiskinit 并注入 overlay.d 载荷"
                operations += "写入 .backup/.magisk 策略配置"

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
                    if (plan.initEntry == null) {
                        throw ProtocolException(
                            "该 Boot 的 ramdisk 不含 init.rc：这是 GKI 常见布局，init 脚本在 vendor_boot/system，而不仅仅是 Boot。Root 修补本身可用，但无法只在 Boot ramdisk 内强制 ADB/5555；请关闭“同时强制 ADB”后单独 Root，或使用对应 vendor_boot 适配。未写入设备。",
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

            verifyRepacked(job, outTmp, operationMode, forcedAdb, alreadyMagisk)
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
        val result = run(job, "cpio", "ramdisk.cpio", *commands.toTypedArray())
        if (result.exitCode != 0) {
            throw ProtocolException("MagiskBoot 更新 ramdisk 条目失败：${result.tail()}")
        }
    }

    private fun compressXz(job: File, source: File, outputName: String) {
        val result = run(job, "compress=xz", source.absolutePath, outputName)
        if (result.exitCode != 0 || !File(job, outputName).isFile) {
            throw ProtocolException("无法用 MagiskBoot 压缩 ${source.name}：${result.tail()}")
        }
    }

    private fun verifyRepacked(job: File, image: File, mode: BootPatchMode, forcedAdb: Boolean, alreadyMagisk: Boolean) {
        val dir = File(job, "verify").apply { mkdirs() }
        image.copyTo(File(dir, "boot.img"), overwrite = true)
        val unpack = run(dir, "unpack", "boot.img")
        if (unpack.exitCode != 0) {
            throw ProtocolException("修补后镜像无法再次解包，已放弃写入：${unpack.tail()}")
        }
        val ramdisk = File(dir, "ramdisk.cpio")
        if (!ramdisk.isFile) throw ProtocolException("修补后镜像缺少 ramdisk，已放弃写入")
        val entries = CpioArchive.parse(ramdisk.readBytes())
        if (mode == BootPatchMode.MAGISK_ROOT) {
            val test = run(dir, "cpio", "ramdisk.cpio", "test")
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
}
