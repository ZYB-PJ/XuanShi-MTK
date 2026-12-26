package com.xuanshi.mtk.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xuanshi.mtk.MtkForgeViewModel
import com.xuanshi.mtk.model.AdbInstallMode
import com.xuanshi.mtk.model.AppUiState
import com.xuanshi.mtk.model.ConnectionMode
import com.xuanshi.mtk.ui.theme.Amber
import com.xuanshi.mtk.ui.theme.Cyan
import com.xuanshi.mtk.ui.theme.Mint
import com.xuanshi.mtk.ui.theme.TextMuted
import com.xuanshi.mtk.ui.theme.TextSecondary

@Composable
private fun AckRow(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    text: String,
    accent: Color,
) {
    Row(verticalAlignment = Alignment.Top) {
        Checkbox(
            checked = checked, onCheckedChange = onChange,
            colors = CheckboxDefaults.colors(checkedColor = accent, checkmarkColor = Color(0xFF201400), uncheckedColor = TextMuted),
        )
        Spacer(Modifier.width(4.dp))
        Text(text, color = TextSecondary, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
fun RootBootDialog(state: AppUiState, vm: MtkForgeViewModel, onDismiss: () -> Unit) {
    var ack by remember { mutableStateOf(false) }
    var alsoAdb by remember { mutableStateOf(false) }
    XsDialog(
        title = "一键 Root · 修补 Boot",
        onDismiss = onDismiss,
        confirmText = "开始修补并写入",
        confirmEnabled = ack && state.daReady && !state.isBusy,
        confirmColor = Mint,
        onConfirm = {
            onDismiss()
            vm.oneClickRoot(alsoAdb)
        },
    ) {
        Text(
            "当前设备：${state.connected?.displayName ?: "未连接"}。流程：读取 init_boot（存在时）或 boot（A/B 同组处理）→ MagiskBoot 解包 → 检测 recovery 风格 ramdisk / 已有 Magisk / 第三方修补 → 如 boot 是 recovery-as-boot 且存在 vendor_boot，则拒绝写该 recovery 并改用 vendor_boot，写入 .backup/.magisk 的 VENDORBOOT=true → 重新打包复核 → 备份 → 写入 → 回读 SHA-256。普通 GKI 的 boot 若不含 recovery 标记仍走 boot；绝不盲刷所有厂商的 vendor_boot。强制 ADB 请使用独立入口。",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(10.dp))
        KeyValueRow("修补载荷", "Magisk v31.0 官方 magiskinit / magisk / stub / init-ld", valueColor = Mint)
        KeyValueRow("写入策略", "全部目标修补成功后才开始写入；失败自动回滚", valueColor = Mint)
        KeyValueRow("数据影响", "不擦除 userdata；Boot 原镜像完整备份", valueColor = Mint)
        Spacer(Modifier.height(8.dp))
        AckRow(
            checked = alsoAdb, onChange = { alsoAdb = it },
            text = "Root 同时在当前 Root 目标的 ramdisk 尝试写入 USB ADB / 5555（仅属性模式可能有效）。若要可靠强制 ADB，请在 Root 完成后运行独立的强制 ADB 功能以同时修补 vendor_boot。",
            accent = Cyan,
        )
        Spacer(Modifier.height(7.dp))
        WarningLine(
            "必须已解锁 Bootloader；锁定状态刷入修改后的 Boot 可能拒绝启动。修补会破坏原 Boot 的 AVB 签名，部分机型还需同时解锁 AVB。首次 Root 后需安装 Magisk v31.0 APK 完成环境初始化。",
            color = Amber,
        )
        Spacer(Modifier.height(7.dp))
        AckRow(
            checked = ack, onChange = { ack = it },
            text = "我理解 Root / Boot 修补风险，已备份重要数据并准备可恢复的原厂固件。",
            accent = Mint,
        )
    }
}

@Composable
fun ForceAdbBootDialog(state: AppUiState, vm: MtkForgeViewModel, onDismiss: () -> Unit) {
    var ack by remember { mutableStateOf(false) }
    XsDialog(
        title = "修补 Boot · 强制 USB ADB + 5555",
        onDismiss = onDismiss,
        confirmText = "修补并写入",
        confirmEnabled = ack && state.daReady && !state.isBusy,
        confirmColor = Cyan,
        onConfirm = {
            onDismiss()
            vm.patchBootForceAdb()
        },
    ) {
        Text(
            "当前设备：${state.connected?.displayName ?: "未连接"}。应用会同时处理 boot / init_boot / vendor_boot 中存在的目标：有 init.rc 就注入 v3 adbd 动作；GKI/MTK 正常启动小 ramdisk 没有 init.rc 时，改为在早期 build.prop 写 ro/persist 属性。随后重新打包复核、备份、写入和回读。",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(10.dp))
        KeyValueRow("USB 调试", "persist.sys.usb.config=adb；on boot start adbd", valueColor = Mint)
        KeyValueRow("无线端口", "persist.adb.tcp.port=5555；service.adb.tcp.port=5555", valueColor = Mint)
        KeyValueRow("ADB 验证", "关闭 ro.adb.secure；v3 不再改 ro.debuggable/ro.secure，避免非目标 ROM 因 eng 分支/SELinux 反复重启", valueColor = Mint)
        KeyValueRow("覆盖布局", "经典 ramdisk、hw/init.rc、GKI init_boot / vendor_boot、仅属性的正常启动 ramdisk", valueColor = Mint)
        Spacer(Modifier.height(9.dp))
        WarningLine(
            "仅属性模式没有 init.rc 动作，能否启动 adbd 取决于系统正常 USB 服务读取这些属性；如果厂商 system/vendor 属性或 SELinux 在之后覆盖、或 system 分区脚本才决定 usbd，仍可能无效。v3 init 补丁会在 boot 完成和 USB 被重设为 none 时再次拉起 adbd，但无法保证所有 ROM。修补 Boot 需要已解锁 Bootloader。",
            color = Amber,
        )
        Spacer(Modifier.height(7.dp))
        AckRow(
            checked = ack, onChange = { ack = it },
            text = "我知道修改 Boot 可能造成无法开机，并已保存原始分区备份与救砖固件；仅在本人或获授权设备上使用。",
            accent = Cyan,
        )
    }
}

@Composable
fun LkPatchDialog(state: AppUiState, vm: MtkForgeViewModel, onDismiss: () -> Unit) {
    var ack by remember { mutableStateOf(false) }
    XsDialog(
        title = "LK patch · 隐藏解锁警告",
        onDismiss = onDismiss,
        confirmText = "修补 LK 并写入",
        confirmEnabled = ack && state.daReady && !state.isBusy,
        confirmColor = Amber,
        onConfirm = {
            onDismiss()
            vm.patchLkWarnings()
        },
    ) {
        Text(
            "LK 是联发科的第一阶段引导（Little Kernel），不是 Android Boot。这里移植 lkpatcher 4.3 的 6 条 ARM/Thumb 规则：命中后把 orange/red/dm-verity/fastboot 辅助函数的入口改为立即返回，不修改字符串，不影响系统分区。",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(10.dp))
        KeyValueRow("目标分区", "lk / lk_a / lk_b（以及 lk2 对应分区）", valueColor = Mint)
        KeyValueRow("规则来源", "R0rt1z2/lkpatcher 4.3 默认规则（GPL-3.0）", valueColor = Mint)
        KeyValueRow("写入保护", "先完整备份原 LK，再写入；逐字节回读，失败自动回滚", valueColor = Mint)
        Spacer(Modifier.height(9.dp))
        WarningLine(
            "这些签名不是所有机型通用。应用只会在精确命中时写入；未命中的 warning 类型会明确报告，不会硬套。修改 LK 会破坏其签名，请在解锁 Bootloader 后再刷入；OTA/线刷原厂包可能恢复 LK 并使警告重新出现。若写错 LK 可能无法进入 Fastboot，请先保留完整备份。",
            color = Amber,
        )
        Spacer(Modifier.height(7.dp))
        AckRow(
            checked = ack, onChange = { ack = it },
            text = "我确认设备已解锁 Bootloader，并理解只应把命中的规则写入自己的设备。",
            accent = Amber,
        )
    }
}

@Composable
fun AdbInstallDialog(state: AppUiState, vm: MtkForgeViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(AdbInstallMode.AUTO) }
    var url by remember { mutableStateOf("") }
    val connected = state.connected?.mode == ConnectionMode.ADB
    val disabled = !connected || state.isBusy
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            onDismiss()
            vm.installRemoteApkFromUri(uri, mode)
        }
    }
    XsDialog(
        title = "安装 APK 到另一台设备",
        onDismiss = onDismiss,
        dismissText = "关闭",
    ) {
        Text(
            if (connected) "已连接：${state.connected?.displayName}。通过当前已授权的 ADB 通道把 APK 安装到被调试设备；支持 USB 或已配对的无线 ADB。"
            else "需要先在「更多 → 无线 ADB 连接」连接一台 ADB 设备（USB 或无线均可），再回到这里安装。",
            color = if (connected) TextSecondary else Amber, fontSize = 11.sp, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(10.dp))
        Text("安装方式", color = TextSecondary, fontSize = 11.sp)
        Spacer(Modifier.height(5.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (m in AdbInstallMode.entries) {
                SortChip(
                    label = m.label, selected = mode == m, onClick = { mode = m },
                    color = if (m == AdbInstallMode.AGENT) Amber else Cyan,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(mode.description, color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = url, onValueChange = { url = it.trim() }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("APK 下载直链（http / https）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            enabled = !disabled,
        )
        Spacer(Modifier.height(8.dp))
        XsPrimaryButton(
            "下载并安装到被调试设备", {
                onDismiss()
                vm.installRemoteApkFromUrl(url, mode)
            }, Modifier.fillMaxWidth(), enabled = !disabled && url.startsWith("http"),
            container = Cyan, contentColor = Color(0xFF022126),
        )
        Spacer(Modifier.height(7.dp))
        XsSecondaryButton(
            "选择本地 APK 并安装", {
                picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*"))
            }, Modifier.fillMaxWidth(), enabled = !disabled,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "「流式」等价于 adb install；「推送 + pm」先复制到 /data/local/tmp 再执行 pm install；「静默代理」把本应用内置的独立 DEX 代理推到 /data/local/tmp，用 app_process 以 shell 身份创建 PackageInstaller 会话，可省掉部分 ROM 的安装确认框。代理安装只用于 Android 10+ 的被调试设备，且系统仍可能因签名、降级、空间或厂商安全校验而拒绝。",
            color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp,
        )
        Spacer(Modifier.height(12.dp))
        XsSecondaryButton(
            "ADB root 自检 / 尝试切换为 root", {
                onDismiss()
                vm.requestAdbRootAndVerify()
            }, Modifier.fillMaxWidth(), enabled = !disabled,
        )
        Spacer(Modifier.height(5.dp))
        Text(
            "ADB shell 的 root 权限来自被调试设备的 adbd（ro.debuggable / ro.secure）。本应用不能把目标设备的 root 变成宿主机的 USB 授权；宿主机要免弹窗，请用 root 身份启动 Shizuku 并授予本应用。",
            color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp,
        )
    }
}
