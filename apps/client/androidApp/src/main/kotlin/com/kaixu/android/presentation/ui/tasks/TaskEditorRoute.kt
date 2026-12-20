package com.kaixu.android.presentation.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaixu.android.presentation.components.AndroidGlyphKind
import com.kaixu.android.presentation.components.AndroidPanelCard
import com.kaixu.android.presentation.components.AndroidPillButton
import com.kaixu.android.presentation.components.AndroidPillTone
import com.kaixu.android.presentation.components.AndroidSectionIconBadge
import com.kaixu.android.presentation.components.AndroidStatusBadge
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.presentation.viewmodel.tasks.TaskEditorViewModel

/** 连接页面状态、业务事件和导航回调；与 Windows 端圆角白板任务工作台保持统一视觉风格。 */
@Composable
fun TaskEditorRoute(
    viewModel: TaskEditorViewModel,
    onOpenSettings: () -> Unit,
    onOpenSchedule: (() -> Unit)? = null,
    onOpenWorkspaces: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AndroidKaiXuColors.CanvasBg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!keyboardVisible) {
            AndroidPanelCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AndroidSectionIconBadge(
                        kind = AndroidGlyphKind.TASKS,
                        background = AndroidKaiXuColors.PrimarySoft,
                        tint = AndroidKaiXuColors.Primary,
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("个人任务", fontSize = 18.5.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
                            AndroidStatusBadge("${state.tasks.size}", AndroidKaiXuColors.PrimarySoft, AndroidKaiXuColors.Primary)
                        }
                        Text("本机独立保存，支持随时录入与查看", fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
                    }
                    onOpenSchedule?.let { openSchedule ->
                        AndroidPillButton(
                            text = "今日日程",
                            onClick = openSchedule,
                            tone = AndroidPillTone.SOFT,
                            minHeight = 34.dp,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            TaskEditorScreen(
                state = state,
                onTitleChanged = viewModel::onTitleChanged,
                onSaveClicked = viewModel::onSaveClicked,
            )
        }
    }
}
