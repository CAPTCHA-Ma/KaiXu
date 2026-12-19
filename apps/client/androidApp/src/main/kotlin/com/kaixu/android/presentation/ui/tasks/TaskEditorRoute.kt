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
import com.kaixu.android.presentation.components.AndroidPanelCard
import com.kaixu.android.presentation.components.AndroidPillButton
import com.kaixu.android.presentation.components.AndroidPillTone
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.presentation.viewmodel.tasks.TaskEditorViewModel

/** 连接页面状态、业务事件和导航回调；不持有导航控制器。 */
@OptIn(ExperimentalLayoutApi::class)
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
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!keyboardVisible) {
            AndroidPanelCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("KaiXu 个人任务", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
                        Text("任务保存在本机，重启后可继续查看", fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AndroidPillButton("在线工作区", onOpenWorkspaces, tone = AndroidPillTone.SOFT, minHeight = 36.dp)
                    onOpenSchedule?.let { AndroidPillButton("打开日程", it, tone = AndroidPillTone.SECONDARY, minHeight = 36.dp) }
                    AndroidPillButton("打开设置", onOpenSettings, tone = AndroidPillTone.GHOST, minHeight = 36.dp)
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
