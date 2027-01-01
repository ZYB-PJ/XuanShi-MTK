package com.xuanshi.mtk.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xuanshi.mtk.MtkForgeViewModel
import com.xuanshi.mtk.model.AppUiState
import com.xuanshi.mtk.model.BackupEntry
import com.xuanshi.mtk.model.BackupSummary
import com.xuanshi.mtk.model.ConnectionMode
import com.xuanshi.mtk.model.PartitionInfo
import com.xuanshi.mtk.model.PickedFile
import com.xuanshi.mtk.model.formatBytes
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

@Composable
fun FlashScreen(
    state: AppUiState,
    vm: MtkForgeViewModel,
    onGoPartitions: () -> Unit,
    onGoHome: () -> Unit,
) {
    var segment by rememberSaveable { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 10.dp)) {
            ScreenHeader(
                eyebrow = "FLASH / BACKUP",
                title = "刷写与备份",
                subtitle = "写入镜像、恢复备份，或者查看已经提取的原始分区。",
            )
            if (state.demoMode) {
                Spacer(Modifier.height(10.dp))
                DemoBanner(onExit = { vm.disconnect() })
            }
            Spacer(Modifier.height(14.dp))
            SegmentSwitch(segment, onSelect = { segment = it })
            if (!state.backupStorageReady) {
                Spacer(Modifier.height(8.dp))
                BackupStoragePermissionCard(state, vm)
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.weight(1f)) {
            if (segment == 0) {
                FlashWriteArea(state, vm, onGoPartitions, onGoHome)
            } else {
                BackupArea(state, vm, onGoPartitions)
            }
        }
    }
}

@Composable
private fun BackupStoragePermissionCard(state: AppUiState, vm: MtkForgeViewModel) {
    val legacyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { vm.refreshBackupStorage() }
    val publicPath = state.backupStoragePath.ifBlank { "内部存储/Documents/MTKForge/backups" }
    XsCard(glow = Amber, contentPadding = PaddingValues(14.dp), radius = 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.WarningAmber, null, tint = Amber, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
            Text("公共备份目录尚未授权", color = Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(7.dp))
        Text(
            "刷写重要分区前会先自动备份原分区；备份将保存到公共目录 $publicPath，卸载应用不会删除。" +
                "未授权时真实刷写会直接中止，不会退回应用私有目录，也不会在无备份的情况下写入。",
            color = TextSecondary, fontSize = 11.sp, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(9.dp))
        XsPrimaryButton(
            "授权公共备份目录",
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    vm.requestBackupStorageAccess()
                } else {
                    legacyLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            },
            icon = Icons.Rounded.FolderOpen,
            container = Amber,
            contentColor = Color(0xFF2A1600),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(5.dp))
        Text("授权后返回应用，会自动迁移旧版 Android/data 与 Android/media 备份并刷新列表。", color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
    }
}

@Composable
private fun SegmentSwitch(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("写入镜像" to Icons.Rounded.Upload, "备份记录" to Icons.Rounded.FolderOpen)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Panel,
        border = BorderStroke(1.dp, Line),
    ) {
        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            labels.forEachIndexed { index, item ->
                val active = index == selected
                Surface(
                    modifier = Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(13.dp)).clickable { onSelect(index) },
                    shape = RoundedCornerShape(13.dp),
                    color = if (active) Mint else Color.Transparent,
                ) {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(item.second, null, tint = if (active) OnMint else TextSecondary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(item.first, color = if (active) OnMint else TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun FlashWriteArea(
    state: AppUiState,
    vm: MtkForgeViewModel,
    onGoPartitions: () -> Unit,
    onGoHome: () -> Unit,
) {
    val c = state.connected
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 24.dp),
    ) {
        when {
            state.demoMode || c?.mode == ConnectionMode.DA -> {
                if (state.partitions.isEmpty()) {
                    EmptyState(
                        icon = Icons.Rounded.Storage, title = "分区表尚未加载",
                        body = "DA 会话已经建立，但尚未读取到分区。回到终端刷新分区，或检查设备是否被其他工具占用。",
                        actionText = "返回终端", onAction = onGoHome, actionIcon = Icons.Rounded.Memory,
                    )
                } else {
                    DaFlashCard(state, vm)
                    if (state.daFlashQueue.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        DaFlashQueueCard(state, vm)
                    }
                }
            }
            c?.mode == ConnectionMode.FASTBOOT -> FastbootFlashCard(vm)
            c?.mode == ConnectionMode.BROM || c?.mode == ConnectionMode.PRELOADER -> {
                EmptyState(
                    icon = Icons.Rounded.Memory, title = "还差一步：进入 DA 深刷",
                    body = "已经完成 ${c.mode.short} 握手。写入分区需要先在终端加载 DA 并读取存储；BROM 模式可附带匹配的 preloader.bin 提供 EMI。",
                    actionText = "返回终端 · 加载 DA", onAction = onGoHome, actionIcon = Icons.Rounded.Memory,
                )
            }
            c?.mode == ConnectionMode.ADB -> {
                EmptyState(
                    icon = Icons.Rounded.Usb, title = "ADB 会话不提供块设备写入",
                    body = "ADB Shell 可用于读取系统属性、查看设备状态或重启。若要刷写 boot / vbmeta 等镜像，请让设备进入 Fastboot 或重新接入 MTK BROM / Preloader。",
                    actionText = "返回终端", onAction = onGoHome,
                )
            }
            else -> {
                EmptyState(
                    icon = Icons.Rounded.Usb, title = "尚未连接可写入的设备",
            body = "进入 DA 深刷模式后可写入 GPT 分区；连接 Fastboot 后可下载并刷写 raw 镜像。DA 写入重要分区前会自动把原分区完整备份到公共目录；Fastboot 只在设备支持 fetch/upload 时自动回读备份，关键分区无法回读时会中止写入。",
                    actionText = "返回终端 · 连接设备", onAction = onGoHome, actionIcon = Icons.Rounded.Usb,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        SafetyTipsCard()
    }
}

@Composable
private fun DaFlashCard(state: AppUiState, vm: MtkForgeViewModel) {
    val partitions = state.partitions
    val defaultTarget = remember(partitions) {
        partitions.firstOrNull { it.name == "boot_a" }?.name
            ?: partitions.firstOrNull { it.name == "boot" }?.name
            ?: partitions.firstOrNull()?.name.orEmpty()
    }
    var target by rememberSaveable(state.connected?.deviceName ?: "demo") { mutableStateOf(defaultTarget) }
    LaunchedEffect(partitions) {
        if (partitions.none { it.name == target }) target = defaultTarget
    }
    val part = partitions.firstOrNull { it.name == target }
    var picked by remember { mutableStateOf<PickedFile?>(null) }
    val pick = rememberFilePicker { picked = it }
    var expanded by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var ack by remember { mutableStateOf(false) }
    val f = picked
    val sizeOk = f != null && f.size > 0 && part != null && f.size <= part.sizeBytes
    val trailing = if (state.demoMode) "模拟写入 $target" else "写入 $target"

    XsCard(glow = Cyan, contentPadding = PaddingValues(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tag(if (state.demoMode) "DEMO" else "DA 深刷", Cyan)
            Spacer(Modifier.width(8.dp))
            Text("写入 raw 镜像", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text("STEP 1 / 2", color = TextMuted, fontSize = 8.sp, fontFamily = Mono, letterSpacing = 1.sp)
        }
        Spacer(Modifier.height(14.dp))
        Text("目标分区", color = TextMuted, fontSize = 10.sp)
        Spacer(Modifier.height(6.dp))
        Box {
            Surface(
                modifier = Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(15.dp)).clickable { expanded = true },
                shape = RoundedCornerShape(15.dp), color = Panel, border = BorderStroke(1.dp, Line),
            ) {
                Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(target, color = Mint, fontFamily = Mono, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    part?.let { Text(it.sizeText, color = TextMuted, fontSize = 10.sp, fontFamily = Mono) }
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Rounded.ExpandMore, null, tint = TextSecondary, modifier = Modifier.size(19.dp))
                }
            }
            DropdownMenu(
                expanded = expanded, onDismissRequest = { expanded = false },
                modifier = Modifier.heightIn(max = 310.dp).background(PanelHigh),
            ) {
                partitions.forEach { p ->
                    DropdownMenuItem(
                        text = {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(p.name, color = if (p.name == target) Mint else TextPrimary, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Text(p.sizeText, color = TextMuted, fontSize = 10.sp)
                            }
                        },
                        onClick = { target = p.name; expanded = false },
                    )
                }
            }
        }
        Spacer(Modifier.height(13.dp))
        FilePickerBox(picked = f, onPick = pick, title = "选择 raw 镜像文件", subtitle = "支持 .img / .bin；不接受 Android sparse 镜像", accent = Cyan)
        part?.let {
            Spacer(Modifier.height(10.dp))
            KeyValueRow("分区大小", it.sizeText, mono = true)
            KeyValueRow("分区偏移", it.offsetText, mono = true)
            if (it.critical) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag("建议备份", Amber)
                    Text("该分区属于关键分区，写入错误镜像可能导致无法开机。", color = TextMuted, fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.weight(1f))
                }
            }
        }
        if (f != null && !sizeOk) {
            Spacer(Modifier.height(9.dp))
            WarningLine(
                if (f.size <= 0) "无法读取镜像大小，请确认选择的是本地文件。"
                else "镜像 ${formatBytes(f.size)} 大于目标分区 ${part?.sizeText ?: "—"}，请选择正确镜像或分区。",
                color = Coral,
            )
        }
        if (f != null && f.name.contains("sparse", ignoreCase = true)) {
            Spacer(Modifier.height(7.dp))
            WarningLine("文件名提示这可能是 sparse 镜像。DA 写入不会展开 Android sparse，请改用 raw 镜像。", color = Amber)
        }
        Spacer(Modifier.height(15.dp))
        XsPrimaryButton(
            text = trailing, onClick = { ack = false; confirm = true }, enabled = sizeOk,
            modifier = Modifier.fillMaxWidth(), icon = Icons.Rounded.Upload,
        )
        Spacer(Modifier.height(8.dp))
        Text("只写入当前分区起始的镜像长度；不会自动清空分区剩余部分，也不会改动其它分区。", color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
        Spacer(Modifier.height(4.dp))
        val queuePart = part
        val queueFile = f
        XsTextButton(
            "加入批量刷写队列",
            {
                if (queuePart != null && queueFile != null) {
                    vm.addDaFlashQueue(queuePart.name, queueFile.uri, queueFile.name, queueFile.size)
                }
            },
            enabled = sizeOk && queuePart != null && queueFile != null,
            color = Cyan,
        )
    }

    if (confirm && part != null && f != null) {
        val needsAck = part.critical || part.name.equals("seccfg", true)
        XsDialog(
            title = "确认写入 ${part.name}",
            onDismiss = { confirm = false },
            confirmText = "确认写入",
            onConfirm = { confirm = false; vm.flashPartition(part.name, f.uri) },
            confirmEnabled = !needsAck || ack,
            confirmColor = Amber, confirmContent = Color(0xFF2B1800),
        ) {
            Text("即将把下面的镜像写入设备：", color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            KeyValueRow("镜像", f.name, maxLines = 2)
            KeyValueRow("大小", formatBytes(f.size), mono = true)
            KeyValueRow("目标分区", part.name, mono = true, valueColor = Amber)
            KeyValueRow("分区大小", part.sizeText, mono = true)
            Spacer(Modifier.height(10.dp))
            WarningLine(
                if (part.name.equals("seccfg", true)) "seccfg 控制 BL 锁状态。直接写入可能覆盖当前解锁结构或触发校验失败，通常应使用「解锁」页专用流程。"
                else "写错 boot / preloader / vbmeta 等关键分区可能导致设备无法开机。请确认镜像与机型、槽位、分区完全匹配。",
            )
            if (needsAck) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = ack, onCheckedChange = { ack = it },
                        colors = CheckboxDefaults.colors(checkedColor = Amber, checkmarkColor = Color(0xFF2B1800), uncheckedColor = TextMuted),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("我已确认镜像与目标分区的匹配性，并完成必要备份。", color = TextSecondary, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Batch DA flash queue. Items are added from the card above ("加入批量刷写队列") and are
 * flashed strictly in displayed order by one DA session; completed items disappear on success.
 */
@Composable
private fun DaFlashQueueCard(state: AppUiState, vm: MtkForgeViewModel) {
    val queue = state.daFlashQueue
    var confirm by remember { mutableStateOf(false) }
    var ack by remember { mutableStateOf(false) }
    XsCard(glow = Cyan, contentPadding = PaddingValues(16.dp), radius = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tag("批量队列", Cyan)
            Spacer(Modifier.width(8.dp))
            Text("按顺序刷入", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            XsTextButton("清空", { vm.clearDaFlashQueue() }, color = Coral, enabled = !state.isBusy)
        }
        Spacer(Modifier.height(7.dp))
        Text(
            "${queue.size} 项 · 合计 ${formatBytes(queue.sumOf { it.size })} · 先刷上面的，再刷下面的",
            color = TextMuted, fontSize = 10.sp, fontFamily = Mono, lineHeight = 15.sp,
        )
        Spacer(Modifier.height(8.dp))
        queue.forEachIndexed { index, item ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("#${index + 1}", color = Cyan, fontSize = 11.sp, fontFamily = Mono, modifier = Modifier.width(26.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.partitionName, color = TextPrimary, fontSize = 12.sp, fontFamily = Mono, fontWeight = FontWeight.SemiBold)
                    Text("${item.fileName} · ${formatBytes(item.size)}", color = TextMuted, fontSize = 9.sp, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (index > 0) XsTextButton("↑", { vm.moveDaFlashQueue(item.id, true) }, color = TextSecondary, enabled = !state.isBusy)
                if (index < queue.size - 1) XsTextButton("↓", { vm.moveDaFlashQueue(item.id, false) }, color = TextSecondary, enabled = !state.isBusy)
                XsTextButton("移除", { vm.removeDaFlashQueue(item.id) }, color = Coral, enabled = !state.isBusy)
            }
        }
        Spacer(Modifier.height(10.dp))
        XsPrimaryButton(
            "开始批量刷写（${queue.size} 项）",
            { ack = false; confirm = true },
            enabled = queue.isNotEmpty() && !state.isBusy,
            icon = Icons.Rounded.Upload,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(7.dp))
        Text("刷写时会显示已用时间、实时速度和预计剩余时间。任何一项失败会立即停止，已完成项从队列移除，未完成项保留。", color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp)
    }
    if (confirm) {
        val needsAck = queue.any { q ->
            val p = state.partitions.firstOrNull { it.name == q.partitionName }
            p == null || p.critical || p.name.equals("seccfg", true) || p.name.equals("preloader", true)
        }
        XsDialog(
            title = "确认批量刷写 ${queue.size} 个分区",
            onDismiss = { confirm = false },
            confirmText = "确认并按顺序刷写",
            onConfirm = { confirm = false; vm.flashDaQueue() },
            confirmEnabled = !needsAck || ack,
            confirmColor = Amber, confirmContent = Color(0xFF2B1800),
        ) {
            Text("将严格按以下顺序依次写入：", color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            queue.take(8).forEachIndexed { index, item ->
                Text(
                    "${index + 1}. ${item.partitionName} ← ${item.fileName} (${formatBytes(item.size)})",
                    color = TextPrimary, fontSize = 11.sp, fontFamily = Mono, lineHeight = 17.sp,
                )
            }
            if (queue.size > 8) Text("… 以及另外 ${queue.size - 8} 项", color = TextMuted, fontSize = 10.sp)
            Spacer(Modifier.height(9.dp))
            WarningLine("批量写入会覆盖目标分区。开始写入前会先把队列中所有可备份目标的原分区完整读取并保存到公共目录；任何一项备份失败都会中止整批写入，不会先写一部分。super / userdata / cache 等大型数据容器不做自动整分区复制。请确认每一项的镜像与分区、机型、槽位匹配。写错 boot / vbmeta / preloader 等关键分区可能导致无法开机。", color = Amber)
            if (needsAck) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = ack, onCheckedChange = { ack = it },
                        colors = CheckboxDefaults.colors(checkedColor = Amber, checkmarkColor = Color(0xFF2B1800), uncheckedColor = TextMuted),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("我已核对队列中每一项镜像与目标分区，并完成必要备份。", color = TextSecondary, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun FastbootFlashCard(vm: MtkForgeViewModel) {
    var target by rememberSaveable { mutableStateOf("boot") }
    var picked by remember { mutableStateOf<PickedFile?>(null) }
    val pick = rememberFilePicker { picked = it }
    var confirm by remember { mutableStateOf(false) }
    var ack by remember { mutableStateOf(false) }
    val f = picked
    val enabled = target.isNotBlank() && target.matches(Regex("[A-Za-z0-9_.-]+")) && f != null && f.size > 0
    XsCard(glow = Amber, contentPadding = PaddingValues(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tag("FASTBOOT", Amber)
            Spacer(Modifier.width(8.dp))
            Text("下载并刷写 raw 镜像", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text("STEP 1 / 2", color = TextMuted, fontSize = 8.sp, fontFamily = Mono, letterSpacing = 1.sp)
        }
        Spacer(Modifier.height(14.dp))
        Text("目标分区名", color = TextMuted, fontSize = 10.sp)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = target, onValueChange = { target = it.filter { c -> c.isLetterOrDigit() || c in "_.-" } },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = TextPrimary, fontFamily = Mono, fontSize = 14.sp, fontWeight = FontWeight.Bold),
            shape = RoundedCornerShape(15.dp), colors = xsFieldColors(),
        )
        Spacer(Modifier.height(12.dp))
        FilePickerBox(picked = f, onPick = pick, title = "选择 raw 镜像文件", subtitle = "Fastboot 不支持 sparse 镜像；快速刷写只接受 raw 数据", accent = Amber)
        Spacer(Modifier.height(10.dp))
        WarningLine("Fastboot 不会替你检查镜像与分区是否匹配。写入前会尝试用标准 fetch（Fastbootd）或 OEM upload 回读原分区并保存到公共目录；LK Fastboot 不支持回读时，boot / vbmeta / lk / preloader 等关键分区会直接中止，不会在无备份时写入。super / userdata / cache 属于大型数据容器，不做自动整分区复制。终端里的 erase/flash 命令也不会自动备份。", color = Amber)
        Spacer(Modifier.height(15.dp))
        XsPrimaryButton(
            text = "下载并刷写 $target", onClick = { ack = false; confirm = true }, enabled = enabled,
            modifier = Modifier.fillMaxWidth(), icon = Icons.Rounded.Bolt, container = Amber, contentColor = Color(0xFF281600),
        )
    }
    if (confirm && f != null) {
        XsDialog(
            title = "确认 Fastboot 刷写",
            onDismiss = { confirm = false },
            confirmText = "确认刷写",
            onConfirm = { confirm = false; vm.flashFastboot(target.trim(), f.uri) },
            confirmEnabled = ack, confirmColor = Amber, confirmContent = Color(0xFF281600),
        ) {
            Text("Fastboot 将发送整个镜像并写入分区：", color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            KeyValueRow("镜像", f.name)
            KeyValueRow("大小", formatBytes(f.size), mono = true)
            KeyValueRow("目标分区", target, mono = true, valueColor = Amber)
            Spacer(Modifier.height(10.dp))
            WarningLine("写错分区、镜像不匹配或中途断线都可能导致无法开机。请确认当前处于正确的 Fastboot 设备与槽位。", color = Amber)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = ack, onCheckedChange = { ack = it },
                    colors = CheckboxDefaults.colors(checkedColor = Amber, checkmarkColor = Color(0xFF281600), uncheckedColor = TextMuted),
                )
                Spacer(Modifier.width(4.dp))
                Text("我已确认设备处于 Fastboot 模式，镜像与分区完全匹配，并已完成备份。", color = TextSecondary, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SafetyTipsCard() {
    XsCard(contentPadding = PaddingValues(16.dp), radius = 20.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Shield, null, tint = Amber, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text("写入之前", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(10.dp))
        WarningLine("镜像必须是 raw 数据且不大于目标分区。末尾不足 512 字节时，DA 写入会用 0 补齐到扇区边界。", color = TextMuted)
        Spacer(Modifier.height(8.dp))
        WarningLine("Fastboot 与 DA 都不会验证镜像的机型签名。请自己核对机型、A/B 槽位、分区大小和镜像哈希。", color = TextMuted)
        Spacer(Modifier.height(8.dp))
        WarningLine("seccfg 解锁请使用「解锁」页的专用流程：它会校验 V4 软哈希、写入前自动备份并回读验证。", color = TextMuted)
    }
}

@Composable
private fun BackupArea(state: AppUiState, vm: MtkForgeViewModel, onGoPartitions: () -> Unit) {
    if (state.backups.isEmpty()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 12.dp)) {
            EmptyState(
                icon = Icons.Rounded.FolderOpen, title = "还没有备份",
            body = "在「分区」页勾选要提取的分区并点击备份，完整读取的镜像与 SHA-256 清单会保存在公共目录 ${state.backupStoragePath.ifBlank { "内部存储/Documents/MTKForge/backups" }} 中；卸载应用不会删除。",
                actionText = "去选择分区", onAction = onGoPartitions, actionIcon = Icons.Rounded.Download,
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("共 ${state.backups.size} 份备份 · SHA-256 已记录", color = TextMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                Tag("可访问目录", Mint)
            }
        }
        items(state.backups, key = { it.dir }) { backup ->
            BackupCard(backup, state, vm)
        }
        item {
            Text("备份保存在公共目录：${state.backupStoragePath.ifBlank { "内部存储/Documents/MTKForge/backups" }}。文件管理器可进入 内部存储 → Documents → MTKForge → backups 查看；旧版 Android/data 与 Android/media 下的备份在授权后自动迁移到这里。卸载应用不会删除公共目录中的备份，仍建议把关键备份另存到电脑或云盘。", color = TextMuted, fontSize = 10.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun BackupCard(backup: BackupSummary, state: AppUiState, vm: MtkForgeViewModel) {
    var expanded by remember { mutableStateOf(false) }
    var restoreEntry by remember { mutableStateOf<BackupEntry?>(null) }
    var deleteConfirm by remember { mutableStateOf(false) }
    XsCard(glow = if (backup.demo) Cyan else if (backup.kind == "seccfg") Amber else Mint, contentPadding = PaddingValues(16.dp), radius = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background((if (backup.kind == "seccfg") Amber else Cyan).copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) { Icon(if (backup.kind == "seccfg") Icons.Rounded.Shield else Icons.Rounded.FolderOpen, null, tint = if (backup.kind == "seccfg") Amber else Cyan, modifier = Modifier.size(21.dp)) }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(backup.title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (backup.demo) Tag("演示", Cyan)
                    if (backup.kind == "seccfg") Tag("解锁前", Amber)
                }
                Spacer(Modifier.height(3.dp))
                Text("${formatDateTime(backup.createdAt)} · ${backup.device}", color = TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { deleteConfirm = true }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.DeleteOutline, "删除备份", tint = TextMuted, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${backup.entries.size} 项", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = Mono)
            Text("  ·  ${formatBytes(backup.totalBytes)}", color = TextSecondary, fontSize = 12.sp, fontFamily = Mono)
            Spacer(Modifier.weight(1f))
            XsTextButton(if (expanded) "收起" else "展开", { expanded = !expanded })
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            Surface(color = Line.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth().height(1.dp)) {}
            Spacer(Modifier.height(6.dp))
            backup.entries.forEach { entry ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(entry.partition, color = TextPrimary, fontFamily = Mono, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(formatBytes(entry.storedSize), color = TextMuted, fontSize = 10.sp, fontFamily = Mono)
                        }
                        Text("SHA-256 ${entry.sha256.take(28)}…", color = TextMuted, fontSize = 9.sp, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    XsTextButton(
                        "写回", { restoreEntry = entry },
                        color = if (state.demoMode || !backup.demo) Mint else TextMuted,
                        enabled = state.demoMode || !backup.demo,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(backup.dir, color = TextMuted, fontSize = 9.sp, fontFamily = Mono, lineHeight = 13.sp)
        }
    }
    restoreEntry?.let { entry ->
        XsDialog(
            title = "写回 ${entry.partition}",
            onDismiss = { restoreEntry = null },
            confirmText = if (state.demoMode) "模拟写回" else "确认写回",
            onConfirm = { vm.restoreBackup(backup, entry); restoreEntry = null },
            confirmColor = Amber, confirmContent = Color(0xFF2A1600),
        ) {
            Text("将使用备份镜像覆盖当前设备的分区：", color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            KeyValueRow("镜像", entry.file, maxLines = 2)
            KeyValueRow("大小", formatBytes(entry.storedSize), mono = true)
            KeyValueRow("目标分区", entry.partition, mono = true, valueColor = Amber)
            KeyValueRow("SHA-256", entry.sha256, mono = true, maxLines = 2)
            Spacer(Modifier.height(10.dp))
            WarningLine(
                if (backup.kind == "seccfg") "这是解锁前的原始 seccfg。写回会恢复写入时的锁状态；如果 BL 已解锁而 seccfg 仍为 LOCKED，设备可能再次锁定/无法启动，请确认目的。"
                else "写回会用镜像覆盖目标分区。请确保当前设备与备份来自同一型号、同一分区布局，并且数据线保持连接。",
            )
        }
    }
    if (deleteConfirm) {
        XsDialog(
            title = "删除这份备份？", onDismiss = { deleteConfirm = false },
            confirmText = "删除", onConfirm = { vm.deleteBackup(backup); deleteConfirm = false },
            confirmColor = Coral, confirmContent = Color(0xFF280808),
        ) {
            Text("将永久删除 ${backup.title} 及其 ${backup.entries.size} 个镜像文件，无法从应用内恢复。", color = TextSecondary, fontSize = 12.sp, lineHeight = 19.sp)
            Spacer(Modifier.height(8.dp))
            Text(backup.dir, color = TextMuted, fontSize = 10.sp, fontFamily = Mono, lineHeight = 14.sp)
        }
    }
}

/**
 * Two-step dialog used from the partitions screen when a row's "写入" action is tapped.
 */
@Composable
fun FlashImageDialog(
    state: AppUiState,
    vm: MtkForgeViewModel,
    partition: PartitionInfo?,
    onDismiss: () -> Unit,
) {
    if (partition == null) return
    var picked by remember { mutableStateOf<PickedFile?>(null) }
    val pick = rememberFilePicker { picked = it }
    var confirm by remember { mutableStateOf(false) }
    var ack by remember { mutableStateOf(false) }
    val f = picked
    val validSize = f != null && f.size > 0 && f.size <= partition.sizeBytes
    if (!confirm) {
        XsDialog(
            title = "写入 ${partition.name}",
            onDismiss = onDismiss,
            confirmText = "下一步",
            onConfirm = { ack = false; confirm = true },
            confirmEnabled = validSize,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Tag(partition.category.label, Mint)
                if (partition.critical) Tag("建议备份", Amber)
                if (state.demoMode) Tag("演示", Cyan)
            }
            Spacer(Modifier.height(12.dp))
            KeyValueRow("目标分区", partition.name, mono = true, valueColor = Mint)
            KeyValueRow("分区大小", partition.sizeText, mono = true)
            KeyValueRow("分区偏移", partition.offsetText, mono = true)
            Spacer(Modifier.height(10.dp))
            FilePickerBox(picked = f, onPick = pick, title = "选择 raw 镜像文件", subtitle = "支持 .img / .bin；不接受 Android sparse 镜像", accent = Cyan)
            if (f != null && !validSize) {
                Spacer(Modifier.height(9.dp))
                WarningLine(
                    if (f.size <= 0) "无法读取镜像大小，请选择本地文件。"
                    else "镜像 ${formatBytes(f.size)} 大于目标分区 ${partition.sizeText}，已拒绝继续。",
                    color = Coral,
                )
            }
            Spacer(Modifier.height(10.dp))
            WarningLine("写入前请确认镜像匹配该机型和槽位。该操作不会自动清空分区剩余内容。", color = TextMuted)
        }
    } else if (f != null) {
        XsDialog(
            title = "确认写入 ${partition.name}",
            onDismiss = { confirm = false },
            confirmText = if (state.demoMode) "模拟写入" else "确认写入",
            onConfirm = { vm.flashPartition(partition.name, f.uri); onDismiss() },
            confirmEnabled = ack, confirmColor = Amber, confirmContent = Color(0xFF2A1600),
        ) {
            Text("即将把以下镜像写入设备：", color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            KeyValueRow("镜像", f.name, maxLines = 2)
            KeyValueRow("大小", formatBytes(f.size), mono = true)
            KeyValueRow("目标分区", partition.name, mono = true, valueColor = Amber)
            Spacer(Modifier.height(10.dp))
            WarningLine(
                if (partition.name.equals("seccfg", true)) "seccfg 控制 BL 锁状态。直接写入可能覆盖解锁结构，通常应使用「解锁」页的专用流程。"
                else "写入错误镜像或中断供电可能导致设备无法开机。请确认这是正确的分区与镜像，并已经备份关键数据。",
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = ack, onCheckedChange = { ack = it },
                    colors = CheckboxDefaults.colors(checkedColor = Amber, checkmarkColor = Color(0xFF2A1600), uncheckedColor = TextMuted),
                )
                Spacer(Modifier.width(4.dp))
                Text("我已确认镜像与目标分区匹配，并愿意承担写入风险。", color = TextSecondary, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun xsFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    disabledTextColor = TextMuted,
    focusedContainerColor = Panel,
    unfocusedContainerColor = Panel,
    disabledContainerColor = Panel,
    cursorColor = Mint,
    focusedBorderColor = Mint,
    unfocusedBorderColor = Line,
    disabledBorderColor = Line,
    focusedPlaceholderColor = TextMuted,
    unfocusedPlaceholderColor = TextMuted,
    focusedLabelColor = Mint,
    unfocusedLabelColor = TextMuted,
)
