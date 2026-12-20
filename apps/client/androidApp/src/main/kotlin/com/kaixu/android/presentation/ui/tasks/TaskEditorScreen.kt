package com.kaixu.android.presentation.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.presentation.state.tasks.TaskEditorUiState

/** View：只消费状态与回调；延续 Windows 端首页快捷录入与日程侧栏任务卡片风格。 */
@Composable
fun TaskEditorScreen(
    state: TaskEditorUiState,
    onTitleChanged: (String) -> Unit,
    onSaveClicked: () -> Unit,
) {
    val canSubmit = !state.isSaving && !state.isLoading

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 快捷录入白板（对齐 Windows 端首页快捷创建条胶囊风格）
        AndroidPanelCard(contentPadding = PaddingValues(14.dp), verticalSpacing = 10.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AndroidSoftInput(
                    label = "快速新建任务",
                    value = state.draftTitle,
                    onValueChange = onTitleChanged,
                    modifier = Modifier.weight(1f),
                    placeholder = "输入任务标题，例如：整理访谈提纲…",
                    enabled = canSubmit,
                    isError = state.errorMessage != null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (canSubmit) onSaveClicked() }),
                )
                AndroidPillButton(
                    text = if (state.isSaving) "保存中…" else "新增",
                    onClick = onSaveClicked,
                    tone = AndroidPillTone.PRIMARY,
                    enabled = canSubmit,
                    minHeight = 44.dp,
                    leading = if (state.isSaving) {
                        {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 1.8.dp,
                                color = AndroidKaiXuColors.PanelBg,
                            )
                        }
                    } else {
                        {
                            AndroidVectorGlyph(
                                kind = AndroidGlyphKind.PLUS,
                                color = AndroidKaiXuColors.PanelBg,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    },
                )
            }
            state.errorMessage?.let { msg ->
                AndroidSubSurface(
                    backgroundColor = AndroidKaiXuColors.LiveTint,
                    borderColor = AndroidKaiXuColors.LiveAccent.copy(alpha = .28f),
                    contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp),
                ) {
                    Text(msg, color = AndroidKaiXuColors.LiveAccent, fontSize = 12.sp)
                }
            }
            state.savedMessage?.let { msg ->
                AndroidSubSurface(
                    backgroundColor = AndroidKaiXuColors.PrimarySoft,
                    borderColor = AndroidKaiXuColors.PrimaryBorder,
                    contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp),
                ) {
                    Text(msg, color = AndroidKaiXuColors.Primary, fontSize = 12.sp)
                }
            }
        }

        // 任务清单白板（对齐 Windows 端日程抽屉任务清单）
        AndroidPanelCard(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(15.dp),
            verticalSpacing = 10.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("任务清单", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
                    AndroidStatusBadge("${state.tasks.size}", AndroidKaiXuColors.PrimarySoft, AndroidKaiXuColors.Primary)
                }
                Text("本机空间", fontSize = 11.5.sp, color = AndroidKaiXuColors.Muted)
            }
            AndroidHairlineDivider()

            when {
                state.isLoading -> {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("正在读取任务…", color = AndroidKaiXuColors.Muted, fontSize = 13.sp)
                    }
                }
                state.tasks.isEmpty() -> {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AndroidSectionIconBadge(
                                kind = AndroidGlyphKind.TASKS,
                                background = AndroidKaiXuColors.PillTrack,
                                tint = AndroidKaiXuColors.Subtle,
                                size = 42.dp,
                                glyphSize = 18.dp,
                            )
                            Text("暂无待办任务，在上方输入标题即可创建", color = AndroidKaiXuColors.Muted, fontSize = 13.sp)
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                    ) {
                        items(state.tasks, key = { it.id }) { task ->
                            AndroidSubSurface(
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 11.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(3.5.dp)
                                            .height(22.dp)
                                            .clip(CircleShape)
                                            .background(AndroidKaiXuColors.Primary),
                                    )
                                    Text(
                                        text = task.title,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AndroidKaiXuColors.Ink,
                                        modifier = Modifier.weight(1f),
                                    )
                                    AndroidStatusBadge(
                                        text = "本机",
                                        backgroundColor = AndroidKaiXuColors.SessionTint,
                                        contentColor = AndroidKaiXuColors.SessionAccent,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
