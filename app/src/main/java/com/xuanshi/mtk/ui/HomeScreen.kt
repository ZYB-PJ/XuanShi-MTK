package com.xuanshi.mtk.ui

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xuanshi.mtk.MtkForgeViewModel
import com.xuanshi.mtk.model.AppUiState
import com.xuanshi.mtk.model.ConnectedUi
import com.xuanshi.mtk.model.ConnectionMode
import com.xuanshi.mtk.model.LogEntry
import com.xuanshi.mtk.model.LogLevel
import com.xuanshi.mtk.model.ProtocolKind
import com.xuanshi.mtk.model.RebootTarget
import com.xuanshi.mtk.model.UsbDeviceUi
import com.xuanshi.mtk.ui.theme.Amber
import com.xuanshi.mtk.ui.theme.Coral
import com.xuanshi.mtk.ui.theme.Cyan
import com.xuanshi.mtk.ui.theme.Line
import com.xuanshi.mtk.ui.theme.Mint
import com.xuanshi.mtk.ui.theme.Mono
import com.xuanshi.mtk.ui.theme.OnMint
import com.xuanshi.mtk.ui.theme.Panel
import com.xuanshi.mtk.ui.theme.PanelHigh
import com.xuanshi.mtk.ui.theme.TextMuted
import com.xuanshi.mtk.ui.theme.TextPrimary
import com.xuanshi.mtk.ui.theme.TextSecondary
import com.xuanshi.mtk.ui.theme.Violet

@Composable
fun HomeScreen(
    state: AppUiState,
    vm: MtkForgeViewModel,
    onNavigateTab: (Int) -> Unit,
    onOpenTerminal: (ProtocolKind) -> Unit,
) {
    var showDaDialog by remember { mutableStateOf(false) }
    val c = state.connected
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BrandMark(38.dp)
            Spacer(Modifier.width(10.dp))
            Column {
            Text("mtkclient-android", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp)
                Text("XUANSHI FLASH TOOLKIT", color = TextMuted, fontSize = 8.sp, fontFamily = Mono, letterSpacing = 1.1.sp)
            }
            Spacer(Modifier.weight(1f))
            StatusPill(
                if (state.listening) "监听中" else "USB HOST",
                if (state.listening) Mint else TextSecondary,
                pulse = state.listening,
                icon = if (state.listening) null else Icons.Rounded.Usb,
            )
        }
        Spacer(Modifier.height(18.dp))

        HeroCard(state, vm)
        Spacer(Modifier.height(16.dp))

        if (state.devices.isNotEmpty()) {
            SectionHeader("USB 设备", "点按即可连接；未授权的设备会先请求访问权限", trailingText = "刷新", onTrailingClick = { vm.scanNow() })
            Spacer(Modifier.height(9.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(state.devices, key = { it.deviceName }) { device ->
                    DeviceChip(device, active = device.deviceName == c?.deviceName, onClick = { vm.connectDevice(device.deviceName) })
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        if (c != null) {
            ConnectedCard(
                connected = c,
                vm = vm,
                onEnterDa = { showDaDialog = true },
                onNavigateTab = onNavigateTab,
                onOpenTerminal = onOpenTerminal,
            )
            Spacer(Modifier.height(18.dp))
        }

        SectionHeader("协议通道", "四条通道，一块屏幕接管")
        Spacer(Modifier.height(10.dp))
        ProtocolGrid(
            state = state,
            onOpenTerminal = onOpenTerminal,
            onNavigateTab = onNavigateTab,
            onEnterDa = { showDaDialog = true },
            onListen = { vm.toggleListening() },
        )
        Spacer(Modifier.height(18.dp))

        QuickGuideCard()
        Spacer(Modifier.height(18.dp))

        RecentLogs(state.logs, onViewAll = { onNavigateTab(4) })
        Spacer(Modifier.height(22.dp))
    }

    if (showDaDialog) {
        DaPrepareDialog(
            state = state, vm = vm,
            onDismiss = { showDaDialog = false },
            onStart = { uri, customDa, bundled ->
                showDaDialog = false
                vm.enterDa(uri, customDa, bundled)
            },
        )
    }
}

@Composable
private fun HeroCard(state: AppUiState, vm: MtkForgeViewModel) {
    val c = state.connected
    val shape = RoundedCornerShape(28.dp)
    Box(
        Modifier.fillMaxWidth().height(264.dp).clip(shape)
            .background(Brush.linearGradient(listOf(Color(0xFF172C1E), Color(0xFF0D1713), Color(0xFF0A100E))))
            .border(
                1.dp,
                Brush.linearGradient(listOf(Mint.copy(alpha = 0.42f), Line.copy(alpha = 0.6f), Color.Transparent)),
                shape,
            ),
    ) {
        Canvas(Modifier.matchParentSize()) {
            val center = Offset(size.width * 0.92f, size.height * 0.27f)
            val r = size.width * 0.54f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Mint.copy(alpha = 0.22f), Color.Transparent),
                    center = center, radius = r,
                ),
                radius = r, center = center,
            )
            for (fraction in listOf(0.16f, 0.28f, 0.43f)) {
                drawCircle(Mint.copy(alpha = 0.15f), radius = size.width * fraction, center = center, style = Stroke(1.dp.toPx()))
            }
            drawLine(Mint.copy(alpha = 0.15f), Offset(size.width * 0.62f, size.height * 0.12f), Offset(size.width * 0.86f, size.height * 0.83f), 1.dp.toPx())
            drawLine(Mint.copy(alpha = 0.12f), Offset(size.width * 0.82f, size.height * 0.1f), Offset(size.width * 0.98f, size.height * 0.62f), 1.dp.toPx())
            drawCircle(Mint.copy(alpha = 0.9f), 3.5.dp.toPx(), Offset(size.width * 0.69f, size.height * 0.34f))
            drawCircle(Cyan.copy(alpha = 0.85f), 2.5.dp.toPx(), Offset(size.width * 0.9f, size.height * 0.51f))
            drawCircle(Mint.copy(alpha = 0.55f), 2.dp.toPx(), Offset(size.width * 0.8f, size.height * 0.76f))
        }
        Column(Modifier.fillMaxSize().padding(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (c == null) "MTK / FASTBOOT / ADB" else if (c.demo) "DEMO SESSION" else "CONNECTED / ${c.mode.short}",
                    color = Mint, fontSize = 10.sp, fontFamily = Mono, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp,
                )
                Spacer(Modifier.weight(1f))
                StatusPill(if (state.demoMode) "LOCAL" else if (state.listening) "LISTENING" else "LOCAL · OTG", if (state.demoMode) Cyan else Mint, pulse = state.listening)
            }
            Spacer(Modifier.height(14.dp))
            if (c == null) {
                Text("直连底层\n掌控每一块分区", color = TextPrimary, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp)
                Spacer(Modifier.height(8.dp))
                Text("一条 USB 线：正常启动走 ADB / Fastboot，关机下载模式才走 BROM / Preloader / DA。", color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp)
            } else {
                Text(
                    if (c.demo) "演示设备" else c.attributes.firstOrNull()?.second ?: "USB 设备",
                    color = if (c.demo) Cyan else Mint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(5.dp))
                Text(c.displayName, color = TextPrimary, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(5.dp))
                Text(
                    if (c.demo) "静态示例分区与本地模拟流程" else c.attributes.drop(1).take(2).joinToString(" · ") { "${it.first} ${it.second}" },
                    color = TextSecondary, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                XsPrimaryButton(
                    text = when {
                        state.listening -> "停止监听"
                        c != null && !c.demo -> "扫描其他设备"
                        else -> "扫描并连接 USB"
                    },
                    onClick = { vm.toggleListening() },
                    icon = if (state.listening) Icons.Rounded.Stop else Icons.Rounded.Usb,
                    modifier = Modifier.weight(1f),
                )
                if (c == null || c.demo) {
                    XsSecondaryButton(
                        text = if (c?.demo == true) "退出演示" else "演示",
                        onClick = { if (c?.demo == true) vm.disconnect() else vm.enterDemo() },
                        modifier = Modifier.width(88.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                when {
                    state.demoMode -> "演示模式 · 所有操作仅本地模拟"
                    state.listening -> "正在监听 USB：普通 Android 请开启 USB 调试并授权；只有 MTK 下载模式才需关机按键插入"
                    c != null -> "保持数据线连接；切换模式需要重新枚举 USB 设备"
                    else -> "先点扫描并连接：普通手机走 ADB / Fastboot；MTK 深刷才需要关机进入 BROM / Preloader"
                },
                color = if (state.listening) Cyan else TextMuted, fontSize = 10.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DeviceChip(device: UsbDeviceUi, active: Boolean, onClick: () -> Unit) {
    val color = modeColor(device.mode)
    Surface(
        modifier = Modifier.width(246.dp).clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = Panel,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (active) Mint.copy(alpha = 0.55f) else Line),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) { Icon(if (device.protocol == ProtocolKind.MTK) Icons.Rounded.Memory else Icons.Rounded.Usb, null, tint = color, modifier = Modifier.size(19.dp)) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag(device.mode.short, color)
                    if (!device.granted) Text("待授权", color = Amber, fontSize = 9.sp)
                }
                Spacer(Modifier.height(4.dp))
                Text(device.displayName, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "%04X:%04X · %s".format(device.vendorId, device.productId, device.note),
                    color = TextMuted, fontSize = 9.sp, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            StatusDot(if (device.granted) Mint else Amber, size = 7.dp)
        }
    }
}

@Composable
private fun ConnectedCard(
    connected: ConnectedUi,
    vm: MtkForgeViewModel,
    onEnterDa: () -> Unit,
    onNavigateTab: (Int) -> Unit,
    onOpenTerminal: (ProtocolKind) -> Unit,
) {
    val color = modeColor(connected.mode)
    XsCard(glow = color, contentPadding = androidx.compose.foundation.layout.PaddingValues(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ModeBadge(connected.mode)
            Spacer(Modifier.width(8.dp))
            Text(connected.displayName, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            XsTextButton("断开", { vm.disconnect() }, color = TextSecondary)
        }
        Spacer(Modifier.height(12.dp))
        val pairs = connected.attributes.take(4)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            pairs.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    row.forEach { pair ->
                        Column(Modifier.weight(1f)) {
                            Text(pair.first, color = TextMuted, fontSize = 10.sp)
                            Spacer(Modifier.height(2.dp))
                            Text(pair.second, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        when {
            connected.canEnterDa -> {
                XsPrimaryButton(
                    "进入 DA 深刷 · 加载分区", onEnterDa,
                    modifier = Modifier.fillMaxWidth(), icon = Icons.Rounded.Memory,
                )
            }
            connected.hasDa && !connected.demo -> {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    XsSecondaryButton("刷新分区", { vm.refreshPartitions() }, Modifier.weight(1f))
                    XsPrimaryButton("管理分区", { onNavigateTab(1) }, Modifier.weight(1f), icon = Icons.Rounded.Storage)
                }
            }
            connected.mode == ConnectionMode.FASTBOOT -> {
                XsPrimaryButton("打开 Fastboot 终端", { onOpenTerminal(ProtocolKind.FASTBOOT) }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Terminal, container = Amber, contentColor = Color(0xFF251500))
            }
            connected.mode == ConnectionMode.ADB -> {
                XsPrimaryButton("打开 ADB Shell", { onOpenTerminal(ProtocolKind.ADB) }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Terminal, container = Violet, contentColor = Color(0xFF190D38))
            }
            connected.demo -> {
                XsPrimaryButton("管理演示分区", { onNavigateTab(1) }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Storage)
            }
        }
        if (!connected.demo && (connected.mode == ConnectionMode.DA || connected.mode == ConnectionMode.FASTBOOT || connected.mode == ConnectionMode.ADB)) {
            Spacer(Modifier.height(14.dp))
            Surface(color = Line.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth().height(1.dp)) {}
            Spacer(Modifier.height(10.dp))
            Text("重启到其他模式", color = TextMuted, fontSize = 10.sp)
            Spacer(Modifier.height(6.dp))
            val targets = when (connected.mode) {
                ConnectionMode.DA -> listOf(
                    RebootTarget.SYSTEM, RebootTarget.FASTBOOT, RebootTarget.FASTBOOTD,
                    RebootTarget.RECOVERY, RebootTarget.POWER_OFF,
                )
                ConnectionMode.FASTBOOT -> listOf(RebootTarget.SYSTEM, RebootTarget.FASTBOOTD, RebootTarget.RECOVERY)
                else -> listOf(RebootTarget.SYSTEM, RebootTarget.FASTBOOT, RebootTarget.FASTBOOTD, RebootTarget.RECOVERY)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                targets.forEach { target ->
                    SortChip(target.label, selected = false, onClick = { vm.rebootDevice(target) }, color = Amber)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (connected.mode == ConnectionMode.DA && targets.contains(RebootTarget.FASTBOOTD))
                    "重启会断开当前 USB 会话；DA 优先写 misc，没有 misc 的机型（如 ZPD1202）回退写 para 起始的 bootloader_message，再用已验证的系统重启帧。Fastboot 目标走 boot-fastboot → Fastbootd → reboot-bootloader；Fastbootd 目标直入则停止，先到 Fastboot 才补发 reboot-fastboot。"
                else "重启会断开当前 USB 会话，应用随后自动监听新模式的 USB 接入。",
                color = TextMuted, fontSize = 9.sp, lineHeight = 14.sp,
            )
        }
    }
}

@Composable
private fun ProtocolGrid(
    state: AppUiState,
    onOpenTerminal: (ProtocolKind) -> Unit,
    onNavigateTab: (Int) -> Unit,
    onEnterDa: () -> Unit,
    onListen: () -> Unit,
) {
    val c = state.connected
    val mtkConnected = c?.mode == ConnectionMode.BROM || c?.mode == ConnectionMode.PRELOADER || c?.mode == ConnectionMode.DA
    data class Tile(val title: String, val subtitle: String, val status: String, val color: Color, val icon: ImageVector, val onClick: () -> Unit)
    val tiles = listOf(
        Tile(
            title = "MTK 底层",
            subtitle = "BROM / Preloader 握手 · 内存调试",
            status = when {
                c?.canEnterDa == true -> "已握手"
                c?.mode == ConnectionMode.DA -> "DA 已就绪"
                state.listening -> "监听中"
                state.demoMode -> "演示可用"
                else -> "等待接入"
            },
            color = Mint, icon = Icons.Rounded.Memory,
            onClick = {
                when {
                    c?.canEnterDa == true -> onEnterDa()
                    c?.mode == ConnectionMode.DA -> onNavigateTab(1)
                    else -> onListen()
                }
            },
        ),
        Tile(
            title = "DA 深刷",
            subtitle = "读写分区 · 备份提取 · 镜像写入",
            status = when {
                state.daReady -> "分区可读写"
                c?.canEnterDa == true -> "可加载 DA"
                state.listening -> "监听中"
                else -> "需 BROM 会话"
            },
            color = Cyan, icon = Icons.Rounded.Storage,
            onClick = {
                when {
                    state.daReady -> onNavigateTab(1)
                    c?.canEnterDa == true -> onEnterDa()
                    else -> onListen()
                }
            },
        ),
        Tile(
            title = "Fastboot",
            subtitle = "getvar · 下载刷写 · 重启",
            status = when {
                c?.mode == ConnectionMode.FASTBOOT -> "已连接"
                state.demoMode -> "演示终端"
                else -> "打开控制台"
            },
            color = Amber, icon = Icons.Rounded.Bolt,
            onClick = { onOpenTerminal(ProtocolKind.FASTBOOT) },
        ),
        Tile(
            title = "ADB",
            subtitle = "设备属性 · 非交互式 Shell",
            status = when {
                c?.mode == ConnectionMode.ADB -> "已连接"
                state.demoMode -> "演示终端"
                else -> "打开控制台"
            },
            color = Violet, icon = Icons.Rounded.Terminal,
            onClick = { onOpenTerminal(ProtocolKind.ADB) },
        ),
    )
    Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                row.forEach { tile ->
                    val shape = RoundedCornerShape(20.dp)
                    Column(
                        Modifier.weight(1f).height(136.dp).clip(shape)
                            .background(Brush.linearGradient(listOf(PanelHigh, Panel)))
                            .border(1.dp, Line.copy(alpha = 0.9f), shape)
                            .clickable(onClick = tile.onClick).padding(14.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(tile.color.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center,
                            ) { Icon(tile.icon, null, tint = tile.color, modifier = Modifier.size(19.dp)) }
                            Spacer(Modifier.weight(1f))
                            StatusDot(tile.color, size = 6.dp)
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(tile.title, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Spacer(Modifier.height(2.dp))
                        Text(tile.subtitle, color = TextMuted, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.weight(1f))
                        Text(tile.status, color = tile.color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun QuickGuideCard() {
    XsCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), radius = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Science, null, tint = Cyan, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text("接入速查", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text("3 STEPS", color = TextMuted, fontSize = 8.sp, fontFamily = Mono, letterSpacing = 1.sp)
        }
        Spacer(Modifier.height(12.dp))
        val steps = listOf(
            Triple("01", "让设备进入下载模式", "关机后按住音量键插入 USB = BROM；直接插入 = Preloader。具体组合因机型而异。"),
            Triple("02", "连续监听并自动握手", "应用启动后默认每 300ms 扫描；接入后自动请求 USB 权限并重连。握手只会读取芯片与安全配置。"),
            Triple("03", "进入 DA，先备份再操作", "在终端加载 DA 后可查看分区；批量备份关键分区，再写镜像或尝试解锁。"),
        )
        steps.forEachIndexed { index, (head, _, body) ->
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.width(28.dp).height(22.dp).clip(RoundedCornerShape(7.dp)).background(Mint.copy(alpha = 0.11f)),
                    contentAlignment = Alignment.Center,
                ) { Text(head, color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = Mono) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(body, color = TextSecondary, fontSize = 11.sp, lineHeight = 17.sp)
                }
            }
            if (index < steps.lastIndex) Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun RecentLogs(logs: List<LogEntry>, onViewAll: () -> Unit) {
    SectionHeader("最近活动", "实时协议日志", trailingText = "全部日志", onTrailingClick = onViewAll)
    Spacer(Modifier.height(9.dp))
    XsCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(15.dp), radius = 20.dp) {
        val recent = logs.takeLast(4).reversed()
        if (recent.isEmpty()) {
            Text("暂无活动。连接设备后，这里会出现协议握手、分区读取与写入记录。", color = TextMuted, fontSize = 11.sp, lineHeight = 17.sp)
        } else {
            recent.forEachIndexed { index, entry ->
                Row(verticalAlignment = Alignment.Top) {
                    Text(formatClock(entry.timestamp), color = TextMuted, fontSize = 9.sp, fontFamily = Mono, modifier = Modifier.width(56.dp).padding(top = 1.dp))
                    Box(Modifier.padding(top = 5.dp)) { StatusDot(logColor(entry.level), size = 6.dp) }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "[${entry.tag}] ${entry.message.replace('\n', ' ')}",
                        color = if (entry.level == LogLevel.ERROR) Coral.copy(alpha = 0.9f) else TextSecondary,
                        fontSize = 10.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                }
                if (index < recent.lastIndex) Spacer(Modifier.height(9.dp))
            }
        }
    }
}

fun logColor(level: LogLevel): Color = when (level) {
    LogLevel.INFO -> TextSecondary
    LogLevel.OK -> Mint
    LogLevel.WARN -> Amber
    LogLevel.ERROR -> Coral
    LogLevel.RX -> Cyan
    LogLevel.TX -> Violet
}

@Composable
private fun DaPrepareDialog(
    state: AppUiState, vm: MtkForgeViewModel, onDismiss: () -> Unit,
    onStart: (Uri?, Uri?, String?) -> Unit,
) {
    var preloader by remember { mutableStateOf<com.xuanshi.mtk.model.PickedFile?>(null) }
    var customDa by remember { mutableStateOf<com.xuanshi.mtk.model.PickedFile?>(null) }
    var bundledName by remember { mutableStateOf<String?>(null) }
    var bundledMenu by remember { mutableStateOf(false) }
    val bundledNames = remember { vm.bundledPreloaderNames() }
    val pick = rememberFilePicker { if (it != null) { preloader = it; bundledName = null } }
    val pickDa = rememberFilePicker { if (it != null) customDa = it }
    val c = state.connected
    val info = c?.mtkInfo
    XsDialog(
        title = "进入 DA 深刷",
        onDismiss = onDismiss,
        confirmText = "上传 DA 并启动",
        onConfirm = { onStart(preloader?.uri, customDa?.uri, bundledName) },
        confirmEnabled = state.operation == null,
        confirmColor = Cyan,
        confirmContent = Color(0xFF04201C),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (c != null) ModeBadge(c.mode)
            Tag("XFlash V5", Cyan)
            Tag("原厂 DA 直通", TextSecondary)
        }
        Spacer(Modifier.height(12.dp))
        KeyValueRow("芯片平台", info?.chipName ?: "—")
        KeyValueRow("安全保护位", c?.attributes?.firstOrNull { it.first == "安全配置" }?.second ?: "—", valueColor = if (info?.security?.hasModernProtection == true) Amber else TextSecondary)
        Spacer(Modifier.height(10.dp))
        Text(
            "应用会通过 USB 向设备上传内置 DA1 / DA2，并切到 XFlash 第二阶段，以读取 eMMC / UFS、GPT / PMT 分区表和 seccfg。",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(12.dp))
        FilePickerBox(
            picked = preloader,
            onPick = pick,
            title = if (info?.isBrom == true) "Preloader .bin（BROM 模式可选）" else "Preloader .bin（可选）",
            subtitle = "只有确认对应本机时才选择；也可留空，由应用按存储 CID 自动匹配。Preloader 模式无需此文件。",
            accent = Cyan,
        )
        Spacer(Modifier.height(5.dp))
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (bundledName == null) "也可以从内置 ${bundledNames.size} 个 Preloader 中按机型手动选择（留空或改回自动时按 CID 匹配）"
                    else "已手动指定内置 Preloader：${bundledName?.take(48)}",
                    color = TextMuted, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                XsTextButton(if (bundledName == null) "内置库" else "更换", { bundledMenu = true }, color = Cyan)
            }
            DropdownMenu(
                expanded = bundledMenu, onDismissRequest = { bundledMenu = false },
                modifier = Modifier.heightIn(max = 300.dp).background(PanelHigh),
            ) {
                bundledNames.forEach { name ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                name,
                                color = if (name == bundledName) Cyan else TextPrimary,
                                fontSize = 10.sp, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        },
                        onClick = { bundledName = name; preloader = null; bundledMenu = false },
                    )
                }
            }
        }
        if (bundledName != null) {
            XsTextButton("改回按 CID 自动匹配", { bundledName = null }, color = TextSecondary)
        }
        WarningLine("手动选内置 Preloader 时必须明确知道机型/DRAM 配置；选错可能卡在 EMI 或 DA2，自动匹配仍优先按 CID。", color = Amber)
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (customDa == null) "内置 DA 找不到你的芯片？" else "已选自定义 DA：${customDa?.name}",
                color = TextMuted, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            XsTextButton(if (customDa == null) "选择自定义 DA" else "更换", { pickDa() }, color = Cyan)
        }
        Text("仅支持 XFlash V5 组合 DA 容器（.bin）；DA v6 / XML 仍无法运行。", color = TextMuted, fontSize = 9.sp, lineHeight = 13.sp)
        if (info?.isBrom == true) {
            Spacer(Modifier.height(9.dp))
            WarningLine("当前为 BROM 模式。若没有本机匹配的 preloader.bin，BROM 下无法初始化 DRAM。建议改用 Preloader 模式：拔出数据线，关机后不要按任何键直接插入 USB，等应用识别到 0E8D:2000（Preloader）后再进入 DA 深刷。", color = Amber)
            Spacer(Modifier.height(6.dp))
            WarningLine("留空 Preloader 时，应用会用 DA1 读到的存储 CID 匹配内置库；匹配不到会安全停止，不会强行使用不匹配的 preloader。", color = Cyan)
        }
        if (info?.isBrom == true && info.security?.hasModernProtection == true) {
            Spacer(Modifier.height(7.dp))
            WarningLine("检测到安全保护位。若上传时提示 SLA / DAA / 0x1D0D 或 DA2 启动失败，请改用 Preloader 模式：关机后不按任何键直接插入 USB，再重新连接并加载 DA。", color = Amber)
        }
        Spacer(Modifier.height(9.dp))
        WarningLine("仅支持 XFlash V5 二进制 DA，内置载荷覆盖至 MT6893。新的 DA v6（XML）尚未实现；本流程不会绕过 DAA / SLA / SBC，若设备要求认证会明确失败。")
    }
}
