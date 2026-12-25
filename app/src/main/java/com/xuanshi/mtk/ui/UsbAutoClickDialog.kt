package com.xuanshi.mtk.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xuanshi.mtk.ui.theme.Amber
import com.xuanshi.mtk.ui.theme.Mint
import com.xuanshi.mtk.ui.theme.TextSecondary
import kotlinx.coroutines.delay

/** Small status/help dialog for the optional accessibility auto-clicker. */
@Composable
fun UsbAutoClickDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            enabled = isUsbAutoClickEnabled(context)
            delay(900)
        }
    }
    XsDialog(
        title = "USB 弹窗自动点击（无障碍）",
        onDismiss = onDismiss,
        confirmText = "打开无障碍设置",
        onConfirm = {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        },
    ) {
        Text(
            "开启后，只要系统 USB 授权弹窗出现并包含 USB 字样，应用会立即自动点击“允许”“确定”或“始终允许”，不需要人工等弹窗再点。",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(8.dp))
        Text("当前状态：${if (enabled) "已开启" else "未开启"}", color = if (enabled) Mint else Amber, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            "步骤：点下方按钮 → 无障碍 → 已下载的服务/已安装的应用 → mtkclient-android → 开启。\n只对系统包（android / SystemUI 等）且窗口文本包含 USB 的授权弹窗生效；不会点击应用内或普通权限的“允许”。",
            color = TextSecondary, fontSize = 11.sp, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(6.dp))
        Text("Shizuku 的 Shell 直接访问仍然需要其激活页完成授权；此无障碍功能是独立、可随时关闭的快速点击方案。", color = TextSecondary, fontSize = 10.sp, lineHeight = 15.sp)
    }
}

private fun isUsbAutoClickEnabled(context: android.content.Context): Boolean {
    val expected = "com.xuanshi.mtk.usb.UsbPermissionAccessibilityService"
    val raw = runCatching {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
    }.getOrNull().orEmpty()
    return raw.split(':').any { it.contains(expected) }
}
