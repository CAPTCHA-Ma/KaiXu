package com.kaixu.desktop.presentation.ui.sources

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.viewmodel.sources.SourceState
import com.kaixu.desktop.presentation.viewmodel.sources.SourceViewModel
import com.kaixu.desktop.sync.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SourceEditor(ui: SourceState, model: SourceViewModel, allowTest: Boolean, embedded: Boolean = false) {
    val previous = ui.selected?.config?.takeUnless { ui.creating }
    var type by remember { mutableStateOf(previous?.type ?: SourceType.CANVAS) }
    var name by remember { mutableStateOf(previous?.name.orEmpty()) }
    var account by remember { mutableStateOf(previous?.account.orEmpty()) }
    val connectionId = remember { java.util.UUID.randomUUID().toString() }
    var site by remember { mutableStateOf(previous?.canvasUrl.orEmpty()) }
    val newCanvas = previous == null && type == SourceType.CANVAS && account.isEmpty()
    val origin = site.trim().removeSuffix("/").lowercase()
    var values by remember { mutableStateOf(previous?.range.orEmpty()) }
    val draft = SourceConfig(
        type, if (newCanvas) connectionId else account.trim(), name.trim().ifEmpty { type.label }, values,
        canvasUrl = if (newCanvas) origin else previous?.canvasUrl,
    )
    Column(
        if (embedded) Modifier.fillMaxWidth()
        else Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        Arrangement.spacedBy(14.dp),
    ) {
        Column(
            modifier = (if (embedded) Modifier.fillMaxWidth() else Modifier.widthIn(max = 680.dp).fillMaxWidth()).animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Heading(if (ui.creating) "连接来源" else if (draft.local) "微信账号" else "修改配置", Modifier.weight(1f))
                if (!ui.creating && ui.selected != null) {
                    DeleteSourceButton(ui.selected, model, !ui.busy && !ui.listing)
                    Spacer(Modifier.width(8.dp))
                }
                DesktopPillButton("返回", model::closeEditor, tone = DesktopPillTone.SECONDARY, enabled = !ui.busy)
            }
            DesktopHairlineDivider()
            if (previous == null) {
                FlowRow(Modifier.testTag("source-types"), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (choice in listOf(SourceType.CANVAS, SourceType.WECHAT)) {
                        DesktopPillButton(choice.label, {
                            if (type != choice || draft.demo) {
                                model.chat.close()
                                type = choice
                                site = ""
                                account = ""
                                values = emptyList()
                                name = ""
                            }
                        }, tone = if (type == choice && !draft.demo) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY,
                            enabled = !ui.busy)
                    }
                    if (allowTest) DesktopPillButton("模拟 Canvas", {
                        model.chat.close()
                        type = SourceType.CANVAS
                        account = DEMO_ACCOUNT
                        name = "课程联调"
                        values = listOf("ok")
                    }, tone = if (draft.demo) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY, enabled = !ui.busy)
                }
            } else Note("${type.label}  ·  更换账号请新建连接。")
            if (draft.local) {
                val chat = model.chat
                val view by chat.state.collectAsState()
                val connection = ui.selected?.takeUnless { ui.creating }
                LaunchedEffect(connection?.id) { chat.open(connection) }
                var manual by remember { mutableStateOf(false) }
                if (connection != null) {
                    DesktopPillButton(if (manual) "收起手动导入" else "手动导入", { manual = !manual })
                }
                if (manual) {
                    LocalSourceEditor(name.ifBlank { "微信" }, ui, model)
                    return@Column
                }
                val id = view.account
                if (id != null && view.ready) {
                    Note("微信 · $id")
                    Note("可读取此账号授权快照中的群聊、成员和消息。只推送工作区选择的内容。")
                    DesktopPillButton(if (connection == null) "连接微信" else "更新连接", {
                        model.save(SourceConfig(type, id, previous?.name ?: "微信", emptyList()))
                    }, tone = DesktopPillTone.PRIMARY,
                        enabled = model.secureSources && !view.busy && !ui.busy && view.groups != null)
                } else if (view.busy) Note("正在读取本机微信账号…")
                (view.notice ?: ui.notice)?.let { Note(it, true) }
                if (!model.secureSources) Note("请先连接 HTTPS 服务。", true)
                if (!view.busy && view.groups == null) DesktopPillButton("重新读取", { chat.open(connection) })
                return@Column
            }
            if (draft.canvasUrl != null) {
                DesktopSoftInput(
                    label = "Canvas 网址",
                    value = site,
                    onValueChange = { site = it.take(256) },
                    placeholder = "https://canvas.tongji.edu.cn",
                    enabled = !ui.busy,
                    readOnly = !newCanvas,
                    isError = site.isNotBlank() && !validCanvasOrigin(origin),
                    inputTag = "source-url",
                )
                if (site.isNotBlank() && !validCanvasOrigin(origin)) {
                    Note("请输入 HTTPS 站点网址，不含课程路径或查询参数。", true)
                }
            } else Note("账号  $account")
            if (draft.demo) {
                if (allowTest && account.trim() == DEMO_ACCOUNT && type == SourceType.CANVAS) {
                    Note("模拟数据，仅限本机隔离联调。请选择测试场景。")
                    FlowRow(Modifier.testTag("source-types"), horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (scenario in demoScenarios) DesktopPillButton(scenario, { values = listOf(scenario) },
                            tone = if (scenario == values.singleOrNull()) DesktopPillTone.PRIMARY else DesktopPillTone.SECONDARY,
                            enabled = !ui.busy)
                    }
                } else Note("此测试账号不可用。", true)
            } else {
                CanvasDiscovery(ui, model, draft)
                ui.notice?.let { Note(it, true) }
                return@Column
            }
            if (!ui.creating && ui.selected?.running == true) Note("保存将停止当前获取。", true)
            ui.notice?.let { Note(it, true) }
            if (newCanvas || (!draft.demo && values.isEmpty())) return@Column
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopPillButton(if (ui.creating) "连接" else "保存配置", { model.save(draft) },
                    tone = DesktopPillTone.PRIMARY, enabled = !ui.busy && draft.valid(allowTest),
                    padding = PaddingValues(horizontal = 20.dp, vertical = 9.dp))
            }
        }
    }
}
