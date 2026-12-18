package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

private val dateTime = DateTimeFormatter.ofPattern("yyyy/MM/dd   HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
private fun stamp(time: Long) = dateTime.format(Instant.ofEpochMilli(time))

@Composable
internal fun CourseImportPanel(
    sources: LocalDataSources, close: () -> Unit, refresh: () -> Unit,
    open: (String) -> Unit, calendar: ((String) -> Unit)?,
) {
    val p = currentKaiXuPalette
    val picker = LocalTimetablePicker.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<CourseReview?>(null) }
    var groups by remember { mutableStateOf(emptyList<CourseGroup>()) }
    var index by remember { mutableStateOf(0) }
    var excluded by remember { mutableStateOf(emptySet<String>()) }
    var approved by remember(groups, excluded) { mutableStateOf(false) }
    var saved by remember { mutableStateOf(emptyList<Workspace>()) }
    fun submit(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = (e as? IllegalArgumentException)?.message ?: "未能完成导入，请检查文件编码和课程状态后重试。"
            } finally {
                busy = false
            }
        }
    }
    fun choose() {
        val file = picker() ?: return
        submit {
            val rows = withContext(Dispatchers.IO) { CourseTimetableCsv.read(file) }
            val snapshot = sources.reviewCourses(rows)
            groups = snapshot.group(rows)
            preview = snapshot
            index = 0
            excluded = emptySet()
            approved = false
        }
    }
    val current = preview
    val reviews = remember(groups, current, excluded) { current?.check(groups, excluded).orEmpty() }
    val selected = reviews.filter { it.selected }
    val conflicts = selected.count { it.clash != null }
    val unresolved = groups.count { it.target == null }
    val duplicates = reviews.count { it.blocked == "重复" }
    val newCount = selected.map { it.group }.distinct().count { it.target == NEW_COURSE }
    DesktopPanelSurface(modifier = Modifier.fillMaxSize().testTag("import-review")) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                DesktopPillButton("← 工作区", close, Modifier.testTag("import-back"), enabled = !busy)
                Text(if (saved.isNotEmpty()) "已导入 ${selected.size} 次课" else "导入课表",
                    color = p.ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                if (current != null && saved.isEmpty()) DesktopPillButton("更换文件", ::choose, enabled = !busy)
            }
            error?.let { Text(it, color = p.liveAccent, fontSize = 13.sp) }
            if (saved.isNotEmpty()) {
                if (sources.sync != null) Text("已保存到本机，已加入账号同步队列。", color = p.muted, fontSize = 13.sp)
                LazyColumn {
                    items(saved) { course ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(course.name, Modifier.weight(1f), color = p.ink)
                            DesktopPillButton("查看课程", { close(); open(course.id) })
                            if (calendar != null) DesktopPillButton("打开日历", { close(); calendar(course.id) })
                        }
                    }
                }
            } else if (current == null) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("一次导入整个学期", color = p.ink, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                    Text("CSV 必填列   recordId, title, startsAt, endsAt", Modifier.padding(top = 16.dp), color = p.muted)
                    Text("可选   courseName, courseCode, term, teacher, classroom, workspaceId, description",
                        Modifier.padding(vertical = 8.dp), color = p.muted, fontSize = 13.sp)
                    Text("时间示例   2026-09-07T08:00:00+08:00", color = p.muted, fontSize = 13.sp)
                    Spacer(Modifier.height(22.dp))
                    DesktopPillButton("选择 CSV 文件", ::choose, Modifier.testTag("import-pick"), DesktopPillTone.PRIMARY, enabled = !busy)
                }
            } else {
                val group = groups[index]
                val rows = reviews.filter { it.group == group }
                val courses = current.courses.filter { it.status == WorkspaceStatus.ACTIVE }
                val target = courses.find { it.id == group.target }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.fillMaxHeight().fillMaxWidth(.31f)) {
                        Text("${groups.size} 门课程   ·   ${reviews.size} 次课", color = p.muted, fontSize = 13.sp)
                        Spacer(Modifier.height(12.dp))
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            itemsIndexed(groups) { i, item ->
                                val lines = reviews.filter { it.group == item }
                                val status = when (item.target) {
                                    null -> item.reason
                                    NEW_COURSE -> "新建"
                                    SKIP_COURSE -> "已跳过"
                                    else -> "已有课程"
                                }
                                val issues = lines.count { it.clash != null || it.blocked?.startsWith("来源") == true }
                                Column(Modifier.fillMaxWidth().background(if (index == i) p.primarySoft else p.primary.copy(alpha = 0f),
                                    RoundedCornerShape(12.dp)).clickable { index = i }.padding(14.dp)) {
                                    Text(item.header.name, color = if (index == i) p.primary else p.ink, fontWeight = FontWeight.Bold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("$status  ·  ${lines.count { it.selected }}/${lines.size} 次" +
                                        if (issues > 0) "  ·  $issues 待核对" else "",
                                        Modifier.padding(top = 6.dp), fontSize = 12.sp,
                                        color = if (item.target == null || issues > 0) p.liveAccent else p.muted)
                                }
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        val info = group.header.details
                        Text(listOfNotNull(info.code, info.term, info.teacher).joinToString("   ·   ").ifBlank { group.header.name },
                            color = p.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            var menu by remember(index) { mutableStateOf(false) }
                            Box(Modifier.weight(1f)) {
                                val label = when (group.target) {
                                    NEW_COURSE -> "新建   ${group.newName}"
                                    SKIP_COURSE -> "跳过此课程"
                                    else -> target?.name ?: group.reason
                                }
                                Text("$label  ▾", Modifier.clickable(enabled = !busy) { menu = true }.padding(vertical = 7.dp),
                                    color = p.primary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                DropdownMenu(menu, { menu = false }) {
                                    fun assign(id: String) {
                                        groups = groups.toMutableList().also { it[index] = group.copy(target = id) }
                                        menu = false
                                    }
                                    DropdownMenuItem({ Text("新建   ${group.newName}") }, { assign(NEW_COURSE) })
                                    courses.sortedByDescending { (if (it.name == group.header.name) 4 else 0) +
                                        (if (it.details.term == info.term) 2 else 0) + (if (it.details.teacher == info.teacher) 1 else 0) }
                                        .forEach { space ->
                                            DropdownMenuItem({ Text(listOfNotNull(space.name, space.details.code,
                                                space.details.term, space.details.teacher).joinToString(" · ")) }, { assign(space.id) })
                                        }
                                    DropdownMenuItem({ Text("跳过此课程") }, { assign(SKIP_COURSE) })
                                }
                            }
                            val ids = group.rows.map { it.recordId }
                            val all = ids.none { it in excluded }
                            DesktopPillButton(if (all) "全不选" else "全选", {
                                excluded = if (all) excluded + rows.flatMap { current.omit(it, reviews) }
                                    else excluded - ids.toSet()
                            }, enabled = !busy)
                        }
                        key(index) {
                            LazyColumn {
                                items(rows, key = { it.row.recordId }) { item ->
                                    val row = item.row
                                    val d = row.draft
                                    val enabled = !busy && item.blocked == null
                                    fun toggle() {
                                        excluded = if (item.selected) excluded + current.omit(item, reviews) else excluded - row.recordId
                                    }
                                    val end = stamp(d.endsAt)
                                    val until = if (stamp(d.startsAt).take(10) == end.take(10)) end.takeLast(5) else end
                                    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { toggle() }.padding(vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(item.selected, { toggle() }, Modifier.testTag("lesson-${row.recordId}"), enabled = enabled,
                                            colors = CheckboxDefaults.colors(checkedColor = p.primary))
                                        Column(Modifier.weight(1f)) {
                                            Text("${stamp(d.startsAt)} – $until", color = p.ink, fontWeight = FontWeight.SemiBold)
                                            Text(listOfNotNull(d.title, row.course.details.classroom, d.description).joinToString(" · "),
                                                color = p.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                        Text(item.clash ?: item.blocked ?: "", Modifier.widthIn(max = 170.dp),
                                            color = if (item.clash != null) p.liveAccent else p.muted, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("新建 $newCount 门   ·   跳过 $duplicates 次重复", Modifier.weight(1f), color = p.muted, fontSize = 13.sp)
                    when {
                        unresolved > 0 -> Text("$unresolved 门待选择", color = p.liveAccent)
                        selected.any { it.internal } -> Text("请取消重叠的课次", color = p.liveAccent)
                        conflicts > 0 -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(approved, { approved = it }, enabled = !busy)
                            Text("仍导入 $conflicts 次冲突", color = p.liveAccent, fontSize = 13.sp)
                        }
                    }
                    DesktopPillButton(if (busy) "保存中…" else "导入 ${selected.size} 次课", {
                        submit {
                            saved = sources.importCourses(current, groups, excluded, approved)
                            refresh()
                        }
                    }, Modifier.testTag("import-confirm"), DesktopPillTone.PRIMARY,
                        enabled = !busy && selected.isNotEmpty() && unresolved == 0 &&
                            selected.none { it.internal } && (conflicts == 0 || approved))
                }
            }
        }
    }
}
