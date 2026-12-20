package com.kaixu.android.presentation.ui.workspaces

import android.content.ContentValues
import android.provider.MediaStore
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.data.Action
import com.kaixu.android.data.text
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.android.presentation.viewmodel.AccountData
import com.kaixu.android.presentation.viewmodel.WorkspaceViewModel
import com.kaixu.data.datasource.local.sync.ConfirmedResource
import com.kaixu.data.remote.currentWorkspaceWindow
import com.kaixu.domain.model.resources.isResourceHttpUrl
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.usecase.workspaces.WorkspaceOverview
import com.kaixu.domain.validation.scheduling.ShanghaiTime
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@Composable
internal fun <T> ReadPanel(key: Any, load: suspend () -> T, content: @Composable (T) -> Unit) {
    var attempt by remember(key) { mutableIntStateOf(0) }
    val result by produceState<Result<T>?>(null, key, attempt) {
        value = null
        value = try {
            Result.success(load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    val snapshot = result
    when {
        snapshot == null -> Text("读取中…", color = AndroidKaiXuColors.Muted)
        snapshot.isFailure -> AndroidPillButton("读取失败，重试", { attempt++ })
        else -> content(snapshot.getOrThrow())
    }
}

@Composable
internal fun WorkspaceSummary(space: Workspace, model: WorkspaceViewModel) {
    val data by model.data.collectAsState()
    val mounted = (data as? AccountData.Ready)?.overview ?: return
    val sync = requireNotNull(mounted.sources.sync)
    val revision by sync.changes.collectAsState()
    val scopes by sync.resourceScopes.collectAsState()
    val files = scopes[space.id]?.records?.values.orEmpty()
    val profile = with(space.details) {
        listOfNotNull(code, teacher, term, classroom, lead, deliverable, deadline).joinToString(" · ")
    }
    if (profile.isNotBlank()) Text(profile, color = AndroidKaiXuColors.Muted, fontSize = 13.sp)
    if (space.id !in scopes) return
    val window = remember(space.id, revision) { currentWorkspaceWindow() }
    ReadPanel<WorkspaceOverview>(space.id to revision, {
        requireNotNull(mounted.graph.workspaceOverview)(space.id, mounted.sources.actorId, window)
    }) { summary ->
        Text("任务已完成 ${summary.completedTaskCount} / ${summary.allTaskCount}",
            color = AndroidKaiXuColors.Primary, fontSize = 13.sp)
        val upcoming = summary.fixedEvents.filter {
            it.endsAt > window.nowMillis && it.startsAt < window.upcomingEndMillisExclusive
        }
        if (upcoming.isNotEmpty()) {
            Text("未来七天", color = AndroidKaiXuColors.Muted, fontSize = 12.sp)
            upcoming.forEach {
                Text("${ShanghaiTime.format(it.startsAt).drop(5)}  ${it.title}", fontSize = 13.sp, color = AndroidKaiXuColors.Ink)
            }
        }
    }
    if (space.visibility == "SHARED") {
        var expanded by remember(space.id) { mutableStateOf(false) }
        AndroidPillButton(if (expanded) "收起成员" else "查看成员", { expanded = !expanded })
        if (expanded) ReadPanel(space.id, { model.members(space.id) }) {
            Text(it.joinToString("、"), fontSize = 13.sp, color = AndroidKaiXuColors.Muted)
        }
    }
    if (files.isNotEmpty()) {
        var expanded by remember(space.id) { mutableStateOf(false) }
        AndroidPillButton(if (expanded) "收起资料" else "查看资料（${files.size}）", { expanded = !expanded })
        if (expanded) files.forEach { row -> key(row) { ResourceRow(row, model) } }
    }
}

@Composable
private fun ResourceRow(row: ConfirmedResource, model: WorkspaceViewModel) {
    val resolver = LocalContext.current.contentResolver
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    AndroidSubSurface {
        Text(row.resource.name, color = AndroidKaiXuColors.Ink)
        listOfNotNull(row.resource.description, row.resource.textContent).forEach {
            Text(it, fontSize = 13.sp, color = AndroidKaiXuColors.Muted)
        }
        row.resource.url?.takeIf(::isResourceHttpUrl)?.let { url ->
            AndroidPillButton("打开链接", {
                runCatching { uriHandler.openUri(url) }.onFailure { status = "无法打开链接" }
            })
        }
        if (row.currentAttachmentId != null) {
            AndroidPillButton(if (busy) "下载中…" else "下载到本机", {
                busy = true
                scope.launch {
                    try {
                        val (name, bytes) = model.download(row)
                        withContext(Dispatchers.IO) {
                            val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                ContentValues().apply {
                                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                                }))
                            try {
                                requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
                                ensureActive()
                                check(resolver.update(uri, ContentValues().apply {
                                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                                }, null, null) == 1)
                            } catch (e: Exception) {
                                resolver.delete(uri, null, null)
                                throw e
                            }
                        }
                        status = "已保存到下载目录"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        status = "下载失败，请同步后重试"
                    } finally {
                        busy = false
                    }
                }
            }, enabled = !busy)
        }
        status?.let { Text(it, fontSize = 12.sp, color = AndroidKaiXuColors.Muted) }
    }
}

@Composable
internal fun CandidateList(model: WorkspaceViewModel) {
    var open by remember { mutableStateOf(false) }
    AndroidPillButton("任务候选", { open = true }, minHeight = 34.dp)
    if (open) AndroidModalDialog("任务候选", { open = false },
        subtitle = "确认后按标题创建独立任务。更多字段可在桌面端核对。",
        actions = { AndroidPillButton("关闭", { open = false }) }) {
        ReadPanel(model, model::candidates) { rows ->
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rows.isEmpty()) Text("暂无待确认任务")
                rows.forEach { row ->
                    val title = row.text("title")
                    val id = row.text("candidateId")
                    val version = row.getValue("candidateVersion").jsonPrimitive.long
                    AndroidSubSurface {
                        Text(title, color = AndroidKaiXuColors.Ink)
                        if (row.text("type") == "SUSPECTED_DUPLICATE") Text("疑似重复", color = AndroidKaiXuColors.LiveAccent)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AndroidPillButton("忽略", { open = false; model.perform(Action.Review(id, version, null)) })
                            AndroidPillButton("确认创建", { open = false; model.perform(Action.Review(id, version, title)) },
                                tone = AndroidPillTone.PRIMARY)
                        }
                    }
                }
            }
        }
    }
}
