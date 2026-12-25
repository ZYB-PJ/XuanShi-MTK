package com.xuanshi.mtk.protocol

import java.nio.charset.StandardCharsets

/**
 * Pure planning logic for forcing USB debugging and TCP ADB port 5555 through a boot ramdisk.
 *
 * It edits existing init rc / property files in-place (no new SELinux-labelled files are
 * introduced).  This covers classic ramdisk, system-as-root ramdisks that hold
 * `system/etc/init/hw/init.rc`, and GKI `init_boot` ramdisks.  It cannot replace settings
 * enforced outside the ramdisk (for example a signed system build.prop loaded later or a
 * vendor policy that forces adbd off); that limitation is reported to the caller.
 */
object BootInitPatcher {
    const val START_MARKER = "# >>> XUANSHI_ADB_PATCH_START v1 >>>"
    const val END_MARKER = "# <<< XUANSHI_ADB_PATCH_END v1 <<<"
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
        "ro.debuggable" to "1",
        "ro.secure" to "0",
        "persist.sys.usb.config" to "adb",
        "persist.adb.tcp.port" to ADB_PORT,
        "service.adb.tcp.port" to ADB_PORT,
    )

    private val propertiesAlwaysEnsured = setOf(
        "persist.sys.usb.config", "persist.adb.tcp.port", "service.adb.tcp.port",
    )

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

    private fun isPropTarget(entry: CpioArchive.Entry): Boolean {
        if (!entry.isRegularFile || excluded(entry.name)) return false
        val base = entry.normalizedName.substringAfterLast('/')
        return base == "prop.default" || base == "default.prop" ||
            entry.normalizedName.endsWith("/build.prop") || entry.normalizedName == "build.prop"
    }

    fun plan(entries: List<CpioArchive.Entry>): Plan {
        val modifications = ArrayList<Modification>()
        val warnings = ArrayList<String>()
        val init = mainInitCandidate(entries)
        if (init == null) {
            warnings += "未找到 init.rc / init.<hardware>.rc，无法注入 adbd 启动动作"
        } else {
            val oldText = String(init.data, StandardCharsets.UTF_8)
            val newText = appendInit(oldText)
            if (newText != oldText) {
                modifications += Modification(init, newText.toByteArray(StandardCharsets.UTF_8), "init-rc")
            }
        }

        var propCount = 0
        for (entry in entries.filter(::isPropTarget)) {
            propCount++
            val base = entry.normalizedName.substringAfterLast('/')
            val oldText = String(entry.data, StandardCharsets.UTF_8)
            val ensureDefaults = base == "prop.default" || base == "default.prop"
            val newText = patchProperties(oldText, ensureDefaults)
            if (newText != oldText) {
                modifications += Modification(entry, newText.toByteArray(StandardCharsets.UTF_8), "prop:$base")
            }
        }
        if (propCount == 0) {
            warnings += "ramdisk 中没有 prop.default/default.prop/build.prop；ro.debuggable / ro.adb.secure 只能依赖 init 的 setprop，部分 ROM 可能拒绝"
        }
        if (init != null && !String(init.data, StandardCharsets.UTF_8).contains(START_MARKER)) {
            warnings += "已把 adbd 启动动作追加到 ${init.normalizedName}；若厂商脚本在启动后重设 USB 模式，仍需在系统中确认"
        }
        return Plan(init, modifications, warnings)
    }

    fun hasInitMarker(entries: List<CpioArchive.Entry>): Boolean =
        entries.any { entry ->
            entry.isRegularFile && entry.normalizedName.endsWith(".rc") &&
                !excluded(entry.name) &&
                String(entry.data, StandardCharsets.UTF_8).contains(START_MARKER)
        }

    /** Replaces only known property keys, preserving comments and unrelated lines. */
    fun patchProperties(text: String, ensureDefaults: Boolean): String {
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
            val value = forcedProperties[key] ?: continue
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
    fun appendInit(text: String): String {
        if (text.contains(START_MARKER)) return text
        val nl = if (text.endsWith("\n") || text.isEmpty()) "" else "\n"
        val block = listOf(
            START_MARKER,
            "# Generated by mtkclient-android. Forces USB ADB and wireless TCP port 5555.",
            "on early-init",
            "    setprop ro.adb.secure 0",
            "    setprop ro.debuggable 1",
            "    setprop ro.secure 0",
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
            "    setprop service.adb.tcp.port 5555",
            "    start adbd",
            END_MARKER,
            "",
        ).joinToString("\n")
        return text + nl + block
    }

    /** Verification used after repack; checks the marker and the persistent port/property. */
    fun verify(entries: List<CpioArchive.Entry>): Boolean {
        val init = mainInitCandidate(entries) ?: return false
        val text = String(init.data, StandardCharsets.UTF_8)
        // A ramdisk without any writable prop.default/default.prop/build.prop is still a valid
        // best-effort target: the injected init block is what will be parsed.  Prop-level
        // success is reported separately in the plan warnings, not required for integrity.
        return text.contains(START_MARKER) &&
            text.contains("setprop persist.adb.tcp.port $ADB_PORT") &&
            text.contains("setprop ro.debuggable 1") &&
            text.contains("start adbd")
    }
}
