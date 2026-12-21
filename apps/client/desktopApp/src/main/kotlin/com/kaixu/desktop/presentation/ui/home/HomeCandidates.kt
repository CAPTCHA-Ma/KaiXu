package com.kaixu.desktop.presentation.ui.home

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.*
import com.kaixu.desktop.presentation.ui.workspaces.WorkspacePorcelainCard
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceVectorIcon
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceIconKind
import com.kaixu.desktop.sync.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val stamp = DateTimeFormatter.ofPattern("MM/dd HH:mm")
private val clock = DateTimeFormatter.ofPattern("HH:mm")
private fun OffsetDateTime.local() = atZoneSameInstant(shanghai)
private fun AgendaKind.glyph() = if (this == AgendaKind.EVENT) DesktopRecordGlyphKind.EVENT_DOT else DesktopRecordGlyphKind.TASK_DIAMOND

@Composable
internal fun CandidatePanel(
    items: List<HomeSuggestion>, names: Map<String, String>, empty: String, notice: String? = null,
    open: (HomeSuggestion) -> Unit,
) {
    val p = currentKaiXuPalette
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp).testTag("home-candidates")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("候选事项", color = p.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            AnimatedContent(items.size, label = "candidate-count") {
                Text(it.toString(), Modifier.background(p.primarySoft, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                    fontSize = 12.sp, color = p.primary, fontWeight = FontWeight.SemiBold)
            }
        }
        if (items.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Box(Modifier.size(40.dp).background(p.primarySoft, CircleShape), contentAlignment = Alignment.Center) {
                    WorkspaceVectorIcon(WorkspaceIconKind.CALENDAR, p.primary, Modifier.size(18.dp))
                }
                Spacer(Modifier.height(10.dp))
                Text(empty, color = p.muted, fontSize = 13.sp, lineHeight = 20.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        } else {
            if (notice != null) Text(notice, color = p.primary, fontSize = 12.sp)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                items(items, key = { it.id }) { item ->
                    val draft = item.draft
                    val event = draft.kind == AgendaKind.EVENT
                    val accent = if (event) p.fixedAccent else p.primary
                    val time = when {
                        draft.needsDateReview -> "时间待核对"
                        event -> draft.startsAt?.local()?.format(stamp)
                        else -> draft.deadlineAt?.local()?.format(stamp) ?: draft.deadlineDate?.toString()
                    }
                    WorkspacePorcelainCard(accent, { open(item) },
                        Modifier.fillMaxWidth().animateItem().testTag("suggestion-${item.id}")) {
                        DesktopRecordGlyph(draft.kind.glyph(), accent, modifier = Modifier.size(11.dp))
                        Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (item.watch.type.retired) Text("QQ 来源已下线 · 只读", color = p.muted, fontSize = 12.sp)
                            Text(draft.title, fontWeight = FontWeight.SemiBold, color = p.ink, fontSize = 14.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(if (event) "事件" else "任务", time, names[item.watch.workspaceId] ?: item.message.senderName)
                                .joinToString(" · "), color = p.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        WorkspaceVectorIcon(WorkspaceIconKind.ARROW_UP_RIGHT, p.subtle, Modifier.size(13.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun CandidateDetail(
    item: HomeSuggestion, workspace: String?, onBack: () -> Unit,
    confirm: suspend (AgendaDraft) -> Unit, ignore: suspend () -> Unit,
) {
    val p = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    val retired = item.watch.type.retired
    val original = item.draft
    var title by remember { mutableStateOf(original.title) }
    var description by remember { mutableStateOf(original.description) }
    var location by remember { mutableStateOf(original.location) }
    var kind by remember { mutableStateOf(original.kind) }
    var deadline by remember { mutableStateOf(original.deadlineDate?.toString()
        ?: original.deadlineAt?.local()?.toLocalDate()?.toString().orEmpty()) }
    var time by remember { mutableStateOf(original.deadlineAt?.local()?.format(clock).orEmpty()) }
    var event by remember {
        val start = original.startsAt?.local()
        val end = original.endsAt?.local()
        val days = if (start != null && end != null) ChronoUnit.DAYS.between(start.toLocalDate(), end.toLocalDate()) else 0L
        mutableStateOf(RecordTimeInput(start?.toLocalDate()?.toString().orEmpty(), start?.format(clock).orEmpty(),
            end?.format(clock).orEmpty(), days.coerceAtLeast(0)))
    }
    var checked by remember { mutableStateOf(!original.needsDateReview) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val accent = if (kind == AgendaKind.TASK) p.primary else p.fixedAccent
    fun reviewed(): AgendaDraft {
        val draft = AgendaDraft(kind, title.trim(), description)
        return if (kind == AgendaKind.EVENT) {
            val (start, end) = requireNotNull(event.parse())
            fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(shanghai).toOffsetDateTime()
            draft.copy(startsAt = at(start), endsAt = at(end), location = location.trim())
        } else {
            val date = deadline.trim().takeIf(String::isNotEmpty)?.let(LocalDate::parse)
            if (time.isBlank()) draft.copy(deadlineDate = date)
            else draft.copy(deadlineAt = requireNotNull(date).atTime(LocalTime.parse(time.trim(), clock))
                .atZone(shanghai).toOffsetDateTime())
        }
    }
    fun submit(skip: Boolean) {
        if (busy) return
        val draft = if (skip) null else try {
            require(checked)
            reviewed().also { it.fields(true) }
        } catch (_: Exception) {
            error = "请核对标题、描述与日期。事件结束时间须晚于开始时间。"
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                if (draft == null) ignore() else confirm(draft)
                onBack()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                error = "操作未完成，请检查来源授权和网络后重试。"
            } finally { busy = false }
        }
    }
    RecordThreePanelScaffold(
        entranceKey = item.id, accentAuraColor = accent, editing = !retired,
        banner = {
            RecordHeroBanner(kind.glyph(), "候选事项", accent, original.title, { if (!busy) onBack() },
                workspaceName = workspace, editingTitle = !retired, titleDraft = title,
                readOnlyNotice = if (retired) "QQ 来源已下线，历史候选仅供查看。" else null,
                onTitleDraftChange = { if (!busy) title = it }, actions = {
                    if (retired) return@RecordHeroBanner
                    DesktopPillButton("忽略", { submit(true) }, Modifier.testTag("suggestion-ignore"),
                        DesktopPillTone.GHOST, enabled = !busy)
                    DesktopPillButton(if (busy) "处理中…" else "确认加入", { submit(false) },
                        Modifier.testTag("suggestion-confirm"), DesktopPillTone.PRIMARY, enabled = checked && !busy)
                })
        },
        leftPanel = {
            RecordSectionTitle("事项类型")
            if (retired) {
                Text(if (kind == AgendaKind.EVENT) "固定事件" else "任务", color = p.ink)
                val dates = if (kind == AgendaKind.EVENT) listOfNotNull(original.startsAt, original.endsAt)
                    else listOf(deadline, time)
                RecordTextBlock("时间", dates.joinToString(" "), accent)
                RecordTextBlock("描述", description, accent)
                return@RecordThreePanelScaffold
            }
            RecordOptionChipRow(listOf(AgendaKind.TASK to "任务", AgendaKind.EVENT to "固定事件"),
                kind, { kind = it }, !busy, "suggestion-kind")
            AnimatedContent(kind, label = "suggestion-time") { selected ->
                if (selected == AgendaKind.EVENT) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RecordTimeRangeEditor(event, "suggestion-event", !busy, overnight = true) { event = it }
                    RecordCompactInput("地点", location, { location = it }, "地点或会议链接", !busy,
                        inputTag = "suggestion-location")
                } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SharedDateField(deadline, "suggestion-date", !busy, label = "截止日期（可选）",
                        optional = true) { deadline = it }
                    RecordCompactInput("截止时间（可选）", time, { time = it }, "HH:mm", !busy,
                        inputTag = "suggestion-time")
                }
            }
            if (original.needsDateReview) Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked, { checked = it }, Modifier.testTag("suggestion-verified"), enabled = !busy,
                    colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = p.primary))
                Text("原文时间不明确，我已核对日期与时间", fontSize = 13.sp, color = p.ink)
            }
            RecordFormError(error)
            RecordTextBlock("描述", description, accent, "补充事项内容", { description = it }, !busy, "suggestion-description")
        },
        rightPanel = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                RecordSectionTitle("消息来源", item.watch.type.label)
                Text("${item.message.senderName} · ${item.message.at.local().format(stamp)}", color = p.muted, fontSize = 13.sp)
                RecordTextBlock("原文", item.message.text, accent)
                if (item.message.files.isNotEmpty()) {
                    DesktopHairlineDivider()
                    RecordSectionTitle("相关文件", item.message.files.size.toString())
                    item.message.files.forEach { file ->
                        DesktopSubSurface(Modifier.fillMaxWidth()) {
                            val label = if (retired) listOfNotNull(file.name, file.contentType,
                                file.size.takeIf { it >= 0 }?.let { "$it 字节" }).joinToString(" · ") else file.name
                            Text(label, Modifier.padding(12.dp), color = p.ink, fontSize = 13.sp)
                        }
                    }
                }
                Text(if (retired) "仅保留附件信息，无法接收或下载文件。"
                    else "确认后将保存到此工作区。附件仅关联来源信息，不会自动上传文件。", color = p.muted,
                    fontSize = 12.sp, lineHeight = 19.sp)
            }
        },
    )
}
