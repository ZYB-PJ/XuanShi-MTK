package com.xuanshi.mtk.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xuanshi.mtk.protocol.ShizukuUsbGrant
import com.xuanshi.mtk.ui.theme.Amber
import com.xuanshi.mtk.ui.theme.Mint
import com.xuanshi.mtk.ui.theme.TextMuted
import com.xuanshi.mtk.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/**
 * Built-in Shizuku activation / API authorization page.
 *
 * Once Shizuku's API permission is granted, [ShizukuUsbGrant] talks to the hidden
 * IUsbManager service through ShizukuBinderWrapper as the shell (uid 2000) or root user,
 * so USB host permission is granted directly and Android's "Allow access to USB device?"
 * dialog is skipped.
 */
@Composable
fun ShizukuAuthorizationDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val pm = context.packageManager
    var installed by remember { mutableStateOf(false) }
    var binder by remember { mutableStateOf(false) }
    var granted by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var serviceStatus by remember { mutableStateOf("正在检测 Shizuku…") }
    var usbSummary by remember { mutableStateOf("正在检测 USB 设备…") }

    fun refresh() {
        installed = runCatching { pm.getPackageInfo("moe.shizuku.privileged.api", 0); true }.getOrDefault(false)
        binder = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        granted = binder && runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
    }

    val listener = remember {
        Shizuku.OnRequestPermissionResultListener { _, result ->
            granted = result == PackageManager.PERMISSION_GRANTED
            message = if (granted) "Shizuku API 权限已授权，可直接授予 USB 访问权限" else "Shizuku 权限被拒绝"
        }
    }

    DisposableEffect(Unit) {
        runCatching { Shizuku.addRequestPermissionResultListener(listener) }
        onDispose { runCatching { Shizuku.removeRequestPermissionResultListener(listener) } }
    }
    LaunchedEffect(Unit) {
        while (true) {
            val snapshot = withContext(Dispatchers.IO) {
                val installedNow = runCatching { pm.getPackageInfo("moe.shizuku.privileged.api", 0); true }.getOrDefault(false)
                val binderNow = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
                val grantedNow = binderNow && runCatching {
                    Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                }.getOrDefault(false)
                val status = ShizukuUsbGrant.statusText(context)
                val usbManager = context.getSystemService(UsbManager::class.java)
                val devices = usbManager?.deviceList?.values?.toList().orEmpty()
                val ungranted = if (usbManager == null) 0 else devices.count { !usbManager.hasPermission(it) }
                val summary = when {
                    devices.isEmpty() -> "当前未检测到 USB 设备（插入 MTK 设备后再试）"
                    ungranted == 0 -> "${devices.size} 个 USB 设备均已授权"
                    else -> "${devices.size} 个 USB 设备，其中 $ungranted 个尚未授权"
                }
                arrayOf<Any>(installedNow, binderNow, grantedNow, status, summary)
            }
            installed = snapshot[0] as Boolean
            binder = snapshot[1] as Boolean
            granted = snapshot[2] as Boolean
            serviceStatus = snapshot[3] as String
            usbSummary = snapshot[4] as String
            delay(1500)
        }
    }

    XsDialog(
        title = "Shizuku 激活与授权",
        onDismiss = onDismiss,
        confirmText = if (granted) "已授权" else "申请 Shizuku 权限",
        onConfirm = {
            if (binder && !granted) {
                runCatching { Shizuku.requestPermission(0x5348) }
                    .onFailure { message = "发起权限请求失败：${it.message ?: it.javaClass.simpleName}" }
            } else if (!binder) {
                message = "Shizuku 服务尚未运行：请先安装并用无线调试/ADB 激活 Shizuku"
            }
        },
        confirmEnabled = binder && !granted,
    ) {
        Text(
            "Shizuku 需要单独安装，并首次通过无线调试或电脑 ADB 激活。授权本应用 API 后，应用会通过 Shizuku 调用 IUsbManager 尝试直接授予 USB 设备访问权限，避免系统的「允许访问 USB 设备」弹窗。Shell 身份能否调用 MANAGE_USB 取决于 ROM；以 root 身份运行 Shizuku 最可靠。",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Shizuku 应用：${if (installed) "已安装" else "未安装"} · 服务：${if (binder) "运行中" else "未运行"} · API 权限：${if (granted) "已授权" else "未授权"}",
            color = if (granted) Mint else Amber, fontSize = 11.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(serviceStatus, color = if (granted) Mint else TextSecondary, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        Text(usbSummary, color = TextSecondary, fontSize = 11.sp)
        if (message.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(message, color = TextSecondary, fontSize = 11.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "1. 安装 Shizuku。\n2. 在 Shizuku 里按提示用无线调试或 ADB 启动服务。\n3. 回到本页点“申请 Shizuku 权限”并允许。\n4. 本应用会自动通过 Shizuku 调用 IUsbManager 授予 USB 权限。root Shizuku 通常可完全免弹窗；shell Shizuku 在部分 ROM 会被权限策略拒绝。失败或未授权 API 时自动回退系统弹窗，不会假装已经授权。",
            color = TextSecondary, fontSize = 11.sp, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "API 权限通过后，每次检测到未授权的 USB 设备都会自动尝试直接授予并立即握手。若 Shizuku 以 uid=2000 运行，请先用可信方式（例如本应用的 Boot 修补开启 adb root 后）把 Shizuku 以 root 身份启动，再回来授权。",
            color = TextSecondary, fontSize = 11.sp, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(8.dp))
        XsSecondaryButton(
            "打开 Shizuku", {
                val intent = pm.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                if (intent != null) runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }, Modifier.fillMaxWidth(),
            enabled = installed,
        )
    }
}
