package com.xuanshi.mtk.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xuanshi.mtk.MtkForgeViewModel
import com.xuanshi.mtk.BuildConfig
import com.xuanshi.mtk.model.AppUiState
import com.xuanshi.mtk.model.ConnectionMode
import com.xuanshi.mtk.model.LogEntry
import com.xuanshi.mtk.model.LogLevel
import com.xuanshi.mtk.model.ProtocolKind
import com.xuanshi.mtk.ui.theme.Amber
import com.xuanshi.mtk.ui.theme.Coral
import com.xuanshi.mtk.ui.theme.Cyan
import com.xuanshi.mtk.ui.theme.Ink
import com.xuanshi.mtk.ui.theme.Line
import com.xuanshi.mtk.ui.theme.Mint
import com.xuanshi.mtk.ui.theme.Mono
import com.xuanshi.mtk.ui.theme.Panel
import com.xuanshi.mtk.ui.theme.PanelHigh
import com.xuanshi.mtk.ui.theme.TextMuted
import com.xuanshi.mtk.ui.theme.TextPrimary
import com.xuanshi.mtk.ui.theme.TextSecondary
import com.xuanshi.mtk.ui.theme.Violet

@Composable
fun MoreScreen(
    state: AppUiState,
    vm: MtkForgeViewModel,
    onOpenTerminal: (ProtocolKind) -> Unit,
) {
    var showLogs by remember { mutableStateOf(false) }
    var showMemory by remember { mutableStateOf(false) }
    var showWirelessAdb by remember { mutableStateOf(false) }
    var showShizuku by remember { mutableStateOf(false) }
    var showUsbAutoClick by remember { mutableStateOf(false) }
    var showAdbInstall by remember { mutableStateOf(false) }
    var showRootAdbFiles by remember { mutableStateOf(false) }
    var showRootBoot by remember { mutableStateOf(false) }
    var showForceAdbBoot by remember { mutableStateOf(false) }
    var showLkPatch by remember { mutableStateOf(false) }
    var showOtaDownload by remember { mutableStateOf(false) }
    var showBatchImport by remember { mutableStateOf(false) }
    var infoDialog by remember { mutableStateOf<String?>(null) }
    val c = state.connected
    val memoryAvailable = !state.demoMode && (c?.mode == ConnectionMode.BROM || c?.mode == ConnectionMode.PRELOADER)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        ScreenHeader(
            eyebrow = "TOOLBOX / MORE",
            title = "更多工具",
            subtitle = "Fastboot、ADB 与底层调试入口。",
        )
        if (state.demoMode) {
            Spacer(Modifier.height(10.dp))
            DemoBanner(onExit = { vm.disconnect() })
        }
        Spacer(Modifier.height(18.dp))
        SectionHeader("远程控制台", "非交互式命令会话，输出逐条显示")
        Spacer(Modifier.height(9.dp))
        TerminalTile(
            title = "Fastboot 控制台", subtitle = "getvar、重启、oem / flashing 文本命令；raw 文件刷写请走「刷写」页",
            icon = Icons.Rounded.Bolt, color = Amber,
            status = when { state.demoMode -> "演示输出"; c?.mode == ConnectionMode.FASTBOOT -> "已连接"; else -> "未连接" },
            active = c?.mode == ConnectionMode.FASTBOOT || state.demoMode,
            onClick = { onOpenTerminal(ProtocolKind.FASTBOOT) },
        )
        Spacer(Modifier.height(10.dp))
        TerminalTile(
            title = "ADB Shell 控制台", subtitle = "读取系统属性、运行非交互 shell 命令与重启；首次需在设备上授权主机公钥",
            icon = Icons.Rounded.Terminal, color = Violet,
            status = when { state.demoMode -> "演示输出"; c?.mode == ConnectionMode.ADB -> "已连接"; else -> "未连接" },
            active = c?.mode == ConnectionMode.ADB || state.demoMode,
            onClick = { onOpenTerminal(ProtocolKind.ADB) },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Usb, color = Cyan,
            title = "无线 ADB 连接（IP:端口）",
            subtitle = "支持 Android 11+ 配对码（TLS/SPAKE2）或旧式 IP:5555 直连；配对后可安装 APK",
            enabled = !state.isBusy,
            onClick = { showWirelessAdb = true },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Download, color = Cyan,
            title = "安装 APK 到另一台设备",
            subtitle = if (c?.mode == ConnectionMode.ADB)
                "从链接或本地 APK 安装；流式 / 推送 pm / 静默代理，另有 ADB root 自检"
            else "需先连接 ADB 设备（USB 或已配对无线）；支持链接与本地 APK",
            enabled = !state.isBusy,
            onClick = { showAdbInstall = true },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Description, color = Amber,
            title = "Root ADB 文件管理（正常启动后，非离线解密）",
            subtitle = if (c?.mode == ConnectionMode.ADB)
                "系统已用 TEE 解密 /data；需 Magisk 给 Shell 授权。查看/覆盖文本、删除单文件；不写 raw FBE，不递归删目录"
            else "先连接 ADB；依赖正常启动的 Android 和 Magisk su，不适用于 DA 深刷/未解密的 userdata",
            enabled = !state.isBusy,
            onClick = { showRootAdbFiles = true },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Usb, color = Mint,
            title = "安装 USB 调试守护模块（内置 Magisk ZIP）",
            subtitle = if (c?.mode == ConnectionMode.ADB)
                "已连接 ADB：把 v2 ZIP 交给 Magisk 安装，重启后由模块 service.sh 守护（不刷 Boot 的备选路径）"
            else "先连接已 root 的 ADB 设备；模块由 Magisk 安装到 /data/adb/modules，重启生效",
            enabled = !state.isBusy,
            onClick = { vm.installAdbGuardModule() },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Shield, color = Cyan,
            title = "Shizuku 激活与授权",
            subtitle = "申请 Shizuku API 权限；root 身份的 Shizuku 可通过 IUsbManager 直接授予 USB 权限",
            enabled = !state.isBusy,
            onClick = { showShizuku = true },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Shield, color = Amber,
            title = "USB 弹窗自动点击（无障碍）",
            subtitle = "自动点击系统 USB 授权弹窗的“允许/确定”，减少 Preloader 窗口被权限弹窗耗掉的时间",
            enabled = true,
            onClick = { showUsbAutoClick = true },
        )
        Spacer(Modifier.height(20.dp))
        SectionHeader("镜像修补（DA 深刷）", "读取 → 解包检查 → 修补 → 重新打包复核 → 备份写入 → 回读")
        Spacer(Modifier.height(9.dp))
        ToolRow(
            icon = Icons.Rounded.Science, color = Mint,
            title = "一键 Root（Magisk 修补 Boot）",
            subtitle = if (state.daReady) "注入 Magisk v31 与 PREINIT 配置；自动下载 Magisk v31.0、InstallerX 并安装为普通用户应用，自动开启 Zygisk，持续安装模块与 LSPosed"
            else "需要先进入 DA 深刷并读取分区；解包、注入 Root、备份、写入、回读",
            enabled = state.daReady && !state.isBusy,
            onClick = { showRootBoot = true },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Terminal, color = Cyan,
            title = "一键强制 USB ADB + 无线端口 5555",
            subtitle = if (state.daReady) "与一键 Root 同源：Magisk v31 + PREINIT + ADB Guard v3.2；自动下载并以普通用户应用安装 Magisk 31.0、InstallerX，开启 Zygisk、安装 LSPosed"
            else "需要先进入 DA 深刷并读取分区；此按钮现会执行 Root Boot 修补并内置模块 ZIP",
            enabled = state.daReady && !state.isBusy,
            onClick = { showForceAdbBoot = true },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Usb, color = Mint,
            title = "Meta Boot 开启 ADB 并重启（不改 Boot）",
            subtitle = if (state.daReady) "通过 DA Extensions 的 SET_META_BOOT_MODE(USB)+BOOT_TO；若成功设备以 ADB 重新枚举，不需要刷 Boot/vendor_boot（取决于 DA 支持）"
            else "需要 DA Extensions 已成功加载；这是QQ好友 mtkclient-rs 的 Meta ADB 路径，失败会明确报告不支持",
            enabled = state.daReady && !state.isBusy,
            onClick = { vm.enableMetaAdbAndReboot() },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Shield, color = Amber,
            title = "LK patch · 第一屏隐藏解锁警告",
            subtitle = if (state.daReady) "移植 lkpatcher 规则，补齐此前完全缺失的 LK 修补入口；先备份后写入并回读"
            else "需要先进入 DA 深刷并读取分区；隐藏 Orange / Red / dm-verity 等已命中警告",
            enabled = state.daReady && !state.isBusy,
            onClick = { showLkPatch = true },
        )
        Spacer(Modifier.height(20.dp))
        SectionHeader("OTA 与批量刷写", "按真实分区名匹配；先入队核对，再由你确认写入")
        Spacer(Modifier.height(9.dp))
        ToolRow(
            icon = Icons.Rounded.Download, color = Cyan,
            title = "OTA / ZIP 下载、检测与解包",
            subtitle = if (state.daReady) "链接下载 · PK 魔数识别任意后缀 · 完整/差分/包类型检查 · scatter 或分区名匹配 · 默认保留 userdata · 入队不自动刷"
            else "需要先进入 DA 深刷并读取分区；支持完整 raw 镜像包，拒绝增量/payload.bin/recovery-script 包",
            enabled = !state.isBusy,
            onClick = { showOtaDownload = true },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Upload, color = Mint,
            title = "文件夹 / ZIP 全分区批量入队",
            subtitle = if (state.daReady) "按文件名匹配 GPT / 自定义分区；.img/.bin 全刷入队列；ZIP 无需后缀 · 默认跳过 userdata"
            else "需要先进入 DA 深刷并读取分区表；可匹配自定义地址分区",
            enabled = !state.isBusy,
            onClick = { showBatchImport = true },
        )
        Spacer(Modifier.height(20.dp))
        SectionHeader("底层与安全", "比刷机更接近设备本体")
        Spacer(Modifier.height(9.dp))
        ToolRow(
            icon = Icons.Rounded.Memory, color = Mint, title = "BROM 内存调试",
            subtitle = if (memoryAvailable) "READ32 / WRITE32 原始内存字 · 需要 BROM / Preloader 握手"
            else "仅在真实 MTK BROM / Preloader 握手后可进入（演示模式不可用）",
            enabled = memoryAvailable, onClick = { showMemory = true },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Shield, color = Amber, title = "解锁分支说明",
            subtitle = "V3/V4 · 软哈希 / SEJ-SW / SEJ-V2 / HACC；校验通过并备份后才写入",
            enabled = true, onClick = { infoDialog = "unlock" },
        )
        Spacer(Modifier.height(20.dp))
        SectionHeader("诊断与帮助", "日志、指南与版本信息")
        Spacer(Modifier.height(9.dp))
        ToolRow(
            icon = Icons.Rounded.Description, color = Cyan, title = "操作日志",
            subtitle = "${state.logs.size} 条记录 · 协议握手、DA、读写与错误详情",
            enabled = true, onClick = { showLogs = true },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Info, color = Violet, title = "接入与使用指南",
            subtitle = "OTG、BROM 按键、DA / Fastboot / ADB、常见问题",
            enabled = true, onClick = { infoDialog = "guide" },
        )
        Spacer(Modifier.height(10.dp))
        ToolRow(
            icon = Icons.Rounded.Science, color = Mint, title = "关于 mtkclient-android",
            subtitle = "mtkclient-android · 正式版 ${BuildConfig.VERSION_NAME} · 参考实现、许可证与能力边界",
            enabled = true, onClick = { infoDialog = "about" },
        )
        Spacer(Modifier.height(18.dp))
        XsCard(contentPadding = PaddingValues(15.dp), radius = 21.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(Cyan.copy(alpha = 0.11f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Memory, null, tint = Cyan, modifier = Modifier.size(19.dp)) }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text("内置 DA 载荷", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("MTK_DA_V5.bin · 50 个 DA 条目 · 别名适配 MT8788 等", color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text("mtkclient-android · 为热爱折腾的人而做", color = TextMuted, fontSize = 10.sp, letterSpacing = 0.3.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        Spacer(Modifier.height(24.dp))
    }

    if (showLogs) LogsDialog(state, onDismiss = { showLogs = false }, onClear = { vm.clearLogs() })
    if (showMemory) MemoryDebugDialog(state, vm, onDismiss = { showMemory = false })
        if (showWirelessAdb) WirelessAdbDialog(vm, onDismiss = { showWirelessAdb = false })
        if (showShizuku) ShizukuAuthorizationDialog(onDismiss = { showShizuku = false })
        if (showUsbAutoClick) UsbAutoClickDialog(onDismiss = { showUsbAutoClick = false })
        if (showAdbInstall) AdbInstallDialog(state, vm, onDismiss = { showAdbInstall = false })
        if (showRootAdbFiles) RootAdbFilesDialog(state, vm, onDismiss = { showRootAdbFiles = false })
        if (showRootBoot) RootBootDialog(state, vm, onDismiss = { showRootBoot = false })
        if (showForceAdbBoot) ForceAdbBootDialog(state, vm, onDismiss = { showForceAdbBoot = false })
        if (showLkPatch) LkPatchDialog(state, vm, onDismiss = { showLkPatch = false })
        if (showOtaDownload) OtaDownloadDialog(state, vm, onDismiss = { showOtaDownload = false })
        if (showBatchImport) BatchFlashImportDialog(state, vm, onDismiss = { showBatchImport = false })
    when (infoDialog) {
        "guide" -> InfoDialog(title = "接入与使用指南", onDismiss = { infoDialog = null }) { GuideContent() }
        "unlock" -> InfoDialog(title = "解锁分支说明", onDismiss = { infoDialog = null }) { UnlockHelpContent() }
        "about" -> InfoDialog(title = "关于mtkclient-android", onDismiss = { infoDialog = null }) { AboutContent() }
    }
}

@Composable
private fun TerminalTile(
    title: String, subtitle: String, icon: ImageVector, color: Color, status: String, active: Boolean, onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp), color = Panel, border = BorderStroke(1.dp, Line.copy(alpha = 0.9f)),
    ) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = color, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (active) Tag(status, color) else Text(status, color = TextMuted, fontSize = 9.sp)
                }
                Spacer(Modifier.height(3.dp))
                Text(subtitle, color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
            }
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Rounded.ChevronRight, null, tint = TextMuted, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ToolRow(
    icon: ImageVector, color: Color, title: String, subtitle: String, enabled: Boolean, onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(20.dp), color = Panel, border = BorderStroke(1.dp, Line.copy(alpha = 0.85f)),
    ) {
        Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = if (enabled) 0.11f else 0.04f)),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = if (enabled) color else TextMuted.copy(alpha = 0.5f), modifier = Modifier.size(19.dp)) }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = if (enabled) TextPrimary else TextMuted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
            }
            if (enabled) Icon(Icons.Rounded.ChevronRight, null, tint = TextMuted, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun WirelessAdbDialog(vm: MtkForgeViewModel, onDismiss: () -> Unit) {
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("5555") }
    var pairingPort by remember { mutableStateOf("") }
    var pairingCode by remember { mutableStateOf("") }
    val portOk = port.toIntOrNull()?.let { it in 1..65535 } == true
    val pairing = pairingPort.isNotBlank() || pairingCode.isNotBlank()
    val pairingOk = pairingPort.toIntOrNull()?.let { it in 1..65535 } == true && pairingCode.isNotBlank()
    val ready = host.isNotBlank() && host.none { it.isWhitespace() || it == '/' } && portOk && (!pairing || pairingOk)
    XsDialog(
        title = if (pairing) "无线 ADB 配对并连接" else "无线 ADB 连接（IP:端口）",
        onDismiss = onDismiss,
        dismissText = "取消",
        confirmText = if (pairing) "配对并连接" else "直接连接",
        confirmEnabled = ready,
        confirmColor = Cyan,
        confirmContent = Ink,
        onConfirm = {
            onDismiss()
            if (pairing) vm.pairAndConnectWirelessAdb(host, pairingPort, pairingCode, port)
            else vm.connectWirelessAdb(host, port)
        },
    ) {
        Text(
            "手机与目标设备需在同一 Wi‑Fi / 局域网。Android 11+ 推荐使用系统「无线调试 → 使用配对码配对设备」：填写设备 IP、配对端口、6 位配对码，再填无线调试页面的连接端口。",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 19.sp,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = host, onValueChange = { host = it.trim() },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("设备 IP（例如 192.168.1.88）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = port,
            onValueChange = { port = it.filter { c -> c.isDigit() }.take(5) },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("连接 / 调试端口（旧式 tcpip 默认 5555）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "Android 11+ 配对（不用电脑，留空则走旧式直连）",
            color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(7.dp))
        OutlinedTextField(
            value = pairingPort, onValueChange = { pairingPort = it.filter { c -> c.isDigit() }.take(5) },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("配对端口（无线调试配对对话框里的端口）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = pairingCode, onValueChange = { pairingCode = it.filter { c -> c.isLetterOrDigit() }.take(12) },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("配对码（通常为 6 位数字，不会写入日志）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        )
        Spacer(Modifier.height(10.dp))
        WarningLine(
            "配对使用独立 TLS/SPAKE2 配对端口，连接使用调试端口，两者通常不同。首次通过 TCP 连接未配对设备时，仍需要在目标设备上允许本应用的 ADB 公钥；已配对或已授权的端口会直接复用持久主机密钥。",
            color = Cyan,
        )
    }
}

@Composable
private fun BaseInfoDialog(
    title: String, onDismiss: () -> Unit, footer: @Composable ColumnScope.() -> Unit = {},
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 24.dp), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f), shape = RoundedCornerShape(28.dp),
                color = PanelHigh, border = BorderStroke(1.dp, Line), tonalElevation = 0.dp,
            ) {
                Column(Modifier.padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Close, "关闭", tint = TextSecondary, modifier = Modifier.size(19.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    val bodyModifier = if (scrollable) {
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(end = 5.dp)
                    } else {
                        Modifier.weight(1f).fillMaxWidth().padding(end = 5.dp)
                    }
                    Column(bodyModifier, content = content)
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.padding(end = 4.dp), content = footer)
                }
            }
        }
    }
}

@Composable
private fun InfoDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BaseInfoDialog(
        title = title, onDismiss = onDismiss,
        footer = { XsPrimaryButton("知道了", onDismiss, modifier = Modifier.fillMaxWidth()) },
        content = content,
    )
}

@Composable
private fun LogsDialog(state: AppUiState, onDismiss: () -> Unit, onClear: () -> Unit) {
    BaseInfoDialog(
        title = "操作日志 · ${state.logs.size}",
        onDismiss = onDismiss,
        // The body is a LazyColumn; never wrap it in a verticalScroll parent (that produces
        // infinite height constraints and crashes immediately when the log dialog opens).
        scrollable = false,
        footer = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val context = LocalContext.current
                XsTextButton("导出日志", {
                    try {
                        val text = state.logs.joinToString("\n") {
                            "${formatClock(it.timestamp)} ${it.level.name} [${it.tag}] ${it.message}"
                        }
                        var copied = false
                        var savedPath: String? = null
                        runCatching {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("mtkclient-android 日志", if (text.length > 160_000) text.takeLast(160_000) else text))
                            copied = true
                        }
                        runCatching { savedPath = saveLogToDownloads(context, text) }
                        if (savedPath == null) {
                            // Fallback for unusual storage states: app-private external files.
                            runCatching {
                                val base = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
                                val dir = File(base, "MTKForge/logs")
                                dir.mkdirs()
                                val file = File(dir, "xuanshi-mtk-log-${System.currentTimeMillis()}.txt")
                                file.writeText(text)
                                savedPath = file.absolutePath
                            }
                        }
                        val clipped = text.length > 160_000
                        val msg = when {
                            copied && savedPath != null && clipped -> "完整日志已保存到 ${savedPath}；剪贴板只包含最近 160000 字符"
                            copied && savedPath != null -> "日志已复制到剪贴板，并保存到 ${savedPath}"
                            copied -> "日志已复制到剪贴板"
                            savedPath != null -> "日志已保存到 $savedPath"
                            else -> "日志导出失败，请查看是否有可用存储空间"
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    } catch (e: Throwable) {
                        // Never let log export crash the app; show the failure instead.
                        runCatching { Toast.makeText(context, "日志导出失败：${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show() }
                    }
                }, color = Mint, enabled = state.logs.isNotEmpty())
                XsTextButton("清空日志", onClear, color = Coral, enabled = state.logs.isNotEmpty())
                Spacer(Modifier.weight(1f))
                XsPrimaryButton("关闭", onDismiss, modifier = Modifier.width(110.dp))
            }
        },
    ) {
        if (state.logs.isEmpty()) {
            Text("暂无日志。连接设备并开始握手、读取分区或执行命令后，协议活动会显示在这里。", color = TextMuted, fontSize = 12.sp, lineHeight = 19.sp, modifier = Modifier.padding(vertical = 32.dp))
        } else {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                items(state.logs.reversed(), key = { it.id }) { entry ->
                    LogRow(entry)
                    Surface(color = Line.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth().height(1.dp)) {}
                }
            }
        }
    }
}

/**
 * Saves the complete log as a real TXT file in the public Downloads folder.
 * API 29+ uses MediaStore (no storage permission needed, visible in the file manager under
 * Download/mtkclient-android日志). Android 8–9 uses the legacy public Downloads directory.
 * Returns a user-visible relative path, or throws when no public location is writable.
 */
private fun saveLogToDownloads(context: Context, text: String): String {
    val name = "xuanshi-mtk-log-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.txt"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/mtkclient-android日志")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("系统没有返回日志文件位置")
        try {
            resolver.openOutputStream(uri)?.use { output ->
                output.write(text.toByteArray(Charsets.UTF_8))
                output.flush()
            } ?: throw IllegalStateException("无法打开日志输出流")
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return "下载/mtkclient-android日志/$name"
    }
    @Suppress("DEPRECATION")
    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "mtkclient-android日志")
    if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("无法创建下载目录")
    val file = File(dir, name)
    file.writeText(text)
    return file.absolutePath
}

@Composable
private fun LogRow(entry: LogEntry) {
    val color = logColor(entry.level)
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.Top) {
        Text(formatClock(entry.timestamp), color = TextMuted, fontSize = 9.sp, fontFamily = Mono, modifier = Modifier.width(54.dp).padding(top = 1.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tag(entry.tag, color)
                Text(entry.level.name, color = color.copy(alpha = 0.8f), fontSize = 8.sp, fontFamily = Mono, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            Text(entry.message, color = TextSecondary, fontSize = 11.sp, lineHeight = 17.sp)
        }
    }
}

@Composable
private fun HelpHeading(text: String) {
    Text(text, color = Mint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
}

@Composable
private fun HelpPara(text: String) {
    Text(text, color = TextSecondary, fontSize = 12.sp, lineHeight = 19.sp, modifier = Modifier.padding(bottom = 3.dp))
}

@Composable
private fun GuideContent() {
    HelpHeading("1 · 连接前准备")
    HelpPara("Android 手机需要支持 USB Host / OTG。使用能传数据的 USB 线；若使用 OTG 转接头，请确认另一台 MTK 设备能获得足够供电。连接前关闭其他占用 USB 的刷机工具。")
    HelpHeading("2 · 进入 BROM / Preloader")
    HelpPara("BROM：另一台设备关机后，按住音量上或音量下（部分机型需两键或全部实体键）再插入 USB。Preloader：关机后直接插入 USB，部分机型需要特定按键组合。不同厂商的按键可能不同。")
    HelpPara("应用在监听模式下收到 USB 接入后会请求访问权限；首次弹出授权窗口请点允许。如果握手窗口错过，请重新插拔或再次关机后重试。")
    HelpHeading("3 · 握手并进入 DA 深刷")
    HelpPara("握手只读取芯片平台、HW/SW 版本、BROM 版本与安全保护位，不写入设备。之后点「进入 DA 深刷」，应用会用内置 MTK_DA_V5.bin 上传 DA1、启动 XFlash 环境，再发送 DA2。")
    HelpPara("内置载荷是 XFlash V5 二进制 DA，共 50 个 DA 条目。BootROM 报告的是 SoC 硬件码，部分型号与 DA 表码不同：例如 MT8788 / MT6771 的 0x0788 会映射到 DA 码 0x6771，MT8768T / MT6765 的 0x0766 会映射到 0x6765。应用按映射后的 DA 码查表，并将表内原始区域索引 0 归一化为 DA1 区域 1 / DA2 区域 2。最高平台到 MT6893。BROM 模式需要 EMI：应用优先使用你选择的 preloader，否则按 DA1 读取的存储 CID 从内置 25 个 Preloader 自动匹配；其中已内置本机的 preloader_tb8788p1_64_wifi_k419.bin，并按 eMMC CID 前缀 3201014D4D433235 精确绑定，同样设备会自动选用。匹配不到会安全停止并提示改用 Preloader 模式。")
    HelpPara("安全保护：应用会读取目标配置并显示 SBC / SLA / DAA 等位。当前版本不包含任何芯片的 BROM/DA 漏洞载荷或签名绕过；设备要求认证、SLA 或 DAA 时会上传失败并保持可读错误。")
    HelpHeading("4 · 分区、备份与写入")
    HelpPara("进入 DA 后，应用从 eMMC / UFS 的用户区读取 GPT；如果 GPT 不可用，会尝试 MediaTek PMT v3。分区读取、备份和写入都是按绝对偏移的原始块操作。")
    HelpPara("备份保存在公共目录 内部存储/Documents/MTKForge/backups/<时间>/，每个镜像附 SHA-256 与 manifest.json；文件管理器进入内部存储 → Documents → MTKForge → backups 即可查看。旧版位于 Android/data 与 Android/media 的备份会在授权后自动迁移。公共目录不会随卸载应用删除，重要备份仍建议另存到电脑或云盘。")
    HelpPara("写入支持 raw 镜像（.img / .bin），镜像不得大于目标分区；不足 512 字节对齐的尾部由 DA 写 0 补齐。Android sparse 镜像不会被展开。写 boot、vbmeta、preloader、super 等关键分区前请先备份。")
    HelpHeading("5 · 免清数据解锁实验分支")
    HelpPara("解锁页会读取并验证 seccfg V3 与 V4：V4 依次尝试明文 SHA-256、SEJ-SW AES-256、SEJ-V2 AES-128/XOR、HACC（DA Extensions 可用时）以及本机已知 SEJ 配置；V3 使用解密后的 AND_SECCFG_v 结构与匹配到的加密算法重签。只有原摘要/加密段验证通过才允许写入，操作前自动保存原始窗口，写入后回读，失败时尝试写回。日志会打印 version/hashMode/lockState/hashVerified/canUnlock。")
    HelpPara("它仍不是“万能强解”：未知算法/密钥/布局、需要 DAA/SLA/SBC 认证的 DA、DA v6 / XML 平台、NAND/NOR，以及依赖 RPMB 或厂商额外校验的机型可能无法解锁或无法启动；本版不绕过 BROM/DA 漏洞。即使 seccfg 变为 UNLOCKED，部分厂商仍可能拒绝。仅在可恢复的设备上尝试。")
    HelpHeading("6 · Fastboot 与 ADB")
    HelpPara("Fastboot：连接后读取 getvar all 并显示槽位、BL 解锁状态、安全启动等。控制台接受 getvar、reboot、oem、flashing、erase 等文本命令；flash 文件需在「刷写」页用 raw 镜像快速刷写卡片。连接 DA、Fastboot 或 ADB 后，首页设备卡片会显示「重启到其他模式」：DA 优先写 misc，真机没有 misc 时回退写 para 起始的 Android bootloader_message（boot-fastboot / boot-recovery / 清除），再发送刷机匣验证过的 28 字节 DA V5 系统重启帧，可重启到系统 / Fastboot / Fastbootd / Recovery / 关机。Fastboot 目标走 boot-fastboot → Fastbootd → reboot-bootloader 两段；若 LK 直接进入 Fastboot，则停在 Bootloader。Fastboot 与 ADB 可重启到系统 / Fastboot / Fastbootd / Recovery。重启会断开 USB，应用会自动监听重新枚举。")
    HelpPara("ADB：使用 Kadb 直接连接 adbd，主机密钥持久化在应用私有目录。Android 11+ 可在无线 ADB 对话框填写配对端口和配对码完成 TLS/SPAKE2 配对；旧式 tcpip 端口（如 5555）可直接连接。控制台为非交互式 shell；APK 安装支持链接/本地文件、流式、推送 pm 与 Shell 静默代理。首次连接仍需在目标设备允许调试公钥，除非目标端已被修补为免授权。")
    HelpHeading("7 · 常见问题")
    HelpPara("握手失败：确认按键组合与时机、换一条数据线、确认 USB 权限；部分系统需要关闭 USB 调试占用或重启 OTG。")
    HelpPara("DA 上传失败：可能是安全保护位（DAA / SLA / SBC）、DA 版本不匹配、缺少 preloader EMI、或设备要求认证。请查看「操作日志」。")
    HelpPara("分区为空：设备可能使用尚未支持的专有布局，或当前会话并未真正切到 DA。刷新分区表并检查日志；仍失败时请停止写入。")
    HelpHeading("8 · 风险提示")
    HelpPara("刷机、解锁和原始内存写入都可能让设备无法启动或丢失数据。请先准备对应机型的完整刷机包与硬件救砖方案，保持供电与数据线稳定，不要在写入过程中锁屏或切换应用。")
}

@Composable
private fun UnlockHelpContent() {
    HelpHeading("当前实现范围")
    HelpPara("seccfg V4：解析 magic=0x4D4D4D4D、版本、声明长度、lock_state、dm_verity_state、sboot_runtime、endflag，并验证 size-0x20 处的摘要。支持明文 SHA-256、SEJ-SW AES-256（默认 key 或从 Preloader 提取的 key）、SEJ-V2 AES-128/XOR、HACC 硬件签名的 V3/V4 组合，以及本机已知 SEJ 硬件配置。V3：解析 0x1860 布局，匹配到原加密算法后修改解锁状态并重签名。")
    HelpPara("通用分支把 lock_state 从 LOCKED(1) 改为 UNLOCKED(3)、dm_verity_state 改为 1 并保留 sboot_runtime；已知 SEJ 硬件配置按本机原配置重放。只改 seccfg 对应窗口，不触碰 userdata。操作前备份，写入后回读验证，失败时尝试回滚。")
    HelpHeading("为什么不是“万能强解”")
    HelpPara("mtkclient 等工具在部分新设备上还会使用逐芯片的 BROM / DA 漏洞载荷、SLA 私钥表等。本版本是独立 Kotlin 实现，做 XFlash V5 下能验证的 seccfg 分支；HACC 需要匹配的 DA Extensions/芯片 SEJ 寄存器，SEJ-SW key 需要对应 Preloader。DA v6 / XML、SLA/DAA/SBC 绕过、RPMB 与厂商额外校验不在范围内。")
    HelpPara("遇到未知版本、无法验证的哈希、缺失 seccfg 或厂商专有结构时，解锁页会显示原因并禁止写入。若日志显示 HACC/SEJ 未匹配，请保留原始 seccfg 与完整诊断日志，不要强行写一个伪造哈希。")
    HelpHeading("操作安全")
    HelpPara("只有检测显示哈希校验通过且 lock_state=LOCKED 时才启用解锁按钮。建议先完成“OEM 解锁（FRP）”写入并重启确认开发者选项中的 OEM 解锁已开启。写入前自动保存原始 seccfg；回读不符合预期时尝试写回原结构。仍建议先备份 boot、vbmeta、preloader、proinfo、nvram、nvdata、persist 等关键分区，并准备可救砖的完整固件。")
    HelpPara("部分厂商使用 RPMB 或额外校验来保存锁状态。即使 seccfg 已变为 UNLOCKED，也可能无效、回锁或无法开机；这类差异无法通过当前分支保证。")
}

@Composable
private fun AboutContent() {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(8.dp))
        BrandMark(68.dp)
        Spacer(Modifier.height(10.dp))
        Text("mtkclient-android", color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("mtkclient-android · 正式版 v${BuildConfig.VERSION_NAME}", color = Mint, fontSize = 10.sp, fontFamily = Mono, letterSpacing = 0.8.sp)
        Spacer(Modifier.height(14.dp))
    }
    Text("一个把 BROM / Preloader / DA 深刷、GPT 分区读写、原始备份、实验性 seccfg 解锁，以及 Fastboot / ADB 会话放进同一部 Android 手机的 USB Host 工具箱。", color = TextSecondary, fontSize = 12.sp, lineHeight = 19.sp)
    HelpHeading("能力清单")
        HelpPara("• MTK BootROM / Preloader：USB 扫描、握手、芯片与安全位识别、READ32 / WRITE32 内存调试。\n• DA 深刷：内置 XFlash V5 组合 DA、DA1 / DA2 上传、eMMC / UFS 识别、GPT / PMT v3、分区读写/备份/批量刷写。\n• 解锁：seccfg V3/V4 的 SHA-256 / SEJ-SW / SEJ-V2 / HACC / 已知配置分支，校验通过后备份写入并回读。\n• 镜像修补：一键 Root 与“一键强制 USB ADB + 无线端口 5555”同源：Magisk v31 + 自动推断的 PREINITDEVICE（已有配置优先保留）+ ADB Guard v3.2 + Framework Guard + overlay.d 根服务。Boot 保持轻量，由 root 守护从官方 Magisk APK 解出 /data/adb/magisk，使模块与 su 脱离 Magisk APP 也能初始化。Magisk APP 与 InstallerX-Revived 26.09 由 root 侧 PackageInstaller 正常安装为 /data/app 用户应用（不走被固件拦截的 shell 安装，也绝不把 Magisk 装成系统应用）；自动开启 Zygisk；LSPosed v2.2.1 连续下载安装直到完成。\n• Fastboot：getvar、原始镜像 download+flash、重启、erase 与文本终端命令。\n• ADB：Kadb 主机、持久密钥、USB/无线连接、Android 11+ 配对码 TLS/SPAKE2、APK 流式/推送/静默代理安装、ADB root 自检。")
    HelpHeading("协议参考与许可证")
    HelpPara("BROM / XFlash / seccfg 结构参考 bkerler/mtkclient（GPL-3.0，https://github.com/bkerler/mtkclient）及其公开文档；ADB 公钥格式与 AUTH 流程参考 AOSP 与 adb_shell 的公开实现；Fastboot / ADB 传输为本项目的独立 Kotlin 实现。")
    HelpPara("内置 MTK_DA_V5.bin 来自 mtkclient 的 Loader 目录，版权归 MediaTek 等原权利人所有。项目源代码及衍生实现按 GPL-3.0 发布，详见项目根目录的 LICENSE 与 THIRD_PARTY_NOTICES.md。")
    HelpHeading("已知边界")
    HelpPara("• 仅支持 XFlash V5 二进制 DA；DA v6 / XML 及 NAND / NOR 存储未实现。\n• 不包含 BROM/DA 漏洞载荷，不绕过 DAA / SLA / SBC / 签名校验；解锁覆盖多个 seccfg 算法分支，但不能保证所有 MTK 机型。\n• Fastboot 不支持 Android sparse；网络 Fastboot 未实现。\n• Boot 修补只处理 boot / init_boot 的 ramdisk；GKI vendor_boot、无 ramdisk 镜像及只读 system/vendor 属性的强制覆盖不在保证范围。\n• LK 使用 lkpatcher 的 6 条固定特征规则；未命中的 ROM 不会强行改写，不能保证所有 MTK 机型。\n• 当前构建通过 JVM 单元测试、离线真实 LK / vbmeta / Boot 样本与编译检查；没有在所有宣称芯片上实机验证 Root、ADB 配对或安装。首次使用请先备份。")
    HelpHeading("隐私")
    HelpPara("应用不包含遥测、不上传设备数据、日志或分区镜像。INTERNET 权限用于你主动输入的下载链接，以及设备端 Boot 守护自动获取公开的官方 Magisk v31.0 APK 和 LSPosed v2.2.1（均校验固定 SHA-256）；下载经官方 GitHub 或公开传输镜像，校验不通过不会安装。配对码不写入日志，ADB 主机私钥保存在应用私有目录。Boot 守护的进度日志在设备 /data/local/tmp/xuanshi_provision.log，不含账号或密钥。日志导出到公共下载目录，备份保存在公共目录 内部存储/Documents/MTKForge/backups。备份需要用户授予“所有文件访问”权限；卸载应用不会删除该公共目录，重要备份仍建议另存到电脑或云盘。")
}

@Composable
private fun MemoryDebugDialog(state: AppUiState, vm: MtkForgeViewModel, onDismiss: () -> Unit) {
    var address by rememberSaveable { mutableStateOf("0xA01C0108") }
    var count by rememberSaveable { mutableStateOf("4") }
    var words by rememberSaveable { mutableStateOf("0x00000000") }
    var allowWrite by remember { mutableStateOf(false) }
    val md = state.memoryDebug
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 24.dp), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f), shape = RoundedCornerShape(28.dp),
                color = PanelHigh, border = BorderStroke(1.dp, Line), tonalElevation = 0.dp,
            ) {
                Column(Modifier.padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("BROM 内存调试", color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Tag("高阶 · 高风险", Coral)
                        IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Close, "关闭", tint = TextSecondary, modifier = Modifier.size(19.dp))
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(end = 5.dp),
                    ) {
                        Text("通过 BROM 命令直接读写 32 位内存字，仅在真实握手后的 BROM / Preloader 会话中可用。应用不会自动写寄存器；每次写入都会回读显示。", color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                        Spacer(Modifier.height(11.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            OutlinedTextField(
                                value = address, onValueChange = { address = it },
                                modifier = Modifier.weight(1.35f), singleLine = true,
                                label = { Text("地址（hex）", fontSize = 10.sp) },
                                textStyle = androidx.compose.ui.text.TextStyle(color = TextPrimary, fontFamily = Mono, fontSize = 13.sp),
                                shape = RoundedCornerShape(14.dp), colors = xsFieldColors(),
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                            )
                            OutlinedTextField(
                                value = count, onValueChange = { count = it.filter { c -> c.isDigit() }.take(3) },
                                modifier = Modifier.weight(0.8f), singleLine = true,
                                label = { Text("字数 1–256", fontSize = 10.sp) },
                                textStyle = androidx.compose.ui.text.TextStyle(color = TextPrimary, fontFamily = Mono, fontSize = 13.sp),
                                shape = RoundedCornerShape(14.dp), colors = xsFieldColors(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = words, onValueChange = { words = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("写入字：32 位十六进制，逗号或空格分隔", fontSize = 10.sp) },
                            textStyle = androidx.compose.ui.text.TextStyle(color = TextPrimary, fontFamily = Mono, fontSize = 12.sp, lineHeight = 18.sp),
                            shape = RoundedCornerShape(14.dp), colors = xsFieldColors(), minLines = 2, maxLines = 4,
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = allowWrite, onCheckedChange = { allowWrite = it },
                                colors = CheckboxDefaults.colors(checkedColor = Coral, checkmarkColor = Color(0xFF280808), uncheckedColor = TextMuted),
                            )
                            Text("我理解 WRITE32 可能立即导致死机、重启或数据损坏，仍要启用写入。", color = TextSecondary, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(9.dp))
                        Surface(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp),
                            shape = RoundedCornerShape(15.dp), color = Ink, border = BorderStroke(1.dp, Line),
                        ) {
                            Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (md.running) {
                                        CircularProgressIndicator(Modifier.size(12.dp), color = Mint, strokeWidth = 1.5.dp)
                                        Spacer(Modifier.width(7.dp))
                                    }
                                    Text(
                                        if (md.running) "正在与 BROM 交换数据…" else if (md.result.isEmpty()) "结果" else if (md.error) "错误" else "内存内容",
                                        color = if (md.error) Coral else TextMuted, fontSize = 9.sp, fontFamily = Mono, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp,
                                    )
                                }
                                Spacer(Modifier.height(7.dp))
                                Text(
                                    md.result.ifEmpty { "读取结果将在这里显示。\n建议从 SoC 只读状态寄存器或已知 SRAM 地址开始；不要写系统控制寄存器。" },
                                    color = if (md.error) Coral.copy(alpha = 0.9f) else TextSecondary,
                                    fontFamily = Mono, fontSize = 10.sp, lineHeight = 16.sp,
                                )
                            }
                        }
                        Spacer(Modifier.height(7.dp))
                        Text("常用操作是 READ32。WRITE32 为专家调试入口，写入前会强制勾选风险确认；操作失败通常意味着地址无效、看门狗已触发或设备已断开。", color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        XsSecondaryButton("读取", { vm.readMemory(address, count) }, Modifier.weight(1f), enabled = !md.running && address.isNotBlank(), icon = Icons.Rounded.Download)
                        XsPrimaryButton("写入并回读", { vm.writeMemory(address, words) }, Modifier.weight(1f), enabled = allowWrite && !md.running, icon = Icons.Rounded.Upload, container = Coral, contentColor = Color(0xFF280808))
                    }
                }
            }
        }
    }
}
