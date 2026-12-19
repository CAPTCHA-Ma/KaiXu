package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.roundToInt
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.usecase.scheduling.*
import java.time.LocalDate

private enum class WeekTools { COMMON, RULES }

@Composable
internal fun WeekPreferences(
    form: WeekForm, routine: WeeklyRoutine?, enabled: Boolean, modifier: Modifier,
    save: (WeeklyRoutine?) -> Unit, update: (WeekForm) -> Unit,
) {
    val p = currentKaiXuPalette
    var selected by remember(form.day, form.days) {
        mutableStateOf<LocalDate?>(form.day.takeIf { form.custom.isNotEmpty() })
    }
    var tools by remember { mutableStateOf<WeekTools?>(null) }
    val previous = remember(form.day, form.days, routine) { mutableMapOf<LocalDate, List<WindowInput>>() }
    val total = runCatching { form.dates.sumOf { date ->
        form.hours(date).ordered().sumOf { it.until - it.from }
    } }.getOrNull()
    val scroll = rememberScrollState()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(total?.let { durationLabel(it.toLong()) } ?: "检查时段", color = p.ink, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            if (total != null) Text(" 可用", fontSize = 13.sp, color = p.muted)
            Spacer(Modifier.weight(1f))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DesktopPillButton("周末休息", {
                    form.dates.filter { it.dayOfWeek.value > 5 && form.hours(it).isNotEmpty() }
                        .forEach { previous[it] = form.hours(it) }
                    update(form.weekendOff())
                }, Modifier.testTag("week-weekend"),
                    enabled = enabled && form.dates.any { it.dayOfWeek.value > 5 && form.hours(it).isNotEmpty() })
                @Composable fun tool(label: String, key: WeekTools, tag: String) {
                    val active = tools == key
                    DesktopPillButton(label, { tools = if (active) null else key }, Modifier.testTag(tag),
                        tone = if (active) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY, enabled = enabled)
                }
                tool("统一设置", WeekTools.COMMON, "week-common")
                tool("排期规则", WeekTools.RULES, "week-options")
            }
        }
        when (tools) {
            WeekTools.RULES -> RuleEditor(form, routine, enabled, update)
            WeekTools.COMMON -> CommonEditor(form, enabled, update)
            null -> Unit
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val track = (maxWidth * .275f).coerceIn(200.dp, 460.dp)
            val gap = 14.dp
            val dateWidth = 92.dp
            val totalWidth = 86.dp
            val reserve = when {
                selected == null || tools != null -> 0.dp
                maxWidth < 880.dp -> 98.dp
                else -> 60.dp
            }
            val tall = (maxHeight - 50.dp - reserve) / form.days
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = gap).height(36.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("日期", Modifier.width(dateWidth), fontSize = 12.sp, color = p.muted)
                    Text("可用时段  ·  点选编辑", Modifier.weight(1f), fontSize = 12.sp, color = p.muted)
                    Row(Modifier.width(track), horizontalArrangement = Arrangement.SpaceBetween) {
                        listOf("0", "6", "12", "18", "24").forEach { Text(it, color = p.muted, fontSize = 11.sp) }
                    }
                    Text("合计", Modifier.width(totalWidth), fontSize = 12.sp, color = p.muted,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
                Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
                    form.dates.forEach { date ->
                        key(date) {
                            val inputs = form.hours(date)
                            val editing = date == selected && tools == null
                            val ink = if (editing) p.primary else if (inputs.isEmpty()) p.muted else p.ink
                            val choose = { selected = date; tools = null }
                            HorizontalDivider(color = p.muted.copy(alpha = .105f))
                            Column(Modifier.fillMaxWidth().background(if (editing) p.primary.copy(alpha = .052f)
                                else Color.Transparent, RoundedCornerShape(12.dp)).padding(horizontal = gap)) {
                                Row(Modifier.fillMaxWidth().heightIn(min = tall.coerceIn(52.dp, 74.dp))
                                    .testTag("hours-$date").pointerHoverIcon(PointerIcon.Hand).clickable(enabled = enabled, onClick = choose),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Row(Modifier.width(dateWidth), verticalAlignment = Alignment.CenterVertically) {
                                        Text(date.weekday(), fontWeight = FontWeight.SemiBold, color = ink, fontSize = 15.sp)
                                        Text("${date.monthValue}/${date.dayOfMonth}", Modifier.padding(start = 7.dp), color = p.muted, fontSize = 12.sp)
                                    }
                                    FlowRow(Modifier.weight(1f).padding(end = 6.dp, top = 6.dp, bottom = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        if (inputs.isEmpty()) Text("休息", fontSize = 14.sp, color = p.muted)
                                        inputs.forEachIndexed { index, range ->
                                            if (editing) TimePair(range, "day-$index", enabled, { value ->
                                                update(form.edit(date, inputs.toMutableList().also { it[index] = value }))
                                            }, if (inputs.size == 1) null else {
                                                { update(form.edit(date, inputs.filterIndexed { i, _ -> i != index })) }
                                            })
                                            else Text(range.label(), color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                    AvailabilityTrack(date, inputs, editing, enabled, Modifier.width(track), Modifier.width(totalWidth),
                                        choose, { update(form.edit(date, it.map(::WindowInput))) })
                                }
                                if (editing) DayActions(form, date, enabled, previous, update)
                            }
                        }
                    }
                }
            }
            if (scroll.maxValue > 0) VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd))
        }
        RoutineActions(form, routine, enabled, save, update)
    }
}

private fun WindowInput.label() = runCatching { WindowInput(value()) }.getOrDefault(this).let { "${it.start} – ${it.end}" }

@Composable
private fun RuleEditor(form: WeekForm, routine: WeeklyRoutine?, enabled: Boolean, update: (WeekForm) -> Unit) {
    val p = currentKaiXuPalette
    Column(Modifier.fillMaxWidth().background(p.muted.copy(alpha = .045f), RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val inset = PaddingValues(horizontal = 10.dp, vertical = 7.dp)
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("排期范围", color = p.muted, fontSize = 13.sp)
            fun shift(by: Long) = update(form.period(form.day.plusDays(by), form.days, routine))
            listOf(1, 3, 7, 14).forEach { n ->
                DesktopPillButton("$n 天", { update(form.period(form.day, n, routine)) }, enabled = enabled,
                    padding = inset, tone = if (n == form.days) DesktopPillTone.SOFT else DesktopPillTone.GHOST)
            }
            DesktopPillButton("前移一天", { shift(-1) }, enabled = enabled)
            DesktopPillButton("后移一天", { shift(1) }, enabled = enabled)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("安排节奏", color = p.muted, fontSize = 13.sp)
            WeekPace.entries.forEach { mode ->
                val label = when (mode) {
                    WeekPace.EARLY -> "尽早完成"
                    WeekPace.EVEN -> "分天均衡"
                    WeekPace.FOCUS -> "整段专注"
                }
                DesktopPillButton(label, { update(form.copy(pace = mode)) }, Modifier.testTag("pace-$mode"), enabled = enabled,
                    padding = inset, tone = if (mode == form.pace) DesktopPillTone.SOFT else DesktopPillTone.GHOST)
            }
            Spacer(Modifier.width(8.dp))
            Text("每段上限", color = p.muted, fontSize = 13.sp)
            NumberControl("每段上限", form.length, "week-length", enabled, Modifier.width(54.dp),
                { update(form.copy(length = it)) },
                { update(form.copy(length = ((form.length.toIntOrNull() ?: 45) + it).coerceIn(5, 240).toString())) },
                duration = true, compact = true)
            Text("分    休息", color = p.muted, fontSize = 13.sp)
            NumberControl("休息", form.rest, "week-rest", enabled, Modifier.width(48.dp),
                { update(form.copy(rest = it)) },
                { update(form.copy(rest = ((form.rest.toIntOrNull() ?: 10) + it).coerceIn(0, 90).toString())) },
                duration = true, compact = true)
            Text("分", color = p.muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun TimePair(
    range: WindowInput, prefix: String, enabled: Boolean, change: (WindowInput) -> Unit, remove: (() -> Unit)? = null,
) {
    val p = currentKaiXuPalette
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        @Composable fun field(label: String, text: String, tag: String, set: (String) -> Unit) {
            NumberControl(label, text, "$prefix-$tag", enabled, Modifier.width(56.dp), set, { step ->
                val minute = if (text == "24:00") 1440 else clockMillis(text)?.div(MINUTE_MS)?.toInt() ?: 0
                set(endClock((minute + step).coerceIn(0, if (tag == "end") 1440 else 1439)))
            }, compact = true)
        }
        field("开始", range.start, "start") { change(range.copy(start = it)) }
        Text("–", fontSize = 13.sp, color = p.muted)
        field("结束", range.end, "end") { change(range.copy(end = it)) }
        if (remove != null) DesktopPillButton("×", remove,
            Modifier.size(24.dp).testTag("remove-${prefix.removePrefix("day-")}").semantics { contentDescription = "移除 ${range.label()}" },
            DesktopPillTone.GHOST, enabled = enabled, padding = PaddingValues(0.dp))
    }
}

@Composable
private fun CommonEditor(form: WeekForm, enabled: Boolean, update: (WeekForm) -> Unit) {
    val p = currentKaiXuPalette
    Row(Modifier.fillMaxWidth().background(p.muted.copy(alpha = .045f), RoundedCornerShape(12.dp))
        .padding(12.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("默认时段", fontSize = 13.sp, color = p.muted)
        TimePair(form.common, "week", enabled, { update(form.copy(common = it)) })
        for ((label, range) in listOf(
            "上午" to WindowInput("09:00", "12:00"),
            "下午" to WindowInput("14:00", "18:00"),
            "晚上" to WindowInput("19:00", "22:00"),
        )) {
            DesktopPillButton(label, { update(form.copy(common = range)) }, enabled = enabled,
                tone = if (form.common == range) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY)
        }
        if (form.dates.any { it in form.custom }) DesktopPillButton("应用到全部 ${form.days} 天", {
            update(form.copy(custom = form.custom - form.dates.toSet()))
        }, enabled = enabled && runCatching { form.common.value() }.isSuccess)
    }
}

@Composable
private fun DayActions(
    form: WeekForm, day: LocalDate, enabled: Boolean, previous: MutableMap<LocalDate, List<WindowInput>>,
    update: (WeekForm) -> Unit,
) {
    val hours = form.hours(day)
    val valid = runCatching { hours.ordered() }.getOrNull()
    Row(Modifier.fillMaxWidth().padding(start = 92.dp, bottom = 12.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (hours.isNotEmpty()) {
            val next = valid?.nextWindow()
            DesktopPillButton("＋ 添加时段", { update(form.edit(day, hours + requireNotNull(next))) },
                Modifier.testTag("day-add"), DesktopPillTone.SOFT, enabled = enabled && next != null)
            if (hours.size == 1) DesktopPillButton("分成上午和下午", {
                update(form.edit(day, listOf(WindowInput("09:00", "12:00"), WindowInput("14:00", "18:00"))))
            }, Modifier.testTag("day-split"), enabled = enabled)
            DesktopPillButton("复制给工作日", {
                update(form.copy(custom = form.custom + form.dates.filter { it.dayOfWeek.value <= 5 && form.hours(it).isNotEmpty() }
                    .associateWith { hours }))
            }, Modifier.testTag("day-copy"), enabled = enabled && valid != null)
        }
        DesktopPillButton(if (hours.isEmpty()) "恢复安排" else "设为休息", {
            if (hours.isNotEmpty()) previous[day] = hours
            update(form.edit(day, if (hours.isEmpty()) previous[day] ?: listOf(form.common) else emptyList()))
        }, Modifier.testTag("day-rest"), enabled = enabled)
        if (day in form.custom) DesktopPillButton("重置", { update(form.copy(custom = form.custom - day)) },
            tone = DesktopPillTone.GHOST, enabled = enabled)
    }
}

@Composable
private fun RoutineActions(
    form: WeekForm, routine: WeeklyRoutine?, enabled: Boolean, save: (WeeklyRoutine?) -> Unit, update: (WeekForm) -> Unit,
) {
    val p = currentKaiXuPalette
    var confirming by remember(form, routine) { mutableStateOf(false) }
    val possible = if (form.days == 7) runCatching { form.asRoutine() }.getOrNull() else null
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (confirming) {
            Text("删除本机的每周作息？", color = p.ink, fontSize = 13.sp)
            DesktopPillButton("取消", { confirming = false }, enabled = enabled)
            DesktopPillButton("删除", { save(null) }, Modifier.testTag("routine-delete"),
                DesktopPillTone.DANGER, enabled = enabled)
        } else {
            val same = possible != null && possible == routine
            val label = if (routine != null) "更新每周作息" else "设为每周作息"
            if (same) Text("✓  已保存为每周作息", color = p.primary, fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("routine-saved"))
            else if (form.days == 7) DesktopPillButton(label, { save(possible) }, Modifier.testTag("routine-save"),
                DesktopPillTone.SOFT, enabled = enabled && possible != null)
            if (routine != null) {
                if (!same) DesktopPillButton("套用", {
                    update(form.copy(custom = form.custom - form.dates.toSet()).period(form.day, form.days, routine))
                }, Modifier.testTag("routine-load"), enabled = enabled)
                DesktopPillButton("删除模板", { confirming = true }, Modifier.testTag("routine-forget"),
                    DesktopPillTone.GHOST, enabled = enabled)
            }
            Text(when {
                form.days != 7 -> "选满 7 天可保存作息"
                form.dates.all { form.hours(it).isEmpty() } -> "至少选择一个可用时段"
                same -> "本机每周自动套用"
                else -> "只保存在本机"
            }, color = p.muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun AvailabilityTrack(
    date: LocalDate, inputs: List<WindowInput>, selected: Boolean, enabled: Boolean,
    modifier: Modifier, totalWidth: Modifier, choose: () -> Unit, change: (List<TimeWindow>) -> Unit,
) {
    val p = currentKaiXuPalette
    val original = runCatching { inputs.ordered() }.getOrNull()
    var preview by remember(inputs, enabled) { mutableStateOf<List<TimeWindow>?>(null) }
    val apply by rememberUpdatedState(change)
    val windows = preview ?: original
    val total = windows?.sumOf { it.until - it.from }
    val label = when (total) {
        null -> "待修正"
        0 -> "—"
        else -> durationLabel(total.toLong())
    }
    val color = if (selected) p.primary else p.ink
    val fill = if (selected) p.primary else Color(0xFF11866E)
    // Keep the actual press position. The drag detector starts only after crossing touch slop.
    var pressX by remember { mutableFloatStateOf(0f) }
    val drag = if (!enabled || original == null) Modifier else Modifier.pointerHoverIcon(PointerIcon.Crosshair).pointerInput(Unit) {
        awaitEachGesture {
            pressX = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position.x
        }
    }.pointerInput(original) {
        fun minute(x: Float) = (x / size.width * 96).roundToInt().coerceIn(0, 96) * 15
        var anchor = 0
        detectHorizontalDragGestures(
            onDragStart = {
                choose()
                anchor = minute(pressX)
            },
            onHorizontalDrag = { pointer, _ ->
                pointer.consume()
                preview = dragWindows(original, anchor, minute(pointer.position.x))
            },
            onDragCancel = { preview = null },
            onDragEnd = {
                preview?.takeIf { it != original }?.let(apply)
                preview = null
            },
        )
    }
    Box(modifier.height(44.dp).then(drag).testTag("track-$date").semantics {
        contentDescription = inputs.joinToString("，") { "${it.start} 至 ${it.end}" }
    }, contentAlignment = Alignment.Center) {
        val adjusted = preview?.firstOrNull { it !in original.orEmpty() }
        if (adjusted != null) {
            Text("${minuteToClock(adjusted.from)} – ${endClock(adjusted.until)}",
                Modifier.align(Alignment.TopCenter), fontSize = 11.sp, color = p.primary)
        }
        Canvas(Modifier.fillMaxWidth().height(12.dp).offset(y = if (adjusted == null) 0.dp else 6.dp)) {
            val radius = CornerRadius(3.dp.toPx())
            drawRoundRect(p.muted.copy(alpha = .08f), cornerRadius = radius)
            for (i in 1..3) {
                val x = size.width * i / 4
                drawLine(p.muted.copy(alpha = .18f), Offset(x, 0f), Offset(x, size.height))
            }
            windows?.forEach {
                drawRoundRect(fill, Offset(size.width * it.from / 1440, 0f),
                    Size((size.width * (it.until - it.from) / 1440).coerceAtLeast(1f), size.height), radius)
            }
        }
    }
    Box(totalWidth, contentAlignment = Alignment.CenterEnd) {
        Text(label, color = if (total == null) p.liveAccent else if (total == 0) p.muted else color,
            fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
