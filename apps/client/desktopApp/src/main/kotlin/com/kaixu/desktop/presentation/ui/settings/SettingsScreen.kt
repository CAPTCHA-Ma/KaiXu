package com.kaixu.desktop.presentation.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.*
import com.kaixu.desktop.presentation.ui.records.RecordCompactInput
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceIconKind
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceVectorIcon
import com.kaixu.desktop.sync.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    backLabel: String = "返回首页",
    accountHost: DesktopAppContainer? = null,
    accountSpace: Boolean = false,
    onOpenSources: (() -> Unit)? = null,
) {
    val space = accountHost?.state?.collectAsState()?.value as? DesktopSpace
    val p = currentKaiXuPalette

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0)
            .testTag("settings-screen"),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(DesktopSurfaceTokens.PanelGap),
        ) {
            // 顶部标题栏白板：延续日程页圆角浮动白板基准
            DesktopPanelSurface(Modifier.fillMaxWidth(), fillMaxSize = false) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    SettingsSectionIconBadge(
                        background = p.primarySoft,
                        tint = p.primary,
                        kind = SettingsGlyphKind.SLIDERS,
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("设置与说明", fontSize = 18.5.sp, fontWeight = FontWeight.Bold, color = p.ink)
                        Text("账号同步、来源连接与全局外观偏好", fontSize = 12.sp, color = p.muted)
                    }
                    DesktopPillButton(
                        text = backLabel,
                        onClick = onBack,
                        modifier = Modifier.testTag("settings-back-btn"),
                        tone = DesktopPillTone.SECONDARY,
                    )
                }
            }

            // 账号信息模块：极简纯净，仅保留当前账号昵称、登录、同步、退出登录
            DesktopPanelSurface(Modifier.fillMaxWidth(), fillMaxSize = false) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize()
                        .padding(horizontal = 22.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "账号信息",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.muted,
                    )
                    AccountPanel(host = accountHost, accountSpace = accountSpace)
                }
            }

            // 通用偏好与连接聚合面板：统一行高、图标与胶囊控件
            DesktopPanelSurface(Modifier.fillMaxWidth(), fillMaxSize = false) {
                Column(
                    modifier = Modifier.fillMaxWidth().animateContentSize(),
                ) {
                    if (onOpenSources != null) {
                        SettingsPreferenceRow(
                            iconKind = SettingsGlyphKind.SOURCES,
                            iconBg = p.primarySoft,
                            iconTint = p.primary,
                            title = "来源管理",
                            subtitle = if (accountSpace) "管理 Canvas 课程与微信群授权" else "登录账号后可连接 Canvas 课程与微信群",
                            trailing = {
                                DesktopPillButton(
                                    text = "管理来源",
                                    onClick = onOpenSources,
                                    modifier = Modifier.testTag("settings-sources"),
                                    tone = DesktopPillTone.SOFT,
                                    enabled = accountSpace,
                                )
                            },
                        )
                        DesktopHairlineDivider(Modifier.padding(horizontal = 22.dp))
                    }

                    SettingsPreferenceRow(
                        iconKind = SettingsGlyphKind.PALETTE,
                        iconBg = p.sessionTint,
                        iconTint = p.sessionAccent,
                        title = "配色方案",
                        subtitle = "与日程页面联动的全局界面主题色",
                        trailing = { PaletteMenu() },
                    )

                    DesktopHairlineDivider(Modifier.padding(horizontal = 22.dp))

                    key(space) {
                        AiSettings(
                            prefs = space?.chatPreferences,
                            invalid = space?.invalidChatSettings == true,
                            embeddedInGroup = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPreferenceRow(
    iconKind: SettingsGlyphKind,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    trailing: (@Composable () -> Unit)? = null,
    bottomContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val p = currentKaiXuPalette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SettingsSectionIconBadge(
                background = iconBg,
                tint = iconTint,
                kind = iconKind,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(title, color = p.ink, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Text(subtitle, color = p.muted, fontSize = 12.sp)
            }
            trailing?.invoke()
        }
        bottomContent?.invoke(this)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiSettings(
    prefs: ChatPreferences?,
    invalid: Boolean = false,
    embeddedInGroup: Boolean = false,
) {
    val p = currentKaiXuPalette
    val profile = prefs?.profile?.collectAsState()?.value ?: ChatProfile()
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(profile.enabled) }
    var endpoint by remember { mutableStateOf(profile.endpoint) }
    var model by remember { mutableStateOf(profile.model) }
    var secret by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf(if (invalid) "上次配置无法读取，请重新保存。" else "") }
    var failed by remember { mutableStateOf(invalid) }
    val reuse = profile.hasKey && endpoint.trim() == profile.endpoint

    fun save(turnOn: Boolean, clear: Boolean = false) {
        if (prefs == null || saving) return
        saving = true
        scope.launch {
            try {
                if (clear) prefs.configure(false, "", "", "")
                else if (!turnOn) prefs.configure(false, profile.endpoint, profile.model, "")
                else prefs.configure(true, endpoint, model, secret)
                enabled = turnOn
                secret = ""
                endpoint = prefs.profile.value.endpoint
                model = prefs.profile.value.model
                notice = when {
                    clear -> "配置已清除"
                    turnOn && profile.watches.none { !it.type.retired } -> "已启用，请在工作区为指定成员开启 AI 辅助。"
                    turnOn -> "配置已保存，关注 ${profile.watches.count { !it.type.retired }} 项指定成员绑定。"
                    else -> "已保存，AI 辅助已关闭"
                }
                failed = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
                enabled = prefs.profile.value.enabled || turnOn
                notice = "保存失败，请检查 HTTPS 地址、模型、密钥和本机存储。"
            } finally {
                saving = false
            }
        }
    }

    @Composable
    fun rowBody() {
        SettingsPreferenceRow(
            iconKind = SettingsGlyphKind.SPARK,
            iconBg = p.sharedTint,
            iconTint = p.sharedAccent,
            title = "AI 辅助",
            subtitle = if (prefs == null) {
                "登录账号后可配置模型服务，并在工作区绑定课程群"
            } else {
                "提取关注成员消息中的候选事项，经你确认后才加入日程"
            },
            trailing = {
                Switch(
                    checked = enabled,
                    onCheckedChange = { next ->
                        if (!next && profile.enabled) save(false)
                        else {
                            enabled = next
                            notice = if (next) "保存后启用" else ""
                        }
                        failed = false
                    },
                    modifier = Modifier.testTag("ai-enabled"),
                    enabled = prefs != null && !saving,
                    colors = SwitchDefaults.colors(checkedTrackColor = p.primary),
                )
            },
            bottomContent = if (prefs != null && (enabled || profile.hasKey || notice.isNotEmpty())) {
                {
                    AnimatedVisibility(
                        visible = enabled,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        DesktopSubSurface(Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RecordCompactInput(
                                    "API 地址",
                                    endpoint,
                                    { endpoint = it.trim(); notice = "" },
                                    "https://…/v1/chat/completions",
                                    !saving,
                                    inputTag = "ai-endpoint",
                                )
                                RecordCompactInput(
                                    "模型名称",
                                    model,
                                    { model = it; notice = "" },
                                    "输入服务商提供的模型 ID",
                                    !saving,
                                    inputTag = "ai-model",
                                )
                                RecordCompactInput(
                                    "API Key",
                                    secret,
                                    { secret = it; notice = "" },
                                    if (reuse) "已保存，留空沿用" else "输入密钥",
                                    !saving,
                                    inputTag = "ai-key",
                                    visualTransformation = PasswordVisualTransformation(),
                                )
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (enabled) {
                            DesktopPillButton(
                                text = if (saving) "保存中…" else "保存配置",
                                onClick = { save(enabled) },
                                modifier = Modifier.testTag("ai-save"),
                                tone = DesktopPillTone.PRIMARY,
                                enabled = !saving && endpoint.isNotBlank() && model.isNotBlank() && (reuse || secret.isNotBlank()),
                            )
                        }
                        if (profile.hasKey) {
                            DesktopPillButton(
                                text = "清除配置",
                                onClick = { save(false, clear = true) },
                                tone = DesktopPillTone.GHOST,
                                enabled = !saving,
                            )
                        }
                        if (notice.isNotEmpty()) {
                            Text(
                                text = notice,
                                modifier = Modifier.padding(vertical = 7.dp),
                                color = if (failed) p.liveAccent else p.muted,
                                fontSize = 12.5.sp,
                            )
                        }
                    }
                }
            } else null,
        )
    }

    if (embeddedInGroup) {
        rowBody()
    } else {
        DesktopPanelSurface(Modifier.fillMaxWidth(), fillMaxSize = false) {
            rowBody()
        }
    }
}

private enum class SettingsGlyphKind {
    SLIDERS,
    SOURCES,
    PALETTE,
    SPARK,
}

@Composable
private fun SettingsSectionIconBadge(
    background: Color,
    tint: Color,
    kind: SettingsGlyphKind,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(16.dp)) {
            val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val w = size.width
            val h = size.height
            when (kind) {
                SettingsGlyphKind.SLIDERS -> {
                    val y1 = h * 0.28f
                    val y2 = h * 0.72f
                    drawLine(tint, Offset(w * 0.12f, y1), Offset(w * 0.88f, y1), stroke.width, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.12f, y2), Offset(w * 0.88f, y2), stroke.width, StrokeCap.Round)
                    drawCircle(background, radius = 2.6.dp.toPx(), center = Offset(w * 0.64f, y1))
                    drawCircle(tint, radius = 2.6.dp.toPx(), center = Offset(w * 0.64f, y1), style = stroke)
                    drawCircle(background, radius = 2.6.dp.toPx(), center = Offset(w * 0.36f, y2))
                    drawCircle(tint, radius = 2.6.dp.toPx(), center = Offset(w * 0.36f, y2), style = stroke)
                }
                SettingsGlyphKind.SOURCES -> {
                    drawCircle(tint, radius = w * 0.18f, center = Offset(w * 0.26f, h * 0.5f), style = stroke)
                    drawCircle(tint, radius = w * 0.18f, center = Offset(w * 0.74f, h * 0.24f), style = stroke)
                    drawCircle(tint, radius = w * 0.18f, center = Offset(w * 0.74f, h * 0.76f), style = stroke)
                    drawLine(tint, Offset(w * 0.42f, h * 0.43f), Offset(w * 0.58f, h * 0.31f), stroke.width, StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.42f, h * 0.57f), Offset(w * 0.58f, h * 0.69f), stroke.width, StrokeCap.Round)
                }
                SettingsGlyphKind.PALETTE -> {
                    drawCircle(tint, radius = w * 0.25f, center = Offset(w * 0.37f, h * 0.40f), style = stroke)
                    drawCircle(background, radius = w * 0.25f, center = Offset(w * 0.63f, h * 0.60f))
                    drawCircle(tint, radius = w * 0.25f, center = Offset(w * 0.63f, h * 0.60f), style = stroke)
                }
                SettingsGlyphKind.SPARK -> {
                    val path = Path().apply {
                        moveTo(w * 0.5f, h * 0.10f)
                        quadraticTo(w * 0.52f, h * 0.48f, w * 0.90f, h * 0.50f)
                        quadraticTo(w * 0.52f, h * 0.52f, w * 0.50f, h * 0.90f)
                        quadraticTo(w * 0.48f, h * 0.52f, w * 0.10f, h * 0.50f)
                        quadraticTo(w * 0.48f, h * 0.48f, w * 0.5f, h * 0.10f)
                        close()
                    }
                    drawPath(path, color = tint, style = stroke)
                }
            }
        }
    }
}

@Composable
private fun PaletteMenu() {
    val p = currentKaiXuPalette
    var expanded by remember { mutableStateOf(false) }
    val angle by animateFloatAsState(if (expanded) 180f else 0f)
    Box {
        Surface(
            onClick = { expanded = true },
            modifier = Modifier.testTag("settings-palette-menu"),
            shape = CircleShape,
            color = p.primarySoft,
            border = BorderStroke(1.dp, p.primaryBorder),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(12.dp).background(p.primary, CircleShape))
                Text(
                    text = KaiXuThemeStore.selectedId.displayName,
                    color = p.primaryDeep,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                WorkspaceVectorIcon(WorkspaceIconKind.CHEVRON_DOWN, p.primary, Modifier.size(11.dp).rotate(angle))
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(14.dp),
            containerColor = DesktopChromeColors.ContentBackground,
        ) {
            KaiXuPalettes.all.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option.id.displayName,
                            color = if (KaiXuThemeStore.selectedId == option.id) p.primary else p.ink,
                            fontWeight = if (KaiXuThemeStore.selectedId == option.id) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 13.sp,
                        )
                    },
                    trailingIcon = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(12.dp).background(option.primary, CircleShape))
                            Box(Modifier.size(9.dp).background(option.sharedAccent, CircleShape))
                            Box(Modifier.size(9.dp).background(option.sessionAccent, CircleShape))
                        }
                    },
                    modifier = Modifier.testTag("settings-palette-${option.id.name}"),
                    onClick = {
                        KaiXuThemeStore.select(option.id)
                        expanded = false
                    },
                )
            }
        }
    }
}
