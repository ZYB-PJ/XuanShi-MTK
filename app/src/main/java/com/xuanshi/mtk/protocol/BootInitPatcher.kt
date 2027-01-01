package com.xuanshi.mtk.protocol

import java.nio.charset.StandardCharsets

/**
 * Pure planning logic for forcing USB debugging and TCP ADB port 5555 through a boot ramdisk.
 *
 * It edits existing init rc / property files in-place (no new SELinux-labelled files are
 * introduced).  This covers classic ramdisk, system-as-root ramdisks that hold
 * `system/etc/init/hw/init.rc`, GKI `init_boot`, and GKI vendor_boot ramdisks.  Normal-boot
 * ramdisks often contain only `init` + `system/etc/ramdisk/build.prop` (no init.rc); those
 * use a properties-only plan instead of falsely patching the recovery ramdisk in boot.img.
 */
object BootInitPatcher {
    const val START_MARKER = "# >>> XUANSHI_ADB_PATCH_START v5 >>>"
    const val END_MARKER = "# <<< XUANSHI_ADB_PATCH_END v5 <<<"
    private const val V4_START_MARKER = "# >>> XUANSHI_ADB_PATCH_START v4 >>>"
    private const val V4_END_MARKER = "# <<< XUANSHI_ADB_PATCH_END v4 <<<"
    private const val V3_START_MARKER = "# >>> XUANSHI_ADB_PATCH_START v3 >>>"
    private const val V3_END_MARKER = "# <<< XUANSHI_ADB_PATCH_END v3 <<<"
    private const val V2_START_MARKER = "# >>> XUANSHI_ADB_PATCH_START v2 >>>"
    private const val V2_END_MARKER = "# <<< XUANSHI_ADB_PATCH_END v2 <<<"
    private const val OLD_START_MARKER = "# >>> XUANSHI_ADB_PATCH_START v1 >>>"
    private const val OLD_END_MARKER = "# <<< XUANSHI_ADB_PATCH_END v1 <<<"
    const val ADB_PORT = "5555"

    data class Modification(
        val entry: CpioArchive.Entry,
        val data: ByteArray,
        val kind: String,
    )

    data class Plan(
        val initEntry: CpioArchive.Entry?,
        val modifications: List<Modification>,
        val warnings: List<String>,
    ) {
        val changed: Boolean get() = modifications.isNotEmpty()
    }

    private val forcedProperties = linkedMapOf(
        "ro.adb.secure" to "0",
        "persist.sys.usb.config" to "adb",
        "persist.adb.tcp.port" to ADB_PORT,
        "service.adb.tcp.port" to ADB_PORT,
    )

    private val propertiesAlwaysEnsured = setOf(
        "persist.sys.usb.config", "persist.adb.tcp.port", "service.adb.tcp.port",
    )
    private val legacyRiskyRestore = linkedMapOf("ro.debuggable" to "0", "ro.secure" to "1")

    private fun excluded(name: String): Boolean {
        val n = name.removePrefix("./").trimStart('/')
        return n.startsWith(".backup/") || n.startsWith("overlay.d/") ||
            n.contains("/.backup/") || n.contains("/overlay.d/")
    }

    private fun mainInitCandidate(entries: List<CpioArchive.Entry>): CpioArchive.Entry? {
        val files = entries.filter { it.isRegularFile && !excluded(it.name) }
        val initRcs = files.filter { it.normalizedName.substringAfterLast('/') == "init.rc" }
        val preferred = initRcs.minByOrNull { entry ->
            when (entry.normalizedName) {
                "init.rc" -> 0
                "system/etc/init/hw/init.rc" -> 1
                else -> 10 + entry.normalizedName.count { it == '/' }
            }
        }
        if (preferred != null) return preferred
        // A few vendor ramdisks name their first-stage file init.<hardware>.rc.  Only consider
        // root-level scripts or the canonical hw directory and exclude recovery/USB fragments.
        val blocked = listOf("recovery", "sideload", "fastboot", "usb", "charger")
        return files.filter { entry ->
            val n = entry.normalizedName
            val base = n.substringAfterLast('/')
            val locationOk = !n.contains('/') || n.startsWith("system/etc/init/hw/") ||
                n.startsWith("vendor/etc/init/hw/")
            locationOk && base.startsWith("init.") && base.endsWith(".rc") &&
                blocked.none { base.contains(it, ignoreCase = true) }
        }.minByOrNull { it.normalizedName.count { c -> c == '/' } }
    }

    /**
     * MTK recovery-as-boot images keep a recovery init in boot.img while normal boot uses a
     * different ramdisk (vendor_boot). Rooting that recovery ramdisk is not a normal-boot root.
     * Only strong recovery-only markers are used; normal production init.rc does not define
     * service recovery or use the recovery adbd banner.
     */
    fun isRecoveryStyle(entries: List<CpioArchive.Entry>): Boolean {
        val init = mainInitCandidate(entries) ?: return false
        val text = String(init.data, StandardCharsets.UTF_8)
        return text.contains("service recovery ") || text.contains("--device_banner=recovery") ||
            text.contains("import /init.recovery.") || text.contains("on fs && property:sys.usb.configfs=1")
    }

    private fun isPropTarget(entry: CpioArchive.Entry): Boolean {
        if (!entry.isRegularFile || excluded(entry.name)) return false
        val base = entry.normalizedName.substringAfterLast('/')
        return base == "prop.default" || base == "default.prop" ||
            entry.normalizedName.endsWith("/build.prop") || entry.normalizedName == "build.prop"
    }

    fun plan(entries: List<CpioArchive.Entry>, includeRootHelper: Boolean = false, includeAdbKeep: Boolean = false): Plan {
        val modifications = ArrayList<Modification>()
        val warnings = ArrayList<String>()
        val init = mainInitCandidate(entries)
        val upgradingLegacy = init != null && String(init.data, StandardCharsets.UTF_8).let {
            it.contains(OLD_START_MARKER) || it.contains(V2_START_MARKER) || it.contains(V3_START_MARKER) || it.contains(V4_START_MARKER)
        }
        if (init == null) {
            warnings += "ramdisk 没有可直接注入的 init.rc；改用属性文件模式（persist/ro 属性）。该模式不添加 adbd 启动动作，效果依赖正常 init 读取系统 USB 配置；对正常开机使用的 vendor_boot/init_boot 尤其重要"
        } else {
            val oldText = String(init.data, StandardCharsets.UTF_8)
            val newText = appendInit(oldText, includeRootHelper, includeAdbKeep)
            if (newText != oldText) {
                modifications += Modification(init, newText.toByteArray(StandardCharsets.UTF_8), "init-rc")
            }
        }

        var propCount = 0
        for (entry in entries.filter(::isPropTarget)) {
            propCount++
            val base = entry.normalizedName.substringAfterLast('/')
            val oldText = String(entry.data, StandardCharsets.UTF_8)
            // With no init.rc in this ramdisk (the normal GKI/vendor_boot layout), the
            // build.prop is the only early hook. Add the ro/persist keys there too.
            val ensureDefaults = base == "prop.default" || base == "default.prop" || init == null
            val newText = patchProperties(
                oldText, ensureDefaults,
                restoreLegacyBooleans = upgradingLegacy || oldText.contains("ro.debuggable=1") || oldText.contains("ro.secure=0"),
            )
            val finalText = if (includeAdbKeep) applyAdbKeepProperties(newText) else newText
            if (finalText != oldText) {
                modifications += Modification(entry, finalText.toByteArray(StandardCharsets.UTF_8), "prop:$base")
            }
        }
        if (propCount == 0) {
            if (init == null) warnings += "没有 init.rc，也没有可写属性文件：无法在 Boot 阶段强制 ADB"
            else warnings += "ramdisk 中没有 prop.default/default.prop/build.prop；ro.debuggable / ro.adb.secure 只能依赖 init 的 setprop，部分 ROM 可能拒绝"
        }
        if (init != null && !String(init.data, StandardCharsets.UTF_8).contains(START_MARKER)) {
            warnings += "已把 adbd 启动/重新配置动作追加到 ${init.normalizedName}（v2）；若厂商脚本在启动后重设 USB 模式，仍需在系统中确认"
        }
        if (init != null && entries.any { !it.isRegularFile || excluded(it.name) } &&
            init.normalizedName.contains("recovery", true)
        ) warnings += "命中的是 recovery 风格 init.rc"
        return Plan(init, modifications, warnings)
    }

    fun hasInitMarker(entries: List<CpioArchive.Entry>): Boolean =
        entries.any { entry ->
            entry.isRegularFile && entry.normalizedName.endsWith(".rc") &&
                !excluded(entry.name) &&
                String(entry.data, StandardCharsets.UTF_8).contains(START_MARKER)
        }

    /** Replaces only known property keys, preserving comments and unrelated lines. */
    fun patchProperties(text: String, ensureDefaults: Boolean, restoreLegacyBooleans: Boolean = false): String {
        val hadFinalNewline = text.endsWith("\n")
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n').toMutableList()
        if (hadFinalNewline && lines.isNotEmpty() && lines.last().isEmpty()) lines.removeAt(lines.lastIndex)
        val found = HashSet<String>()
        for (i in lines.indices) {
            val raw = lines[i]
            val trimmed = raw.trimStart()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val eq = raw.indexOf('=')
            if (eq <= 0) continue
            val key = raw.substring(0, eq).trim()
            val value = forcedProperties[key] ?: if (restoreLegacyBooleans) legacyRiskyRestore[key] else null
            if (value == null) continue
            lines[i] = "$key=$value"
            found += key
        }
        for ((key, value) in forcedProperties) {
            val ensure = key in propertiesAlwaysEnsured ||
                (ensureDefaults && (key.startsWith("ro.") || key == "service.adb.tcp.port")) ||
                found.contains(key)
            if (ensure && key !in found) lines += "$key=$value"
        }
        return lines.joinToString("\n") + if (hadFinalNewline || lines.isNotEmpty()) "\n" else ""
    }

    /** Appends a single, idempotent init block.  No `import` or new ramdisk file is required. */
    private fun applyAdbKeepProperties(text: String): String {
        val lines = text.split('\n').toMutableList()
        val wanted = linkedMapOf(
            "ro.adb.secure" to "0", "ro.debuggable" to "1", "persist.sys.usb.config" to "adb,mtp",
            "persist.adb.notify" to "0", "persist.adb.tcp.port" to ADB_PORT, "service.adb.tcp.port" to ADB_PORT,
        )
        val found = HashSet<String>()
        for (i in lines.indices) {
            val raw = lines[i]; val eq = raw.indexOf('='); if (eq <= 0 || raw.trimStart().startsWith("#")) continue
            val k = raw.substring(0, eq).trim(); val v = wanted[k] ?: continue
            lines[i] = "$k=$v"; found += k
        }
        for ((k, v) in wanted) if (k !in found) lines += "$k=$v"
        return lines.joinToString("\n").trimEnd('\n') + "\n"
    }

    fun appendInit(text: String, includeRootHelper: Boolean = false, includeAdbKeep: Boolean = false): String {
        if (text.contains(START_MARKER)) return text
        // Upgrade an older v1 injection rather than stacking two conflicting blocks.
        var base = text
        for ((sMark, eMark) in listOf(OLD_START_MARKER to OLD_END_MARKER, V2_START_MARKER to V2_END_MARKER, V3_START_MARKER to V3_END_MARKER, V4_START_MARKER to V4_END_MARKER)) {
            val s = base.indexOf(sMark)
            val e = base.indexOf(eMark)
            if (s >= 0 && e > s) base = (base.substring(0, s) + base.substring(e + eMark.length)).trimEnd() + "\n"
        }
        val nl = if (base.endsWith("\n") || base.isEmpty()) "" else "\n"
        val helper = if (includeRootHelper) listOf(
            "",
            "# Boot-resident C Root Helper (no Magisk App/module required at runtime).",
            "service xuanshi_root_helper /system/bin/xuanshi_root_helper",
            "    user root",
            "    group root system",
            "    seclabel u:r:magisk:s0",
            "    disabled",
            "    oneshot",
            "",
            "on property:sys.boot_completed=1",
            "    start xuanshi_root_helper",
        ) else emptyList()
        val adbKeep = if (includeAdbKeep) listOf(
            "",
            "# ADBKEEP (compatible with boot_PyNuyoah.img method)",
            "service adbkeep /system/bin/sh /system/bin/adbkeepd.sh",
            "    oneshot",
            "    disabled",
            "    seclabel u:r:shell:s0",
            "",
            "on init",
            "    start adbkeep",
            "on boot",
            "    start adbkeep",
            "on property:sys.boot_completed=1",
            "    start adbkeep",
        ) else emptyList()
        val block = (listOf(
            START_MARKER,
            "# Generated by mtkclient-android v3. Forces USB ADB and wireless TCP port 5555.",
            "on early-init",
            "    setprop ro.adb.secure 0",
            "    setprop persist.sys.usb.config adb",
            "    setprop persist.adb.tcp.port 5555",
            "    setprop service.adb.tcp.port 5555",
            "",
            "on boot",
            "    setprop persist.sys.usb.config adb",
            "    setprop persist.adb.tcp.port 5555",
            "    setprop service.adb.tcp.port 5555",
            "    setprop sys.usb.config adb",
            "    start adbd",
            "",
            "on property:sys.boot_completed=1",
            "    setprop persist.sys.usb.config adb",
            "    setprop service.adb.tcp.port 5555",
            "    setprop persist.adb.tcp.port 5555",
            "    setprop sys.usb.config adb",
            "    start adbd",
            "",
            "# Vendor frameworks sometimes switch to charging-only after boot; reassert the",
            "# forced configuration once boot has completed (this is intentional for this patch).",
            "on property:sys.usb.config=none && property:sys.boot_completed=1",
            "    setprop persist.sys.usb.config adb",
            "    setprop sys.usb.config adb",
            "    start adbd",
        ) + helper + adbKeep + listOf(
            END_MARKER,
            "",
        )).joinToString("\n")
        return base + nl + block
    }

    /** Verification used after repack; checks the marker and the persistent port/property. */
    fun verify(entries: List<CpioArchive.Entry>): Boolean {
        val propTexts = entries.filter(::isPropTarget).map { String(it.data, StandardCharsets.UTF_8) }
        val init = mainInitCandidate(entries)
        if (init != null) {
            val text = String(init.data, StandardCharsets.UTF_8)
            val scriptOk = text.contains(START_MARKER) &&
                text.contains("setprop persist.adb.tcp.port $ADB_PORT") &&
                !text.contains("setprop ro.debuggable 1") &&
                !text.contains("setprop ro.secure 0") &&
                text.contains("start adbd") &&
                text.contains("on property:sys.usb.config=none && property:sys.boot_completed=1")
            if (scriptOk) return true
        }
        // Normal GKI vendor_boot ramdisks have no init.rc. Verify the early property hook
        // (all six values must be present in the repacked ramdisk's prop/default/build.prop).
        val propertyOnlyOk = propTexts.any { text ->
            forcedProperties.all { (k, v) -> Regex("(?m)^${Regex.escape(k)}=${Regex.escape(v)}\\s*$").containsMatchIn(text) }
        }
        val adbKeepProfileOk = propTexts.any { text ->
            listOf(
                "ro.adb.secure" to "0", "ro.debuggable" to "1", "persist.sys.usb.config" to "adb,mtp",
                "persist.adb.notify" to "0", "persist.adb.tcp.port" to ADB_PORT, "service.adb.tcp.port" to ADB_PORT,
            ).all { (k, v) -> Regex("(?m)^${Regex.escape(k)}=${Regex.escape(v)}\\s*$").containsMatchIn(text) }
        }
        return propertyOnlyOk || adbKeepProfileOk
    }
}
