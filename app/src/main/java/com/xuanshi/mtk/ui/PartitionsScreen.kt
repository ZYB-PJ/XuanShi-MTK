package com.xuanshi.mtk.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xuanshi.mtk.MtkForgeViewModel
import com.xuanshi.mtk.model.AppUiState
import com.xuanshi.mtk.model.ConnectionMode
import com.xuanshi.mtk.model.PartitionCategory
import com.xuanshi.mtk.model.PartitionInfo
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

private enum class PartitionFilter(val label: String, val category: PartitionCategory? = null) {
    ALL("全部"),
    RECOMMENDED("建议备份"),
    BOOT("引导", PartitionCategory.BOOT),
    SYSTEM("系统", PartitionCategory.SYSTEM),
    SECURITY("安全", PartitionCategory.SECURITY),
    DATA("数据", PartitionCategory.USER),
    RADIO("基带", PartitionCategory.RADIO),
    OTHER("其他", PartitionCategory.OTHER),
}

@Composable
fun PartitionsScreen(
    state: AppUiState,
    vm: MtkForgeViewModel,
    onGoHome: () -> Unit,
) {
    val partitions = state.partitions
    var query by rememberSaveable { mutableStateOf("") }
    var filterName by rememberSaveable { mutableStateOf(PartitionFilter.ALL.name) }
    val filter = runCatching { PartitionFilter.valueOf(filterName) }.getOrDefault(PartitionFilter.ALL)
    var selected by remember { mutableStateOf(setOf<String>()) }
    val names = partitions.map { it.name }.toSet()
    LaunchedEffect(names) { selected = selected.intersect(names) }
    val filtered = remember(query, filter, partitions) {
        partitions.filter { p ->
            val matchFilter = when (filter) {
                PartitionFilter.ALL -> true
                PartitionFilter.RECOMMENDED -> p.critical
                else -> p.category == filter.category
            }
            val q = query.trim()
            matchFilter && (q.isEmpty() || p.name.contains(q, true) || p.category.label.contains(q))
        }
    }
    val selectedParts = partitions.filter { it.name in selected }
    val selectedBytes = selectedParts.sumOf { it.sizeBytes }
    var showBackupConfirm by remember { mutableStateOf(false) }
    var showEraseConfirm by remember { mutableStateOf(false) }
    var writePart by remember { mutableStateOf<PartitionInfo?>(null) }
    var showCustomPartition by remember { mutableStateOf(false) }

    /*
     * One single LazyColumn owns every piece of the page: header, storage summary, search,
     * filter chips, selection hint and partition rows. Previously the summary/search were in
     * a fixed Column and only the small list below them could scroll. Scrolling anywhere now
     * moves the whole page, and the selected-partitions action bar floats above the bottom nav.
     */
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = 10.dp,
                bottom = if (selectedParts.isNotEmpty()) 112.dp else 26.dp,
            ),
        ) {
            item(key = "header") {
                ScreenHeader(
                    eyebrow = "PARTITIONS / ${state.tableScheme}",
                    title = "分区管理",
                    subtitle = "上下滑动浏览全部分区；点按分区行可多选备份。",
                    trailing = {
                        RoundIconButton(
                            Icons.Rounded.Refresh, "刷新分区", { vm.refreshPartitions() },
                            enabled = state.daReady && !state.isBusy,
                        )
                    },
                )
            }
            if (state.demoMode) {
                item(key = "demo-banner") {
                    Spacer(Modifier.height(10.dp))
                    DemoBanner(onExit = { vm.disconnect() })
                }
            }
            if (partitions.isEmpty()) {
                item(key = "empty-state") {
                    Spacer(Modifier.height(18.dp))
                    PartitionsEmptyState(state, onGoHome)
                }
            } else {
                item(key = "summary") {
                    Spacer(Modifier.height(12.dp))
                    StorageSummaryCard(state, selectedParts.size, selectedBytes)
                }
                item(key = "custom-partition") {
                    Spacer(Modifier.height(9.dp))
                    XsSecondaryButton(
                        "添加自定义地址分区（GPT 未列出区域）", { showCustomPartition = true },
                        Modifier.fillMaxWidth(), enabled = state.daReady && !state.isBusy,
                        icon = Icons.Rounded.Storage, contentColor = Cyan,
                    )
                }
                item(key = "search") {
                    Spacer(Modifier.height(11.dp))
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("搜索分区名，例如 boot、seccfg…", color = TextMuted, fontSize = 12.sp) },
                        leadingIcon = { Icon(Icons.Rounded.Search, null, tint = TextMuted, modifier = Modifier.size(18.dp)) },
                        trailingIcon = if (query.isNotEmpty()) {
                            {
                                IconButton(onClick = { query = "" }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Rounded.Close, "清空搜索", tint = TextMuted, modifier = Modifier.size(16.dp))
                                }
                            }
                        } else null,
                        textStyle = androidx.compose.ui.text.TextStyle(color = TextPrimary, fontSize = 13.sp),
                        shape = RoundedCornerShape(16.dp), colors = xsFieldColors(),
                    )
                }
                item(key = "filters") {
                    Spacer(Modifier.height(9.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PartitionFilter.entries.forEach { f ->
                            SortChip(f.label, filter == f, { filterName = f.name })
                        }
                    }
                }
                item(key = "selection-row") {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (selected.isEmpty()) "找到 ${filtered.size} 个分区 · 点按行选择备份"
                            else "已选 ${selected.size} 项 · ${formatBytes(selectedBytes)}",
                            color = if (selected.isEmpty()) TextMuted else Mint,
                            fontSize = 10.sp, modifier = Modifier.weight(1f),
                        )
                        XsTextButton(
                            if (selectedParts.isNotEmpty() && selectedParts.all { it.critical }) "取消建议项" else "全选建议",
                            {
                                val recommended = partitions.filter { it.critical }.map { it.name }.toSet()
                                selected = if (selected == recommended) emptySet() else recommended
                            },
                            color = TextSecondary,
                        )
                    }
                }
                if (filtered.isEmpty()) {
                    item(key = "no-match") {
                        EmptyState(
                            icon = Icons.Rounded.Search, title = "没有匹配的分区",
                            body = "换一个关键词或筛选条件，或者清空搜索。",
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                } else {
                    itemsIndexed(filtered, key = { _, p -> "part-${p.name}" }) { _, part ->
                        Column {
                            PartitionRow(
                                part = part, checked = part.name in selected,
                                onToggle = {
                                    selected = if (part.name in selected) selected - part.name else selected + part.name
                                },
                                onWrite = { writePart = part },
                            )
                            Spacer(Modifier.height(9.dp))
                        }
                    }
                }
            }
        }

        if (selectedParts.isNotEmpty()) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
                shape = RoundedCornerShape(21.dp), color = PanelHigh,
                border = BorderStroke(1.dp, Mint.copy(alpha = 0.30f)),
                shadowElevation = 0.dp,
            ) {
                Row(
                    Modifier.padding(start = 15.dp, end = 11.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("已选 ${selectedParts.size} 个分区", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(formatBytes(selectedBytes), color = TextMuted, fontSize = 10.sp, fontFamily = Mono)
                    }
                    XsTextButton("擦除", { showEraseConfirm = true }, color = Coral)
                    XsPrimaryButton("备份所选", { showBackupConfirm = true }, icon = Icons.Rounded.Download, modifier = Modifier.width(124.dp))
                }
            }
        }
    }

    if (showCustomPartition) CustomPartitionDialog(state, vm, onDismiss = { showCustomPartition = false })

    if (showBackupConfirm) {
        val namesText = selectedParts.take(6).joinToString("、") { it.name } +
            if (selectedParts.size > 6) " 等 ${selectedParts.size} 个分区" else ""
        val huge = selectedParts.any { it.sizeBytes > 1024L * 1024 * 1024 }
        XsDialog(
            title = "备份所选分区",
            onDismiss = { showBackupConfirm = false },
            confirmText = if (state.demoMode) "生成演示备份" else "开始读取并备份",
            onConfirm = {
                showBackupConfirm = false
                vm.backupPartitions(selectedParts.map { it.name })
            },
        ) {
            Text("将完整读取以下 ${selectedParts.size} 个分区，并保存到公共目录 ${state.backupStoragePath.ifBlank { "内部存储/Documents/MTKForge/backups" }}（卸载应用不会删除）。尚未授权公共存储权限时会拒绝开始，读取本身不会修改设备。", color = TextSecondary, fontSize = 12.sp, lineHeight = 19.sp)
            Spacer(Modifier.height(10.dp))
            Surface(color = Panel, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, Line)) {
                Column(Modifier.padding(12.dp)) {
                    Text(namesText, color = TextPrimary, fontFamily = Mono, fontSize = 11.sp, lineHeight = 17.sp)
                    Spacer(Modifier.height(7.dp))
                    Text("总计 ${formatBytes(selectedBytes)} · ${selectedParts.size} 个分区", color = Mint, fontSize = 11.sp, fontFamily = Mono)
                }
            }
            if (huge) {
                Spacer(Modifier.height(10.dp))
                WarningLine("包含超过 1 GB 的大分区。读取会持续较长时间，并占用等量的可用存储空间；请保持电量充足、不要锁屏或切换应用。", color = Amber)
            }
            Spacer(Modifier.height(10.dp))
            WarningLine("userdata / super 之类的大分区可能非常大；如果只需要救砖或保留身份信息，建议先备份 boot、vbmeta、preloader、nvram、nvdata、persist、seccfg 等关键小分区。", color = TextMuted)
        }
    }
    if (showEraseConfirm) {
        var eraseAck by remember { mutableStateOf(false) }
        val namesText = selectedParts.take(6).joinToString("、") { it.name } +
            if (selectedParts.size > 6) " 等 ${selectedParts.size} 个分区" else ""
        XsDialog(
            title = "擦除所选分区",
            onDismiss = { showEraseConfirm = false },
            confirmText = if (state.demoMode) "模拟擦除" else "确认擦除所选",
            confirmEnabled = eraseAck,
            confirmColor = Coral, confirmContent = Color.White,
            onConfirm = {
                showEraseConfirm = false
                vm.erasePartitions(selectedParts.map { it.name })
                selected = emptySet()
            },
        ) {
            Text(
                "将通过 XFlash FORMAT 擦除以下分区的 user 区域。擦除内容不可恢复，但不会自动重建文件系统。",
                color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp,
            )
            Spacer(Modifier.height(9.dp))
            Surface(color = Panel, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, Line)) {
                Text(namesText, color = TextPrimary, fontFamily = Mono, fontSize = 11.sp, lineHeight = 17.sp, modifier = Modifier.padding(12.dp))
            }
            Spacer(Modifier.height(9.dp))
            WarningLine("擦除 boot / vbmeta / super / userdata 等分区可能导致无法开机或系统损坏。请确认当前槽位和分区名，并先备份重要分区；需要重新刷入的内容请在擦除后再刷。", color = Amber)
            Spacer(Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = eraseAck, onCheckedChange = { eraseAck = it },
                    colors = CheckboxDefaults.colors(checkedColor = Coral, checkmarkColor = Color.White, uncheckedColor = TextMuted),
                )
                Spacer(Modifier.width(4.dp))
                Text("我确认要擦除这些分区，并已备份需要保留的数据。", color = TextSecondary, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
            }
        }
    }
    if (writePart != null) {
        FlashImageDialog(state, vm, writePart, onDismiss = { writePart = null })
    }
}

@Composable
private fun PartitionsEmptyState(state: AppUiState, onGoHome: () -> Unit) {
    val c = state.connected
    val title: String
    val body: String
    val action: String
    when (c?.mode) {
        ConnectionMode.BROM, ConnectionMode.PRELOADER -> {
            title = "还差一步：进入 DA 深刷"
            body = "已经完成 ${c.mode.short} 握手。分区表位于存储设备中，需要先加载 DA 并启动 XFlash 第二阶段。回到终端，点「进入 DA 深刷」；BROM 模式可附带匹配的 preloader.bin 提供 EMI。"
            action = "返回终端 · 加载 DA"
        }
        ConnectionMode.DA -> {
            title = "没有读取到分区表"
            body = "DA 会话已经建立，但没有识别到 GPT / PMT 结构。请在终端刷新分区表；若仍然为空，当前设备可能使用了尚未支持的专有分区布局。"
            action = "返回终端"
        }
        ConnectionMode.FASTBOOT -> {
            title = "Fastboot 不直接提供分区表"
            body = "Fastboot 变量接口不会返回完整的 GPT 列表。你可以在终端执行 getvar all 查看槽位、安全状态与下载窗口，或把设备切回 BROM / Preloader 后进入 DA 深刷。"
            action = "返回终端"
        }
        ConnectionMode.ADB -> {
            title = "ADB 会话没有块设备上下文"
            body = "ADB 终端适合读取系统属性、运行 shell 命令与重启。要查看或备份原始分区，请让设备进入 BROM / Preloader 并加载 DA，或进入 Fastboot。"
            action = "返回终端"
        }
        else -> {
            title = "尚未连接设备"
            body = "先通过 OTG 连接 MTK 设备并完成握手，再加载 DA。也可以进入演示模式，提前浏览分区管理、备份与写入界面。"
            action = "返回终端 · 连接设备"
        }
    }
    EmptyState(
        icon = if (c?.mode == ConnectionMode.BROM || c?.mode == ConnectionMode.PRELOADER) Icons.Rounded.Memory else Icons.Rounded.Storage,
        title = title, body = body, actionText = action, onAction = onGoHome,
        actionIcon = if (c?.mode == ConnectionMode.BROM || c?.mode == ConnectionMode.PRELOADER) Icons.Rounded.Memory else Icons.Rounded.Usb,
    )
}

@Composable
private fun StorageSummaryCard(state: AppUiState, selectedCount: Int, selectedBytes: Long) {
    XsCard(glow = Cyan, contentPadding = PaddingValues(16.dp), radius = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("分区总数", color = TextMuted, fontSize = 10.sp)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(state.partitions.size.toString(), color = Mint, fontSize = 30.sp, lineHeight = 34.sp, fontFamily = Mono, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(4.dp))
                    Text("个", color = TextSecondary, fontSize = 11.sp, modifier = Modifier.padding(bottom = 5.dp))
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag(state.tableScheme, Cyan)
                    Tag(state.storage?.kind?.title ?: "存储", TextSecondary)
                }
                Spacer(Modifier.height(6.dp))
                Text(formatBytes(state.storage?.capacityBytes ?: 0L), color = TextSecondary, fontSize = 12.sp, fontFamily = Mono)
                Text("可寻址容量", color = TextMuted, fontSize = 9.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        Surface(color = Line.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth().height(1.dp)) {}
        Spacer(Modifier.height(11.dp))
        Row(Modifier.fillMaxWidth()) {
            MiniStat("扇区大小", "${state.storage?.blockSize ?: 512} B", Modifier.weight(1f))
            MiniStat("已选择", "$selectedCount 个", Modifier.weight(1f))
            MiniStat("已选大小", formatBytes(selectedBytes), Modifier.weight(1f))
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = TextMuted, fontSize = 9.sp)
        Spacer(Modifier.height(2.dp))
        Text(value, color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFamily = Mono)
    }
}

@Composable
private fun PartitionRow(
    part: PartitionInfo,
    checked: Boolean,
    onToggle: () -> Unit,
    onWrite: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onToggle),
        shape = RoundedCornerShape(18.dp),
        color = if (checked) Color(0xFF16231B) else Panel,
        border = BorderStroke(1.dp, if (checked) Mint.copy(alpha = 0.42f) else Line.copy(alpha = 0.85f)),
    ) {
        Row(
            Modifier.padding(start = 4.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = checked, onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(checkedColor = Mint, checkmarkColor = OnMint, uncheckedColor = TextMuted),
            )
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        part.name, color = TextPrimary, fontFamily = Mono, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (part.critical) Tag("建议备份", Amber)
                    if (part.custom) Tag("自定义", Cyan)
                }
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(part.sizeText, color = TextSecondary, fontSize = 10.sp, fontFamily = Mono)
                    Text("  ·  ${part.category.label}", color = TextMuted, fontSize = 10.sp)
                    Text("  ·  ${part.offsetText}", color = TextMuted, fontSize = 9.sp, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(4.dp))
            TextButton(
                onClick = onWrite,
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 2.dp),
                modifier = Modifier.height(34.dp),
            ) { Text("写入", color = Mint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}
