package com.kaixu.android.presentation.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.android.presentation.theme.AndroidPalettes
import com.kaixu.android.presentation.theme.AndroidThemeStore
import com.kaixu.android.presentation.viewmodel.WorkspaceViewModel

/**
 * Android 设置页面：
 * 与重新设计后的 Windows 端设置页完全保持一致——
 * 1. 顶部标题白板；
 * 2. 极简账号信息模块（未登录仅展示「未登录 + 登录」，已登录仅展示「头像与当前账号昵称 + 同步 + 退出登录」）；
 * 3. 统一偏好与说明聚合面板（含同源五套配色方案切换）。
 */
@Composable
internal fun SettingsScreen(
    onBack: () -> Unit,
    online: WorkspaceViewModel? = null,
    onOpenWorkspaces: (() -> Unit)? = null,
) {
    val onlineState = online?.state?.collectAsState()?.value
    val signedIn = onlineState?.signedIn == true
    val nickname = if (signedIn) {
        onlineState?.displayName?.takeIf { it.isNotBlank() } ?: "当前账号"
    } else {
        "未登录"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AndroidKaiXuColors.CanvasBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 顶部标题栏白板
        AndroidPanelCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AndroidSectionIconBadge(
                    kind = AndroidGlyphKind.SETTINGS,
                    background = AndroidKaiXuColors.PrimarySoft,
                    tint = AndroidKaiXuColors.Primary,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("设置与说明", fontSize = 18.5.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
                    Text("账号同步、全局配色与空间说明", fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
                }
            }
        }

        // 账号信息模块（与 Windows 端极简规范严格一致：当前账号昵称、登录 / 同步、退出登录）
        AndroidPanelCard(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 15.dp),
            verticalSpacing = 12.dp,
        ) {
            Text(
                text = "账号信息",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = AndroidKaiXuColors.Muted,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AndroidAccountAvatarBadge(
                    nickname = nickname.takeIf { signedIn },
                    loggedIn = signedIn,
                )
                Text(
                    text = nickname,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (signedIn) AndroidKaiXuColors.Ink else AndroidKaiXuColors.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!signedIn) {
                        AndroidPillButton(
                            text = "登录",
                            onClick = { onOpenWorkspaces?.invoke() },
                            tone = AndroidPillTone.PRIMARY,
                            enabled = onOpenWorkspaces != null,
                            minHeight = 36.dp,
                        )
                    } else {
                        AndroidPillButton(
                            text = "同步",
                            onClick = { online?.refresh() },
                            tone = AndroidPillTone.SOFT,
                            minHeight = 36.dp,
                        )
                        AndroidPillButton(
                            text = "退出登录",
                            onClick = { online?.signOut() },
                            tone = AndroidPillTone.SECONDARY,
                            minHeight = 36.dp,
                        )
                    }
                }
            }
        }

        // 通用偏好与存储说明聚合白板（与 Windows 端统一列表行样式一致）
        AndroidPanelCard(
            contentPadding = PaddingValues(0.dp),
            verticalSpacing = 0.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AndroidSectionIconBadge(
                    kind = AndroidGlyphKind.PALETTE,
                    background = AndroidKaiXuColors.SessionTint,
                    tint = AndroidKaiXuColors.SessionAccent,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("配色方案", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = AndroidKaiXuColors.Ink)
                    Text("与桌面日程联动的全局界面主题色", fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
                }
                AndroidPaletteMenu()
            }

            AndroidHairlineDivider(Modifier.padding(horizontal = 16.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AndroidSectionIconBadge(
                    kind = AndroidGlyphKind.STORAGE,
                    background = AndroidKaiXuColors.SharedTint,
                    tint = AndroidKaiXuColors.SharedAccent,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("离线保存与同步", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = AndroidKaiXuColors.Ink)
                    Text(
                        text = "联网验证身份后 7 天内可离线启动。改动保存在当前账号的本机数据库中，重连后自动合并。前台联网时每分钟同步一次。",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = AndroidKaiXuColors.Muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun AndroidAccountAvatarBadge(
    nickname: String?,
    loggedIn: Boolean,
) {
    val bg = if (loggedIn) AndroidKaiXuColors.PrimarySoft else AndroidKaiXuColors.PillTrack
    val border = if (loggedIn) AndroidKaiXuColors.PrimaryBorder else AndroidKaiXuColors.SubCardBorder
    val initial = nickname?.trim()?.takeIf { it.isNotEmpty() }?.let {
        val cp = it.codePointAt(0)
        String(Character.toChars(cp)).uppercase()
    }

    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (loggedIn && initial != null) {
            Text(
                text = initial,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = AndroidKaiXuColors.Primary,
            )
        } else {
            AndroidVectorGlyph(
                kind = AndroidGlyphKind.USER,
                color = if (loggedIn) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Muted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun AndroidPaletteMenu() {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val angle by animateFloatAsState(targetValue = if (expanded) 180f else 0f, label = "and-palette-chevron")

    Box {
        Surface(
            onClick = { expanded = true },
            shape = CircleShape,
            color = AndroidKaiXuColors.PrimarySoft,
            border = BorderStroke(1.dp, AndroidKaiXuColors.PrimaryBorder),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(11.dp).background(AndroidKaiXuColors.Primary, CircleShape))
                Text(
                    text = AndroidThemeStore.selectedId.displayName,
                    color = AndroidKaiXuColors.PrimaryDeep,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                AndroidVectorGlyph(
                    kind = AndroidGlyphKind.CHEVRON_DOWN,
                    color = AndroidKaiXuColors.Primary,
                    modifier = Modifier.size(11.dp).rotate(angle),
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(14.dp),
            containerColor = Color.White,
        ) {
            AndroidPalettes.all.forEach { option ->
                val isSelected = AndroidThemeStore.selectedId == option.id
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option.id.displayName,
                            color = if (isSelected) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Ink,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 13.sp,
                        )
                    },
                    trailingIcon = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(11.dp).background(option.primary, CircleShape))
                            Box(Modifier.size(8.dp).background(option.sharedAccent, CircleShape))
                            Box(Modifier.size(8.dp).background(option.sessionAccent, CircleShape))
                        }
                    },
                    onClick = {
                        AndroidThemeStore.select(option.id, context)
                        expanded = false
                    },
                )
            }
        }
    }
}
