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
import java.time.LocalDate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.kaixu.desktop.presentation.ui.records.RecordZone
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

private val dateTime = DateTimeFormatter.ofPattern("yyyy/MM/dd   HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
private fun stamp(time: Long) = dateTime.format(Instant.ofEpochMilli(time))
internal val CourseImportWarning = Color(0xFFA05212)

@Composable
internal fun CourseImportPanel(
    sources: LocalDataSources, close: () -> Unit, refresh: () -> Unit,
    open: (String) -> Unit, calendar: ((String, String) -> Unit)?,
    startWithSchool: Boolean = false,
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
    val browser = LocalTongjiBrowser.current
    var school by remember { mutableStateOf<TongjiTimetable?>(null) }
    var login by remember { mutableStateOf<Job?>(null) }
    var monday by remember { mutableStateOf("") }
    var term by remember { mutableStateOf("") }
    var previousRows by remember { mutableStateOf(emptyList<TimetableRow>()) }
    fun resetSource() {
        preview = null
        school = null
        previousRows = emptyList()
        groups = emptyList()
        excluded = emptySet()
        approved = false
        error = null
    }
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
                error = (e as? IllegalArgumentException)?.message ?: "未能完成导入，请核对课程和日程后重试。"
            } finally {
                busy = false
            }
        }
    }
    suspend fun review(rows: List<TimetableRow>) {
        val snapshot = sources.reviewCourses(rows)
        val matches = snapshot.group(rows)
        // Revising the semester expands the same extracted rows in the same order.
        // Keep explicit exclusions even when the new date changes each record ID.
        val revising = school != null && previousRows.isNotEmpty()
        val oldChoices = groups
        excluded = if (revising) previousRows.zip(rows).mapNotNullTo(mutableSetOf()) { (old, new) ->
            new.recordId.takeIf { old.recordId in excluded }
        } else emptySet()
        groups = matches.mapIndexed { i, match ->
            val old = oldChoices.getOrNull(i)
            when {
                !revising || old == null || !old.chosenByUser -> match
                old.target == SKIP_COURSE -> match.copy(target = SKIP_COURSE, chosenByUser = true)
                old.header == match.header && (old.target == NEW_COURSE || snapshot.courses.any {
                    it.id == old.target && it.status == WorkspaceStatus.ACTIVE
                }) -> match.copy(target = old.target, chosenByUser = true)
                else -> match
            }
        }
        previousRows = if (school != null) rows else emptyList()
        preview = snapshot
        val conflicts = snapshot.check(groups, excluded).filter { it.clash != null }.mapTo(hashSetOf()) { it.group }
        index = groups.indexOfFirst { it.target == null || it in conflicts }
            .takeIf { it >= 0 } ?: if (revising) index.coerceIn(groups.indices) else 0
        approved = false
    }
    fun choose() {
        val file = picker() ?: return
        submit {
            review(withContext(Dispatchers.IO) { CourseTimetableCsv.read(file) })
        }
    }
    fun connect() {
        if (busy || login != null) return
        error = null
        login = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val json = browser("#%06X".format(p.primary.toArgb() and 0xffffff)) ?: return@launch
                school = withContext(Dispatchers.Default) { TongjiTimetable.parse(json) }
                monday = ""
                term = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = (e as? IllegalArgumentException)?.message ?: "未能读取同济课表，请重试或选择 CSV 文件。"
            } finally {
                login = null
            }
        }
        login?.start()
    }
    LaunchedEffect(Unit) { if (startWithSchool) connect() }
    val extracted = school
    val current = preview
    val reviews = remember(groups, current, excluded) { current?.check(groups, excluded).orEmpty() }
    val selected = reviews.filter { it.selected }
    val conflicts = selected.count { it.clash != null }
    val unresolved = groups.count { it.target == null }
    val duplicates = reviews.count { it.blocked == "重复" }
    val selectedGroups = selected.map { it.group }.distinct()
    val newCount = selectedGroups.count { it.target == NEW_COURSE }
    DesktopPanelSurface(modifier = Modifier.fillMaxSize().testTag("import-review")) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                DesktopPillButton(if (startWithSchool) "← 返回课程" else "← 工作区", close,
                    Modifier.testTag("import-back"), enabled = !busy)
                Text(if (saved.isNotEmpty()) "已导入 ${selected.size} 次课" else "导入课表",
                    color = p.ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                if (saved.isEmpty() && (current != null || extracted != null)) {
                    DesktopStatusBadge(if (extracted != null) "同济教务" else "CSV 文件", p.primarySoft, p.primary)
                }
                Spacer(Modifier.weight(1f))
                if (saved.isEmpty() && (current != null || extracted != null)) {
                    if (current != null && extracted != null) DesktopPillButton("修改学期", {
                        preview = null
                        approved = false
                        error = null
                    }, Modifier.testTag("import-edit-term"), enabled = !busy)
                    if (extracted == null) DesktopPillButton("更换文件", ::choose, enabled = !busy)
                    DesktopPillButton("更换来源", ::resetSource, Modifier.testTag("import-source"),
                        DesktopPillTone.GHOST, enabled = !busy)
                }
            }
            error?.let { Text(it, color = p.liveAccent, fontSize = 13.sp) }
            if (saved.isNotEmpty()) {
                if (sources.sync != null) Text("已保存到本机，已加入账号同步队列。", color = p.muted, fontSize = 13.sp)
                LazyColumn {
                    items(saved) { course ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(course.name, Modifier.weight(1f), color = p.ink)
                            DesktopPillButton("查看课程", { close(); open(course.id) }, Modifier.testTag("import-open-${course.id}"))
                            val first = selected.filter { it.group.target == course.id ||
                                it.group.target == NEW_COURSE && it.group.newName == course.name }.minOf { it.row.draft.startsAt }
                            if (calendar != null) DesktopPillButton("打开日历", {
                                close()
                                calendar(course.id, RecordZone.localDateOf(first))
                            }, Modifier.testTag("import-calendar-${course.id}"))
                        }
                    }
                }
            } else if (current == null && extracted == null) {
                TimetableSources(busy, login != null, ::connect, { login?.cancel() }, ::choose)
            } else if (current == null && extracted != null) {
                TongjiSemesterPanel(extracted, monday, { monday = it; error = null }, term, { term = it; error = null }, busy) { date ->
                    submit { review(extracted.rows(date, term)) }
                }
            } else if (current != null) {
                val group = groups[index]
                val rows = reviews.filter { it.group == group }
                val courses = current.courses.filter { it.status == WorkspaceStatus.ACTIVE }
                val target = courses.find { it.id == group.target }
                val info = group.header.details
                val warning = CourseImportWarning
                val grouped = remember(reviews) { reviews.groupBy { it.group } }
                Row(Modifier.weight(1f).workspaceStaggeredEntrance("course-preview"), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.width(226.dp).fillMaxHeight().background(p.muted.copy(alpha = .045f),
                        RoundedCornerShape(14.dp)).padding(10.dp)) {
                        Text("课程   ${groups.size}", Modifier.padding(10.dp), color = p.muted, fontSize = 13.sp)
                        val courseList = rememberLazyListState()
                        LaunchedEffect(index) {
                            if (courseList.layoutInfo.visibleItemsInfo.none { it.index == index })
                                courseList.scrollToItem(index)
                        }
                        LazyColumn(state = courseList, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            itemsIndexed(groups) { i, item ->
                                val lines = grouped.getValue(item)
                                val issues = lines.count { it.clash != null || it.blocked?.startsWith("来源") == true }
                                val status = when {
                                    item.target == null -> "选择课程"
                                    item.target == SKIP_COURSE -> "已跳过"
                                    issues > 0 -> "$issues 次待核对"
                                    item.target == NEW_COURSE -> "新课程"
                                    else -> "已匹配"
                                }
                                Row(Modifier.fillMaxWidth().background(if (index == i) p.primarySoft else Color.Transparent,
                                    RoundedCornerShape(10.dp)).clickable(enabled = !busy) { index = i }
                                    .testTag("import-group-$i").padding(horizontal = 12.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(item.header.name, color = if (index == i) p.primary else p.ink, fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(listOfNotNull(item.header.details.term, status).joinToString("  ·  "),
                                            fontSize = 12.sp, color = if (item.target == null || issues > 0) warning else p.muted)
                                    }
                                    Text("${lines.count { it.selected }} 次", color = p.muted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            var menu by remember(group) { mutableStateOf(false) }
                            Box(Modifier.weight(1f)) {
                                val label = when (group.target) {
                                    NEW_COURSE -> "新建  ${group.newName}"
                                    SKIP_COURSE -> "跳过此课程"
                                    else -> target?.name ?: group.reason
                                }
                                Column(Modifier.clickable(enabled = !busy) { menu = true }.testTag("import-target")
                                    .padding(vertical = 8.dp)) {
                                    Text("$label  ▾", color = p.ink, fontWeight = FontWeight.Bold, fontSize = 19.sp,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val details = listOfNotNull(info.code, info.term, info.teacher).joinToString("  ·  ")
                                    if (details.isNotEmpty()) Text(details, Modifier.padding(top = 5.dp), color = p.muted,
                                        fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (target != null && (target.details.term != info.term || target.details.code != info.code)) {
                                        Text("目标课程  " + listOfNotNull(target.details.code, target.details.term, target.details.teacher)
                                            .joinToString("  ·  ").ifBlank { "未设置学期和编号" }, color = warning, fontSize = 12.sp)
                                    }
                                }
                                DropdownMenu(menu, { menu = false }) {
                                    fun assign(id: String) {
                                        groups = groups.toMutableList().also { it[index] = group.copy(target = id, chosenByUser = true) }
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
                            val all = rows.any { it.selected } && rows.none { it.blocked == null && !it.selected }
                            DesktopPillButton(if (all) "全不选" else "全选", {
                                excluded = if (all) excluded + rows.flatMap { current.omit(it, reviews) }
                                    else excluded - ids.toSet()
                            }, enabled = !busy && rows.any { it.blocked == null }, tone = DesktopPillTone.GHOST)
                        }
                        Spacer(Modifier.height(14.dp))
                        key(current, index) {
                            val repeats = rows.filter { it.blocked == "重复" }
                            var expanded by remember { mutableStateOf(false) }
                            val ordered = remember(rows) {
                                rows.filter { it.blocked != "重复" }.sortedBy { if (it.clash == null) 1 else 0 }
                            }
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(ordered, key = { it.row.recordId }) { item ->
                                    LessonChoice(item, !busy && item.blocked == null) {
                                        excluded = if (item.selected) excluded + current.omit(item, reviews)
                                            else excluded - item.row.recordId
                                    }
                                }
                                if (repeats.isNotEmpty()) item {
                                    Text(if (expanded) "收起重复课次  ▴" else "已跳过 ${repeats.size} 次重复课次  ▾",
                                        Modifier.fillMaxWidth().testTag("import-repeats").clickable { expanded = !expanded }
                                            .padding(12.dp), fontSize = 13.sp, color = p.muted)
                                }
                                if (expanded) items(repeats, key = { it.row.recordId }) { LessonChoice(it, false) {} }
                            }
                        }
                    }
                }
                HorizontalDivider(color = p.muted.copy(alpha = .14f))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(listOfNotNull("已选 ${selectedGroups.size} 门", if (newCount > 0) "新建 $newCount 门课程" else null,
                        if (duplicates > 0) "跳过 $duplicates 次重复" else null).joinToString("  ·  "),
                        Modifier.weight(1f), color = p.muted, fontSize = 13.sp)
                    when {
                        unresolved > 0 -> DesktopPillButton("$unresolved 门待选择", {
                            index = groups.indexOfFirst { it.target == null }
                        }, enabled = !busy)
                        selected.any { it.internal } -> DesktopPillButton("查看重叠课次", {
                            val overlaps = groups.indices.filter { i -> grouped[groups[i]].orEmpty().any { it.internal } }
                            index = overlaps.firstOrNull { it > index } ?: overlaps.first()
                        }, Modifier.testTag("import-overlap"), DesktopPillTone.SOFT, accentOverride = p.liveAccent, enabled = !busy)
                        conflicts > 0 -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(approved, { approved = it }, Modifier.testTag("import-allow"), enabled = !busy)
                            Text("仍导入 $conflicts 次冲突", color = warning, fontSize = 13.sp)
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

@Composable
private fun LessonChoice(item: MeetingReview, enabled: Boolean, toggle: () -> Unit) {
    val p = currentKaiXuPalette
    val row = item.row
    val d = row.draft
    val start = stamp(d.startsAt)
    val end = stamp(d.endsAt)
    val date = LocalDate.parse(start.take(10).replace('/', '-'))
    val weekday = "周" + "一二三四五六日"[date.dayOfWeek.value - 1]
    val time = start.takeLast(5) + " – " + if (start.take(10) == end.take(10)) end.takeLast(5) else end
    val issue = item.clash ?: item.blocked ?: if (item.fillLocation) "补填地点，保留原课次" else null
    val notice = item.clash != null || item.blocked?.startsWith("来源") == true
    val color = if (item.internal) p.liveAccent else CourseImportWarning
    val shape = RoundedCornerShape(12.dp)
    val paint = if (notice) color.copy(alpha = .055f) else Color.Transparent
    Row(Modifier.fillMaxWidth().background(paint, shape)
        .border(1.dp, if (notice) color.copy(alpha = .26f) else p.muted.copy(alpha = .14f), shape)
        .clickable(enabled = enabled, onClick = toggle).padding(vertical = 14.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(item.selected, { toggle() }, Modifier.size(36.dp).testTag("lesson-${row.recordId}"), enabled = enabled,
            colors = CheckboxDefaults.colors(checkedColor = p.primary))
        Column(Modifier.width(78.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${date.monthValue}/${date.dayOfMonth}", fontSize = 18.sp, fontWeight = FontWeight.Bold,
                color = if (enabled) p.ink else p.muted)
            Text("${date.year}  $weekday", fontSize = 11.sp, color = p.muted)
        }
        Box(Modifier.padding(horizontal = 12.dp).height(34.dp).width(1.dp).background(p.muted.copy(alpha = .18f)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(d.title, color = if (enabled) p.ink else p.muted, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(listOfNotNull(time, row.course.details.classroom, d.description).distinct().joinToString("   ·   "),
                color = p.muted, fontSize = 13.sp)
            if (issue != null) Text(issue, color = if (notice) color else p.muted, fontSize = 13.sp)
        }
    }
}
