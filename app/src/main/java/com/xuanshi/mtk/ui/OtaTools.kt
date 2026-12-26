package com.xuanshi.mtk.ui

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xuanshi.mtk.MtkForgeViewModel
import com.xuanshi.mtk.model.AppUiState
import com.xuanshi.mtk.model.formatBytes
import com.xuanshi.mtk.ui.theme.Amber
import com.xuanshi.mtk.ui.theme.Coral
import com.xuanshi.mtk.ui.theme.Cyan
import com.xuanshi.mtk.ui.theme.Mint
import com.xuanshi.mtk.ui.theme.Mono
import com.xuanshi.mtk.ui.theme.TextMuted
import com.xuanshi.mtk.ui.theme.TextPrimary
import com.xuanshi.mtk.ui.theme.TextSecondary

@Composable
private fun ToolCheck(checked: Boolean, onChange: (Boolean) -> Unit, text: String, accent: Color) {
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
fun OtaDownloadDialog(state: AppUiState, vm: MtkForgeViewModel, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var includeUserdata by remember { mutableStateOf(false) }
    var ack by remember { mutableStateOf(false) }
    val ready = state.daReady && state.partitions.isNotEmpty() && !state.isBusy
    XsDialog(
        title = "OTA / ZIP 下载 → 检测 → 解包",
        onDismiss = onDismiss,
        confirmText = "下载并解包到批量队列",
        onConfirm = {
            onDismiss()
            vm.downloadInspectAndStageOta(url, includeUserdata)
        },
        confirmEnabled = ready && url.trim().startsWith("http") && ack,
        confirmColor = Cyan, confirmContent = Color(0xFF022126),
    ) {
        Text(
            "需要已连接 DA 深刷并读取分区表。应用会下载链接文件，按 ZIP 魔数识别（不要求 .zip 后缀），检查完整镜像/差分包/payload.bin/OTA 脚本类型，只解包与当前设备分区名或 scatter 匹配的 raw .img/.bin，然后把镜像加入批量队列供你确认刷写。",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(9.dp))
        KeyValueRow("支持直接解包", "含 raw .img/.bin 的完整镜像包；可用内置 scatter 的 file_name→partition_name 映射", valueColor = Mint)
        KeyValueRow("会拒绝", "增量/补丁包、仅 payload.bin 的 A/B OTA、仅 recovery-script/.new.dat 的包；不会执行 ZIP 内脚本", valueColor = Amber)
        KeyValueRow("降级", "raw 写入不比较版本，不拦截旧版完整包；但可能触发不可逆防回滚", valueColor = Amber)
        Spacer(Modifier.height(9.dp))
        OutlinedTextField(
            value = url, onValueChange = { url = it.trim() }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("OTA / ZIP 下载直链（http / https，后缀可任意）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), enabled = !state.isBusy,
        )
        Spacer(Modifier.height(7.dp))
        ToolCheck(
            checked = includeUserdata, onChange = { includeUserdata = it },
            text = "如果包里有 userdata.img，也写入 userdata（会清空用户数据）。默认不勾选，即保留 userdata；仅刷写分区本身通常不触发恢复出厂。",
            accent = Coral,
        )
        Spacer(Modifier.height(4.dp))
        WarningLine(
            "本应用不会执行 updater-script、动态分区合并或 update_engine，因此不等于完整 Android OTA 安装器。只刷与设备 GPT/自定义分区精确同名且不超过分区大小的完整 raw 镜像；BOOT/AVB/LK 等关键分区写错仍可能变砖。请先备份并确认包来自可信固件。",
            color = Amber,
        )
        Spacer(Modifier.height(5.dp))
        ToolCheck(
            checked = ack, onChange = { ack = it },
            text = "我理解只直接刷入匹配的 raw 完整镜像、不会自动执行 OTA 脚本；已备份并接受降级/防回滚风险。",
            accent = Cyan,
        )
    }
}

@Composable
fun BatchFlashImportDialog(state: AppUiState, vm: MtkForgeViewModel, onDismiss: () -> Unit) {
    var includeUserdata by remember { mutableStateOf(false) }
    val ready = state.daReady && state.partitions.isNotEmpty() && !state.isBusy
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            onDismiss()
            vm.stageFolderImagesToQueue(uri, includeUserdata)
        }
    }
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onDismiss()
            vm.stageZipImagesToQueue(uri, includeUserdata)
        }
    }
    XsDialog(title = "文件夹 / ZIP 按分区名批量入队", onDismiss = onDismiss, dismissText = "关闭") {
        Text(
            "扫描文件夹或 ZIP 中的 .img/.bin，用文件名（去掉扩展名）匹配当前设备分区表的名称，例如 boot.img → boot、vendor_bin.bin → vendor_bin。也可先添加自定义分区。匹配的镜像会进入「刷写」页的批量队列，严格核对后点开始刷写。",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(9.dp))
        KeyValueRow("适用", "自定义地址分区、隐藏备份分区、按分区命名的整目录/ZIP raw 镜像", valueColor = Mint)
        KeyValueRow("ZIP 识别", "按 PK 魔数，不依赖 .zip 后缀；内容可为任意后缀文件", valueColor = Mint)
        KeyValueRow("不匹配", "名称不在 GPT/自定义分区中、镜像大于分区、重复项会被跳过并在日志说明", valueColor = Amber)
        Spacer(Modifier.height(7.dp))
        ToolCheck(
            checked = includeUserdata, onChange = { includeUserdata = it },
            text = "同时导入 userdata.img（会清空用户数据）。默认不勾选，保留 userdata。",
            accent = Coral,
        )
        Spacer(Modifier.height(8.dp))
        XsPrimaryButton(
            "选择文件夹并加入队列", { folderPicker.launch(null) }, Modifier.fillMaxWidth(),
            enabled = ready, container = Cyan, contentColor = Color(0xFF022126),
        )
        Spacer(Modifier.height(7.dp))
        XsSecondaryButton(
            "选择 ZIP 并加入队列", { zipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
            Modifier.fillMaxWidth(), enabled = ready,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (ready) "当前队列已有 ${state.daFlashQueue.size} 项。ZIP 只解出匹配的 raw 镜像到应用私有暂存目录；不会执行其中脚本。"
            else "请先在 DA 深刷模式读取分区表，才能匹配分区名并加入队列。",
            color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp,
        )
    }
}

@Composable
fun CustomPartitionDialog(state: AppUiState, vm: MtkForgeViewModel, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var offset by remember { mutableStateOf("0x") }
    var size by remember { mutableStateOf("0x") }
    val ready = state.daReady && !state.isBusy
    val invalid = state.partitions.any { it.name.equals(name.trim(), true) }
    XsDialog(
        title = "自定义地址分区",
        onDismiss = onDismiss,
        confirmText = "添加自定义分区",
        confirmEnabled = ready && name.isNotBlank() && offset.length > 2 && size.length > 2 && !invalid,
        confirmColor = Cyan, confirmContent = Color(0xFF022126),
        onConfirm = {
            if (vm.addCustomPartition(name, offset, size)) onDismiss()
        },
    ) {
        Text(
            "为 GPT 没列出或不可见的区域建立只存在于本应用的分区定义。起始地址和大小按十六进制解析（支持 0x 前缀），例如 offset 0x100000、size 0x200000。定义不会写入 GPT，只影响本应用的备份、读取和写入目标。",
            color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(9.dp))
        OutlinedTextField(
            value = name, onValueChange = { name = it.trim().take(40) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("分区名（字母/数字/._-）") }, isError = invalid, enabled = ready,
        )
        if (invalid) Text("名称已存在", color = Coral, fontSize = 10.sp)
        Spacer(Modifier.height(7.dp))
        OutlinedTextField(
            value = offset, onValueChange = { offset = it.trim() }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("起始地址（十六进制，例 0x00100000）") }, enabled = ready,
          textStyle = androidx.compose.ui.text.TextStyle(fontFamily = Mono, fontSize = 13.sp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        )
        Spacer(Modifier.height(7.dp))
        OutlinedTextField(
            value = size, onValueChange = { size = it.trim() }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("大小（十六进制，例 0x00200000）") }, enabled = ready,
            textStyle = androidx.compose.ui.text.TextStyle(fontFamily = Mono, fontSize = 13.sp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        )
        Spacer(Modifier.height(8.dp))
        KeyValueRow("可寻址容量", "0x${(state.storage?.capacityBytes ?: 0L).toString(16)} · ${formatBytes(state.storage?.capacityBytes ?: 0L)}", mono = true, valueColor = Cyan)
        Spacer(Modifier.height(4.dp))
        WarningLine(
            "地址/大小错误会读错或覆盖其它分区（包括 GPT、boot、preloader、userdata）。建议先备份原区域并核对相邻分区边界；写入仍走 DA 原始块操作与批量队列确认。",
            color = Amber,
        )
        val custom = state.partitions.filter { it.custom }
        if (custom.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("已保存的自定义分区（${custom.size}）", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            custom.forEach { part ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(part.name, color = Mint, fontFamily = Mono, fontSize = 12.sp)
                        Text("0x${part.offsetBytes.toString(16)} · ${part.sizeText}", color = TextMuted, fontFamily = Mono, fontSize = 9.sp)
                    }
                    XsTextButton("移除", { vm.removeCustomPartition(part.name) }, color = Coral)
                }
            }
        }
    }
}
