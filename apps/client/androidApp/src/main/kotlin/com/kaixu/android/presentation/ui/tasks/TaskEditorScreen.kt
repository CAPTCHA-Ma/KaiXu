package com.kaixu.android.presentation.ui.tasks

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.presentation.state.tasks.TaskEditorUiState

/** View：只消费状态与回调；没有 Repository、HTTP 或数据库依赖。 */
@Composable
fun TaskEditorScreen(
    state: TaskEditorUiState,
    onTitleChanged: (String) -> Unit,
    onSaveClicked: () -> Unit,
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AndroidPanelCard {
            AndroidSoftInput(
                label = "任务标题",
                value = state.draftTitle,
                onValueChange = onTitleChanged,
                placeholder = "例如：整理软件工程访谈问题",
                enabled = !state.isSaving && !state.isLoading,
                isError = state.errorMessage != null,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AndroidPillButton(
                    text = if (state.isSaving) "保存中…" else "新增任务",
                    onClick = onSaveClicked,
                    tone = AndroidPillTone.PRIMARY,
                    enabled = !state.isSaving && !state.isLoading,
                    minHeight = 44.dp,
                )
                if (state.isSaving) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = AndroidKaiXuColors.Primary)
                }
            }
            state.errorMessage?.let { Text(it, color = AndroidKaiXuColors.LiveAccent, fontSize = 12.5.sp) }
            state.savedMessage?.let { Text(it, color = AndroidKaiXuColors.Primary, fontSize = 12.5.sp) }
        }

        AndroidPanelCard(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("个人任务", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
                AndroidStatusBadge("${state.tasks.size}", AndroidKaiXuColors.PrimarySoft, AndroidKaiXuColors.Primary)
            }
            AndroidHairlineDivider()
            when {
                state.isLoading -> Text("正在读取任务…", color = AndroidKaiXuColors.Muted, fontSize = 13.sp)
                state.tasks.isEmpty() -> Text("还没有任务，输入标题即可创建。", color = AndroidKaiXuColors.Muted, fontSize = 13.sp)
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.tasks, key = { it.id }) { task ->
                    AndroidSubSurface {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = task.title,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AndroidKaiXuColors.Ink,
                                modifier = Modifier.weight(1f),
                            )
                            AndroidStatusBadge("仅自己可见", AndroidKaiXuColors.SessionTint, AndroidKaiXuColors.SessionAccent)
                        }
                    }
                }
            }
        }
    }
}

