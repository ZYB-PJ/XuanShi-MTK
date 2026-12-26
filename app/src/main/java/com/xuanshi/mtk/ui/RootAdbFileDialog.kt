package com.xuanshi.mtk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.xuanshi.mtk.protocol.RootAdbFileManager
import com.xuanshi.mtk.ui.theme.Amber
import com.xuanshi.mtk.ui.theme.Coral
import com.xuanshi.mtk.ui.theme.Cyan
import com.xuanshi.mtk.ui.theme.Mint
import com.xuanshi.mtk.ui.theme.Mono
import com.xuanshi.mtk.ui.theme.Panel
import com.xuanshi.mtk.ui.theme.TextMuted
import com.xuanshi.mtk.ui.theme.TextPrimary
import com.xuanshi.mtk.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Root ADB file operations on a booted device. This is deliberately separate from DA/userdata
 * decryption: Android/TEE must already have unlocked /data, and Magisk must grant su to Shell.
 */
@Composable
fun RootAdbFilesDialog(state: AppUiState, vm: MtkForgeViewModel, onDismiss: () -> Unit) {
    var path by remember { mutableStateOf("/data/local/tmp") }
    var content by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("尚未执行。先点“检查 root ADB 身份”。") }
    var busy by remember { mutableStateOf(false) }
    var confirmWrite by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun runOp(label: String, block: () -> String) {
        if (busy) return
        busy = true
        output = "正在$label…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    check(!state.isBusy) { "当前 DA/刷写操作正在进行，请稍候" }
                    block()
                }
            }
            output = result.fold({ "✓ $label\n$it" }, { "✗ $label 失败\n${it.message ?: it.javaClass.simpleName}" })
            busy = false
        }
    }
    XsDialog(
        title = "Root ADB 文件管理（正常启动后）",
        onDismiss = onDismiss, dismissText = "关闭",
    ) {
        Text(
            "当前 ADB：${state.connected?.displayName ?: "未连接"}。这不是 DA 深刷离线解密：系统正常启动后已经用 TEE 解开 /data，本工具通过 Magisk 授权的 su 在明文 /data 上操作。先确认 ADB 已连接，并在设备 Magisk App → 超级用户中授权 Shell。",
            color = TextSecondary, fontSize = 11.sp, lineHeight = 17.sp,
        )
        Spacer(Modifier.height(7.dp))
        WarningLine(
            "只读取/覆盖文本或删除单个文件；不递归删目录、不替换应用私有二进制。覆盖已有文件会原地截断保留权限与 SELinux 标签；新建文件属主可能为 root。改错系统/应用数据仍可能丢数据或无法开机，请先备份。",
            color = Amber,
        )
        Spacer(Modifier.height(7.dp))
        OutlinedTextField(
            value = path, onValueChange = { path = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("绝对路径 / 目标文件") }, enabled = !busy,
        )
        Spacer(Modifier.height(5.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            XsTextButton("检查 root 身份", { runOp("检查身份") { vm.rootAdbIdentity() } }, enabled = !busy, color = Mint)
            XsTextButton("列出目录", { runOp("列出目录") { vm.rootAdbList(path) } }, enabled = !busy, color = Cyan)
            XsTextButton("读取文本", { runOp("读取文本") { vm.rootAdbReadText(path) } }, enabled = !busy, color = Cyan)
        }
        Spacer(Modifier.height(4.dp))
        Text("输出（最多显示 12000 字符）", color = TextMuted, fontSize = 10.sp)
        Column(
            Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(10.dp)).background(Panel)
                .padding(8.dp),
        ) {
            Text(output.take(12000), color = TextPrimary, fontFamily = Mono, fontSize = 10.sp, lineHeight = 15.sp)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = content, onValueChange = { content = it }, modifier = Modifier.fillMaxWidth(),
            label = { Text("要覆盖写入的文本（UTF-8，最多 256 KiB）") }, enabled = !busy,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = confirmWrite, onCheckedChange = { confirmWrite = it }, enabled = !busy)
            Text("我确认覆盖该文件", color = TextSecondary, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            XsTextButton(
                "覆盖写入", {
                    runOp("覆盖写入") { vm.rootAdbOverwriteText(path, content) }
                    confirmWrite = false
                }, enabled = !busy && confirmWrite, color = Amber,
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = confirmDelete, onCheckedChange = { confirmDelete = it }, enabled = !busy)
            Text("我确认删除这个文件", color = TextSecondary, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            XsTextButton(
                "删除文件", {
                    runOp("删除文件") { vm.rootAdbDeleteFile(path) }
                    confirmDelete = false
                }, enabled = !busy && confirmDelete, color = Coral,
            )
        }
        Text(
            "安装 APK 请用“ADB 安装应用”（支持 root ADB 时使用已有的流式/代理安装）。当前未实现二进制文件上传/下载；文本读写只是正常系统解密后的替代，不是离线 data 解密。",
            color = TextMuted, fontSize = 10.sp, lineHeight = 15.sp,
        )
    }
}
