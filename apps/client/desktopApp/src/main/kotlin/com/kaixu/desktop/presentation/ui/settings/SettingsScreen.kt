package com.kaixu.desktop.presentation.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.*
import com.kaixu.desktop.presentation.ui.records.RecordCompactInput
import com.kaixu.desktop.presentation.ui.sources.EmbeddedSourceManagement
import com.kaixu.desktop.sync.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SettingsScreen(
    onBack: () -> Unit,
    backLabel: String = "返回首页",
    accountHost: DesktopAppContainer? = null,
    accountSpace: Boolean = false,
    onOpenSources: (() -> Unit)? = null,
    sourceRepository: SourceRepository? = null,
    openSourcesRequest: Long = 0L,
    sourcesActive: Boolean = true,
) {
    val space = accountHost?.state?.collectAsState()?.value as? DesktopSpace
    val p = currentKaiXuPalette
    val scrollState = rememberScrollState()
    var sourcesExpanded by remember { mutableStateOf(false) }
    var handledSourcesRequest by remember { mutableLongStateOf(0L) }

    LaunchedEffect(accountSpace) {
        if (!accountSpace) sourcesExpanded = false
    }
    LaunchedEffect(openSourcesRequest, accountSpace) {
        if (openSourcesRequest > handledSourcesRequest && accountSpace) {
            handledSourcesRequest = openSourcesRequest
            sourcesExpanded = true
        }
    }

    val targetMaxWidth by animateDpAsState(
        targetValue = if (sourcesExpanded && accountSpace) 880.dp else 760.dp,
        animationSpec = spring(dampingRatio = .86f, stiffness = 360f),
        label = "settings-max-width",
    )

    val showSourcesSection = onOpenSources != null || sourceRepository != null || accountHost != null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0)
            .testTag("settings-screen"),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = targetMaxWidth)
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(DesktopSurfaceTokens.PanelGap),
        ) {
            // 顶部标题栏白板：左对齐轻量返回胶囊 + 清晰标题层级
            DesktopPanelSurface(Modifier.fillMaxWidth(), fillMaxSize = false) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SettingsBackPill(
                        label = backLabel,
                        onClick = onBack,
                        modifier = Modifier.testTag("settings-back-btn"),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        SettingsSectionIconBadge(
                            background = p.primarySoft,
                            tint = p.primary,
                            kind = SettingsGlyphKind.SLIDERS,
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("设置与说明", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = p.ink)
                            Text("账号同步、来源连接与全局外观偏好", fontSize = 12.sp, color = p.muted)
                        }
                    }
                }
            }

            // 账号信息模块：极简纯净，仅保留当前账号昵称、登录、同步、退出登录
            DesktopPanelSurface(Modifier.fillMaxWidth(), fillMaxSize = false) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(animationSpec = spring(dampingRatio = .86f, stiffness = 380f))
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

            // 通用偏好与连接聚合面板：统一行高、图标、自定义开关、悬浮下拉与可折叠来源管理
            DesktopPanelSurface(Modifier.fillMaxWidth(), fillMaxSize = false) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(animationSpec = spring(dampingRatio = .86f, stiffness = 380f)),
                ) {
                    if (showSourcesSection) {
                        SettingsPreferenceRow(
                            iconKind = SettingsGlyphKind.SOURCES,
                            iconBg = p.primarySoft,
                            iconTint = p.primary,
                            title = "来源管理",
                            subtitle = when {
                                !accountSpace -> "登录账号后可连接 Canvas 课程与微信群"
                                sourcesExpanded -> "点击收起，或在此管理连接与候选预览"
                                else -> "管理 Canvas 课程与微信群授权"
                            },
                            trailing = {
                                SettingsCollapseTogglePill(
                                    label = if (sourcesExpanded && accountSpace) "收起" else "管理来源",
                                    expanded = sourcesExpanded && accountSpace,
                                    enabled = accountSpace,
                                    onClick = {
                                        if (sourceRepository != null || onOpenSources == null) {
                                            sourcesExpanded = !sourcesExpanded
                                        } else {
                                            onOpenSources()
                                        }
                                    },
                                    modifier = Modifier.testTag("settings-sources"),
                                )
                            },
                            bottomContent = {
                                AnimatedVisibility(
                                    visible = sourcesExpanded && accountSpace,
                                    enter = fadeIn() + expandVertically(animationSpec = spring(dampingRatio = .86f, stiffness = 360f)),
                                    exit = fadeOut() + shrinkVertically(animationSpec = spring(dampingRatio = .88f, stiffness = 400f)),
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        DesktopHairlineDivider()
                                        EmbeddedSourceManagement(
                                            repository = sourceRepository,
                                            active = sourcesActive && sourcesExpanded && accountSpace,
                                        )
                                    }
                                }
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
private fun SettingsBackPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = if (hovered) Color.White else DesktopSurfaceTokens.PillTrackBg.copy(alpha = .76f),
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "settings-back-bg",
    )
    val border by animateColorAsState(
        targetValue = if (hovered) DesktopSurfaceTokens.StrongNeutralBorder else Color.Transparent,
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "settings-back-bd",
    )
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape)
            .desktopInteractive(
                interactionSource = interaction,
                role = Role.Button,
                pressScale = .96f,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text("←", color = if (hovered) palette.primary else palette.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(
            text = label,
            color = if (hovered) palette.ink else palette.muted,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun SettingsCollapseTogglePill(
    label: String,
    expanded: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> DesktopSurfaceTokens.PillTrackBg.copy(alpha = .6f)
            expanded -> palette.primarySoft
            hovered -> palette.primarySoft.copy(alpha = .85f)
            else -> Color.White
        },
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "settings-collapse-bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            !enabled -> DesktopSurfaceTokens.SubCardBorder
            expanded || hovered -> palette.primaryBorder
            else -> DesktopSurfaceTokens.NeutralBorder
        },
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "settings-collapse-bd",
    )
    val fg = when {
        !enabled -> palette.subtle
        expanded || hovered -> palette.primary
        else -> palette.ink
    }
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape)
            .desktopInteractive(
                interactionSource = interaction,
                enabled = enabled,
                role = Role.Button,
                pressScale = .96f,
                onClick = onClick,
            )
            .padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(label, color = fg, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        DesktopChevronGlyph(expanded = expanded, color = fg, modifier = Modifier.size(10.dp))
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
                DesktopCapsuleSwitch(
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
    val currentOption = remember(KaiXuThemeStore.selectedId) {
        KaiXuPalettes.all.firstOrNull { it.id == KaiXuThemeStore.selectedId } ?: KaiXuPalettes.all.first()
    }
    Box {
        DesktopDropdownTrigger(
            label = currentOption.id.displayName,
            expanded = expanded,
            onClick = { expanded = !expanded },
            cornerRadius = 999.dp,
            padding = PaddingValues(horizontal = 13.dp, vertical = 7.dp),
            leading = {
                Box(Modifier.size(11.dp).background(p.primary, CircleShape))
            },
            modifier = Modifier.testTag("settings-palette-menu"),
        )
        DesktopFloatingDropdown(
            expanded = expanded,
            items = KaiXuPalettes.all,
            selectedItem = currentOption,
            itemLabel = { it.id.displayName },
            onSelect = { option -> KaiXuThemeStore.select(option.id) },
            onDismissRequest = { expanded = false },
            alignment = Alignment.TopEnd,
            yOffsetDp = 38.dp,
            minWidth = 176.dp,
            itemTag = { option -> "settings-palette-${option.id.name}" },
            itemLeading = { option, _ ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(10.dp).background(option.primary, CircleShape))
                    Box(Modifier.size(8.dp).background(option.sharedAccent, CircleShape))
                    Box(Modifier.size(8.dp).background(option.sessionAccent, CircleShape))
                }
            },
        )
    }
}
