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
) {
    val space = accountHost?.state?.collectAsState()?.value as? DesktopSpace
    val p = currentKaiXuPalette
    DesktopPanelSurface(Modifier.testTag("settings-screen")) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.widthIn(max = 800.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("设置与说明", Modifier.weight(1f), fontSize = 23.sp, fontWeight = FontWeight.Bold, color = p.ink)
                DesktopPillButton(backLabel, onBack, Modifier.testTag("settings-back-btn"))
            }
            SettingsBlock("账号信息") {
                if (accountHost != null) AccountPanel(accountHost, accountSpace)
                else Text("独立本地", color = p.muted)
            }
            key(space) { AiSettings(space?.chatPreferences, space?.invalidChatSettings == true) }
            SettingsBlock("配色方案", trailing = { PaletteMenu() }) {}
        }
    }
}

@Composable
private fun SettingsBlock(title: String, trailing: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    DesktopSubSurface(Modifier.widthIn(max = 800.dp).fillMaxWidth(), cornerRadius = 18.dp) {
        Column(Modifier.fillMaxWidth().animateContentSize().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), color = currentKaiXuPalette.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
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
                    text = { Text(option.id.displayName, color = if (KaiXuThemeStore.selectedId == option.id) p.primary else p.ink) },
                    trailingIcon = { Box(Modifier.size(16.dp).background(option.primary, CircleShape)) },
                    modifier = Modifier.testTag("settings-palette-${option.id.name}"),
                    onClick = { KaiXuThemeStore.select(option.id); expanded = false },
                )
            }
        }
    }
}
