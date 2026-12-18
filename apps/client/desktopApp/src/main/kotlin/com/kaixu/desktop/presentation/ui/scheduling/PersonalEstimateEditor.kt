package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordModalShell
import com.kaixu.desktop.presentation.ui.records.RecordMenuIconKind
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.usecase.scheduling.SessionWorkload
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PersonalEstimateButton(task: Task, work: SessionWorkload, enabled: Boolean, tag: String, open: () -> Unit) {
    val estimate = task.personalEstimate
    val hint = when (estimate.state) {
        SyncState.CONFLICT, SyncState.FAILED -> "核对估时"
        SyncState.PENDING, SyncState.SYNCING -> "待同步"
        else -> if (estimate.minutes == null) "自动" else "手动"
    }
    val value = work.requiredMinutes?.let { "还需 $it 分钟" } ?: "设置剩余估时"
    DesktopPillButton("$value  ·  $hint", open, Modifier.testTag(tag),
        DesktopPillTone.SOFT, enabled = enabled, padding = PaddingValues(horizontal = 11.dp, vertical = 6.dp))
}

@Composable
internal fun PersonalEstimateEditor(
    task: Task,
    work: SessionWorkload,
    useCases: WorkSessionUseCases,
    fullScreen: Boolean = false,
    onClose: () -> Unit,
    onSaved: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    // 对话框打开后固定基线，后台刷新不覆盖输入，也不能无提示覆盖新版。
    val expected = remember(task.id) { task }
    val saved = expected.personalEstimate
    val conflict = saved.state == SyncState.CONFLICT || saved.state == SyncState.FAILED
    var auto by remember { mutableStateOf(saved.minutes == null) }
    var input by remember { mutableStateOf(work.requiredMinutes?.toString().orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val manual = input.toIntOrNull()?.takeIf { it in 0..100_000 }
    val preview = work.copy(personalMinutes = manual.takeUnless { auto })
    val invalid = !auto && manual == null
    fun edit(value: String) {
        input = value
        auto = false
        error = null
    }
    fun save(remote: Boolean) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                useCases.savePersonalEstimate(expected, manual.takeUnless { auto }, remote)
                onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = (failure as? IllegalArgumentException)?.message ?: "未能保存，输入已保留，请重试。"
            } finally {
                saving = false
            }
        }
    }
    RecordModalShell(
        title = if (conflict) "本机剩余工时" else "还需要多久？",
        onDismiss = onClose, dismissEnabled = !saving, fullScreen = fullScreen,
        modifier = Modifier.widthIn(max = 396.dp).testTag("personal-editor"),
        headerAction = {
            AutomaticEstimateSwitch(auto, !saving) {
                auto = it
                error = null
            }
        },
    ) {
        EstimateMinutesPicker(
            if (auto) preview.requiredMinutes?.toString().orEmpty() else input,
            "个人剩余工时", "personal", 0..100_000, listOf(0, 30, 60, 90, 120), !saving, ::edit,
        )
        if (conflict) {
            val remote = saved.remoteMinutes?.let { "$it 分钟" } ?: "自动估算"
            Text(if (saved.remoteVersion == null) "等待同步后再核对估时" else "账号估时已更新为 $remote",
                Modifier.align(Alignment.CenterHorizontally).testTag("personal-remote-value"),
                color = palette.muted, fontSize = 13.sp)
        }
        if (!conflict || invalid || error != null || preview.scheduledMinutes + preview.draftMinutes > 0) {
            EstimateImpact(preview, error ?: if (invalid) "请输入 0 至 100000 分钟" else null)
        }
        DesktopHairlineDivider()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!conflict) {
                RecordVectorIcon(RecordMenuIconKind.LOCK, palette.muted, Modifier.size(14.dp))
                Text("仅自己可见", color = palette.muted, fontSize = 12.sp)
            }
            Spacer(Modifier.weight(1f))
            DesktopPillButton("取消", onClose, Modifier.testTag("personal-close"), DesktopPillTone.GHOST, enabled = !saving)
            if (conflict) DesktopPillButton("采用账号值", { save(true) }, Modifier.testTag("personal-remote"),
                enabled = !saving && saved.remoteVersion != null)
            DesktopPillButton(if (conflict) "保存本机值" else "保存", { save(false) },
                Modifier.testTag("personal-save"), DesktopPillTone.PRIMARY,
                padding = PaddingValues(horizontal = 22.dp, vertical = 9.dp),
                enabled = !saving && !invalid && if (conflict) saved.remoteVersion != null
                    else saved.minutes != preview.personalMinutes)
        }
    }
}

@Composable
private fun AutomaticEstimateSwitch(auto: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val palette = currentKaiXuPalette
    val offset by animateDpAsState(if (auto) 14.dp else 0.dp, label = "automatic-estimate")
    Row(Modifier.testTag("personal-auto")
        .toggleable(value = auto, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .pointerHoverIcon(PointerIcon.Hand).padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("自动估算", color = palette.muted, fontSize = 13.sp)
        Box(Modifier.size(34.dp, 20.dp).background(
            if (auto) palette.primary else palette.subtle.copy(alpha = .52f), CircleShape).padding(3.dp)) {
            Box(Modifier.offset(x = offset).size(14.dp).background(Color.White, CircleShape))
        }
    }
}

@Composable
private fun EstimateImpact(work: SessionWorkload, error: String?) {
    val palette = currentKaiXuPalette
    val booked = work.scheduledMinutes
    val draft = work.draftMinutes
    val remaining = work.remainingMinutes
    val excess = work.excessMinutes
    val context = listOfNotNull(
        booked.takeIf { it > 0 }?.let { "已排 $it 分钟" },
        draft.takeIf { it > 0 }?.let { "草稿 $it 分钟" },
    ).joinToString(" + ")
    val result = when {
        error != null -> error
        remaining == null -> "暂无总预估，可直接填写时长"
        excess > 0 -> "超出预估 $excess 分钟"
        remaining == 0 -> if (context.isEmpty()) "无需排期" else "已排满"
        context.isEmpty() && work.personalMinutes == null && work.completedMinutes > 0 ->
            "总预估 ${work.estimateMinutes} 分钟，已完成 ${work.completedMinutes} 分钟"
        context.isEmpty() -> "尚未排期"
        else -> "还需安排 $remaining 分钟"
    }
    val color = when {
        error != null || excess > 0 -> palette.liveAccent
        remaining == 0 -> palette.sessionAccent
        context.isEmpty() || remaining == null -> palette.muted
        else -> palette.primary
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 22.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center) {
        if (context.isNotEmpty() && error == null && remaining != null) {
            Text(context, Modifier.weight(1f, fill = false), fontSize = 13.sp, color = palette.muted)
            Text("  ·  ", color = palette.subtle, fontSize = 13.sp)
        }
        Text(result, Modifier.testTag("personal-gap"), color = color, fontSize = 13.sp,
            fontWeight = FontWeight.Medium)
    }
}
