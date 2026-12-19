package com.kaixu.desktop.presentation.ui.settings

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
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
    onBack: () -> Unit, backLabel: String = "返回首页",
    accountHost: DesktopAppContainer? = null, accountSpace: Boolean = false,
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
                .widthIn(max = 860.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(DesktopSurfaceTokens.PanelGap),
        ) {
            // 顶部通栏白板：与日程、工作区和事项详情页共享完全一致的浮动圆角面板结构
            DesktopPanelSurface(Modifier.fillMaxWidth(), fillMaxSize = false) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("设置与说明", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.ink)
                        Text(
                            if (accountSpace) "当前已登录账号空间 · 偏好与主题实时生效" else "独立本地空间 · 可随时登录账号开启同步",
                            fontSize = 12.5.sp,
                            color = p.muted,
                        )
                    }
                    DesktopPillButton(backLabel, onBack, Modifier.testTag("settings-back-btn"))
                }
            }
            SettingsBlock("账号信息", subtitle = "管理登录会话、云端同步状态与本机冲突核对") {
                if (accountHost != null) AccountPanel(accountHost, accountSpace)
                else Text("独立本地", color = p.muted, fontSize = 13.sp)
            }
            if (onOpenSources != null) SettingsBlock(
                title = "来源管理",
                subtitle = if (accountSpace) "连接 Canvas 课程与微信群，管理授权和获取范围" else "登录账号后可连接 Canvas 课程与微信群",
                trailing = {
                    DesktopPillButton("管理来源", onOpenSources, Modifier.testTag("settings-sources"),
                        tone = DesktopPillTone.SOFT, enabled = accountSpace)
                },
            )
            key(space) { AiSettings(space?.chatPreferences, space?.invalidChatSettings == true) }
            SettingsBlock(
                title = "配色方案",
                subtitle = "与日程页面联动的全局高对比四向色相主题",
                trailing = { PaletteMenu() },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DesktopStatusBadge("主色调", p.primarySoft, p.primary, borderColor = p.primaryBorder)
                    DesktopStatusBadge("固定事件", p.fixedTint, p.fixedAccent)
                    DesktopStatusBadge("共享协作", p.sharedTint, p.sharedAccent)
                    DesktopStatusBadge("个人时段", p.sessionTint, p.sessionAccent)
                }
            }
        }
    }
}

@Composable
private fun SettingsBlock(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val p = currentKaiXuPalette
    DesktopPanelSurface(Modifier.fillMaxWidth(), fillMaxSize = false) {
        Column(
            modifier = Modifier.fillMaxWidth().animateContentSize().padding(horizontal = 24.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, color = p.ink, fontWeight = FontWeight.Bold, fontSize = 15.5.sp)
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, color = p.muted, fontSize = 12.sp)
                    }
                }
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
internal fun AiSettings(prefs: ChatPreferences?, invalid: Boolean = false) {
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
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                failed = true
                enabled = prefs.profile.value.enabled || turnOn
                notice = "保存失败，请检查 HTTPS 地址、模型、密钥和本机存储。"
            } finally { saving = false }
        }
    }
    SettingsBlock("AI 辅助", trailing = {
        Switch(enabled, { next ->
            if (!next && profile.enabled) save(false)
            else {
                enabled = next
                notice = if (next) "保存后启用" else ""
            }
            failed = false
        }, Modifier.testTag("ai-enabled"), enabled = prefs != null && !saving,
            colors = SwitchDefaults.colors(checkedTrackColor = p.primary))
    }) {
        Text(if (prefs == null) "登录账号后可配置 AI，并在工作区绑定课程群。"
            else "启用后，将关注成员的新消息、发送时间和文件名发送到下方模型服务。候选事项经你确认后才加入日程。",
            color = p.muted, fontSize = 13.sp)
        if (prefs != null) {
            AnimatedVisibility(enabled) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DesktopHairlineDivider()
                    RecordCompactInput("API 地址", endpoint, { endpoint = it.trim(); notice = "" },
                        "https://…/v1/chat/completions", !saving, inputTag = "ai-endpoint")
                    RecordCompactInput("模型名称", model, { model = it; notice = "" }, "输入服务商提供的模型 ID",
                        !saving, inputTag = "ai-model")
                    RecordCompactInput("API Key", secret, { secret = it; notice = "" },
                        if (reuse) "已保存，留空沿用" else "输入密钥", !saving, inputTag = "ai-key",
                        visualTransformation = PasswordVisualTransformation())
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (enabled) DesktopPillButton(if (saving) "保存中…" else "保存配置",
                    { save(enabled) }, Modifier.testTag("ai-save"), DesktopPillTone.PRIMARY,
                    enabled = !saving && endpoint.isNotBlank() && model.isNotBlank() && (reuse || secret.isNotBlank()))
                if (profile.hasKey) DesktopPillButton("清除配置", { save(false, clear = true) },
                    tone = DesktopPillTone.GHOST, enabled = !saving)
                if (notice.isNotEmpty()) Text(notice, Modifier.padding(vertical = 7.dp),
                    color = if (failed) p.liveAccent else p.muted, fontSize = 13.sp)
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
        Surface(onClick = { expanded = true }, modifier = Modifier.testTag("settings-palette-menu"),
            shape = CircleShape, color = p.primarySoft, border = BorderStroke(1.dp, p.primaryBorder)) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Text(KaiXuThemeStore.selectedId.displayName, color = p.primaryDeep, fontSize = 13.sp)
                Box(Modifier.size(14.dp).background(p.primary, CircleShape))
                WorkspaceVectorIcon(WorkspaceIconKind.CHEVRON_DOWN, p.primary, Modifier.size(12.dp).rotate(angle))
            }
        }
        DropdownMenu(expanded, { expanded = false }, shape = RoundedCornerShape(14.dp), containerColor = DesktopChromeColors.ContentBackground) {
            KaiXuPalettes.all.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            option.id.displayName,
                            color = if (KaiXuThemeStore.selectedId == option.id) p.primary else p.ink,
                            fontWeight = if (KaiXuThemeStore.selectedId == option.id) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 13.sp,
                        )
                    },
                    trailingIcon = {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).background(option.primary, CircleShape))
                            Box(Modifier.size(9.dp).background(option.sharedAccent, CircleShape))
                            Box(Modifier.size(9.dp).background(option.sessionAccent, CircleShape))
                        }
                    },
                    modifier = Modifier.testTag("settings-palette-${option.id.name}"),
                    onClick = { KaiXuThemeStore.select(option.id); expanded = false },
                )
            }
        }
    }
}
