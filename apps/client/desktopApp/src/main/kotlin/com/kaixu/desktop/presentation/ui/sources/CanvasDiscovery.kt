package com.kaixu.desktop.presentation.ui.sources

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.viewmodel.sources.SourceState
import com.kaixu.desktop.presentation.viewmodel.sources.SourceViewModel
import com.kaixu.desktop.sync.SourceConfig

@Composable
internal fun CanvasDiscovery(ui: SourceState, model: SourceViewModel, draft: SourceConfig, select: (List<String>) -> Unit) {
    val previous = ui.selected?.takeUnless { ui.creating }
    val active = !ui.busy && model.secureSources
    Note(when {
        !model.secureSources -> "请连接 KaiXu HTTPS 服务后再配置令牌和发现课程。"
        previous == null -> "填写名称和账号后可先保存个人访问令牌，再选课。"
        previous.hasCredential == true -> "个人访问令牌已配置。只保存课程范围会保留现有令牌。"
        previous.hasCredential == false -> "未配置个人访问令牌。"
        else -> "当前服务未返回令牌状态。"
    })
    // Never put this field in saveable state, the ViewModel, or a SourceConfig.
    var secret by remember { mutableStateOf(TextFieldState()) }
    val palette = currentKaiXuPalette
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        key(secret) {
            BasicSecureTextField(
                state = secret, enabled = active, textObfuscationMode = TextObfuscationMode.Hidden,
                modifier = Modifier.weight(1f).border(1.dp, palette.muted, RoundedCornerShape(6.dp))
                    .padding(14.dp).testTag("canvas-pat"),
                decorator = { field ->
                    Box {
                        if (secret.text.isEmpty()) Note("新的个人访问令牌（PAT）")
                        field()
                    }
                },
            )
        }
        DesktopPillButton(if (previous == null) "连接并保存令牌" else "更新令牌", {
            val value = secret.text.toString()
            secret = TextFieldState()
            model.updateCredential(draft, value)
        }, tone = DesktopPillTone.SOFT, enabled = active && secret.text.isNotBlank() &&
            secret.text.none(Char::isWhitespace) && (previous != null || draft.valid(false, discovering = true)))
    }
    DesktopPillButton("获取我的课程列表", model::courses, enabled = active && previous != null &&
        !previous.running && previous.hasCredential != false && secret.text.isEmpty())
    val courses = ui.courses ?: return
    if (courses.isEmpty()) {
        Note("暂无可选课程，请检查选课状态或手动填写 ID。")
        return
    }
    var page by remember(courses) { mutableIntStateOf(0) }
    val last = courses.lastIndex / 6
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Note("第 ${page + 1} / ${last + 1} 页 · 共 ${courses.size} 门")
        DesktopPillButton("上一页", { page-- }, enabled = page > 0)
        DesktopPillButton("下一页", { page++ }, enabled = page < last)
    }
    Column {
        for (course in courses.drop(page * 6).take(6)) {
            val checked = course.id in draft.range
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked, { select(if (checked) draft.range - course.id else draft.range + course.id) },
                    Modifier.testTag("course-${course.id}"), enabled = active && (checked || draft.range.size < 20))
                Text("${course.name}  ·  ${course.id}", color = palette.ink)
            }
        }
    }
}
