package com.xuanshi.mtk.ui

import android.content.Context
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xuanshi.mtk.ui.theme.Amber
import com.xuanshi.mtk.ui.theme.Ink
import com.xuanshi.mtk.ui.theme.Mint
import com.xuanshi.mtk.ui.theme.TextMuted
import com.xuanshi.mtk.ui.theme.TextPrimary
import com.xuanshi.mtk.ui.theme.TextSecondary

private const val CONSENT_PREFS = "xuan_shi_startup_consent"
private const val KEY_DISCLAIMER_FOREVER = "disclaimer_forever"
private const val KEY_FREE_FOREVER = "free_notice_forever"
private const val REQUIRED_RISK_PHRASE = "已明白风险"

/**
 * Mandatory startup disclaimer:
 *  - tick "已读"
 *  - type the exact phrase "已明白风险" at the bottom
 *  - optionally tick "永久不再弹出这个弹窗"
 * After it is confirmed the "这个软件完全免费" notice is shown. The disclaimer is skipped on
 * later launches only when the user explicitly chose the permanent option.
 */
@Composable
fun StartupConsentGate() {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(CONSENT_PREFS, Context.MODE_PRIVATE)
    }
    var showDisclaimer by remember { mutableStateOf(!prefs.getBoolean(KEY_DISCLAIMER_FOREVER, false)) }
    var showFreeNotice by remember { mutableStateOf(!prefs.getBoolean(KEY_FREE_FOREVER, false)) }

    if (showDisclaimer) {
        var readChecked by remember { mutableStateOf(false) }
        var riskInput by remember { mutableStateOf("") }
        var neverShow by remember { mutableStateOf(false) }
        val phraseOk = riskInput.trim() == REQUIRED_RISK_PHRASE
        XsDialog(
            title = "免责声明与风险提示",
            onDismiss = {},
            dismissible = false,
            dismissText = null,
            confirmText = "确认并继续",
            confirmEnabled = readChecked && phraseOk,
            onConfirm = {
                if (neverShow) {
                    prefs.edit().putBoolean(KEY_DISCLAIMER_FOREVER, true).apply()
                }
                showDisclaimer = false
            },
        ) {
            Text(
                "本软件按“现状”提供，不附带任何明示或暗示的担保。USB 读写、分区备份、刷写、擦除、解锁 Bootloader、" +
                    "原始内存读写等操作均可能导致设备变砖、数据不可恢复地丢失或失去保修。",
                color = TextSecondary, fontSize = 12.sp, lineHeight = 19.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "请确认你拥有对目标设备的操作权利，理解所有操作风险，并已准备对应机型的原厂固件或救砖方案。" +
                    "重要分区请先完成备份。若操作失败、设备无法开机或数据丢失，需要由你自行承担后果。",
                color = TextSecondary, fontSize = 12.sp, lineHeight = 19.sp,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "本软件完全免费，不上传设备数据、分区镜像或日志，不包含任何破解、绕过签名或绕过硬件安全保护的功能。",
                color = TextMuted, fontSize = 11.sp, lineHeight = 17.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = readChecked,
                    onCheckedChange = { readChecked = it },
                    colors = CheckboxDefaults.colors(checkedColor = Mint, checkmarkColor = Ink),
                )
                Spacer(Modifier.width(6.dp))
                Text("我已阅读并理解以上免责声明（已读）", color = TextPrimary, fontSize = 12.sp, lineHeight = 18.sp)
            }
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = riskInput,
                onValueChange = { riskInput = it },
                modifier = Modifier,
                singleLine = true,
                label = { Text("请输入：$REQUIRED_RISK_PHRASE") },
                textStyle = TextStyle(fontSize = 14.sp, color = TextPrimary),
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = neverShow,
                    onCheckedChange = { neverShow = it },
                    colors = CheckboxDefaults.colors(checkedColor = Mint, checkmarkColor = Ink),
                )
                Spacer(Modifier.width(6.dp))
                Text("永久不再弹出这个弹窗", color = TextSecondary, fontSize = 11.sp, lineHeight = 17.sp)
            }
            if (!phraseOk && riskInput.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("请在输入框中完整填写“$REQUIRED_RISK_PHRASE”。", color = Amber, fontSize = 10.sp, lineHeight = 15.sp)
            }
        }
    } else if (showFreeNotice) {
        var neverShowFree by remember { mutableStateOf(false) }
        val closeFree = {
            if (neverShowFree) prefs.edit().putBoolean(KEY_FREE_FOREVER, true).apply()
            showFreeNotice = false
        }
        XsDialog(
            title = "这个软件完全免费",
            onDismiss = { closeFree() },
            dismissible = false,
            dismissText = null,
            confirmText = "我知道了",
            onConfirm = { closeFree() },
        ) {
            Text(
                "mtkclient-android 完全免费，没有内购、没有付费解锁、没有付费功能，也不要求你付费购买。",
                color = TextPrimary, fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "如果有人在出售本软件或以此收费，请提高警惕。刷机有风险，请先阅读并确认免责声明。",
                color = TextSecondary, fontSize = 12.sp, lineHeight = 19.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = neverShowFree,
                    onCheckedChange = { neverShowFree = it },
                    colors = CheckboxDefaults.colors(checkedColor = Mint, checkmarkColor = Ink),
                )
                Spacer(Modifier.width(6.dp))
                Text("永久不再显示这个免费提示弹窗", color = TextSecondary, fontSize = 11.sp, lineHeight = 17.sp)
            }
        }
    }
}
