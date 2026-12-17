package com.kaixu.desktop.presentation.ui.sources

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.viewmodel.sources.*
import com.kaixu.desktop.sync.*
import java.awt.Desktop
import java.time.format.DateTimeFormatter

@Composable
internal fun LocalSourceEditor(type: SourceType, name: String, ui: SourceState, model: SourceViewModel) {
    val chat = model.chat
    val view by chat.state.collectAsStateWithLifecycle()
    val previous = ui.selected?.takeUnless { ui.creating }
    val ready = view.ready && view.type == type
    val idle = !ui.busy && !view.busy
    DesktopSubSurface(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
            Note(when {
                !ready && type == SourceType.WECHAT -> "请在本机桥接配置已授权的微信导出，完成后刷新状态。"
                !ready -> "请检查本机只读桥接与 QQ 登录状态。"
                type == SourceType.WECHAT -> "已授权的微信导出已就绪 · ${view.account} · 未检测客户端进程"
                else -> "QQ 已登录 · ${view.account}"
            })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopPillButton("刷新本机状态", { chat.open(type, previous) }, enabled = idle)
                if (type == SourceType.QQ && !ready && view.type == type) {
                    DesktopPillButton("打开扫码授权页", { chat.login { Desktop.getDesktop().browse(it) } },
                        enabled = idle)
                }
                if (view.busy) DesktopPillButton("取消操作", chat::cancel, tone = DesktopPillTone.DANGER)
            }
            view.notice?.let { Note(it, true) }
            ui.notice?.takeUnless { it == view.notice || !view.saved && it == "范围已保存。" }?.let { Note(it) }
        }
    }
    if (!ready) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(view.groupQuery, chat::groupQuery, Modifier.weight(1f).testTag("group-query"),
            label = { Text("群名称或群 ID") }, singleLine = true, enabled = !ui.busy)
        DesktopPillButton("搜索群", chat::searchGroups, enabled = idle)
        if (view.groupQuery.isNotEmpty()) DesktopPillButton("清空", { chat.groupQuery("") }, enabled = !ui.busy)
    }
    val groups = view.groups ?: return
    if (groups.items.isEmpty()) Note(when {
        groups.next != null -> "本页没有匹配的群，可继续加载更多群。"
        view.groupQuery.isNotBlank() -> "没有匹配的群，请修改群名称或群 ID。"
        else -> "暂无获授权的群，请核对账号后刷新。"
    })
    else {
        Note("选择一个群 · 搜索或切换群将清除预览与未提交的选择")
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 144.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(groups.items) { group ->
                DesktopPillButton("${group.name}  ·  ${group.id}", { chat.choose(group) }, enabled = !ui.busy,
                    tone = if (group == view.group) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY)
            }
        }
    }
    if (groups.next != null) DesktopPillButton("更多群", chat::moreGroups, enabled = idle)
    val group = view.group ?: return
    DesktopHairlineDivider()
    Heading("${group.name} · 成员")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(view.query, { chat.query(it.take(256)) }, Modifier.weight(1f).testTag("member-query"),
            label = { Text("昵称、名片、备注或 ID") }, singleLine = true, enabled = !ui.busy)
        DesktopPillButton("搜索", { chat.search() }, enabled = idle)
        OutlinedTextField(view.days, chat::days, Modifier.width(132.dp).testTag("member-days"),
            label = { Text("近几天") }, singleLine = true, isError = !view.validDays, enabled = !ui.busy)
    }
    if (!view.validDays) Note("请输入 1–90 的整数，时间按上海时区计算。", true)
    val members = view.members
    if (members != null) {
        if (members.items.isEmpty()) Note("没有匹配的成员，请修改搜索条件。")
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 195.dp)) {
            items(members.items) { member ->
                val checked = member.id in view.selected
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked, { chat.member(member.id) }, Modifier.testTag("member-${member.id}"),
                        enabled = !ui.busy && (checked || view.selected.size < 200))
                    Text(listOf(member.nickname, member.card, member.remark, member.id, member.username, member.role)
                        .filter(String::isNotBlank).distinct().joinToString("  ·  "), color = currentKaiXuPalette.ink)
                }
            }
        }
        if (members.next != null) DesktopPillButton("更多成员", { chat.search(true) }, enabled = idle)
    }
    Note("已选 ${view.selected.size} / 200 人  " + view.selected.joinToString("、"))
    if (!model.secureSources) Note("连接 KaiXu HTTPS 服务后可保存范围并导入候选。", true)
    val config = view.config(name)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DesktopPillButton("保存群与成员范围", { config?.let(model::save) },
            enabled = idle && model.secureSources && config?.valid(false) == true)
        DesktopPillButton("预览消息与文件", { chat.preview() }, tone = DesktopPillTone.PRIMARY,
            enabled = idle && view.saved)
        if (view.busy) DesktopPillButton("取消本机操作", chat::cancel, tone = DesktopPillTone.DANGER)
    }
    if (!view.saved) Note("保存名称、账号、群与成员 ID 及天数后可预览。")
    if (view.messages != null) MessageList(view, chat, model.secureSources)
}

@Composable
private fun MessageList(view: LocalState, chat: LocalSourceModel, secure: Boolean) {
    val messages = view.messages ?: return
    val filter = view.filter ?: return
    val fmt = DateTimeFormatter.ofPattern("MM-dd HH:mm xxx")
    Note("本机预览 · ${filter.from.format(fmt)} 至 ${filter.until.format(fmt)}")
    if (messages.items.isEmpty()) Note("此范围内暂无消息。")
    if (messages.items.any { it.files.isNotEmpty() }) {
        Note("请先在本机桥接中选择接收目录。接收会校验文件，不覆盖同名文件。")
        if (filter.source.config.type == SourceType.WECHAT) Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(view.auto, chat::auto, Modifier.testTag("wechat-auto"), enabled = !view.busy)
            Note("接收时允许微信自动下载该附件（仅在缓存缺失时）")
        }
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(messages.items) { row ->
            DesktopSubSurface(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), Arrangement.spacedBy(6.dp)) {
                    val title = view.checked[row.id]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(title != null, { chat.check(row) }, Modifier.testTag("message-${row.id}"),
                            enabled = !view.busy && (title != null || view.checked.size < 200))
                        Note("${row.senderName}  ·  ${row.senderId}  ·  ${row.at.atZoneSameInstant(shanghai).format(fmt)}")
                    }
                    Text(row.text, color = currentKaiXuPalette.ink)
                    for (file in row.files) {
                        val state = view.receipts[row.id to file.id] ?: file.state
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val size = if (file.size >= 0) "${file.size} 字节" else "大小未知"
                            Box(Modifier.weight(1f)) { Note("${file.name} · $size · ${state.label}") }
                            DesktopPillButton("接收文件", { chat.receive(row, file) },
                                enabled = !view.busy && state !in setOf(FileState.VERIFIED, FileState.EXPIRED))
                        }
                    }
                    if (title != null) OutlinedTextField(title, { chat.title(row.id, it) }, Modifier.fillMaxWidth(),
                        label = { Text("候选标题（1–120 字，勿含链接或路径）") },
                        enabled = !view.busy, singleLine = true, isError = !validTitle(title))
                }
            }
        }
    }
    if (messages.next != null) DesktopPillButton("更多消息", { chat.preview(true) }, enabled = !view.busy)
    if (!secure) Note("导入候选需先连接 KaiXu HTTPS 服务。", true)
    Note("仅将勾选项的标题与附件元信息导入 KaiXu 候选箱，原始聊天留在本机。")
    if (view.confirming) {
        Note("确认导入以下 ${view.checked.size} 条记录？同时提交来源、账号、群与消息 ID、天数、发送者和时间用于核对。附件仅含标识、名称、类型和大小。")
        for (row in messages.items.filter { it.id in view.checked }) {
            Note("${view.checked[row.id]} · ${row.senderName}（${row.senderId}） · 附件 ${row.files.size} 个")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopPillButton("确认导入", chat::sync, tone = DesktopPillTone.PRIMARY)
            DesktopPillButton("继续核对", { chat.confirm(false) })
        }
    } else DesktopPillButton("导入所选到候选箱（${view.checked.size}）", { chat.confirm(true) }, enabled =
        secure && !view.busy && view.checked.size in 1..200 && view.checked.values.all(::validTitle))
    if (view.busy) DesktopPillButton("取消", chat::cancel, tone = DesktopPillTone.DANGER)
    view.notice?.let { Note(it) }
}
