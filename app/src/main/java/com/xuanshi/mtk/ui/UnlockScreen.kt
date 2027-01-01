package com.xuanshi.mtk.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xuanshi.mtk.MtkForgeViewModel
import com.xuanshi.mtk.model.AppUiState
import com.xuanshi.mtk.model.UnlockInspection
import com.xuanshi.mtk.model.lockStateLabel
import com.xuanshi.mtk.ui.theme.Amber
import com.xuanshi.mtk.ui.theme.Coral
import com.xuanshi.mtk.ui.theme.Cyan
import com.xuanshi.mtk.ui.theme.Line
import com.xuanshi.mtk.ui.theme.Mint
import com.xuanshi.mtk.ui.theme.Mono
import com.xuanshi.mtk.ui.theme.Panel
import com.xuanshi.mtk.ui.theme.TextMuted
import com.xuanshi.mtk.ui.theme.TextPrimary
import com.xuanshi.mtk.ui.theme.TextSecondary

@Composable
fun UnlockScreen(
    state: AppUiState,
    vm: MtkForgeViewModel,
    onGoHome: () -> Unit,
) {
    val ins = state.unlockInspection
    val ready = state.daReady
    var confirm by remember { mutableStateOf(false) }
    var oemConfirm by remember { mutableStateOf(false) }
    var avbConfirm by remember { mutableStateOf(false) }
    val already = ins?.alreadyUnlocked == true
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        ScreenHeader(
            eyebrow = "BOOTLOADER / SECCFG",
            title = "解锁 Bootloader",
            subtitle = "seccfg V3/V4 · SHA-256 / SEJ-SW / SEJ-V2 / HACC · 校验通过才写入",
            trailing = {
                RoundIconButton(Icons.Rounded.Refresh, "重新检测解锁条件", { vm.inspectUnlock() }, enabled = ready && !state.isBusy)
            },
        )
        if (state.demoMode) {
            Spacer(Modifier.height(10.dp))
            DemoBanner(onExit = { vm.disconnect() })
        }
        Spacer(Modifier.height(14.dp))

        UnlockHero(ready, ins, already)
        Spacer(Modifier.height(12.dp))

        UnlockChecklist(ready, ins)

        if (ins != null) {
            Spacer(Modifier.height(12.dp))
            InspectionCard(ins)
        }

        Spacer(Modifier.height(12.dp))
        UnlockBoundaryCard()

        Spacer(Modifier.height(16.dp))
        if (!ready) {
            XsPrimaryButton(
                "去连接设备并进入 DA", onGoHome,
                modifier = Modifier.fillMaxWidth(), icon = Icons.Rounded.Usb,
            )
        } else if (ins?.canUnlock == true) {
            XsPrimaryButton(
                if (state.demoMode) "模拟一键免清数据解锁" else "一键免清数据解锁",
                { confirm = true }, modifier = Modifier.fillMaxWidth(), icon = Icons.Rounded.LockOpen,
                container = Amber, contentColor = Color(0xFF2A1600),
            )
            Spacer(Modifier.height(8.dp))
            XsSecondaryButton("重新检测 seccfg", { vm.inspectUnlock() }, Modifier.fillMaxWidth(), enabled = !state.isBusy, icon = Icons.Rounded.Refresh)
        } else if (already) {
            XsSecondaryButton("重新读取当前 seccfg", { vm.inspectUnlock() }, Modifier.fillMaxWidth(), enabled = !state.isBusy, icon = Icons.Rounded.Refresh)
        } else {
            XsPrimaryButton(
                "当前设备不满足安全写入条件", {}, modifier = Modifier.fillMaxWidth(), enabled = false, icon = Icons.Rounded.Shield,
            )
            Spacer(Modifier.height(8.dp))
            XsSecondaryButton("重新检测 seccfg", { vm.inspectUnlock() }, Modifier.fillMaxWidth(), enabled = !state.isBusy, icon = Icons.Rounded.Refresh)
        }
        if (ready && ins != null) {
            Spacer(Modifier.height(8.dp))
            XsSecondaryButton(
                "OEM 解锁（FRP 标志位）", { oemConfirm = true }, Modifier.fillMaxWidth(),
                enabled = !state.isBusy, icon = Icons.Rounded.LockOpen,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                "单独写入 frp 末尾 OEM 解锁标志并清理 FRP 标记；不等于绕过所有厂商校验。操作前自动备份 frp。",
                color = TextMuted, fontSize = 10.sp, lineHeight = 14.sp,
            )
            Spacer(Modifier.height(8.dp))
            XsSecondaryButton(
                "一键关闭 AVB / dm-verity（修补 VBMETA）", { avbConfirm = true }, Modifier.fillMaxWidth(),
                enabled = !state.isBusy, icon = Icons.Rounded.Shield,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                "校验所有 vbmeta* 分区的完整 AVB0 元数据，把 flags 的 bit0/bit1 置位（关闭 verity 与 verification，保留其它位）；自动备份原分区并回读校验。",
                color = TextMuted, fontSize = 10.sp, lineHeight = 14.sp,
            )
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirm && ins != null) {
        UnlockConfirmDialog(
            ins = ins, demo = state.demoMode,
            onDismiss = { confirm = false },
            onConfirm = { confirm = false; vm.unlockBootloader() },
        )
    }
    if (oemConfirm) {
        OemUnlockConfirmDialog(
            demo = state.demoMode,
            onDismiss = { oemConfirm = false },
            onConfirm = { oemConfirm = false; vm.oemUnlockFrp() },
        )
    }
    if (avbConfirm) {
        AvbConfirmDialog(
            demo = state.demoMode,
            onDismiss = { avbConfirm = false },
            onConfirm = { avbConfirm = false; vm.patchVbmetaDisableAvb() },
        )
    }
}

@Composable
private fun UnlockHero(ready: Boolean, ins: UnlockInspection?, already: Boolean) {
    val can = ins?.canUnlock == true
    val color = when {
        already -> Mint
        can -> Amber
        else -> TextSecondary
    }
    val eyebrow: String
    val title: String
    val subtitle: String
    when {
        !ready -> {
            eyebrow = "WAITING FOR DA"; title = "等待 DA 会话"
            subtitle = "解锁流程必须通过 DA 读取真实的 seccfg 分区。先完成 BROM / Preloader 握手，再加载 DA。"
        }
        ins == null -> {
            eyebrow = "WAITING FOR SECCFG"; title = "尚未检测解锁条件"
            subtitle = "点右上角重新检测，应用会读取 seccfg 并依次校验 SHA-256、SEJ-SW、SEJ-V2、HACC 或本机已知 SEJ 配置。"
        }
        !ins.partitionFound -> {
            eyebrow = "SECCFG NOT FOUND"; title = "无法定位 seccfg"
            subtitle = ins.message.ifBlank { "当前分区表中没有找到 seccfg 分区，无法执行免清解锁。" }
        }
        already -> {
            eyebrow = "CURRENT STATE / UNLOCKED"; title = "设备已处于解锁状态"
            subtitle = "seccfg 的 lock_state 为 3，哈希校验通过（SHA-256 或本机 SEJ 硬件配置）。请重启后检查系统里的 OEM 解锁状态。"
        }
        !ins.hashVerified -> {
            eyebrow = "UNSUPPORTED HASH BRANCH"; title = "该 seccfg 结构不可自动处理"
            subtitle = ins.message.ifBlank { "未通过可验证的哈希分支；应用不会改写无法识别或无法重签的 seccfg。" }
        }
        can -> {
            eyebrow = "READY / V4 SOFT HASH"; title = "检测到可安全解锁的结构"
            subtitle = "seccfg 为 ${ins.version} · ${ins.hashMode}，lock_state 为 LOCKED。应用会先备份原分区，再按匹配到的算法重签解锁结构。"
        }
        else -> {
            eyebrow = "CHECK REQUIRED"; title = "需要进一步确认"
            subtitle = ins.message.ifBlank { "当前 seccfg 状态不在自动解锁分支内。" }
        }
    }
    XsCard(glow = color.takeIf { it != TextSecondary }, contentPadding = PaddingValues(20.dp), radius = 26.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(58.dp).clip(RoundedCornerShape(19.dp)).background(color.copy(alpha = 0.12f)).border(1.dp, color.copy(alpha = 0.25f), RoundedCornerShape(19.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (already) Icons.Rounded.LockOpen else Icons.Rounded.Lock, null, tint = color, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(eyebrow, color = color, fontSize = 9.sp, fontFamily = Mono, fontWeight = FontWeight.Bold, letterSpacing = 1.0.sp)
                Spacer(Modifier.height(4.dp))
                Text(title, color = TextPrimary, fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(subtitle, color = TextSecondary, fontSize = 12.sp, lineHeight = 19.sp)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Tag(if (ready) "DA 就绪" else "需要 DA", if (ready) Mint else TextSecondary)
            if (ins != null) {
                Tag(if (ins.hashVerified) "哈希通过" else "哈希未通过", if (ins.hashVerified) Mint else Amber)
                Tag(ins.lockStateLabel, if (already) Mint else Amber)
            }
        }
    }
}

@Composable
private fun UnlockChecklist(ready: Boolean, ins: UnlockInspection?) {
    val s1 = ready
    val s2 = ins != null && ins.partitionFound && ins.hashVerified
    val s3 = ins?.backupPath != null || ins?.alreadyUnlocked == true
    val s4 = ins?.alreadyUnlocked == true
    XsCard(contentPadding = PaddingValues(17.dp), radius = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("解锁检查清单", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text("4 CHECKS", color = TextMuted, fontSize = 8.sp, fontFamily = Mono, letterSpacing = 1.0.sp)
        }
        Spacer(Modifier.height(13.dp))
        ChecklistStep("1", "建立 DA 深刷会话", if (s1) "会话已就绪，可读取存储" else "需要先完成握手并加载 DA", s1)
        Spacer(Modifier.height(11.dp))
        ChecklistStep("2", "读取并校验 seccfg", if (s2) "${ins?.version ?: "seccfg"} · ${ins?.hashMode ?: "哈希"} 校验通过" else "仅接受能验证并重签的 V3/V4 分支", s2)
        Spacer(Modifier.height(11.dp))
        ChecklistStep("3", "备份原始 seccfg", if (ins?.backupPath != null) "已生成解锁前原始备份" else if (s3) "已解锁，无需再写入" else "会在写入前自动保存到备份目录", s3)
        Spacer(Modifier.height(11.dp))
        ChecklistStep("4", "写入 UNLOCKED 并回读校验", if (s4) "当前 seccfg 已是 UNLOCKED" else "写入后立即回读 lock_state 与哈希", s4)
    }
}

@Composable
private fun ChecklistStep(number: String, title: String, body: String, done: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(30.dp).clip(CircleShape)
                .background(if (done) Mint.copy(alpha = 0.16f) else Panel)
                .border(1.dp, if (done) Mint.copy(alpha = 0.55f) else Line, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (done) Icon(Icons.Rounded.Check, null, tint = Mint, modifier = Modifier.size(15.dp))
            else Text(number, color = TextMuted, fontSize = 10.sp, fontFamily = Mono, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (done) TextPrimary else TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(1.dp))
            Text(body, color = TextMuted, fontSize = 10.sp, lineHeight = 14.sp)
        }
        if (done) Icon(Icons.Rounded.CheckCircle, null, tint = Mint, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun InspectionCard(ins: UnlockInspection) {
    XsCard(contentPadding = PaddingValues(17.dp), radius = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Shield, null, tint = Cyan, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text("seccfg 检查结果", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Tag(if (ins.hashVerified) "可验证" else "已拒绝", if (ins.hashVerified) Mint else Amber)
        }
        Spacer(Modifier.height(10.dp))
        KeyValueRow("分区结构", ins.version)
        KeyValueRow("哈希分支", ins.hashMode)
        KeyValueRow("锁状态", ins.lockStateLabel + if (ins.lockState != null) "  (lock_state=${ins.lockState})" else "", mono = true, valueColor = if (ins.alreadyUnlocked) Mint else Amber)
        KeyValueRow(
            "OEM 解锁标志",
            when (ins.oemUnlockAllowed) {
                true -> "已开启（frp 末尾=1）"
                false -> "未开启（frp 末尾=0）"
                null -> "未能读取（需要 frp 分区）"
            },
            valueColor = when (ins.oemUnlockAllowed) { true -> Mint; false -> Amber; null -> TextMuted },
        )
        KeyValueRow("哈希校验", if (ins.hashVerified) "通过" else "未通过", valueColor = colorSafe(ins.hashVerified))
        KeyValueRow("原始备份", ins.backupPath ?: if (ins.alreadyUnlocked) "已经是解锁状态" else "写入前自动保存")
        if (ins.message.isNotBlank()) {
            Spacer(Modifier.height(7.dp))
            Surface(shape = RoundedCornerShape(13.dp), color = Panel, border = BorderStroke(1.dp, Line)) {
                Text(ins.message, color = TextSecondary, fontSize = 11.sp, lineHeight = 17.sp, modifier = Modifier.padding(11.dp))
            }
        }
    }
}

private fun colorSafe(ok: Boolean): Color = if (ok) Mint else Amber

@Composable
private fun UnlockBoundaryCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        color = Amber.copy(alpha = 0.055f), border = BorderStroke(1.dp, Amber.copy(alpha = 0.25f)),
    ) {
        Column(Modifier.padding(17.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.WarningAmber, null, tint = Amber, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("这不是通用强解工具", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(10.dp))
            Bullet("已实现 seccfg V3/V4 与 SHA-256、SEJ-SW AES-256、SEJ-V2 AES-128/XOR、HACC 硬件签名分支（HACC 依赖 DA Extensions 与芯片支持），并保留本机已知 SEJ 配置分支。未知布局或无法验证的哈希仍会明确拒绝；不包含 BROM/DA 漏洞载荷，不绕过 DAA、SLA、SBC 或签名启动。")
            Spacer(Modifier.height(8.dp))
            Bullet("通用分支把 lock_state 改为 UNLOCKED(3)、dm_verity_state 改为 1 并保留 sboot_runtime；本机已知硬件配置按原配置重放，不强行改 dm_verity_state。不会触碰 userdata，但厂商是否接受修改后的 seccfg 仍需实机验证。")
            Spacer(Modifier.height(8.dp))
            Bullet("写入前自动备份原 seccfg，写入后立即回读验证；校验失败时会尝试写回原结构。仍建议先准备可救砖的完整刷机包并另行备份数据。")
            Spacer(Modifier.height(8.dp))
            Bullet("部分机型即使 seccfg 变为 UNLOCKED，也可能被 RPMB、厂商校验或其他锁状态阻止；这部分不在本版本处理范围内。")
        }
    }
}

@Composable
private fun Bullet(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 6.dp).size(4.dp).clip(CircleShape).background(Amber.copy(alpha = 0.75f)))
        Spacer(Modifier.width(9.dp))
        Text(text, color = TextSecondary, fontSize = 11.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun UnlockConfirmDialog(
    ins: UnlockInspection,
    demo: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    var ack by remember { mutableStateOf(false) }
    val knownProfile = ins.hashMode.contains("刷机匣")
    XsDialog(
        title = if (demo) "确认模拟解锁" else "确认写入 seccfg",
        onDismiss = onDismiss,
        confirmText = if (demo) "模拟解锁" else "写入解锁结构",
        onConfirm = onConfirm,
        confirmEnabled = ack,
        confirmColor = Amber, confirmContent = Color(0xFF2A1600),
    ) {
        Text("应用将执行以下步骤：", color = TextSecondary, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        KeyValueRow("当前状态", "${ins.lockStateLabel} → UNLOCKED (3)", mono = true, valueColor = Amber)
        KeyValueRow(
            "哈希",
            if (knownProfile) "写入本机已知 SEJ 硬件哈希配置（dm_verity_state 保持 0）"
            else "按 ${ins.hashMode} 重签 V${ins.version} 解锁结构；通用分支写入 dm_verity_state=1",
            valueColor = Mint,
        )
        KeyValueRow("数据分区", "不格式化 userdata / metadata / 内部存储", valueColor = Mint)
        KeyValueRow("自动备份", "完整原始 seccfg 分区保存到公共备份目录 Documents/MTKForge/backups", valueColor = Mint)
        Spacer(Modifier.height(10.dp))
        WarningLine("写入仍可能导致设备无法启动，尤其是厂商额外校验锁状态、使用 RPMB 或 seccfg 布局存在差异的机型。请先确认你有可恢复的刷机包。", color = Amber)
        Spacer(Modifier.height(7.dp))
        WarningLine("强解前请确认已在设备的开发者选项中开启 OEM 解锁。DA 模式不运行 Android，应用无法读取该开关；若这里没有 OEM 解锁选项或无法打开，请先在系统里处理后再继续。", color = Cyan)
        Spacer(Modifier.height(9.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = ack, onCheckedChange = { ack = it },
                colors = CheckboxDefaults.colors(checkedColor = Amber, checkmarkColor = Color(0xFF2A1600), uncheckedColor = TextMuted),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                if (demo) "我理解这是演示模拟，不会对真实设备生效。"
                else "我已备份数据和关键分区，并理解该实验性解锁存在变砖风险。",
                color = TextSecondary, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun OemUnlockConfirmDialog(
    demo: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    var ack by remember { mutableStateOf(false) }
    XsDialog(
        title = if (demo) "确认模拟 OEM 解锁" else "确认写入 OEM 解锁标志",
        onDismiss = onDismiss,
        confirmText = if (demo) "模拟 OEM 解锁" else "写入 frp 标志",
        onConfirm = onConfirm,
        confirmEnabled = ack,
        confirmColor = Amber, confirmContent = Color(0xFF2A1600),
    ) {
        Text(
            "应用会读取 frp 分区并先完整备份，然后将末尾字节写为 1（OEM unlock），并清空常见的 FRP 账户标记；最后回读确认末尾字节。不改 userdata 分区。",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(10.dp))
        WarningLine(
            "frp 内容布局因厂商而异，修改后可能出现 FRP/OEM 状态异常；请确认你拥有这台设备且已保留备份。本功能参考 mtkclient-rs 的 security::frp 实现，仅对存在 frp 分区的设备可用。",
            color = Amber,
        )
        Spacer(Modifier.height(9.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = ack, onCheckedChange = { ack = it },
                colors = CheckboxDefaults.colors(checkedColor = Amber, checkmarkColor = Color(0xFF2A1600), uncheckedColor = TextMuted),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                if (demo) "我理解这是演示模拟。"
                else "我已备份 frp，并理解修改 FRP 分区标记的风险。",
                color = TextSecondary, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun AvbConfirmDialog(demo: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var ack by remember { mutableStateOf(false) }
    XsDialog(
        title = "关闭 AVB / dm-verity",
        onDismiss = onDismiss,
        confirmText = if (demo) "模拟修补 VBMETA" else "写入 VBMETA 禁用位",
        onConfirm = onConfirm,
        confirmEnabled = ack,
        confirmColor = Amber, confirmContent = Color(0xFF2A1600),
    ) {
        Text(
            "应用会遍历所有 vbmeta* 分区，校验 AVB0 版本与认证块/辅助块边界，读取并备份原始分区，把偏移 0x78 的大端 flags 的 bit0（verity）和 bit1（verification）置位并保留其它位，再写回并回读确认。",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(10.dp))
        WarningLine("修改 VBmeta 后设备可能显示“启动损坏”警告或出现系统完整性提示；它关闭的是 Android Verified Boot 校验，不是解锁 bootloader。请先备份，并确认有可恢复的固件。", color = Amber)
        Spacer(Modifier.height(9.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = ack, onCheckedChange = { ack = it },
                colors = CheckboxDefaults.colors(checkedColor = Amber, checkmarkColor = Color(0xFF2A1600), uncheckedColor = TextMuted),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                if (demo) "我理解这是模拟操作。"
                else "我已备份原始 vbmeta 分区，并理解关闭 AVB 的风险。",
                color = TextSecondary, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f),
            )
        }
    }
}
