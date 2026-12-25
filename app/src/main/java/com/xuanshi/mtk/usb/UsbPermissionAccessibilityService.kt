package com.xuanshi.mtk.usb

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Auto-clicks the system USB host permission dialog ("允许"/"确定"/"始终允许").
 * Only acts on system packages and only when the active window contains a USB-related label,
 * so normal app permission dialogs are not touched. The user must explicitly enable this
 * accessibility service in system settings.
 */
class UsbPermissionAccessibilityService : AccessibilityService() {
    private var lastClickAt = 0L
    private var lastWindowKey = ""
    private val pollHandler = Handler(Looper.getMainLooper())
    private val poller = object : Runnable {
        override fun run() {
            runCatching { tryClick(rootInActiveWindow, -1) }
            pollHandler.postDelayed(this, 80)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        tryClick(rootInActiveWindow, event.windowId)
    }

    private fun tryClick(root: AccessibilityNodeInfo?, windowId: Int) {
        if (root == null) return
        val now = SystemClock.uptimeMillis()
        if (now - lastClickAt < 120) return

        val pkg = root.packageName?.toString() ?: return
        if (pkg !in SYSTEM_PACKAGES) return
        val texts = ArrayList<String>()
        collectTexts(root, texts, 0)
        val hasUsb = texts.any { it.contains("USB", ignoreCase = true) || it.contains("usb", ignoreCase = true) }
        if (!hasUsb) return
        if (texts.none { it.contains("允许") || it.contains("确定") || it.contains("访问") || it.contains("连接") }) return

        // Prefer a "always allow" / "allow" button, then generic "确定". Only click buttons,
        // never the nearby "取消"/"拒绝" text or the dialog body.
        for (label in ALLOW_LABELS) {
            val node = findByText(root, label, exact = true) ?: continue
            if (!node.isEnabled) continue
            val clickable = findClickableAncestor(node) ?: node
            if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                lastClickAt = now
                lastWindowKey = "$windowId:${root.className}"
                return
            }
        }
    }

    override fun onInterrupt() {
        // Nothing to clean up.
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        pollHandler.removeCallbacks(poller)
        pollHandler.post(poller)
    }

    override fun onDestroy() {
        pollHandler.removeCallbacks(poller)
        super.onDestroy()
    }

    private fun collectTexts(node: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
        if (depth > 18) return
        val text = node.text?.toString().orEmpty()
        val desc = node.contentDescription?.toString().orEmpty()
        if (text.isNotBlank()) out += text
        if (desc.isNotBlank()) out += desc
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectTexts(child, out, depth + 1)
        }
    }

    private fun findByText(node: AccessibilityNodeInfo, label: String, exact: Boolean): AccessibilityNodeInfo? {
        val text = node.text?.toString().orEmpty()
        val desc = node.contentDescription?.toString().orEmpty()
        if ((exact && (text == label || desc == label)) || (!exact && (text.contains(label) || desc.contains(label)))) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findByText(child, label, exact)?.let { return it }
        }
        return null
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return null
    }

    companion object {
        private val SYSTEM_PACKAGES = setOf(
            "android", "com.android.systemui", "com.android.permissioncontroller",
            "com.android.settings", "com.google.android.permissioncontroller",
        )
        // Order matters: prefer the persistent/always option before the generic allow button.
        private val ALLOW_LABELS = arrayOf(
            "始终允许", "使用此 USB 设备时始终允许", "Use by default for this USB device",
            "仅此次允许", "仅本次允许", "允许访问", "允许", "确定", "OK", "Allow",
        )
    }
}
