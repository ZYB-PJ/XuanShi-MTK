package com.xuanshi.mtk.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import com.xuanshi.mtk.model.BackupEntry
import com.xuanshi.mtk.model.BackupSummary
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BackupStorageException(message: String) : IOException(message)

class BackupStore(private val context: Context) {
    private val appContext: Context get() = context.applicationContext

    /**
     * New backups live in a true public directory, NOT under Android/data or Android/media:
     * /storage/emulated/0/Documents/MTKForge/backups
     *
     * Android 11+ requires MANAGE_EXTERNAL_STORAGE (the user grants "all files access" in
     * Settings). Older releases used the app-owned Android/data and Android/media locations;
     * those remain read-only migration sources for existing backups.
     */
    private val mediaRootDir: File?
        get() = appContext.getExternalMediaDirs().firstOrNull()?.let { File(it, "MTKForge/backups") }

    private val legacyRootDir: File?
        get() = appContext.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)?.let { File(it, "MTKForge/backups") }

    @Suppress("DEPRECATION")
    val publicRootDir: File
        get() = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "MTKForge/backups",
        )

    private val fallbackRootDir: File
        get() = mediaRootDir ?: legacyRootDir ?: File(appContext.filesDir, "MTKForge/backups")

    /** True only when the public Documents directory is genuinely writable by this app. */
    fun hasPublicAccess(): Boolean {
        if (Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            appContext.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    val permissionHint: String
        get() = "尚未授权公共备份目录。请打开「刷写与备份 → 备份记录」，点击“授权公共备份目录”，在系统设置中允许“所有文件访问”后再试；未完成备份前不会写入任何分区。"

    val rootDir: File
        get() = if (hasPublicAccess()) publicRootDir else fallbackRootDir

    private fun readableRoots(): List<File> =
        buildList {
            if (hasPublicAccess()) add(publicRootDir)
            addAll(legacyRoots())
        }
            .distinctBy { f -> runCatching { f.canonicalPath }.getOrDefault(f.absolutePath) }
            .filter { it.isDirectory }

    private fun legacyRoots(): List<File> =
        listOfNotNull(mediaRootDir, legacyRootDir)
            .distinctBy { f -> runCatching { f.canonicalPath }.getOrDefault(f.absolutePath) }

    /**
     * Copies old Android/data and Android/media backups into the public directory. A legacy
     * session is removed only after the whole session has been copied into a temporary folder
     * and every file size has been verified. Returns the number of sessions moved.
     */
    fun migrateLegacyBackups(): Int {
        if (!hasPublicAccess()) return 0
        val target = publicRootDir
        if (!target.exists() && !target.mkdirs()) return 0
        var moved = 0
        for (legacy in legacyRoots()) {
            if (runCatching { legacy.canonicalPath == target.canonicalPath }.getOrDefault(true)) continue
            val items = legacy.listFiles()?.toList().orEmpty()
            for (src in items) {
                if (src.name.startsWith(".migrate-")) continue
                val dst = File(target, src.name)
                if (dst.exists()) continue
                val tmp = File(target, ".migrate-${src.name}-${System.nanoTime()}")
                val copied = runCatching {
                    if (src.isDirectory) src.copyRecursively(tmp, overwrite = false)
                    else src.copyTo(tmp, overwrite = false)
                    verifyCopy(src, tmp)
                }.getOrDefault(false)
                if (copied && tmp.renameTo(dst)) {
                    moved++
                    runCatching { src.deleteRecursively() }
                } else {
                    runCatching { tmp.deleteRecursively() }
                }
            }
            runCatching { if (legacy.listFiles()?.isEmpty() == true) legacy.delete() }
        }
        return moved
    }

    private fun verifyCopy(src: File, dst: File): Boolean {
        if (src.isDirectory) {
            if (!dst.isDirectory) return false
            val files = src.walkTopDown().filter { it.isFile }.toList()
            return files.all { file ->
                val copy = File(dst, file.relativeTo(src).path)
                copy.isFile && copy.length() == file.length()
            }
        }
        return dst.isFile && dst.length() == src.length()
    }

    /**
     * Creates a new session directory. Real operations require public storage; [allowFallback]
     * is reserved for demo-mode samples so that demo mode cannot silently receive real backups.
     */
    fun newSession(prefix: String = "backup", allowFallback: Boolean = false): File {
        val public = hasPublicAccess()
        if (!public && !allowFallback) throw BackupStorageException(permissionHint)
        val root = if (public) publicRootDir else fallbackRootDir
        if (!root.exists() && !root.mkdirs()) {
            throw BackupStorageException("无法创建备份目录：${root.absolutePath}。${permissionHint}")
        }
        if (!root.isDirectory) {
            throw BackupStorageException("备份路径不是目录：${root.absolutePath}。${permissionHint}")
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        var dir = File(root, "$prefix-$stamp")
        var n = 2
        while (dir.exists()) {
            dir = File(root, "$prefix-$stamp-$n")
            n++
        }
        if (!dir.mkdirs()) {
            throw BackupStorageException("无法创建备份会话目录：${dir.absolutePath}。请检查存储空间与公共目录权限。")
        }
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
                if (dir.name.startsWith(".")) continue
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
