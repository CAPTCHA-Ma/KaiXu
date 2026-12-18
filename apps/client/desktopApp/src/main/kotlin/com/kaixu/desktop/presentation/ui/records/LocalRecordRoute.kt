package com.kaixu.desktop.presentation.ui.records

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.core.session.SpaceMode
import com.kaixu.data.repository.DefaultFocusRepository
import com.kaixu.data.repository.DefaultWorkSessionRepository
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.resources.TaskResources
import com.kaixu.desktop.presentation.ui.scheduling.localFixedEventUseCases
import com.kaixu.desktop.presentation.viewmodel.records.RecordDetailContent
import com.kaixu.desktop.presentation.viewmodel.records.RecordDetailViewModel
import com.kaixu.domain.model.scheduling.FocusSessionStatus
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.scheduling.FocusUseCases
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import com.kaixu.domain.usecase.tasks.TaskUseCases
import kotlinx.coroutines.delay

internal fun localWorkSessionUseCases(sources: LocalDataSources): WorkSessionUseCases = WorkSessionUseCases(
    DefaultWorkSessionRepository(
        source = sources.workSessions,
        tasks = sources.tasks,
        events = sources.fixedEvents,
        workspaces = sources.workspaces,
        ownerUserId = sources.actorId,
        transaction = sources.transaction,
        focus = sources.focus,
    ),
    defaultZone = RecordZone,
)

internal fun localFocusUseCases(sources: LocalDataSources): FocusUseCases = FocusUseCases(
    DefaultFocusRepository(
        source = sources.focus,
        ownerUserId = sources.actorId,
        transaction = sources.transaction,
        workSessions = sources.workSessions,
        tasks = sources.tasks,
        workspaces = sources.workspaces,
    ),
    defaultZone = RecordZone,
)

enum class RecordKind { TASK, EVENT, SESSION }

/** K05 本机选择器与账号在线关系互斥。独立任务也不能回退到演示引用。 */
internal val LocalAccountTaskLinks = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

data class LocalRecordTarget(
    val kind: RecordKind,
    val id: String,
    val occurrenceDate: String? = null,
)

/**
 * 桌面端统一事项详情路由（首页、日程、工作区概览共用同一原记录详情与原地编辑入口）。
 * 由 RecordDetailViewModel 统一驱动修订订阅与四类领域用例，视图层复用三块浮动白板与二级钻取组件。
 */
@Composable
fun LocalRecordRoute(
    target: LocalRecordTarget,
    sources: LocalDataSources,
    onBack: () -> Unit,
    taskUseCases: TaskUseCases? = null,
    fixedEventUseCases: FixedEventUseCases? = null,
    workSessionUseCases: WorkSessionUseCases? = null,
    focusUseCases: FocusUseCases? = null,
    onOpenRecord: (LocalRecordTarget) -> Unit = {},
    onOpenWorkspace: (String) -> Unit = {},
    onOpenResource: (String) -> Unit = {},
    onLocateInSchedule: (String) -> Unit = {},
    recordViewModel: RecordDetailViewModel? = null,
    accountHost: com.kaixu.desktop.app.DesktopAppContainer? = null,
) {
    val activeTaskUseCases = taskUseCases ?: remember(sources) { localTaskUseCases(sources) }
    val activeFixedEventUseCases = fixedEventUseCases ?: remember(sources) { localFixedEventUseCases(sources) }
    val activeWorkSessionUseCases = workSessionUseCases ?: remember(sources) { localWorkSessionUseCases(sources) }
    val activeFocusUseCases = focusUseCases ?: remember(sources) { localFocusUseCases(sources) }

    val vmKey = remember(target) { "${target.kind.name}:${target.id}:${target.occurrenceDate.orEmpty()}" }
    val vm = recordViewModel ?: viewModel<RecordDetailViewModel>(key = vmKey) {
        RecordDetailViewModel(
            target = target,
            taskUseCases = activeTaskUseCases,
            fixedEventUseCases = activeFixedEventUseCases,
            workSessionUseCases = activeWorkSessionUseCases,
            focusUseCases = activeFocusUseCases,
            workspaceSource = sources.workspaces,
            resourceSource = sources.resources.takeIf { sources.context.mode == SpaceMode.LOCAL },
            revocations = sources.sync?.revocations,
            zone = RecordZone,
        )
    }

    val state by vm.uiState.collectAsStateWithLifecycle()
    val hasRunningFocus = (state.content as? RecordDetailContent.SessionContent)
        ?.openFocusSession?.status == FocusSessionStatus.ACTIVE

    LaunchedEffect(vm, hasRunningFocus) {
        while (true) {
            delay(if (hasRunningFocus) 1_000L else 30_000L)
            vm.tick()
        }
    }

    var toastText by remember(target) { mutableStateOf<String?>(null) }
    var toastSeq by remember(target) { mutableLongStateOf(0L) }
    val showToast: (String) -> Unit = { msg ->
        toastText = msg
        toastSeq += 1L
    }
    LaunchedEffect(toastSeq) {
        if (toastText != null) {
            delay(2_400L)
            toastText = null
        }
    }

    val palette = currentKaiXuPalette
    Box(Modifier.fillMaxSize()) {
        key(sources, state.accessRevision) {
            val extensions = remember { RecordExtensionStore.forSources(sources) }
            when {
                state.loading && state.content == null -> RecordStateScreen(onBack = onBack, loading = true)
                state.loadError != null && state.content == null -> RecordStateScreen(
                    onBack = onBack,
                    message = state.loadError,
                    retryLabel = "重试详情",
                    onRetry = vm::refresh,
                )
                state.content == null -> RecordStateScreen(
                    onBack = onBack,
                    message = "记录已不可用，请返回上一页刷新。",
                )
                else -> when (val content = state.content) {
                    is RecordDetailContent.TaskContent -> {
                        val task = content.detail.task
                        val links: (@Composable () -> Unit)? = if (sources.sync == null) null else {
                            { task.workspaceId?.let { TaskResources(sources, it, task.id, onOpenResource) } }
                        }
                        CompositionLocalProvider(LocalAccountTaskLinks provides links) {
                            TaskRecordView(
                                actorId = sources.actorId,
                                accountHost = accountHost.takeIf { sources.sync != null },
                                content = content,
                                workSessionUseCases = activeWorkSessionUseCases,
                                nowMillis = state.nowMillis,
                                busy = state.busy,
                                viewModel = vm,
                                extensions = extensions,
                                onBack = onBack,
                                onOpenRecord = onOpenRecord,
                                onOpenWorkspace = onOpenWorkspace,
                                onOpenResource = onOpenResource,
                                onToast = showToast,
                            )
                        }
                    }
                    is RecordDetailContent.EventContent -> FixedEventRecordView(
                        sources = sources,
                        content = content,
                        nowMillis = state.nowMillis,
                        busy = state.busy,
                        viewModel = vm,
                        extensions = extensions,
                        onBack = onBack,
                        onOpenRecord = onOpenRecord,
                        onOpenWorkspace = onOpenWorkspace,
                        onOpenResource = onOpenResource,
                        onLocateInSchedule = onLocateInSchedule,
                        onToast = showToast,
                    )
                    is RecordDetailContent.SessionContent -> WorkSessionRecordView(
                        content = content,
                        workSessionUseCases = activeWorkSessionUseCases,
                        nowMillis = state.nowMillis,
                        liveFocusElapsedMillis = state.liveFocusElapsedMillis(content),
                        busy = state.busy,
                        viewModel = vm,
                        extensions = extensions,
                        onBack = onBack,
                        onOpenRecord = onOpenRecord,
                        onOpenWorkspace = onOpenWorkspace,
                        onOpenResource = onOpenResource,
                        onLocateInSchedule = onLocateInSchedule,
                        onToast = showToast,
                    )
                    null -> Unit
                }
            }
        }

        var lastToastMessage by remember(target) { mutableStateOf("") }
        if (toastText != null) lastToastMessage = toastText.orEmpty()

        AnimatedVisibility(
            visible = toastText != null,
            enter = fadeIn(tween(150)) + slideInVertically(tween(180)) { it / 2 },
            exit = fadeOut(tween(120)) + slideOutVertically(tween(140)) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 18.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(palette.ink)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("record-toast"),
            ) {
                Text(
                    text = toastText ?: lastToastMessage,
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
