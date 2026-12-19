package com.kaixu.desktop.presentation.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

private val calendarWidth = 272.dp
private val dateInput = Regex("[0-9]{0,4}(-[0-9]{0,2}){0,2}")

private fun String.paddedDate(): String = split('-').mapIndexed { index, part ->
    if (index > 0 && part.length == 1) "0$part" else part
}.joinToString("-")

/** 保留未填完的年月日，让表单校验看到实际输入，避免误存上一个有效日期。 */
@Composable
internal fun SharedDateField(
    value: String,
    inputTag: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    label: String? = null,
    optional: Boolean = false,
    onValueChange: (String) -> Unit,
) {
    val firstSegment = remember { FocusRequester() }
    // 输入 1 后还可以继续输入 12，同时表单始终收到两位的月份和日期。
    var typing by remember { mutableStateOf<String?>(null) }
    val parts = (typing?.takeIf { it.paddedDate() == value } ?: value).split('-')
    val year = parts[0]
    val month = parts.getOrNull(1).orEmpty()
    val day = parts.getOrNull(2).orEmpty()
    var hasFocus by remember { mutableStateOf(false) }
    var open by remember(enabled) { mutableStateOf(false) }
    val today = remember(open) { LocalDate.now(ZoneId.of("Asia/Shanghai")) }
    var page by remember { mutableStateOf(YearMonth.from(today)) }
    fun update(y: String, m: String, d: String) {
        val raw = if (y.isEmpty() && m.isEmpty() && d.isEmpty()) "" else "$y-$m-$d"
        typing = raw
        onValueChange(raw.paddedDate())
    }
    fun replace(raw: String): Boolean {
        if (!enabled || !dateInput.matches(raw)) return false
        typing = null
        onValueChange(raw.paddedDate())
        return true
    }
    fun choose(iso: String) {
        if (!enabled) return
        open = false
        typing = null
        onValueChange(iso)
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (label != null) Text(
            label, color = currentKaiXuPalette.muted,
            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
        )
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            // 整个日期对辅助输入保留 ISO 文本操作，键盘焦点仍落在实际的数字段上。
            Box(Modifier.testTag(inputTag).onFocusChanged {
                hasFocus = it.hasFocus
                if (!it.hasFocus) typing = null
            }.focusGroup().semantics {
                editableText = AnnotatedString(value)
                focused = hasFocus
                if (enabled) {
                    requestFocus { firstSegment.requestFocus() }
                    setText { replace(it.text) }
                    insertTextAtCursor { replace(it.text) }
                } else disabled()
            }) {
                DateTripletInputBar(
                    year = year, month = month, day = day, firstSegment = firstSegment, focused = hasFocus,
                    onPasteDate = { replace(it) },
                    calendarOpen = open, tagPrefix = inputTag, enabled = enabled,
                    onYearChange = { update(it, month, day) },
                    onMonthChange = { update(year, it, day) },
                    onDayChange = { update(year, month, it) },
                    onToggleCalendar = {
                        val y = year.toIntOrNull()?.takeIf { it in 1..9999 } ?: today.year
                        val m = month.toIntOrNull()?.takeIf { it in 1..12 } ?: today.monthValue
                        page = YearMonth.of(y, m)
                        open = !open
                    },
                )
            }
            DropdownMenu(
                expanded = open, onDismissRequest = { open = false },
                modifier = Modifier.width(calendarWidth),
                offset = DpOffset((maxWidth - calendarWidth).coerceAtLeast(0.dp), 3.dp),
                shape = RoundedCornerShape(16.dp), containerColor = Color.White,
                tonalElevation = 0.dp, shadowElevation = 9.dp,
            ) {
                Column(Modifier.padding(horizontal = 8.dp).animateContentSize(spring(stiffness = 480f)),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MiniMonthCalendar(
                        year = page.year, month = page.monthValue, selectedDate = value, today = today.toString(),
                        onPrevMonth = { if (page.year > 1 || page.monthValue > 1) page = page.minusMonths(1) },
                        onNextMonth = { if (page.year < 9999 || page.monthValue < 12) page = page.plusMonths(1) },
                        tagPrefix = inputTag, onSelectDate = ::choose,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        DesktopPillButton("今天", { choose(today.toString()) }, tone = DesktopPillTone.SOFT)
                        DesktopPillButton(if (optional) "清除日期" else "取消",
                            { if (optional) choose("") else open = false },
                            modifier = Modifier.testTag("$inputTag-calendar-dismiss"), tone = DesktopPillTone.GHOST)
                    }
                }
            }
        }
    }
}
