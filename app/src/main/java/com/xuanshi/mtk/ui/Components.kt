package com.xuanshi.mtk.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xuanshi.mtk.R
import com.xuanshi.mtk.model.ConnectionMode
import com.xuanshi.mtk.model.OperationState
import com.xuanshi.mtk.model.PickedFile
import com.xuanshi.mtk.model.formatBytes
import com.xuanshi.mtk.ui.theme.Amber
import com.xuanshi.mtk.ui.theme.Coral
import com.xuanshi.mtk.ui.theme.Cyan
import com.xuanshi.mtk.ui.theme.Ink
import com.xuanshi.mtk.ui.theme.InkSoft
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun modeColor(mode: ConnectionMode): Color = when (mode) {
    ConnectionMode.BROM -> Mint
    ConnectionMode.PRELOADER -> Cyan
    ConnectionMode.DA -> Cyan
    ConnectionMode.FASTBOOT -> Amber
    ConnectionMode.ADB -> Violet
    ConnectionMode.OTHER -> TextSecondary
    ConnectionMode.DEMO -> Cyan
    ConnectionMode.UNKNOWN -> TextMuted
}

fun formatClock(timestamp: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
fun formatDateTime(timestamp: Long): String = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))

@Composable
fun BrandMark(size: Dp = 38.dp, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(size * 0.27f),
        color = Color(0xFF0E1713),
        border = BorderStroke(1.dp, Mint.copy(alpha = 0.22f)),
    ) {
        Box(contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Image(
                painter = painterResource(R.drawable.ic_brand),
        contentDescription = "mtkclient-android",
                modifier = Modifier.size(size * 0.86f),
            )
        }
    }
}

@Composable
fun StatusDot(color: Color, pulse: Boolean = false, size: Dp = 7.dp) {
    val alpha = if (!pulse) 1f else {
        val transition = rememberInfiniteTransition(label = "dot-pulse")
        val value by transition.animateFloat(
            initialValue = 0.35f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(760), RepeatMode.Reverse), label = "dot-alpha",
        )
        value
    }
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(color.copy(alpha = alpha))
            .border(2.dp, color.copy(alpha = 0.16f), CircleShape),
    )
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    pulse: Boolean = false,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = color.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(12.dp))
            } else {
                StatusDot(color, pulse, 6.dp)
            }
            Text(text, color = color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp, maxLines = 1)
        }
    }
}

@Composable
fun ModeBadge(mode: ConnectionMode, modifier: Modifier = Modifier) {
    StatusPill(mode.short, modeColor(mode), modifier)
}

@Composable
fun Tag(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(6.dp), color = color.copy(alpha = 0.12f)) {
        Text(
            text,
            color = color,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            maxLines = 1,
        )
    }
}

@Composable
fun XsCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    glow: Color? = null,
    radius: Dp = 24.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Column(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(PanelHigh, Panel)))
            .border(1.dp, Line.copy(alpha = 0.9f), shape)
            .drawBehind {
                if (glow != null) {
                    val center = Offset(size.width * 0.94f, size.height * 0.04f)
                    val r = size.width * 0.62f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(glow.copy(alpha = 0.15f), Color.Transparent),
                            center = center, radius = r,
                        ),
                        radius = r, center = center,
                    )
                }
            }
            .padding(contentPadding),
        content = content,
    )
}

@Composable
fun XsPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    container: Color = Mint,
    contentColor: Color = OnMint,
    loading: Boolean = false,
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.height(50.dp),
        shape = RoundedCornerShape(15.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = contentColor,
            disabledContainerColor = container.copy(alpha = 0.20f),
            disabledContentColor = contentColor.copy(alpha = 0.45f),
        ),
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(17.dp), color = contentColor, strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun XsSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    contentColor: Color = TextPrimary,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(50.dp),
        shape = RoundedCornerShape(15.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
        border = BorderStroke(1.dp, if (enabled) Line else Line.copy(alpha = 0.5f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color.Transparent,
            contentColor = contentColor,
            disabledContentColor = TextMuted,
        ),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun XsTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Mint,
    enabled: Boolean = true,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = color, disabledContentColor = TextMuted),
    ) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun RoundIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = TextPrimary,
) {
    Surface(
        modifier = modifier.size(40.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = CircleShape,
        color = Panel,
        border = BorderStroke(1.dp, Line),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, tint = if (enabled) tint else TextMuted.copy(alpha = 0.5f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
fun ScreenHeader(
    eyebrow: String,
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(eyebrow, color = Mint, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp, fontFamily = Mono)
            Spacer(Modifier.height(6.dp))
            Text(title, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(5.dp))
                Text(subtitle, color = TextSecondary, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    trailingText: String? = null,
    onTrailingClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = TextMuted, fontSize = 11.sp, lineHeight = 16.sp)
            }
        }
        if (trailingText != null && onTrailingClick != null) {
            XsTextButton(trailingText, onTrailingClick)
        }
    }
}

@Composable
fun DemoBanner(onExit: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Cyan.copy(alpha = 0.075f),
        border = BorderStroke(1.dp, Cyan.copy(alpha = 0.26f)),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(Cyan.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Science, null, tint = Cyan, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("演示模式", color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("所有写入均为本地模拟，不会改动真实设备。", color = TextSecondary, fontSize = 10.sp, lineHeight = 15.sp)
            }
            if (onExit != null) XsTextButton("退出", onExit, color = Cyan)
        }
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
    actionIcon: ImageVector? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(70.dp).clip(RoundedCornerShape(24.dp)).background(PanelHigh).border(1.dp, Line, RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = TextSecondary, modifier = Modifier.size(30.dp)) }
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = TextPrimary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(body, color = TextSecondary, fontSize = 13.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(18.dp))
            XsPrimaryButton(actionText, onAction, icon = actionIcon)
        }
    }
}

@Composable
fun KeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
    valueColor: Color = TextPrimary,
    maxLines: Int = 2,
) {
    Row(modifier = modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Text(label, color = TextMuted, fontSize = 11.sp, modifier = Modifier.width(92.dp))
        Text(
            value,
            color = valueColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = if (mono) Mono else null,
            lineHeight = 18.sp,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
fun XsDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmText: String? = null,
    onConfirm: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
    dismissText: String? = "取消",
    confirmColor: Color = Mint,
    confirmContent: Color = OnMint,
    dismissible: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = { if (dismissible) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = dismissible, dismissOnClickOutside = dismissible),
    ) {
        Box(Modifier.fillMaxSize().padding(horizontal = 22.dp), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp).heightIn(max = 720.dp),
                shape = RoundedCornerShape(26.dp),
                color = PanelHigh,
                border = BorderStroke(1.dp, Line),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                Column(Modifier.padding(start = 22.dp, end = 16.dp, top = 14.dp, bottom = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = MaterialTheme.typography.titleLarge, color = TextPrimary, modifier = Modifier.weight(1f))
                        IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp), enabled = dismissible) {
                            Icon(Icons.Rounded.Close, "关闭", tint = TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Column(
                        Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()).padding(end = 6.dp),
                        content = content,
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (dismissText != null) {
                            TextButton(onClick = onDismiss, enabled = dismissible) {
                                Text(dismissText, color = TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (confirmText != null && onConfirm != null) {
                            XsPrimaryButton(confirmText, onConfirm, enabled = confirmEnabled, container = confirmColor, contentColor = confirmContent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun OperationOverlay(operation: OperationState) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(Ink.copy(alpha = 0.88f)).padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 370.dp),
                shape = RoundedCornerShape(28.dp),
                color = PanelHigh,
                border = BorderStroke(1.dp, Mint.copy(alpha = 0.24f)),
                tonalElevation = 0.dp,
            ) {
                Column(Modifier.padding(24.dp)) {
                    Box(
                        Modifier.size(56.dp).clip(RoundedCornerShape(19.dp)).background(Mint.copy(alpha = 0.13f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(Modifier.size(28.dp), color = Mint, strokeWidth = 2.5.dp, trackColor = Line)
                    }
                    Spacer(Modifier.height(18.dp))
                    Text(operation.title, style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                    Spacer(Modifier.height(7.dp))
                    Text(operation.detail, color = TextSecondary, fontSize = 13.sp, lineHeight = 20.sp)
                    Spacer(Modifier.height(18.dp))
                    val p = operation.progress
                    if (p != null) {
                        LinearProgressIndicator(
                            progress = { p.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                            color = Mint, trackColor = Line,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth()) {
                            Text("${(p.coerceIn(0f, 1f) * 100).toInt()}%", color = Mint, fontSize = 11.sp, fontFamily = Mono, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("请保持 USB 连接", color = TextMuted, fontSize = 10.sp)
                        }
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                            color = Mint, trackColor = Line,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    operation.metrics?.takeIf { it.isNotBlank() }?.let { metrics ->
                        Text(metrics, color = Cyan, fontSize = 11.sp, fontFamily = Mono, lineHeight = 17.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    Text("操作进行中，请勿断开数据线或关闭应用。", color = TextMuted, fontSize = 10.sp)
                }
            }
        }
    }
}

private data class NavEntry(val label: String, val icon: ImageVector)

@Composable
fun BottomNav(currentTab: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        NavEntry("终端", Icons.Rounded.Terminal),
        NavEntry("分区", Icons.Rounded.Storage),
        NavEntry("刷写", Icons.Rounded.Bolt),
        NavEntry("解锁", Icons.Rounded.LockOpen),
        NavEntry("更多", Icons.Rounded.MoreHoriz),
    )
    Surface(
        color = InkSoft,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        border = BorderStroke(1.dp, Line.copy(alpha = 0.85f)),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == currentTab
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .selectable(selected, onClick = { onSelect(index) }, role = Role.Tab)
                        .padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .width(44.dp).height(30.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(if (selected) Mint.copy(alpha = 0.14f) else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            item.icon, contentDescription = item.label,
                            tint = if (selected) Mint else TextMuted,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        item.label,
                        color = if (selected) Mint else TextMuted,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
fun SortChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    color: Color = Mint,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.clip(CircleShape).clickable(onClick = onClick),
        shape = CircleShape,
        color = if (selected) color.copy(alpha = 0.14f) else Panel,
        border = BorderStroke(1.dp, if (selected) color.copy(alpha = 0.60f) else Line),
    ) {
        Text(
            label,
            color = if (selected) color else TextSecondary,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            maxLines = 1,
        )
    }
}

@Composable
fun FilePickerBox(
    picked: PickedFile?,
    onPick: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = "选择 raw 镜像文件",
    subtitle: String = "支持 .img / .bin，不接受 Android sparse 镜像",
    accent: Color = Mint,
) {
    Surface(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onPick),
        shape = RoundedCornerShape(18.dp),
        color = Panel,
        border = BorderStroke(1.dp, if (picked != null) accent.copy(alpha = 0.35f) else Line),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(accent.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.FolderOpen, null, tint = accent, modifier = Modifier.size(21.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    picked?.name ?: title,
                    color = if (picked != null) TextPrimary else TextPrimary,
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    if (picked != null) formatBytes(picked.size) + " · 点击更换镜像" else subtitle,
                    color = TextMuted, fontSize = 10.sp, maxLines = 2, lineHeight = 14.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(if (picked == null) "选择" else "更换", color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun WarningLine(text: String, color: Color = Amber, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Icon(Icons.Rounded.WarningAmber, null, tint = color, modifier = Modifier.padding(top = 1.dp).size(15.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = TextSecondary, fontSize = 11.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f))
    }
}
