package com.kaixu.desktop

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import com.kaixu.desktop.presentation.theme.KaiXuTheme
import com.kaixu.desktop.presentation.ui.home.SharedDateTripletPicker
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

internal fun SemanticsNodeInteractionsProvider.enterPlanDate(date: LocalDate) {
    // 日期字段会逐段提交。先清空日，避免跨月、跨年时触发中间日期的排期刷新。
    onNodeWithTag("plan-date-date-day").performTextClearance()
    onNodeWithTag("plan-date-date-year").performTextReplacement(date.year.toString().padStart(4, '0'))
    onNodeWithTag("plan-date-date-month").performTextReplacement(date.monthValue.toString().padStart(2, '0'))
    onNodeWithTag("plan-date-date-day").performTextReplacement(date.dayOfMonth.toString().padStart(2, '0'))
}

class PlanDateInputTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun monthNavigationAndManualInputCrossYearBoundary() {
        val today = LocalDate.of(2026, 12, 31)
        val selected = mutableStateOf(today)
        compose.setContent {
            KaiXuTheme {
                SharedDateTripletPicker(
                    selectedDate = selected.value,
                    today = today,
                    onDateChange = { selected.value = it },
                    tagPrefix = "plan-date",
                )
            }
        }

        compose.onNodeWithTag("plan-date-calendar-toggle").performClick()
        compose.onNodeWithTag("plan-date-cal-next-month").performClick()
        compose.onNodeWithTag("plan-date-cal-day-2027-01-01").performClick()
        compose.runOnIdle { assertEquals(today.plusDays(1), selected.value) }

        compose.enterPlanDate(today)
        compose.runOnIdle { assertEquals(today, selected.value) }
    }
}
