package com.kaixu.desktop.presentation.ui.sources

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.ui.records.RecordCompactInput
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.viewmodel.sources.*
import com.kaixu.desktop.sync.*
import java.awt.Desktop
import java.net.URI
import java.time.format.DateTimeFormatter

internal val LocalQqLoginBrowser = staticCompositionLocalOf<(URI) -> Unit> {
    { page -> Desktop.getDesktop().browse(page) }
}

@Composable
internal fun LocalSourceEditor(type: SourceType, name: String, ui: SourceState, model: SourceViewModel) {
    val chat = model.chat
    val view by chat.state.collectAsStateWithLifecycle()
    val previous = ui.selected?.takeUnless { ui.creating }
    LocalGroupPicker(type, previous, chat, ui.busy, ui.notice)
    if (!view.ready || view.type != type || view.group == null) return
    val idle = !ui.busy && !view.busy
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
internal fun LocalGroupPicker(
    type: SourceType, previous: Source?, chat: LocalSourceModel, busy: Boolean, notice: String? = null,
) {
    val view by chat.state.collectAsStateWithLifecycle()
    val ready = view.ready && view.type == type
    val idle = !busy && !view.busy
    val browse = LocalQqLoginBrowser.current
    DesktopSubSurface(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
            when {
                !ready && type == SourceType.WECHAT -> Note("请在本机桥接配置已授权的微信导出，完成后刷新状态。")
                view.waiting -> {
                    Heading("等待手机 QQ 扫码")
                    Note("请在系统浏览器中用手机 QQ 扫码并确认。每 2 秒检查一次，最多等待 120 秒。")
                }
                !ready -> {
                    Heading("连接 QQ 前的准备")
                    Note("1. 在本机手动启动已获授权的 NapCat。")
                    Note("2. 退出电脑端同一账号的 QQ，保持手机 QQ 在线。")
                    Note("3. 点击「打开扫码授权页」，用手机 QQ 扫描浏览器中的二维码并确认。")
                }
                type == SourceType.WECHAT -> Note("已授权的微信导出已就绪 · ${view.account} · 未检测客户端进程")
                else -> Note("QQ 已登录 · ${view.account}")
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (view.waiting) {
                    DesktopPillButton("立即刷新状态", chat::refreshScan, enabled = idle)
                    DesktopPillButton("取消等待", chat::cancel, tone = DesktopPillTone.DANGER)
                } else {
                    if (type == SourceType.QQ && !ready) {
                        DesktopPillButton("打开扫码授权页", { chat.login(previous, browse) },
                            enabled = idle, tone = DesktopPillTone.PRIMARY)
                    }
                    DesktopPillButton("刷新本机状态", { chat.open(type, previous) }, enabled = idle)
                    if (view.busy) DesktopPillButton("取消操作", chat::cancel, tone = DesktopPillTone.DANGER)
                }
            }
            view.notice?.let { Note(it, true) }
            notice?.takeUnless { it == view.notice || !view.saved && it == "范围已保存。" }?.let { Note(it) }
        }
    }
    if (!ready) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RecordCompactInput("", view.groupQuery, chat::groupQuery, "群名称或群 ID", !busy, Modifier.weight(1f), "group-query")
        DesktopPillButton("搜索群", chat::searchGroups, enabled = idle)
        if (view.groupQuery.isNotEmpty()) DesktopPillButton("清空", { chat.groupQuery("") }, enabled = !busy)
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
                DesktopPillButton("${group.name}  ·  ${group.id}", { chat.choose(group) }, enabled = !busy,
                    tone = if (group == view.group) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY)
            }
        }
    }
    if (groups.next != null) DesktopPillButton("更多群", chat::moreGroups, enabled = idle)
    val group = view.group ?: return
    DesktopHairlineDivider()
    Heading("${group.name} · 成员")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RecordCompactInput("", view.query, { chat.query(it.take(256)) }, "昵称、名片、备注或 ID",
            !busy, Modifier.weight(1f), "member-query")
        DesktopPillButton("搜索", { chat.search() }, enabled = idle)
        Text("近", color = currentKaiXuPalette.muted, fontSize = 12.sp)
        RecordCompactInput("", view.days, chat::days, "7", !busy, Modifier.width(52.dp), "member-days")
        Text("天", color = currentKaiXuPalette.muted, fontSize = 12.sp)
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
                        colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = currentKaiXuPalette.primary),
                        enabled = !busy && (checked || view.selected.size < 200))
                    Text(listOf(member.nickname, member.card, member.remark, member.id, member.username, member.role)
                        .filter(String::isNotBlank).distinct().joinToString("  ·  "), color = currentKaiXuPalette.ink)
                }
            }
        }
        if (members.next != null) DesktopPillButton("更多成员", { chat.search(true) }, enabled = idle)
    }
    Note("已选 ${view.selected.size} / 200 人  " + view.selected.joinToString("、"))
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
        items(messages.items, key = { it.id }) { row ->
            DesktopSubSurface(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), Arrangement.spacedBy(6.dp)) {
                    val draft = view.checked[row.id]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(draft != null, { chat.check(row) }, Modifier.testTag("message-${row.id}"),
                            enabled = !view.busy && (draft != null || view.checked.size < 200))
                        Note("${row.senderName}  ·  ${row.senderId}  ·  ${row.at.atZoneSameInstant(shanghai).format(fmt)}")
                    }
                    if (draft == null) Text(row.text.displayLines(), color = currentKaiXuPalette.ink)
                    else DraftEditor(row, draft, !view.busy) { chat.edit(row.id, it) }
                    for (file in row.files) {
                        val state = view.receipts[row.id to file.id] ?: file.state
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val size = if (file.size >= 0) "${file.size} 字节" else "大小未知"
                            Box(Modifier.weight(1f)) { Note("${file.name} · $size · ${state.label}") }
                            DesktopPillButton("接收文件", { chat.receive(row, file) },
                                enabled = !view.busy && state !in setOf(FileState.VERIFIED, FileState.EXPIRED))
                        }
                    }
                }
            }
        }
    }
    if (messages.next != null) DesktopPillButton("更多消息", { chat.preview(true) }, enabled = !view.busy)
    if (!secure) Note("导入候选需先连接 KaiXu HTTPS 服务。", true)
    Note("勾选后可修改标题和正文。确认后才会发送，未选消息与附件原件留在本机。")
    if (view.checked.values.any { !it.valid }) Note("请检查勾选记录中标红的标题或正文。", true)
    DesktopPillButton("导入所选到候选箱（${view.checked.size}）", { chat.confirm(true) },
        enabled = secure && view.canConfirm, tone = DesktopPillTone.PRIMARY)
    if (view.confirming) ConfirmImport(view, chat)
    if (view.busy) DesktopPillButton("取消", chat::cancel, tone = DesktopPillTone.DANGER)
    view.notice?.let { Note(it) }
}

@Composable
private fun DraftEditor(row: LocalMessage, draft: MessageDraft, enabled: Boolean, edit: (MessageDraft) -> Unit) {
    OutlinedTextField(draft.title, { edit(draft.copy(title = it)) },
        Modifier.fillMaxWidth().testTag("message-title-${row.id}"), enabled = enabled, singleLine = true,
        label = { Text("候选标题 · ${draft.title.length} / 120") }, isError = !validTitle(draft.title))
    if (!validTitle(draft.title)) Note("请输入 1–120 字的标题，勿含链接、路径、标记、凭据或控制字符。", true)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(draft.sendBody, { edit(draft.copy(sendBody = it)) },
            Modifier.testTag("message-send-${row.id}"), enabled = enabled)
        Text("同时发送正文", color = currentKaiXuPalette.ink)
    }
    if (draft.sendBody) {
        OutlinedTextField(draft.body, { edit(draft.copy(body = it)) },
            Modifier.fillMaxWidth().testTag("message-body-${row.id}"), enabled = enabled, minLines = 2, maxLines = 5,
            label = { Text("正文 · ${draft.count} / 4,000") }, isError = draft.error != null)
    }
    if (draft.error != null) Note(draft.error, true)
    else if (draft.content == null) Note("只发送上方标题和来源信息，请检查标题是否包含原文。")
}

@Composable
private fun ConfirmImport(view: LocalState, chat: LocalSourceModel) {
    val filter = view.filter ?: return
    val config = filter.source.config
    val rows = view.messages?.items.orEmpty().filter { it.id in view.checked }
    AlertDialog(
        onDismissRequest = { chat.confirm(false) },
        title = { Heading("确认导入以下 ${rows.size} 条记录？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Note("${config.type.label} · ${config.account} · 群 ${filter.groupId} · 近 ${filter.days} 天")
                Note("请核对将发送给 KaiXu 的标题和正文。换行统一为 U+2028，网页链接已去除参数。")
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp).weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(rows, key = { it.id }) { row ->
                        val draft = view.checked.getValue(row.id)
                        DesktopSubSurface(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), Arrangement.spacedBy(6.dp)) {
                                Note("${row.senderName}（${row.senderId}） · 附件 ${row.files.size} 个")
                                Text(draft.title.trim(), color = currentKaiXuPalette.ink, fontSize = 16.sp)
                                DesktopHairlineDivider()
                                if (draft.content == null) Note("不发送正文，候选原文将使用标题。")
                                else Text(draft.content.displayLines(), Modifier.testTag("confirm-body-${row.id}"),
                                    color = currentKaiXuPalette.ink, fontSize = 14.sp, lineHeight = 21.sp)
                            }
                        }
                    }
                }
                Note("同时提交来源、账号、群与消息 ID、天数、发送者及时间。附件仅含标识、名称、类型和大小。")
            }
        },
        confirmButton = { DesktopPillButton("确认导入", chat::sync, tone = DesktopPillTone.PRIMARY) },
        dismissButton = { DesktopPillButton("继续核对", { chat.confirm(false) }) },
    )
}
