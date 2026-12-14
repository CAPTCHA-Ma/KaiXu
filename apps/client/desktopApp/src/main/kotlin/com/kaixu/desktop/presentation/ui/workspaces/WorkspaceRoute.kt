package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.ui.records.RecordCompactInput
import com.kaixu.desktop.presentation.ui.records.RecordOptionChipRow
import com.kaixu.desktop.presentation.ui.records.RecordTextBlock
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.presentation.ui.settings.SyncControls
import com.kaixu.domain.model.workspaces.RelationAction
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.CourseRelationState
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.presentation.state.workspaces.WorkspaceUiState
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceViewModel

private val WorkspaceBackground = Color(0xFFF6F7FB)
private val WorkspaceNameFont = if (System.getProperty("os.name").startsWith("Windows")) null else FontFamily.Serif

@Composable
fun WorkspaceRoute(
    viewModel: WorkspaceViewModel,
    overviewContent: (@Composable (Workspace) -> Unit)? = null,
    resourcesContent: (@Composable (Workspace, Boolean, () -> Unit) -> Unit)? = null,
    accountSpace: Boolean = false,
    accountHost: DesktopAppContainer? = null,
    tools: WorkspaceTools? = null,
) {
    val palette = currentKaiXuPalette
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            background = WorkspaceBackground,
            surface = Color.White,
            onSurface = palette.ink,
            surfaceVariant = Color(0xFFEAEEF5),
            secondaryContainer = palette.primarySoft,
            onSecondaryContainer = palette.primary,
            error = palette.liveAccent,
            errorContainer = palette.liveTint,
        ),
    ) {
        Column(
            Modifier.fillMaxSize().background(WorkspaceBackground).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.selectedWorkspace == null) {
                    Text("工作区", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                } else {
                    DesktopPillButton("← 返回工作区", viewModel::backToDirectory,
                        enabled = !state.isSaving, tone = DesktopPillTone.GHOST)
                }
                Spacer(Modifier.weight(1f))
                if (accountSpace && accountHost != null) SyncControls(accountHost)
                Text(if (accountSpace) "账号空间" else "独立本地", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state.loadError?.let { message ->
                WorkspaceError(message, onRetry = viewModel::refresh)
            }
            state.actionError?.let { message ->
                WorkspaceError(message, onRetry = viewModel::clearActionError, action = "知道了")
            }
            if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            val selected = state.selectedWorkspace
            if (selected != null) {
                WorkspaceDetail(selected, state, viewModel, Modifier.weight(1f), overviewContent, resourcesContent, tools, accountSpace)
            } else {
                WorkspaceDirectory(state, viewModel, gridState, Modifier.weight(1f))
            }
        }
        if (state.draft != null) WorkspaceEditor(state, viewModel, accountSpace)
        state.archiveConfirmationId?.let {
            AlertDialog(
                onDismissRequest = viewModel::cancelArchive,
                title = { Text("归档工作区？") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("归档后可查看已有内容，并可通过已归档筛选找回和恢复。课程与项目的关联会保留。")
                        state.actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                },
                confirmButton = {
                    Button(onClick = viewModel::confirmArchive, enabled = !state.isSaving) {
                        Text(if (state.isSaving) "正在归档…" else "确认归档")
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::cancelArchive, enabled = !state.isSaving) { Text("取消") }
                },
            )
        }
    }
}

@Composable
private fun WorkspaceError(message: String, onRetry: () -> Unit, action: String = "重试") {
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(message, Modifier.weight(1f))
            TextButton(onClick = onRetry) { Text(action) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkspaceDirectory(
    state: WorkspaceUiState,
    vm: WorkspaceViewModel,
    gridState: LazyGridState,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            RecordCompactInput("", state.searchQuery, vm::onSearchQueryChanged,
                "搜索名称、课程编号、教师或负责人", modifier = Modifier.weight(1f), inputTag = "workspace-search")
            DesktopPillButton("新建工作区", { vm.beginCreate() }, tone = DesktopPillTone.PRIMARY,
                enabled = !state.isLoading && !state.isSaving)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RecordOptionChipRow(listOf(
                null to "全部 (${state.allWorkspaces.size})",
                WorkspaceStatus.ACTIVE to "进行中 (${state.activeCount})",
                WorkspaceStatus.ARCHIVED to "已归档 (${state.archivedCount})",
            ), state.statusFilter, vm::onStatusFilterChanged)
            RecordOptionChipRow(listOf(null to "全部类型", WorkspaceKind.COURSE to "课程", WorkspaceKind.PROJECT to "个人项目"),
                state.kindFilter, vm::onKindFilterChanged)
        }
        if (!state.isLoading && state.loadError == null && state.visibleWorkspaces.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (state.allWorkspaces.isEmpty()) "建立你的第一个工作区" else "没有符合条件的工作区",
                    style = MaterialTheme.typography.titleMedium)
                if (state.allWorkspaces.isEmpty()) {
                    TextButton(onClick = { vm.beginCreate() }) { Text("创建课程或个人项目") }
                } else {
                    TextButton(onClick = vm::clearFilters) { Text("清除筛选") }
                }
            }
        } else if (state.allWorkspaces.isNotEmpty()) {
            Text("找到 ${state.visibleWorkspaces.size} 个工作区", color = currentKaiXuPalette.muted,
                style = MaterialTheme.typography.bodySmall)
            LazyVerticalGrid(
                columns = GridCells.Adaptive(260.dp), state = gridState, modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(state.visibleWorkspaces, key = { it.id }) { space ->
                    WorkspaceCard(space) { vm.openWorkspace(space.id) }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceCard(space: Workspace, onOpen: () -> Unit) {
    val palette = currentKaiXuPalette
    val course = space.kind == WorkspaceKind.COURSE
    val archived = space.status == WorkspaceStatus.ARCHIVED
    val accent = if (archived) palette.muted else if (course) palette.primaryDeep else palette.sessionAccent
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("workspace-card-${space.id}").clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, Color(0xFFE6EAF1)),
    ) {
        Column(Modifier.padding(18.dp).heightIn(min = 164.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(color = if (course) palette.primarySoft else palette.sessionTint, shape = RoundedCornerShape(6.dp)) {
                    Text(kindLabel(space.kind), Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = accent,
                        style = MaterialTheme.typography.labelMedium)
                }
                Spacer(Modifier.weight(1f))
                Text(statusLabel(space.status), color = palette.muted, style = MaterialTheme.typography.labelMedium)
            }
            Text(space.name, style = MaterialTheme.typography.titleLarge, fontFamily = WorkspaceNameFont,
                maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            val lines = space.cardSummary()
            if (lines.isNotEmpty()) Text(lines, style = MaterialTheme.typography.bodyMedium, color = palette.muted,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            SyncLabel(space)
            Text("进入概览 →", color = accent, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun WorkspaceDetail(
    space: Workspace, state: WorkspaceUiState, vm: WorkspaceViewModel, modifier: Modifier,
    overviewContent: (@Composable (Workspace) -> Unit)?,
    resourcesContent: (@Composable (Workspace, Boolean, () -> Unit) -> Unit)?,
    tools: WorkspaceTools?, accountSpace: Boolean,
) {
    val accent = currentKaiXuPalette.primaryDeep
    var tab by rememberSaveable(space.id, state.detailNavigationRevision) { mutableStateOf("概览") }
    val tabs = buildList {
        add("概览")
        if (resourcesContent != null) add("资料")
        if (space.kind == WorkspaceKind.COURSE) add("关联项目")
        add("设置")
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${kindLabel(space.kind)} · ${statusLabel(space.status)}", color = accent)
            Spacer(Modifier.weight(1f))
            SyncLabel(space)
            Spacer(Modifier.width(12.dp))
            if (space.visibility == "PERSONAL") Text("仅自己可见", style = MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(space.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium,
                fontFamily = WorkspaceNameFont, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            if (tools != null && tab == "概览" && space.status == WorkspaceStatus.ACTIVE &&
                (space.allowedActions?.contains("CREATE_TASK") ?: (space.ownerUserId == tools.actorId))) {
                key(space.id) { WorkspaceTaskAction(space, tools, allowEstimate = !accountSpace) }
            }
        }
        space.issue?.let { issue ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val reason = when (issue.code) {
                    "VERSION_CONFLICT" -> "服务器版本已变化"
                    "FORBIDDEN" -> "当前权限不足"
                    "MEMBERSHIP_REVOKED" -> "正在重新核对权限"
                    "WORKSPACE_NAME_CONFLICT" -> "名称已被占用"
                    "VALIDATION_FAILED" -> "请检查输入或关联课程"
                    "WORKSPACE_ARCHIVED" -> "服务器已归档此工作区"
                    "DEPENDENCY_UNSATISFIED" -> "等待前置操作成功"
                    else -> "尚未收到成功确认"
                }
                Text(reason + "，本地修改已保留。", color = MaterialTheme.colorScheme.error)
                if (issue.canCorrect) TextButton(onClick = { vm.beginEdit(space.id, correct = true) }) {
                    Text("比较并修正")
                }
            }
        }
        SecondaryTabRow(selectedTabIndex = tabs.indexOf(tab).coerceAtLeast(0), containerColor = WorkspaceBackground) {
            tabs.forEach { label -> Tab(selected = tab == label, onClick = { tab = label }, text = { Text(label) }) }
        }
        val tabScroll = key(space.id, tab) { rememberScrollState() }
        Column(Modifier.weight(1f).fillMaxWidth().testTag("workspace-detail-scroll").verticalScroll(tabScroll),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            when (tab) {
                "概览" -> {
                    if (space.courseRelationState == CourseRelationState.PRIVATE) Text("私人课程")
                    key(space.id) {
                        WorkspaceProfile(space, if (accountSpace) null else tools, state.linkedCourse,
                            onOpenCourse = vm::openWorkspace, onEdit = { vm.beginEdit(space.id) })
                    }
                    overviewContent?.invoke(space)
                    if (space.kind == WorkspaceKind.COURSE) WorkspaceProjects(space, state, vm)
                    resourcesContent?.invoke(space, true) { tab = "资料" }
                }
                "资料" -> resourcesContent?.invoke(space, false) {}
                "关联项目" -> WorkspaceProjects(space, state, vm)
                "设置" -> Surface(shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("基本信息", style = MaterialTheme.typography.titleMedium)
                        if (space.status == WorkspaceStatus.ACTIVE) {
                            if (space.allowedActions?.contains("UPDATE") != false) {
                                OutlinedButton(onClick = { vm.beginEdit(space.id) }, enabled = !state.isSaving) { Text("编辑工作区") }
                            } else Text("当前权限仅允许查看。")
                            if (space.allowedActions?.contains("ARCHIVE") != false) {
                                TextButton(onClick = { vm.requestArchive(space.id) }, enabled = !state.isSaving) { Text("归档工作区") }
                            } else Text("只有所有者可以归档。")
                        } else {
                            Text("已归档，当前为只读。恢复后可继续编辑。")
                            if (space.allowedActions?.contains("RESTORE") == false) Text("只有所有者可以恢复。")
                            else Button(onClick = { vm.restoreWorkspace(space.id) }, enabled = !state.isSaving) {
                                Text(if (state.isSaving) "正在恢复…" else "恢复工作区")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceProjects(space: Workspace, state: WorkspaceUiState, vm: WorkspaceViewModel) {
    Surface(shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("课程关联项目", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                if (space.status == WorkspaceStatus.ACTIVE) {
                    TextButton(onClick = { vm.beginCreate(space.id) }, enabled = !state.isSaving) { Text("创建关联项目") }
                }
            }
            if (state.relatedProjects.isEmpty()) Text("暂无关联项目", color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.relatedProjects.forEach { project ->
                OutlinedButton(onClick = { vm.openWorkspace(project.id) }, modifier = Modifier.fillMaxWidth()) {
                    Text(project.name, Modifier.weight(1f))
                    Text(statusLabel(project.status))
                }
            }
        }
    }
}

@Composable
private fun WorkspaceEditor(state: WorkspaceUiState, vm: WorkspaceViewModel, accountSpace: Boolean) {
    val draft = state.draft ?: return
    var courseMenu by remember { mutableStateOf(false) }
    val courseDraft = draft.kind == WorkspaceKind.COURSE
    val hint = when {
        accountSpace -> "账号空间 · 仅名称必填"
        courseDraft -> "仅名称必填。保存后可在概览添加上课时间，或从 CSV 课表导入。"
        else -> "仅名称必填。关联课程后，可从课程概览直接打开此项目。"
    }
    WorkspaceForm(
        title = if (draft.workspaceId == null) "新建工作区" else "编辑工作区",
        hint = hint, busy = state.isSaving, error = draft.nameError ?: draft.courseError ?: draft.saveError,
        onCancel = vm::cancelDraft, onSave = vm::saveDraft,
    ) {
        if (draft.workspaceId == null) {
            RecordOptionChipRow(WorkspaceKind.entries.map { it to kindLabel(it) }, draft.kind,
                vm::onDraftKindChanged, !state.isSaving, "workspace-kind")
        }
        if (draft.correct) {
            val issue = draft.original?.issue
            Text("下方是本地草稿。保存将创建新操作，保留原失败记录。")
            if (issue?.serverName != null) {
                Text("服务器版本 ${issue.version} · ${issue.serverName}")
                Text(issue.serverDescription ?: "服务器说明为空")
            }
        }
        RecordCompactInput(
            if (courseDraft) "课程名称" else "项目名称", draft.name, vm::onDraftNameChanged,
            if (courseDraft) "如 系统分析与设计" else "如 课程答辩原型", !state.isSaving, Modifier.fillMaxWidth(), "workspace-name",
        )
        if (!accountSpace) WorkspaceFields(draft.kind, draft.details, !state.isSaving, vm::onDraftDetailsChanged)
        val editing = state.allWorkspaces.find { it.id == draft.workspaceId }
        val privateCourse = editing?.courseRelationState == CourseRelationState.PRIVATE
        if (draft.kind == WorkspaceKind.PROJECT && !vm.canChangeCourse(editing)) {
            Text(if (privateCourse) "关联课程  私人课程" else "关联课程  " + (state.selectedDraftCourse?.name ?: "无"))
            Text("只有项目所有者可以修改课程关联。", style = MaterialTheme.typography.bodySmall)
        } else if (draft.kind == WorkspaceKind.PROJECT) {
            Text("关联课程", style = MaterialTheme.typography.labelLarge)
            Box {
                OutlinedButton(onClick = { courseMenu = true }, enabled = !state.isSaving,
                    modifier = Modifier.fillMaxWidth().testTag("workspace-course")) {
                    val course = state.selectedDraftCourse
                    Text(when {
                        privateCourse && draft.relation == RelationAction.KEEP -> "私人课程"
                        course != null -> course.name + if (course.status == WorkspaceStatus.ARCHIVED) "（已归档，保留原关联）" else ""
                        draft.linkedCourseId != null -> "原关联课程暂不可读取"
                        else -> "独立项目"
                    })
                }
                DropdownMenu(expanded = courseMenu, onDismissRequest = { courseMenu = false }) {
                    DropdownMenuItem(text = { Text(if (privateCourse) "解除关联" else "独立项目") }, onClick = { vm.onDraftCourseChanged(null); courseMenu = false })
                    state.activeCourses.forEach { course ->
                        DropdownMenuItem(text = { Text(course.name) },
                            onClick = { vm.onDraftCourseChanged(course.id); courseMenu = false })
                    }
                }
            }
        }
        RecordTextBlock(if (courseDraft) "课程说明" else "项目目标与说明", draft.description,
            editPlaceholder = if (courseDraft) "课程要求、评分方式或答疑时间" else "要解决的问题、目标与验收方式",
            onDraftChange = vm::onDraftDescriptionChanged, enabled = !state.isSaving, inputTag = "workspace-description")
    }
}

private fun kindLabel(kind: WorkspaceKind) = if (kind == WorkspaceKind.COURSE) "课程" else "个人项目"
private fun statusLabel(status: WorkspaceStatus) = if (status == WorkspaceStatus.ACTIVE) "进行中" else "已归档"

@Composable
private fun SyncLabel(space: Workspace) {
    if (space.syncState == SyncState.LOCAL_ONLY) return // 由工作区顶栏标注独立本地
    val label = when (space.syncState) {
        SyncState.LOCAL_ONLY -> "独立本地"
        SyncState.PENDING -> "已保存到本地 · 待同步"
        SyncState.SYNCING -> "同步中"
        SyncState.SYNCED -> "已同步"
        SyncState.CONFLICT -> "版本冲突"
        SyncState.FAILED -> "同步失败"
    }
    val error = space.syncState in setOf(SyncState.CONFLICT, SyncState.FAILED)
    Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("sync-${space.id}"),
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
}
