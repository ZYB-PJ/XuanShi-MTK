package com.xuanshi.mtk.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xuanshi.mtk.MtkForgeViewModel
import com.xuanshi.mtk.model.AppUiState
import com.xuanshi.mtk.model.ConnectionMode
import com.xuanshi.mtk.model.ProtocolKind
import com.xuanshi.mtk.model.TerminalEntry
import com.xuanshi.mtk.protocol.FastbootSession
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

private fun adbLooksDangerous(cmd: String): Boolean = Regex(
    "(^|[;&|]\\s*)(reboot|rm|rmdir|dd|mkfs\\S*|format|wipe|svc\\s+power|pm\\s+(clear|uninstall)|cmd\\s+lock_settings|setprop\\s+\\S*(unlock|lock)|settings\\s+put)\\b",
    RegexOption.IGNORE_CASE,
).containsMatchIn(cmd.trim())

@Composable
fun TerminalScreen(
    state: AppUiState,
    vm: MtkForgeViewModel,
    protocol: ProtocolKind,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val isFastboot = protocol == ProtocolKind.FASTBOOT
    val accent = if (isFastboot) Amber else Violet
    val expectedMode = if (isFastboot) ConnectionMode.FASTBOOT else ConnectionMode.ADB
    val connected = state.connected?.mode == expectedMode
    val entries = state.terminalEntries.filter { it.protocol == protocol }
    var input by rememberSaveable { mutableStateOf("") }
    var pending by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) listState.animateScrollToItem(entries.lastIndex)
    }
    val quick = if (isFastboot) listOf(
        "getvar all", "getvar unlocked", "getvar current-slot", "getvar secure",
        "reboot bootloader", "reboot recovery", "reboot", "flashing unlock",
    ) else listOf(
        "getprop ro.product.model", "getprop ro.bootloader", "uname -a", "id", "wm size",
        "pm list packages -3", "reboot bootloader", "reboot",
    )
    val send: (String) -> Unit = { raw ->
        val cmd = raw.trim()
        if (cmd.isNotEmpty()) {
            val danger = if (isFastboot) FastbootSession.looksDangerous(cmd) else adbLooksDangerous(cmd)
            if (danger) {
                pending = cmd
            } else {
                vm.runTerminal(protocol, cmd)
                input = ""
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Ink).statusBarsPadding().navigationBarsPadding().imePadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIconButton(Icons.Rounded.ArrowBack, "返回", onBack)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (isFastboot) "FASTBOOT CONTROLS" else "ADB SHELL",
                    color = accent, fontSize = 9.sp, fontFamily = Mono, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp,
                )
                Text(if (isFastboot) "Fastboot 控制台" else "ADB 控制台", color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            }
            StatusPill(
                when {
                    state.demoMode -> "演示输出"
                    connected -> "已连接"
                    else -> "未连接"
                },
                when {
                    state.demoMode -> Cyan
                    connected -> accent
                    else -> TextSecondary
                },
                pulse = state.demoMode,
            )
        }
        Spacer(Modifier.height(3.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            quick.forEach { cmd ->
                SortChip(cmd, selected = input == cmd, onClick = { input = cmd }, color = accent)
            }
        }
        Spacer(Modifier.height(9.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("会话输出", color = TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, modifier = Modifier.weight(1f))
            XsTextButton("清空记录", { vm.clearTerminal(protocol) }, color = TextSecondary, enabled = entries.isNotEmpty())
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (entries.isEmpty()) {
                item { ConsoleWelcome(protocol, accent, state, connected) }
            }
            items(entries, key = { it.id }) { entry ->
                TerminalBlock(entry, accent, state.demoMode)
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 25.dp, topEnd = 25.dp),
            color = PanelHigh,
            border = BorderStroke(1.dp, Line),
            tonalElevation = 0.dp,
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$", color = accent, fontFamily = Mono, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp))
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 8.dp),
                        textStyle = TextStyle(color = TextPrimary, fontFamily = Mono, fontSize = 13.sp, lineHeight = 18.sp),
                        cursorBrush = SolidColor(accent),
                        maxLines = 3,
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Send,
                            autoCorrectEnabled = false,
                            capitalization = KeyboardCapitalization.None,
                            keyboardType = KeyboardType.Ascii,
                        ),
                        keyboardActions = KeyboardActions(onSend = { send(input) }),
                        decorationBox = { inner ->
                            Box {
                                if (input.isEmpty()) {
                                    Text(
                                        if (isFastboot) "输入命令，无需 fastboot 前缀…" else "输入 shell 命令，例如 getprop ro.product.model",
                                        color = TextMuted, fontSize = 12.sp, fontFamily = Mono, lineHeight = 18.sp,
                                        modifier = Modifier.padding(vertical = 2.dp),
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    FilledIconButton(
                        onClick = { send(input) }, enabled = input.isNotBlank(),
                        modifier = Modifier.size(44.dp), shape = RoundedCornerShape(14.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = accent, contentColor = Ink,
                            disabledContainerColor = Line, disabledContentColor = TextMuted,
                        ),
                    ) { Icon(Icons.Rounded.Send, "发送", modifier = Modifier.size(18.dp)) }
                }
                Text(
                    if (isFastboot) "输入无需 fastboot 前缀 · 重启、解锁、擦除等命令会二次确认 · flash 文件请走刷写页"
                    else "Enter 发送 · 非交互式 shell · 重启/卸载/清数据等命令会二次确认",
                    color = TextMuted, fontSize = 9.sp, lineHeight = 13.sp, modifier = Modifier.padding(start = 26.dp, top = 1.dp),
                )
            }
        }
    }

    pending?.let { cmd ->
        XsDialog(
            title = "确认执行指令",
            onDismiss = { pending = null },
            confirmText = "执行",
            onConfirm = { pending = null; input = ""; vm.runTerminal(protocol, cmd) },
            confirmColor = accent, confirmContent = Ink,
        ) {
            Text("即将向设备发送：", color = TextSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Surface(shape = RoundedCornerShape(14.dp), color = Panel, border = BorderStroke(1.dp, Line)) {
                Text(cmd, color = accent, fontFamily = Mono, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(12.dp))
            }
            Spacer(Modifier.height(11.dp))
            WarningLine(
                if (isFastboot) "解锁、擦除、重启或改变活动槽位会改变设备启动状态。请确认当前设备、槽位与目标完全正确，并在必要时先完成备份。"
                else "该 shell 命令可能重启设备、卸载应用、清除数据或修改系统设置。请确认命令语义，并知道重启后 USB 会话可能会断开。",
                color = accent,
            )
        }
    }
}

@Composable
private fun ConsoleWelcome(protocol: ProtocolKind, accent: androidx.compose.ui.graphics.Color, state: AppUiState, connected: Boolean) {
    val isFastboot = protocol == ProtocolKind.FASTBOOT
    Surface(shape = RoundedCornerShape(22.dp), color = Panel, border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(17.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                StatusDot(Coral, size = 6.dp)
                StatusDot(Amber, size = 6.dp)
                StatusDot(Mint, size = 6.dp)
            }
            Spacer(Modifier.height(15.dp))
            Text(
                if (isFastboot) "Fastboot 协议控制台就绪" else "ADB Shell 已就绪",
                color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    state.demoMode -> "当前为演示模式：发送的每条命令都只在本地生成模拟输出，不会连接或影响任何真实设备。"
                    connected -> "USB 会话已连接。命令输出会逐条显示在这里；重启类命令可能导致连接断开，需要重新插拔。"
                    isFastboot -> "尚未连接 Fastboot 设备。请返回终端并让设备进入 Fastboot 模式后连接；也可以先进入演示模式体验控制台。"
                    else -> "尚未连接 ADB 设备。请先在终端连接并允许 USB 调试授权；也可以先进入演示模式体验控制台。"
                },
                color = TextSecondary, fontSize = 12.sp, lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Surface(shape = RoundedCornerShape(12.dp), color = Ink, border = BorderStroke(1.dp, Line.copy(alpha = 0.6f))) {
                Text(
                    if (isFastboot) "$ getvar all\n$ reboot bootloader" else "$ getprop ro.product.model\n$ uname -a",
                    color = accent, fontFamily = Mono, fontSize = 11.sp, lineHeight = 19.sp, modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun TerminalBlock(entry: TerminalEntry, accent: androidx.compose.ui.graphics.Color, demo: Boolean) {
    Column {
        Row(verticalAlignment = Alignment.Top) {
            Text("$ ", color = accent, fontFamily = Mono, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(entry.command, color = TextPrimary, fontFamily = Mono, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(5.dp))
        Surface(
            shape = RoundedCornerShape(13.dp),
            color = if (entry.isError) Coral.copy(alpha = 0.065f) else Panel,
            border = BorderStroke(1.dp, if (entry.isError) Coral.copy(alpha = 0.25f) else Line.copy(alpha = 0.75f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(11.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entry.output == "执行中…") {
                        CircularProgressIndicator(Modifier.size(11.dp), color = accent, strokeWidth = 1.5.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        when {
                            demo -> "DEMO · 本地模拟输出"
                            entry.isError -> "ERROR"
                            entry.output == "执行中…" -> "WAITING"
                            else -> "OUTPUT"
                        },
                        color = when {
                            entry.isError -> Coral
                            else -> accent.copy(alpha = 0.8f)
                        },
                        fontSize = 8.sp, fontFamily = Mono, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
                    )
                }
                Spacer(Modifier.height(5.dp))
                val shown = if (entry.output.length > 6000) entry.output.take(6000) + "\n…（输出已截断显示）" else entry.output
                Text(
                    shown, color = if (entry.isError) Coral.copy(alpha = 0.92f) else TextSecondary,
                    fontSize = 11.sp, lineHeight = 17.sp, fontFamily = Mono,
                )
            }
        }
    }
}
