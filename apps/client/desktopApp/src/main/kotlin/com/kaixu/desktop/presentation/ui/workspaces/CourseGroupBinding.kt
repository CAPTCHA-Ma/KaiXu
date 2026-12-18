package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordModalShell
import com.kaixu.desktop.presentation.ui.sources.LocalGroupPicker
import com.kaixu.desktop.presentation.ui.sources.Note
import com.kaixu.desktop.presentation.viewmodel.sources.LocalSourceModel
import com.kaixu.desktop.sync.*
import com.kaixu.domain.model.workspaces.Workspace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun CourseGroupBinding(
    workspace: Workspace, host: DesktopAppContainer, sources: LocalDataSources, settings: (() -> Unit)?,
) {
    val mounted = host.state.collectAsState().value as? DesktopSpace
    val prefs = mounted?.takeIf { it.sources === sources }?.chatPreferences
    val profile = prefs?.profile?.collectAsState()?.value
    val current = profile?.bindings?.get(workspace.id)
    val repo = remember(host, sources) { host.sourceRepository(sources) }
    var show by remember(workspace.id) { mutableStateOf(false) }
    Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        DesktopPillButton(if (current == null) "绑定课程群" else "管理课程群", { show = true },
            Modifier.testTag("course-chat"), DesktopPillTone.SOFT, leading = {
                WorkspaceVectorIcon(WorkspaceIconKind.USERS, currentKaiXuPalette.primary, Modifier.size(14.dp))
            })
        if (current != null) Text(
            "${current.type.label} · ${profile.names[workspace.id] ?: current.groupId} · 关注 ${current.senders.size} 人" +
                if (current.type.retired) " · 已下线" else if (profile.enabled) "" else " · AI 未启用",
            fontSize = 12.sp, color = currentKaiXuPalette.muted,
        )
    }
    if (!show) return
    if (prefs == null || repo == null) {
        RecordModalShell("绑定课程群", "请先登录账号，并在账号工作区中绑定课程群。", { show = false }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopPillButton("取消", { show = false })
                if (settings != null) DesktopPillButton("前往设置", { show = false; settings() }, tone = DesktopPillTone.PRIMARY)
            }
        }
    } else CourseGroupDialog(workspace.id, workspace.name, prefs, repo) { show = false }
}

@Composable
internal fun CourseGroupDialog(
    workspaceId: String, name: String, prefs: ChatPreferences, repo: SourceRepository, close: () -> Unit,
) {
    val profile by prefs.profile.collectAsState()
    val bound = profile.bindings[workspaceId]
    val scope = rememberCoroutineScope()
    val chat = remember(repo) { LocalSourceModel(scope, repo, { emptySet() }) { _, _ -> } }
    val view by chat.state.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var previous by remember { mutableStateOf<Source?>(null) }
    DisposableEffect(chat) { onDispose { chat.close() } }
    LaunchedEffect(chat) {
        if (bound?.type?.retired == true) return@LaunchedEffect
        try {
            previous = bound?.let { repo.status(it.sourceId) }
            if (previous?.let { it.paused || it.revoked || it.running } == true) {
                error = "请在来源管理中恢复可用状态，或解除当前绑定。"
            } else chat.open(previous)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "无法读取已绑定的来源，请检查连接或解除绑定。" }
    }
    LaunchedEffect(view.groups, previous) {
        if (view.group == null && view.groupQuery.isEmpty()) {
            view.groups?.items?.find { it.id == bound?.groupId }?.let(chat::choose)
        }
    }
    fun save(unlink: Boolean) {
        val config = view.config(name.take(120))
        busy = true
        error = null
        scope.launch {
            try {
                if (unlink) prefs.bind(workspaceId, null)
                else {
                    requireNotNull(config)
                    val existing = repo.findChatSource(config)
                    if (existing != null && (existing.paused || existing.revoked || existing.running || existing.hasOtherScope ||
                        profile.bindings.values.any { it.sourceId == existing.id && it.workspaceId != workspaceId } ||
                        existing.id != bound?.sourceId && existing.config.range != config.range)) {
                        error = "该账号已有其他群或不可用的来源，请先在来源管理中核对。"
                        return@launch
                    }
                    val saved = repo.save(config.copy(name = existing?.config?.name ?: config.name), existing)
                    val watch = ChatWatch(workspaceId, saved.id, config.type, config.account, config.range.single(), config.memberIds.toSet())
                    check(watch.permits(saved))
                    prefs.bind(workspaceId, watch, requireNotNull(view.group).name)
                }
                close()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "保存未完成，请核对来源授权、网络和本机存储后重试。" }
            finally { busy = false }
        }
    }
    RecordModalShell(if (bound == null) "绑定课程群" else "管理课程群", name, close, dismissEnabled = !busy) {
        if (bound?.type?.retired == true) {
            Note("QQ 来源已下线。解除绑定后可改绑微信，首页将不再展示此群的本地候选。")
            error?.let { Note(it, true) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopPillButton("解除绑定", { save(true) }, enabled = !busy)
                DesktopPillButton("取消", close, enabled = !busy)
            }
            return@RecordModalShell
        }
        LocalGroupPicker(previous, chat, busy)
        if (!repo.secureSources) Note("连接 KaiXu HTTPS 服务后才能保存群与成员范围。", true)
        Note(if (profile.enabled) "保存后，将所选成员的新消息交给已配置的 AI 服务提取候选事项。"
            else "可先保存关注范围，稍后在设置中启用 AI 辅助。")
        if (bound != null) Note("解除绑定仅停止此工作区的关注，保留来源与已确认事项。")
        error?.let { Note(it, true) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (bound != null) DesktopPillButton("解除绑定", { save(true) }, tone = DesktopPillTone.GHOST, enabled = !busy)
            DesktopPillButton("取消", close, enabled = !busy)
            DesktopPillButton(if (busy) "保存中…" else "保存绑定", { save(false) }, Modifier.testTag("chat-bind"),
                DesktopPillTone.PRIMARY, enabled = !busy && !view.busy && repo.secureSources && view.config(name.take(120))?.valid(false) == true)
        }
    }
}

private suspend fun SourceRepository.findChatSource(config: SourceConfig): Source? {
    var cursor: String? = null
    val seen = mutableSetOf<String?>()
    do {
        check(seen.add(cursor))
        val page = sources(cursor)
        page.items.firstOrNull { it.config.type == config.type && it.config.account == config.account }?.let { return it }
        cursor = page.next
    } while (cursor != null)
    return null
}
