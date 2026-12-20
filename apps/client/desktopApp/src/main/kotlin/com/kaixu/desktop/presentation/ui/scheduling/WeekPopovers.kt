package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.home.MiniMonthCalendar
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.usecase.scheduling.TimeWindow
import java.time.LocalDate
import java.time.YearMonth

private object WeekAnchor : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val xMax = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val yMax = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
        val x = if (anchorBounds.right <= xMax) anchorBounds.right else anchorBounds.left - popupContentSize.width
        val y = anchorBounds.top - 8
        return IntOffset(x.coerceIn(0, xMax), y.coerceIn(0, yMax))
    }
}

@Composable
private fun WeekPopover(dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(13.dp)
    Popup(popupPositionProvider = WeekAnchor,
        onDismissRequest = dismiss, properties = PopupProperties(focusable = true)) {
        Column(Modifier.width(280.dp).padding(7.dp).shadow(5.dp, shape)
            .background(Color.White, shape).border(1.dp, DesktopSurfaceTokens.SubCardBorder, shape)
            .verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun WeekPeriodFields(form: WeekForm, today: LocalDate, enabled: Boolean, navigate: (LocalDate, Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PeriodField("开始日期", form.day.toString(), "week-period", enabled, 272.dp) { dismiss ->
            var page by remember(form.day) { mutableStateOf(YearMonth.from(form.day)) }
            Column(Modifier.padding(horizontal = 8.dp).animateContentSize(spring(stiffness = 480f)),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MiniMonthCalendar(
                    year = page.year, month = page.monthValue, selectedDate = form.day.toString(),
                    today = today.toString(), minDate = today.toString(), tagPrefix = "week",
                    onPrevMonth = { if (page > YearMonth.from(today)) page = page.minusMonths(1) },
                    onNextMonth = { if (page < YearMonth.of(9999, 12)) page = page.plusMonths(1) },
                    onSelectDate = { dismiss(); navigate(LocalDate.parse(it), form.days) },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    DesktopPillButton("今天", { dismiss(); navigate(today, form.days) }, tone = DesktopPillTone.SOFT)
                    DesktopPillButton("取消", dismiss, tone = DesktopPillTone.GHOST)
                }
            }
        }
        PeriodField("安排天数", "${form.days} 天", "week-days", enabled, 132.dp) { dismiss ->
            Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (count in listOf(1, 3, 7, 14)) {
                    DesktopChoicePill("$count 天", selected = form.days == count,
                        onClick = { dismiss(); navigate(form.day, count) },
                        modifier = Modifier.fillMaxWidth().testTag("week-days-$count"))
                }
            }
        }
    }
}

@Composable
private fun RowScope.PeriodField(
    label: String, value: String, tag: String, enabled: Boolean, menuWidth: Dp,
    menu: @Composable (() -> Unit) -> Unit,
) {
    val palette = currentKaiXuPalette
    var open by remember { mutableStateOf(false) }
    val angle by animateFloatAsState(if (open) 180f else 0f, spring(stiffness = 460f), label = "week-chevron")
    val shape = RoundedCornerShape(10.dp)
    val fx = rememberCalendarPointerFx()
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, color = palette.muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        Box {
            Row(Modifier.fillMaxWidth().height(36.dp).testTag(tag).calendarPressBounce(fx)
                .clip(shape).background(if (open) Color.White else DesktopSurfaceTokens.SubCardBg)
                .border(1.dp, if (open || fx.isHovered) palette.primaryBorder else DesktopSurfaceTokens.SubCardBorder, shape)
                .hoverable(fx.interaction).clickable(enabled = enabled, interactionSource = fx.interaction,
                    indication = null) { open = true }.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(value, Modifier.weight(1f), color = palette.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1)
                CalendarDownChevronGlyph(palette.muted, Modifier.size(11.dp).rotate(angle))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.width(menuWidth),
                offset = DpOffset(0.dp, 3.dp), shape = RoundedCornerShape(16.dp), containerColor = Color.White,
                tonalElevation = 0.dp, shadowElevation = 9.dp) {
                menu { open = false }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DailyExclusions(ranges: List<TimeWindow>, onChange: (List<TimeWindow>) -> Unit) {
    val palette = currentKaiXuPalette
    var editing by remember { mutableStateOf<TimeWindow?>(null) }
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize(spring(stiffness = 480f)),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("每日不安排时段", Modifier.weight(1f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                color = palette.muted)
            Box {
                DrawerAddButton("week-exclusion-add", "添加不安排时段") { editing = null; open = true }
                DropdownMenu(
                    expanded = open, onDismissRequest = { open = false },
                    modifier = Modifier.width(284.dp), offset = DpOffset(0.dp, 4.dp),
                    shape = RoundedCornerShape(16.dp), containerColor = Color.White,
                    tonalElevation = 0.dp, shadowElevation = 9.dp,
                ) {
                    ExclusionEditor(editing, ranges.filterNot { it == editing }, dismiss = { open = false }) {
                        open = false
                        onChange(it)
                    }
                }
            }
        }
        if (ranges.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            ranges.forEachIndexed { index, window ->
                DesktopPillButton("${minuteToClock(window.from)} – ${endClock(window.until)}", { editing = window; open = true },
                    Modifier.testTag("week-exclusion-$index"), DesktopPillTone.SOFT,
                    padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun ExclusionEditor(
    existing: TimeWindow?, others: List<TimeWindow>, dismiss: () -> Unit, onChange: (List<TimeWindow>) -> Unit,
) {
    val palette = currentKaiXuPalette
    Column(Modifier.padding(horizontal = 14.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        var input by remember(existing) {
            mutableStateOf(existing?.let(::WindowInput) ?: if (others.any { it.from < 780 && it.until > 720 }) {
                others.nextWindow() ?: WindowInput("12:00", "13:00")
            } else WindowInput("12:00", "13:00"))
        }
        val result = runCatching { (others.map(::WindowInput) + input).ordered() }
        Text("每日不安排时段", color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopSoftInput("开始", input.start, { input = input.copy(start = it) },
                Modifier.weight(1f), inputTag = "week-exclusion-start")
            DesktopSoftInput("结束", input.end, { input = input.copy(end = it) },
                Modifier.weight(1f), inputTag = "week-exclusion-end")
        }
        Text(result.exceptionOrNull()?.message ?: "自动安排时每天跳过此时段",
            color = if (result.isFailure) palette.liveAccent else palette.muted, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (existing != null) DesktopPillButton("删除", { onChange(others) },
                Modifier.testTag("week-exclusion-delete"), DesktopPillTone.DANGER)
            Spacer(Modifier.weight(1f))
            DesktopPillButton("取消", dismiss, tone = DesktopPillTone.GHOST)
            DesktopPillButton(if (existing == null) "添加" else "保存",
                { onChange(result.getOrThrow()) },
                Modifier.testTag("week-exclusion-save"), DesktopPillTone.PRIMARY, enabled = result.isSuccess)
        }
    }
}

@Composable
internal fun DraftTimePopover(controller: CalendarWeeklyPlannerController, slot: WorkSession) {
    val plan = controller.plan ?: return
    val p = currentKaiXuPalette
    val task = plan.input.tasks.find { it.id == slot.taskId }
    val editable = task != null && slot.startsAt >= plan.input.now &&
        slot.status == WorkSessionStatus.PLANNED && slot.detachedAt == null
    val day = dayOf(slot.startsAt)
    var date by remember(slot) { mutableStateOf(day) }
    val times = remember(slot) { WeekSlotTimes(slot) }
    val next = times.adjusted(slot, date)
    val issue = times.error ?: next?.let { plan.problem(it) }
    val feedback = issue ?: next?.let { plan.warning(it) }
    val close = { controller.active = null }
    WeekPopover(close) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(task?.title ?: controller.tasks?.find { it.id == slot.taskId }?.title ?: "已有安排",
                Modifier.weight(1f), color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            DesktopPillButton("关闭", close, tone = DesktopPillTone.GHOST)
        }
        if (!editable || slot.isLocked) {
            Text(period(slot), fontSize = 13.sp, color = p.ink)
            controller.warnings[slot.id]?.let { Text(it, color = p.liveAccent, fontSize = 12.sp) }
            if (editable) DesktopPillButton("解锁", { controller.edit(slot, slot.copy(isLocked = false)) },
                Modifier.testTag("week-lock"), DesktopPillTone.SOFT)
            return@WeekPopover
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            DesktopPillButton("‹", { date = date.minusDays(1) }, enabled = date > controller.form.day)
            Text("${date.monthValue} 月 ${date.dayOfMonth} 日   ${date.weekday()}", fontSize = 13.sp, color = p.ink)
            DesktopPillButton("›", { date = date.plusDays(1) }, enabled = date < controller.form.dates.last())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopSoftInput("开始", times.start, times::updateStart, Modifier.weight(1f), inputTag = "slot-start")
            DesktopSoftInput("结束", times.end, times::updateEnd, Modifier.weight(1f), inputTag = "slot-end")
            DesktopSoftInput("分钟", times.minutes, times::updateMinutes, Modifier.weight(.86f), inputTag = "slot-minutes")
        }
        if (feedback != null) Text(feedback, color = p.liveAccent, fontSize = 12.sp, modifier = Modifier.testTag("slot-feedback"))
        val isDraft = slot in plan.proposed
        if (isDraft) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopPillButton("删除时段", { controller.edit(slot, null) },
                    Modifier.testTag("slot-delete"), DesktopPillTone.DANGER)
                DesktopPillButton("应用到草案", { controller.edit(slot, requireNotNull(next)) },
                    Modifier.weight(1f).testTag("slot-apply"), DesktopPillTone.PRIMARY,
                    enabled = issue == null && next != null && next != slot)
            }
        } else {
            DesktopPillButton("应用到草案", { controller.edit(slot, requireNotNull(next)) },
                Modifier.fillMaxWidth().testTag("slot-apply"), DesktopPillTone.PRIMARY,
                enabled = issue == null && next != null && next != slot)
        }
    }
}
