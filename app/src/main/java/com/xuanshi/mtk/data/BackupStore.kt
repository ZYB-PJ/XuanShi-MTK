package com.xuanshi.mtk.data

import android.content.Context
import android.os.Environment
import com.xuanshi.mtk.model.BackupEntry
import com.xuanshi.mtk.model.BackupSummary
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BackupStore(private val context: Context) {
    private val appContext: Context get() = context.applicationContext

    /**
     * Existing backups used getExternalFilesDir() → /Android/data/<pkg>/files/Documents/...
     * Android 11+ file managers cannot browse Android/data, so move to the app's media area:
     * /storage/emulated/0/Android/media/com.xuanshi.mtk/MTKForge/backups
     * That directory is app-owned but visible to the user, PC/MTP and document pickers.
     */
    private val legacyRootDir: File?
        get() = appContext.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)?.let { File(it, "MTKForge/backups") }

    val rootDir: File
        get() {
            val media = appContext.getExternalMediaDirs().firstOrNull()
            if (media != null) {
                val dir = File(media, "MTKForge/backups")
                if (dir.exists() || dir.mkdirs()) return dir
            }
            val base = appContext.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: appContext.filesDir
            return File(base, "MTKForge/backups")
        }

    private fun readableRoots(): List<File> =
        listOfNotNull(rootDir, legacyRootDir)
            .distinctBy { f -> runCatching { f.canonicalPath }.getOrDefault(f.absolutePath) }
            .filter { it.isDirectory }

    /**
     * Copies old Android/data backups into the accessible Android/media location. Existing
     * sessions are copied whole (images + manifest.json) and removed from the legacy root only
     * after the copy succeeded. Returns the number of sessions mirrored.
     */
    fun migrateLegacyBackups(): Int {
        val legacy = legacyRootDir ?: return 0
        val target = rootDir
        if (runCatching { legacy.canonicalPath == target.canonicalPath }.getOrDefault(true)) return 0
        val items = legacy.listFiles()?.toList().orEmpty()
        if (items.isEmpty()) return 0
        if (!target.exists() && !target.mkdirs()) return 0
        var moved = 0
        for (src in items) {
            val dst = File(target, src.name)
            if (dst.exists()) continue
            val ok = runCatching {
                if (src.isDirectory) {
                    src.copyRecursively(dst, overwrite = false)
                } else {
                    src.copyTo(dst, overwrite = false)
                    true
                }
            }.getOrDefault(false)
            if (ok) {
                moved++
                runCatching { src.deleteRecursively() }
            } else {
                // Do not leave a half-copied session in the new root that would shadow the
                // intact legacy copy in list()'s name-based deduplication.
                runCatching { dst.deleteRecursively() }
            }
        }
        runCatching { legacy.delete() }
        return moved
    }

    fun newSession(prefix: String = "backup"): File {
        val root = rootDir
        root.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        var dir = File(root, "$prefix-$stamp")
        var n = 2
        while (dir.exists()) {
            dir = File(root, "$prefix-$stamp-$n")
            n++
        }
        dir.mkdirs()
        return dir
    }

    fun writeManifest(
        dir: File,
        title: String,
        kind: String,
        device: String,
        demo: Boolean,
        createdAt: Long,
        entries: List<BackupEntry>,
    ) {
        val root = JSONObject()
        root.put("schema", 1)
        root.put("title", title)
        root.put("kind", kind)
        root.put("device", device)
        root.put("demo", demo)
        root.put("createdAt", createdAt)
        val arr = JSONArray()
        for (e in entries) {
            val o = JSONObject()
            o.put("partition", e.partition)
            o.put("file", e.file)
            o.put("size", e.size)
            o.put("storedSize", e.storedSize)
            o.put("sha256", e.sha256)
            o.put("offset", e.offset)
            arr.put(o)
        }
        root.put("entries", arr)
        File(dir, "manifest.json").writeText(root.toString(2), Charsets.UTF_8)
    }

    fun list(): List<BackupSummary> {
        val roots = readableRoots()
        if (roots.isEmpty()) return emptyList()
        val out = ArrayList<BackupSummary>()
        val dirs = LinkedHashMap<String, File>()
        for (root in roots) {
            for (dir in root.listFiles()?.filter { it.isDirectory } ?: emptyList()) {
                if (!dirs.containsKey(dir.name)) dirs[dir.name] = dir
            }
        }
        for (dir in dirs.values) {
            runCatching {
                val manifest = File(dir, "manifest.json")
                if (!manifest.exists()) return@runCatching
                val obj = JSONObject(manifest.readText(Charsets.UTF_8))
                val arr = obj.optJSONArray("entries") ?: JSONArray()
                val entries = ArrayList<BackupEntry>()
                for (i in 0 until arr.length()) {
                    val e = arr.getJSONObject(i)
                    entries += BackupEntry(
                        partition = e.optString("partition"),
                        file = e.optString("file"),
                        size = e.optLong("size"),
                        storedSize = e.optLong("storedSize", e.optLong("size")),
                        sha256 = e.optString("sha256"),
                        offset = e.optLong("offset"),
                    )
                }
                out += BackupSummary(
                    dir = dir.absolutePath,
                    title = obj.optString("title", "备份"),
                    createdAt = obj.optLong("createdAt", dir.lastModified()),
                    demo = obj.optBoolean("demo", false),
                    kind = obj.optString("kind", "backup"),
                    device = obj.optString("device", ""),
                    entries = entries,
                )
            }
        }
        return out.sortedByDescending { it.createdAt }
    }

    fun delete(path: String): Boolean {
        val target = File(path).canonicalFile
        val roots = readableRoots().mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
        if (roots.none { target.path.startsWith(it.path + File.separator) }) return false
        return target.deleteRecursively()
    }
}
