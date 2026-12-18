package com.kaixu.desktop.presentation.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import com.kaixu.desktop.sync.HomeSuggestion
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.viewmodel.home.HomeViewModel
import com.kaixu.domain.usecase.scheduling.AgendaKind
import com.kaixu.domain.validation.scheduling.ShanghaiTime
import kotlinx.coroutines.delay

@Composable
fun HomeRoute(
    viewModel: HomeViewModel,
    onOpenRecord: (LocalRecordTarget) -> Unit,
    onOpenSchedule: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, viewModel) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.refresh()
            while (true) {
                delay(30_000)
                viewModel.tick()
            }
        }
    }
    val inbox = viewModel.candidateInbox?.collectAsStateWithLifecycle()?.value
    val items = inbox?.suggestions?.collectAsStateWithLifecycle()?.value.orEmpty()
    val problems = inbox?.problems?.collectAsStateWithLifecycle()?.value.orEmpty()
    val names = state.activeWorkspaces.associate { it.id to it.name }
    var selected by remember(inbox) { mutableStateOf<HomeSuggestion?>(null) }
    var result by remember(inbox) { mutableStateOf<String?>(null) }
    LaunchedEffect(result) { if (result != null) { delay(3200); result = null } }
    val selection = selected?.takeIf { item -> items.any { it.id == item.id } }
    AnimatedContent(selection, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "candidate-review") { item ->
        if (item != null && inbox != null) {
            CandidateDetail(item, names[item.watch.workspaceId], onBack = { selected = null },
                confirm = { draft -> inbox.confirm(item.id, draft); result = "已确认，正在同步日程" },
                ignore = { inbox.ignore(item.id); result = "已忽略此事项" })
        } else HomeScreen(
            state = state,
            candidates = {
                val hint = when {
                    problems.isNotEmpty() -> "暂时无法更新，请检查群授权和 AI 配置。"
                    inbox == null -> "启用 AI 辅助并绑定课程群后，待确认的事项会显示在这里。"
                    else -> "暂无待确认的事项"
                }
                CandidatePanel(items, names, result ?: hint, result) { selected = it }
            },
            onRefresh = viewModel::refresh,
            onOpenSchedule = onOpenSchedule,
            onOpenEntry = { entry ->
                val kind = when (entry.kind) {
                    AgendaKind.TASK_DEADLINE -> RecordKind.TASK
                    AgendaKind.FIXED_EVENT -> RecordKind.EVENT
                    AgendaKind.WORK_SESSION -> RecordKind.SESSION
                }
                val occurrenceDate = if (kind == RecordKind.EVENT && '@' in entry.key) {
                    ShanghaiTime.localDateOf(entry.time)
                } else {
                    null
                }
                onOpenRecord(LocalRecordTarget(kind, entry.recordId, occurrenceDate))
            },
            onQuickCreate = { request, confirmed -> viewModel.createQuickItem(request, confirmed) },
        )
    }
}
