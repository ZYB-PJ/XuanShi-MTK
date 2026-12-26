package com.xuanshi.mtk.protocol

import java.util.Base64

/**
 * File operations through an already booted, rooted Android device (`su -c`).
 *
 * This does NOT decrypt raw FBE/userdata in DA mode. Android has already unlocked /data with
 * its TEE/KeyMint keys; Magisk must explicitly grant root to the ADB shell (otherwise su is
 * denied). Text overwrite preserves the original inode's owner/mode/SELinux label by truncating
 * in place. Arbitrary app-private binary replacement is intentionally not exposed here.
 */
class RootAdbFileManager(private val adb: KadbAdbClient) {
    private val maxTextBytes = 256 * 1024

    private fun q(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun checkedPath(path: String): String {
        val p = path.trim()
        require(p.startsWith("/") && '\u0000' !in p && '\n' !in p && '\r' !in p) { "路径必须是以 / 开头的绝对路径，不能含控制字符" }
        require(p.length in 2..1024) { "路径长度异常" }
        return p
    }

    private fun root(script: String): String {
        val cmd = "su -c ${q(script)} 2>&1"
        val out = adb.shell(cmd, 30000, 1_000_000)
        return out.trim().ifEmpty { "(无输出)" }
    }

    private fun suResult(raw: String): String {
        val s = raw.trim()
        if (s.contains("Permission denied", true) || s.contains("not allowed", true) || s.contains("uid=2000")) {
            throw ProtocolException("root ADB 被拒绝（$s）。这不是离线解密；请在设备 Magisk App → 超级用户中授权 Shell，再重试。")
        }
        return s.ifEmpty { "(无输出)" }
    }

    fun identity(): String {
        val raw = root("id; getprop ro.crypto.state; getprop ro.crypto.type")
        if (!raw.contains("uid=0(root)")) {
            throw ProtocolException("当前 ADB shell 没有 root 权限：${raw.take(220)}。请在 Magisk App 给 Shell 授权；本功能依赖正常启动后已解密的 /data，不是 DA 离线解密。")
        }
        return raw
    }

    fun list(path: String): String {
        val p = checkedPath(path)
        return suResult(root("echo '-- ${p.replace("'", "")} --'; ls -la -- ${q(p)}"))
    }

    fun readText(path: String, maxBytes: Int = 64 * 1024): String {
        val p = checkedPath(path)
        val limit = maxBytes.coerceIn(1, maxTextBytes)
        val raw = root("head -c $limit -- ${q(p)}")
        if (raw.contains("Permission denied", true) || raw.contains("No such file or directory", true)) {
            throw ProtocolException("读取失败：${raw.take(240)}")
        }
        return raw
    }

    fun overwriteText(path: String, text: String): String {
        val p = checkedPath(path)
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= maxTextBytes) { "文本超过 ${maxTextBytes} 字节上限（当前 ${bytes.size}）" }
        val b64 = Base64.getEncoder().encodeToString(bytes)
        // '>' truncates an existing file in place, preserving its owner/mode/SELinux label.
        val result = root("printf '%s' '$b64' | base64 -d > ${q(p)} && sync && echo __XUANSHI_WRITE_OK__")
        if (!result.contains("__XUANSHI_WRITE_OK__")) throw ProtocolException("写入失败：${result.take(300)}")
        return "已覆盖写入 ${bytes.size} 字节到 $p（保留已有文件 inode 权限/上下文；新文件请自行确认 owner/SELinux）"
    }

    fun deleteFile(path: String): String {
        val p = checkedPath(path)
        require(p != "/") { "不能删除根目录" }
        val raw = root("if [ -d ${q(p)} ]; then echo __XUANSHI_IS_DIR__; else rm -f -- ${q(p)} && echo __XUANSHI_DELETE_OK__; fi")
        if (raw.contains("__XUANSHI_IS_DIR__")) throw ProtocolException("为防误删，本功能只删除单个文件，不递归删除目录")
        if (!raw.contains("__XUANSHI_DELETE_OK__")) throw ProtocolException("删除失败：${raw.take(240)}")
        return "已删除文件：$p"
    }
}
