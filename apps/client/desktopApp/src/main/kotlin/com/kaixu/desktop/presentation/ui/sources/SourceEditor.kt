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
        Heading(if (ui.creating) "连接来源" else "修改配置")
        if (previous == null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (choice in listOf(SourceType.CANVAS, SourceType.WECHAT, SourceType.QQ)) {
                    DesktopPillButton(choice.label, {
                        if (type != choice || draft.demo) {
                            type = choice
                            account = ""
                            range = ""
                            name = ""
                        }
                    }, tone = if (type == choice && !draft.demo) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY,
                        enabled = !ui.busy)
                }
                if (allowTest) DesktopPillButton("模拟 Canvas", {
                    type = SourceType.CANVAS
                    account = DEMO_ACCOUNT
                    name = "课程联调"
                    range = "ok"
                }, tone = if (draft.demo) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY, enabled = !ui.busy)
            }
        } else Note("${type.label}  ·  更换账号请新建连接。")
        Note("只填写获授权的账号标识和范围。请勿输入密码、令牌或密钥。")
        OutlinedTextField(name, { name = it.take(120) }, Modifier.fillMaxWidth().testTag("source-name"),
            label = { Text("显示名称") }, singleLine = true, enabled = !ui.busy)
        OutlinedTextField(account, { account = it.take(256) }, Modifier.fillMaxWidth().testTag("source-account"),
            label = { Text("外部账号标识") }, singleLine = true, enabled = !ui.busy,
            readOnly = previous != null)
        if (draft.demo) {
            if (allowTest && account.trim() == DEMO_ACCOUNT && type == SourceType.CANVAS) {
                Note("模拟数据，仅限本机隔离联调。请选择测试场景。")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (scenario in demoScenarios) DesktopPillButton(scenario, { range = scenario },
                        tone = if (scenario == range) DesktopPillTone.PRIMARY else DesktopPillTone.SECONDARY,
                        enabled = !ui.busy)
                }
            } else Note("此测试账号不可用。", true)
        } else {
            OutlinedTextField(range, { range = it }, Modifier.fillMaxWidth().testTag("source-range"),
                label = { Text(if (type == SourceType.CANVAS) "课程 ID，多个用逗号分隔" else "群组 ID，多个用逗号分隔") },
                singleLine = true, enabled = !ui.busy)
            Note(if (type == SourceType.CANVAS) "需在服务端配置获授权的课程接口。"
                else "仅支持已获授权的群消息接口。缺少接口时无法获取。")
        }
        if (!ui.creating && ui.selected?.running == true) Note("保存将停止当前获取。", true)
        ui.notice?.let { Note(it, true) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopPillButton(if (ui.creating) "连接" else "保存配置", { model.save(draft) },
                tone = DesktopPillTone.PRIMARY, enabled = !ui.busy && draft.valid(allowTest))
            DesktopPillButton("返回", model::closeEditor, enabled = !ui.busy)
        }
    }
}
