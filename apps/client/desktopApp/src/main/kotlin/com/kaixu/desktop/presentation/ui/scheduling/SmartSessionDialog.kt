package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.*
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.usecase.scheduling.*

internal data class AllocationRequest(val minutes: Int, val append: Boolean)

@Composable
internal fun SmartSessionStudioView(
    planner: SessionPlanner,
    data: WorkSessionSuggestions,
    request: AllocationRequest,
    fullScreen: Boolean = false,
    embedInDrawer: Boolean = false,
    onClose: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val active = planner.active
    val minutes = request.minutes
    val maximum = if (request.append) minutes else minutes - 1
    val reserved = if (request.append) planner.parts.mapNotNull { it.slot } else planner.remainingDrafts
    val anchor = (if (request.append) active.slot?.endsAt else active.slot?.startsAt) ?: active.date.atMinute(0)
    var limit by remember { mutableStateOf(minOf(45, if (request.append) minutes else minutes / 2 + minutes % 2).toString()) }
    var rest by remember { mutableStateOf("10") }
    var pace by remember { mutableStateOf(SessionPace.COMPACT) }
    var start by remember { mutableStateOf(anchor) }
    var from by remember { mutableStateOf(minuteToClock(planner.window.startMinute)) }
    var until by remember { mutableStateOf(endClock(planner.window.endMinute)) }
    var comparison by remember { mutableStateOf<AllocationAlternative?>(null) }
    val cap = limit.toIntOrNull()?.takeIf { it in 1..maximum }
    val pause = rest.toIntOrNull()?.takeIf { it >= 0 }
    val open = clockMillis(from)?.let { (it / MINUTE_MS).toInt() }
    val close = if (until == "24:00" || until == "2400") 1440 else clockMillis(until)?.let { (it / MINUTE_MS).toInt() }
    val error = when {
        cap == null -> "每段上限需为 1 到 $maximum 分钟"
        pause == null -> "请填写休息分钟数，可填 0"
        open == null || close == null || open >= close -> "每天的结束时间应晚于开始时间，最晚为 24:00"
        else -> null
    }
    val settings = if (cap != null && pause != null && open != null && close != null && open < close)
        AllocationSettings(minutes, cap, pause, pace, DailyWorkWindow(open, close), start) else null
    val preview = remember(data, reserved, settings) { settings?.let { data.preview(it, reserved) } }
    val proposal = preview?.plan
    fun use(settings: AllocationSettings) {
        start = settings.start
        from = minuteToClock(settings.window.startMinute)
        until = endClock(settings.window.endMinute)
        rest = settings.breakMinutes.toString()
    }
    val deadline = RecordTimeFormatter.formatDeadline(data.task.deadline, false, data.nowMillis)
    val title = if (request.append) "补齐剩余工时" else "智能拆分 · 第 ${planner.index + 1} 段"
    @Composable
    fun studioBody() {
        Column(if (fullScreen) Modifier.fillMaxSize() else Modifier) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.ink)
                    Text(data.task.title, color = palette.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(deadline?.label ?: "无截止时间", fontSize = 13.sp,
                    color = if (deadline?.isOverdue == true) palette.liveAccent else palette.muted)
            }
            DesktopHairlineDivider()
            @Composable fun filters(modifier: Modifier) {
                Column(modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SettingGroup("安排节奏") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (option in SessionPace.entries) {
                                val compact = option == SessionPace.COMPACT
                                Choice(if (compact) "集中安排" else "分天均衡", pace == option,
                                    "plan-pace-$option", if (compact) "优先尽早排完" else "平摊到可用日期") {
                                    comparison = null
                                    pace = option
                                }
                            }
                        }
                    }
                    SettingGroup("专注与休息  ·  分钟") {
                        ControlPair {
                            NumberControl("每段最长", limit, "plan-split-limit", true, Modifier.weight(1f),
                                onInput = { comparison = null; limit = it }, duration = true,
                                onStep = { comparison = null; limit = ((limit.toIntOrNull() ?: 0) + it).coerceIn(1, maximum).toString() })
                            NumberControl("至少休息", rest, "plan-split-break", true, Modifier.weight(1f),
                                onInput = { comparison = null; rest = it }, duration = true,
                                onStep = { comparison = null; rest = ((rest.toIntOrNull() ?: 0) + it).coerceIn(0, 999999).toString() })
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((length, gap) in listOf(25 to 5, 45 to 10, 60 to 15)) {
                                DesktopPillButton("$length + $gap", {
                                    comparison = null
                                    limit = length.toString()
                                    rest = gap.toString()
                                }, Modifier.weight(1f).testTag("plan-preset-$length"),
                                    if (cap == length && pause == gap) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY,
                                    enabled = length <= maximum, padding = PaddingValues(vertical = 5.dp))
                            }
                        }
                    }
                    SettingGroup("从何时开始") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val earliest = start == data.nowMillis
                            val fixed = if (earliest) anchor else start
                            Choice(RecordTimeFormatter.formatDateTimeCompact(fixed), !earliest,
                                "plan-split-from-false") { comparison = null; start = fixed }
                            Choice("最早可用空档", earliest,
                                "plan-split-from-true") { comparison = null; start = data.nowMillis }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("每天可用时间", Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                color = palette.ink)
                            val all = open == 0 && close == 1440
                            DesktopPillButton(if (all) "恢复常用" else "全天", {
                                comparison = null
                                from = if (all) "08:00" else "00:00"
                                until = if (all) "22:00" else "24:00"
                            }, Modifier.testTag("plan-split-all-${!all}"), DesktopPillTone.GHOST,
                                padding = PaddingValues(horizontal = 8.dp, vertical = 2.dp))
                        }
                        ControlPair {
                            NumberControl("最早开始", from, "plan-hours-start", true, Modifier.weight(1f),
                                onInput = { comparison = null; from = it },
                                onStep = { comparison = null; from = minuteToClock(((open ?: 480) + it).coerceIn(0, 1439)) })
                            NumberControl("最晚结束", until, "plan-hours-end", true, Modifier.weight(1f),
                                onInput = { comparison = null; until = it },
                                onStep = { comparison = null; until = endClock(((close ?: 1320) + it).coerceIn(1, 1440)) })
                        }
                    }
                }
            }
            @Composable fun agenda(modifier: Modifier) {
                AllocationAgenda(data, request, reserved, settings, preview, error, comparison,
                    onTry = { option ->
                        if (settings != null && proposal != null) {
                            comparison = comparison ?: AllocationAlternative(settings, proposal)
                            use(option.settings)
                        }
                    }, onRestore = { comparison?.let { use(it.settings) }; comparison = null }, modifier = modifier)
            }
            val bodyMod = if (fullScreen) {
                Modifier.fillMaxWidth().weight(1f)
            } else {
                Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 496.dp)
            }
            BoxWithConstraints(bodyMod) {
                if (maxWidth >= 776.dp) {
                    Row(Modifier.fillMaxSize()) {
                        filters(Modifier.width(326.dp).fillMaxHeight().verticalScroll(rememberScrollState()))
                        agenda(Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        filters(Modifier.fillMaxWidth())
                        agenda(Modifier.fillMaxWidth().height(496.dp))
                    }
                }
            }
            DesktopHairlineDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (request.append) "只追加到草稿，保留已有时段" else "只替换当前草稿，首段保留备注",
                    Modifier.weight(1f), color = palette.muted, fontSize = 12.sp)
                DesktopPillButton("返回", onClose, Modifier.testTag("plan-split-back"), DesktopPillTone.GHOST)
                val label = when {
                    proposal == null || proposal.slots.isEmpty() -> "加入草稿"
                    proposal.missingMinutes > 0 -> "先安排 ${proposal.allocatedMinutes} 分钟"
                    request.append -> "追加 ${proposal.slots.size} 段"
                    else -> "应用 ${proposal.slots.size} 段"
                }
                DesktopPillButton(label, {
                    if (proposal != null && proposal.slots.isNotEmpty()) {
                        planner.applyAllocation(proposal, request.append)
                        onClose()
                    }
                }, Modifier.testTag("plan-split-apply"), DesktopPillTone.PRIMARY,
                    enabled = !proposal?.slots.isNullOrEmpty(),
                    padding = PaddingValues(horizontal = 19.dp, vertical = 10.dp))
            }
        }
    }

    if (embedInDrawer) {
        Box(Modifier.fillMaxSize().testTag("plan-studio")) {
            studioBody()
        }
    } else if (fullScreen) {
        DesktopPanelSurface(Modifier.fillMaxSize().testTag("plan-studio")) {
            studioBody()
        }
    } else {
        Surface(
            Modifier.widthIn(max = 912.dp).fillMaxWidth().testTag("plan-studio"),
            shape = RoundedCornerShape(20.dp),
            color = Color.White,
            shadowElevation = 18.dp,
        ) {
            studioBody()
        }
    }
}

@Composable
private fun SettingGroup(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = currentKaiXuPalette.ink)
        content()
    }
}

@Composable
private fun ControlPair(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().background(DesktopSurfaceTokens.SubCardBg, RoundedCornerShape(12.dp))
        .padding(horizontal = 4.dp, vertical = 7.dp), content = content)
}

@Composable
private fun RowScope.Choice(label: String, active: Boolean, tag: String, hint: String? = null, onChoose: () -> Unit) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val color = if (active) palette.primary else palette.ink
    Column(Modifier.weight(1f).testTag(tag).semantics { selected = active }
        .desktopInteractive(interaction, role = Role.RadioButton, onClick = onChoose)
        .background(when {
            active -> palette.primarySoft
            hovered -> DesktopSurfaceTokens.SubCardHoverBg
            else -> DesktopSurfaceTokens.SubCardBg
        }, RoundedCornerShape(10.dp)).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        if (hint != null) Text(hint, fontSize = 12.sp, color = if (active) palette.primary else palette.muted)
    }
}
