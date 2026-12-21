package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.platform.TongjiBrowser
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import java.time.DayOfWeek
import java.time.LocalDate

internal val LocalTongjiBrowser = staticCompositionLocalOf<suspend (String) -> String?> { TongjiBrowser::read }

@Composable
internal fun TimetableSources(
    busy: Boolean, connecting: Boolean, connect: () -> Unit, cancel: () -> Unit, file: () -> Unit,
) {
    val p = currentKaiXuPalette
    var format by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Column(Modifier.widthIn(max = 660.dp).fillMaxWidth().padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("一次导入整个学期", color = p.ink, fontWeight = FontWeight.Bold, fontSize = 24.sp)
            Text("先核对课程和上课时间，确认后再加入工作区与日历。", color = p.muted, fontSize = 14.sp)
            Spacer(Modifier.height(2.dp))
            SourceRow(WorkspaceIconKind.COURSE, "同济大学教务系统",
                if (connecting) "登录成功后，请点击「前往课表」" else "统一身份认证  ·  研究生课表", 0) {
                if (connecting) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = p.primary, strokeWidth = 2.dp)
                    DesktopPillButton("取消", cancel)
                } else DesktopPillButton("登录教务系统", connect, Modifier.testTag("import-tongji"),
                    DesktopPillTone.PRIMARY, enabled = !busy)
            }
            SourceRow(WorkspaceIconKind.GRID, "本地 CSV 文件", "支持一次导入多门课程", 60) {
                DesktopPillButton("选择 CSV 文件", file, Modifier.testTag("import-pick"),
                    DesktopPillTone.SOFT, enabled = !busy && !connecting)
            }
            DesktopPillButton(if (format) "收起文件格式  ▴" else "查看 CSV 格式  ▾",
                { format = !format }, tone = DesktopPillTone.GHOST)
            AnimatedVisibility(format) {
                Text("必填   recordId, title, startsAt, endsAt\n可选   courseName, courseCode, term, teacher, classroom, workspaceId, description\n时间示例   2026-09-07T08:00:00+08:00",
                    color = p.muted, fontSize = 13.sp, lineHeight = 22.sp)
            }
        }
    }
}

@Composable
private fun SourceRow(
    icon: WorkspaceIconKind, title: String, subtitle: String, delay: Int, actions: @Composable RowScope.() -> Unit,
) {
    val p = currentKaiXuPalette
    DesktopSubSurface(Modifier.fillMaxWidth().workspaceStaggeredEntrance(title, delay)) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(46.dp).background(p.primarySoft, RoundedCornerShape(14.dp)), Alignment.Center) {
                WorkspaceVectorIcon(icon, p.primary, Modifier.size(23.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, color = p.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = p.muted, fontSize = 13.sp)
            }
            actions()
        }
    }
}

@Composable
internal fun TongjiSemesterPanel(
    table: TongjiTimetable, monday: String, setMonday: (String) -> Unit, term: String, setTerm: (String) -> Unit,
    busy: Boolean, next: (LocalDate) -> Unit,
) {
    val p = currentKaiXuPalette
    val date = remember(monday) { runCatching { LocalDate.parse(monday) }.getOrNull() }
    val valid = date != null && date.dayOfWeek == DayOfWeek.MONDAY && date.year in 1900..9998
    val entries = remember(table) { table.courses.entries.sortedBy { it.value.isEmpty() } }
    val count = entries.size - table.skipped.size
    val termValid = term.trim().length in 1..100
    val invalidDate = monday.isNotBlank() && !valid
    Row(Modifier.fillMaxSize().workspaceStaggeredEntrance("tongji-term"),
        horizontalArrangement = Arrangement.spacedBy(26.dp)) {
        Column(Modifier.weight(0.43f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("核对学期", color = p.ink, fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Text("选择校历第一周的周一，按同济作息表生成课次。",
                color = p.muted, fontSize = 13.sp, lineHeight = 20.sp)
            DesktopSoftInput("学期", term, setTerm, Modifier.fillMaxWidth(), placeholder = "例如 2026 秋季",
                enabled = !busy, isError = term.trim().length > 100, inputTag = "tongji-term")
            if (term.trim().length > 100) Text("学期最多 100 个字符。", color = p.liveAccent, fontSize = 13.sp)
            DateField("第一周周一", monday, "tongji-monday", !busy, Modifier.fillMaxWidth(),
                weekStartOnly = true, onChange = setMonday)
            if (invalidDate) {
                if (date != null && date.year in 1900..9998) {
                    val firstDay = date.with(DayOfWeek.MONDAY)
                    DesktopPillButton("改用该周周一  $firstDay", { setMonday(firstDay.toString()) },
                        Modifier.testTag("tongji-use-monday"), DesktopPillTone.SOFT, enabled = !busy)
                } else Text("请填写有效日期，例如 2026-09-07。", color = p.liveAccent, fontSize = 13.sp)
            }
            if (count == 0) {
                Text("没有可排入日历的课次。请检查教务学期，或更换来源后导入 CSV。", color = p.liveAccent, fontSize = 13.sp)
            }
            DesktopPillButton(if (busy) "正在生成…" else "预览课次", { date?.let(next) },
                Modifier.testTag("tongji-preview"), DesktopPillTone.PRIMARY,
                enabled = !busy && valid && termValid && count > 0,
                leading = { WorkspaceVectorIcon(WorkspaceIconKind.CALENDAR, p.onPrimary, Modifier.size(14.dp)) })
        }
        Column(Modifier.weight(0.57f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("课程安排", color = p.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                DesktopStatusBadge("已识别 $count 条", p.primarySoft, p.primary)
                if (table.skipped.isNotEmpty()) DesktopStatusBadge("跳过 ${table.skipped.size} 条",
                    CourseImportWarning.copy(alpha = .09f), CourseImportWarning)
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(entries) { (course, slots) ->
                    DesktopSubSurface(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(course.name.ifBlank { "缺少课程名" }, Modifier.weight(1f), color = p.ink,
                                    fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                if (slots.isEmpty()) DesktopStatusBadge("跳过", CourseImportWarning.copy(alpha = .09f), CourseImportWarning)
                            }
                            val detail = listOfNotNull(course.code, course.teacher, course.room).joinToString("  ·  ")
                            if (detail.isNotBlank()) Text(detail, color = p.muted, fontSize = 13.sp)
                            Text(course.time.ifBlank { "未安排时间" },
                                color = if (slots.isEmpty()) p.muted else p.primary, fontSize = 13.sp)
                            if (slots.isEmpty()) Text(course.issue ?: "未识别到有效的节次和周次", color = CourseImportWarning, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
