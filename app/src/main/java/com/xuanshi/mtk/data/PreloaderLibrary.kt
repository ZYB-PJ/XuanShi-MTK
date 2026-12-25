package com.xuanshi.mtk.data

import android.content.Context
import com.xuanshi.mtk.protocol.extractEmi
import com.xuanshi.mtk.protocol.hexToBytes
import com.xuanshi.mtk.protocol.indexOf
import java.io.File

/**
 * Bundled and self-learned preloaders used to derive EMI/DRAM initialization data in BROM mode.
 *
 * A preloader is specific to a device's DRAM/eMMC configuration, so it is never picked by chip
 * name alone. We match the first 8 bytes of the storage CID reported by DA1, then extract EMI
 * the same way mtkclient does.
 *
 * Generic devices can be learned without a user-supplied file: after entering DA once (normally
 * from the device's own Preloader mode), ViewModel reads eMMC boot1 / the preloader partition and
 * calls [cachePreloader]. On a later BROM connection the cached image supplies EMI automatically.
 */
class PreloaderLibrary(private val context: Context) {
    /**
     * Device-specific preloaders recovered from a real device whose binary does not contain the
     * eMMC CID. They are bound to the exact first-8-byte CID prefix reported by DA1. The bundled
     * sample is the user's MT8788 / MT6771 device (CID 3201014D4D433235...).
     */
    private val cidBoundPreloaders = mapOf(
        "3201014D4D433235" to "preloader_tb8788p1_64_wifi_k419.bin",
        // Log-derived P30/ZPD1203 (MT6768, HW 0x707): 刷机匣 extracted this factory preloader
        // for CID EC29004133344D38…; the real binary is already in assets preloaders/.
        "EC29004133344D38" to "preloader_k69v1_64_k419.bin",
    )

    private val files: List<Pair<String, ByteArray>> by lazy {
        val names = runCatching { context.assets.list("preloaders")?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .filter { it.endsWith(".bin", ignoreCase = true) }
            .sorted()
        names.mapNotNull { name ->
            runCatching {
                name to context.assets.open("preloaders/$name").use { it.readBytes() }
            }.getOrNull()
        }
    }

    private val cacheDir: File get() = File(context.filesDir, "preloader_cache")
    private val cachedFiles = LinkedHashMap<String, ByteArray>()
    private val cachedBindings = HashMap<String, String>()
    private var cacheLoaded = false

    val count: Int get() = files.size
    fun names(): List<String> = files.map { it.first }
    fun read(name: String): ByteArray? = files.firstOrNull { it.first == name }?.second

    @Synchronized
    private fun ensureCacheLoaded() {
        if (cacheLoaded) return
        cacheLoaded = true
        val mapFile = File(cacheDir, "bindings.txt")
        if (!mapFile.isFile) return
        runCatching {
            for (line in mapFile.readLines(Charsets.UTF_8)) {
                val parts = line.trim().split('\t')
                if (parts.size < 2) continue
                val prefix = parts[0].uppercase()
                val name = parts[1]
                if (prefix.length < 16 || name.contains('/') || name.contains('\\') || name.contains("..")) continue
                val data = File(cacheDir, name)
                if (data.isFile) {
                    cachedFiles[name] = data.readBytes()
                    cachedBindings[prefix] = name
                }
            }
        }
    }

    /**
     * Stores a preloader read from a device (boot1 or a GPT preloader partition). Only accepted
     * when mtkclient-compatible EMI extraction succeeds, so a random/erased boot area is not
     * cached. Returns the cache filename.
     */
    @Synchronized
    fun cachePreloader(bytes: ByteArray, fingerprintHex: String, hwCode: Int): String? {
        if (bytes.size < 0x40) return null
        val fp = fingerprintHex.trim().uppercase().take(16)
        if (fp.length < 16) return null
        val emi = runCatching { extractEmi(bytes) }.getOrNull() ?: return null
        if (emi.isEmpty()) return null
        ensureCacheLoaded()
        val fileName = "cached_${fp}_${hwCode.toString(16)}_${bytes.size}.bin"
        if (!cacheDir.exists() && !cacheDir.mkdirs()) return null
        File(cacheDir, fileName).writeBytes(bytes)
        cachedFiles[fileName] = bytes
        cachedBindings[fp] = fileName
        val meta = cachedBindings.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}\t${it.value}" }
        File(cacheDir, "bindings.txt").writeText(meta + "\n", Charsets.UTF_8)
        return fileName
    }

    /** Returns (preloader asset/cache name, extracted EMI) for a DA1 storage CID prefix. */
    fun findEmiEntry(fingerprintHex: String): Pair<String, ByteArray>? {
        val fp = fingerprintHex.trim().uppercase()
        if (fp.length < 16) return null
        val prefix = fp.take(16)
        ensureCacheLoaded()

        // 1) A preloader previously learned from a real device (self-extracted after DA ready).
        val cachedName = cachedBindings[prefix]
        if (cachedName != null) {
            val data = cachedFiles[cachedName]
            val emi = data?.let { runCatching { extractEmi(it) }.getOrNull() }
            if (data != null && emi != null && emi.isNotEmpty()) return cachedName to emi
        }

        // 2) Explicit asset binding for real-device preloaders that lack the CID bytes.
        val boundName = cidBoundPreloaders[prefix]
        if (boundName != null) {
            val matched = files.firstOrNull { it.first == boundName }
            val emi = matched?.let { runCatching { extractEmi(it.second) }.getOrNull() }
            if (matched != null && emi != null && emi.isNotEmpty()) return matched.first to emi
        }

        // 3) Factory preloaders contain the CID directly.
        val needle = runCatching { prefix.hexToBytes() }.getOrNull() ?: return null
        if (needle.isEmpty()) return null
        val all: List<Pair<String, ByteArray>> = files + cachedFiles.map { it.key to it.value }
        for ((name, data) in all) {
            if (data.indexOf(needle) >= 0) {
                val emi = runCatching { extractEmi(data) }.getOrNull()
                if (emi != null && emi.isNotEmpty()) return name to emi
            }
        }
        return null
    }

    /**
     * Returns the raw preloader image associated with a storage CID prefix. Unlike
     * findEmiEntry() this does not require EMI extraction to succeed; the raw image is
     * also a candidate source for the per-device SEJ-SW AES key during seccfg unlock.
     */
    fun findPreloaderBytes(fingerprintHex: String): ByteArray? {
        val fp = fingerprintHex.trim().uppercase()
        if (fp.length < 16) return null
        val prefix = fp.take(16)
        ensureCacheLoaded()
        cachedBindings[prefix]?.let { name -> cachedFiles[name]?.let { return it } }
        cidBoundPreloaders[prefix]?.let { boundName ->
            files.firstOrNull { it.first == boundName }?.let { return it.second }
        }
        val needle = runCatching { prefix.hexToBytes() }.getOrNull() ?: return null
        if (needle.isEmpty()) return null
        for ((_, data) in files) if (data.indexOf(needle) >= 0) return data
        for ((_, data) in cachedFiles) if (data.indexOf(needle) >= 0) return data
        return null
    }

    fun findEmi(fingerprintHex: String): ByteArray? = findEmiEntry(fingerprintHex)?.second
}
