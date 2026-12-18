package com.kaixu.desktop.presentation.ui.sources

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.viewmodel.sources.SourceState
import com.kaixu.desktop.presentation.viewmodel.sources.SourceViewModel
import com.kaixu.desktop.sync.*

@Composable
internal fun SourceEditor(ui: SourceState, model: SourceViewModel, allowTest: Boolean) {
    val previous = ui.selected?.config?.takeUnless { ui.creating }
    var type by remember { mutableStateOf(previous?.type ?: SourceType.CANVAS) }
    var name by remember { mutableStateOf(previous?.name.orEmpty()) }
    var account by remember { mutableStateOf(previous?.account.orEmpty()) }
    var range by remember { mutableStateOf(previous?.range?.joinToString(", ").orEmpty()) }
    val values = range.split(',', '，').map(String::trim).filter(String::isNotEmpty).distinct()
    val draft = SourceConfig(type, account.trim(), name.trim(), values)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Heading(if (ui.creating) "连接来源" else if (draft.local) "群成员与文件" else "修改配置", Modifier.weight(1f))
            if (!ui.creating && ui.selected != null) {
                DeleteSourceButton(ui.selected, model, !ui.busy && !ui.listing)
                Spacer(Modifier.width(8.dp))
            }
            DesktopPillButton(if (draft.local) "返回候选" else "返回", model::closeEditor, enabled = !ui.busy)
        }
        if (previous == null) {
            FlowRow(Modifier.testTag("source-types"), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (choice in listOf(SourceType.CANVAS, SourceType.WECHAT)) {
                    DesktopPillButton(choice.label, {
                        if (type != choice || draft.demo) {
                            model.chat.close()
                            type = choice
                            account = ""
                            range = ""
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
                    range = "ok"
                }, tone = if (draft.demo) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY, enabled = !ui.busy)
            }
        } else Note("${type.label}  ·  更换账号请新建连接。")
        if (!draft.local) Note("名称与账号只填写标识，请勿填入密码或令牌。")
        OutlinedTextField(name, { name = it.take(120) }, Modifier.fillMaxWidth().testTag("source-name"),
            label = { Text("显示名称") }, singleLine = true, enabled = !ui.busy)
        if (draft.local) {
            LocalSourceEditor(name, ui, model)
            return@Column
        }
        OutlinedTextField(account, { account = it.take(256) }, Modifier.fillMaxWidth().testTag("source-account"),
            label = { Text("外部账号标识") }, singleLine = true, enabled = !ui.busy,
            readOnly = previous != null)
        if (draft.demo) {
            if (allowTest && account.trim() == DEMO_ACCOUNT && type == SourceType.CANVAS) {
                Note("模拟数据，仅限本机隔离联调。请选择测试场景。")
                FlowRow(Modifier.testTag("source-types"), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (scenario in demoScenarios) DesktopPillButton(scenario, { range = scenario },
                        tone = if (scenario == range) DesktopPillTone.PRIMARY else DesktopPillTone.SECONDARY,
                        enabled = !ui.busy)
                }
            } else Note("此测试账号不可用。", true)
        } else {
            key(account) {
                CanvasDiscovery(ui, model, draft) { range = it.joinToString(", ") }
            }
            OutlinedTextField(range, { range = it }, Modifier.fillMaxWidth().testTag("source-range"),
                label = { Text("课程 ID，多个用逗号分隔") },
                singleLine = true, enabled = !ui.busy)
            Note("已选 ${values.size} / 20 门 · 可手填 1–20 个正整数 ID。", values.size > 20 || values.any { !courseId.matches(it) })
        }
        if (!ui.creating && ui.selected?.running == true) Note("保存将停止当前获取。", true)
        ui.notice?.let { Note(it, true) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopPillButton(if (ui.creating) "连接" else "保存配置", { model.save(draft) },
                tone = DesktopPillTone.PRIMARY, enabled = !ui.busy && draft.valid(allowTest))
        }
    }
}
