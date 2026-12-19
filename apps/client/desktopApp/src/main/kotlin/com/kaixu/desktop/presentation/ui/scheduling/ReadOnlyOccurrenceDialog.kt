package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopModalDialog
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.workspaces.localMoment
import com.kaixu.domain.model.scheduling.FixedEventDetail

@Composable
internal fun ReadOnlyOccurrenceDialog(detail: FixedEventDetail, onDismiss: () -> Unit) {
    val draft = detail.initialDraft
    val palette = currentKaiXuPalette
    DesktopModalDialog(
        title = draft.title,
        subtitle = "${localMoment(draft.startsAt)} — ${localMoment(draft.endsAt)}",
        onDismissRequest = onDismiss,
        actions = { DesktopPillButton("关闭", onDismiss, tone = DesktopPillTone.PRIMARY) },
    ) {
        DesktopSubSurface(Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                draft.description?.takeIf { it.isNotBlank() }?.let { Text("说明：$it", color = palette.ink, fontSize = 13.sp) }
                Text("所属工作区：${detail.workspace?.name ?: "独立事件"}", color = palette.ink, fontSize = 13.sp)
                draft.repeatWeekdays?.let { days ->
                    Text(
                        "重复：" + days.sorted().joinToString("、") { "周" + "一二三四五六日"[it - 1] } +
                            (draft.repeatUntil?.let { "，至 $it" } ?: ""),
                        color = palette.muted,
                        fontSize = 12.5.sp,
                    )
                }
                draft.reminderOffsetMinutes?.let { Text("站内提醒：提前 $it 分钟", color = palette.muted, fontSize = 12.5.sp) }
                Text("该课次只读。", color = palette.muted, fontSize = 12.sp, modifier = Modifier.testTag("overview-occurrence-read-only"))
            }
        }
    }
}
