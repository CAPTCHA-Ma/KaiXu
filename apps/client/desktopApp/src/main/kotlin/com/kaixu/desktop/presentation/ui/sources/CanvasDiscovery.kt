package com.kaixu.desktop.presentation.ui.sources

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopCheckbox
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.viewmodel.sources.SourceState
import com.kaixu.desktop.presentation.viewmodel.sources.SourceViewModel
import com.kaixu.desktop.sync.Course
import com.kaixu.desktop.sync.SourceConfig

@Composable
internal fun CanvasDiscovery(ui: SourceState, model: SourceViewModel, draft: SourceConfig, select: (List<String>) -> Unit) {
    val previous = ui.selected?.takeUnless { ui.creating }
    val active = !ui.busy && model.secureSources
    val palette = currentKaiXuPalette
    DesktopSubSurface(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Note(when {
                !model.secureSources -> "请连接 KaiXu HTTPS 服务后再配置令牌和发现课程。"
                previous == null -> "填写名称、网址和个人访问令牌，保存后即可获取课程列表。"
                previous.hasCredential == true -> "令牌已保存，可获取课程列表或更新令牌。"
                previous.hasCredential == false -> "未配置个人访问令牌。"
                else -> "当前服务未返回令牌状态。"
            })
            // Never put this field in saveable state, the ViewModel, or a SourceConfig.
            var secret by remember { mutableStateOf(TextFieldState()) }
            val inputShape = RoundedCornerShape(10.dp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                key(secret) {
                    BasicSecureTextField(
                        state = secret,
                        enabled = active,
                        textObfuscationMode = TextObfuscationMode.Hidden,
                        textStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.ink),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 36.dp)
                            .clip(inputShape)
                            .background(androidx.compose.ui.graphics.Color.White)
                            .border(1.dp, DesktopSurfaceTokens.SubCardBorder, inputShape)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("canvas-pat"),
                        decorator = { field ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (secret.text.isEmpty()) Text("Token（个人访问令牌）", color = palette.subtle, fontSize = 13.sp)
                                field()
                            }
                        },
                    )
                }
                DesktopPillButton(if (previous == null) "保存令牌" else "更新令牌", {
                    val value = secret.text.toString()
                    secret = TextFieldState()
                    model.updateCredential(draft, value)
                }, tone = DesktopPillTone.PRIMARY, enabled = active && secret.text.isNotBlank() &&
                    secret.text.none(Char::isWhitespace) && (previous != null || draft.valid(false, discovering = true)))
            }
            val courses = ui.courses
            var expanded by remember(courses) { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DesktopPillButton("获取课程列表", model::courses, enabled = active && previous != null &&
                    !previous.running && previous.hasCredential != false && secret.text.isEmpty())
                if (courses != null) {
                    Text("共 ${courses.size} 门课程", color = palette.primaryDeep, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("canvas-course-count"))
                    if (courses.isNotEmpty()) DesktopPillButton(if (expanded) "收起" else "选择课程",
                        { expanded = !expanded }, tone = DesktopPillTone.GHOST)
                }
            }
            if (courses != null) {
                if (courses.isEmpty()) Note("未找到正在修读的课程，请核对选课状态。")
                AnimatedVisibility(expanded && courses.isNotEmpty()) {
                    CourseSelection(courses, draft, active, select)
                }
            }
        }
    }
}

@Composable
private fun CourseSelection(
    courses: List<Course>, draft: SourceConfig, active: Boolean,
    select: (List<String>) -> Unit,
) {
    val palette = currentKaiXuPalette
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Note("已选 ${draft.range.size} / 20 门 · 保存配置后可在工作区绑定课程。")
        var page by remember(courses) { mutableIntStateOf(0) }
        val last = courses.lastIndex / 6
        if (last > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Note("第 ${page + 1} / ${last + 1} 页 · 共 ${courses.size} 门")
            Spacer(Modifier.weight(1f))
            DesktopPillButton("上一页", { page-- }, enabled = page > 0, padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp))
            DesktopPillButton("下一页", { page++ }, enabled = page < last, padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (course in courses.drop(page * 6).take(6)) {
                val checked = course.id in draft.range
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    modifier = Modifier.padding(vertical = 3.dp),
                ) {
                    DesktopCheckbox(
                        checked = checked,
                        onCheckedChange = { select(if (checked) draft.range - course.id else draft.range + course.id) },
                        modifier = Modifier.testTag("course-${course.id}"),
                        enabled = active && (checked || draft.range.size < 20),
                    )
                    Text("${course.name}  ·  ${course.id}", color = palette.ink, fontSize = 13.sp)
                }
            }
        }
    }
}
