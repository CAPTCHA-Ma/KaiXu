package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kaixu.domain.usecase.scheduling.TimeWindow
import java.util.prefs.Preferences

// Device preferences only. Neither these hours nor the panel width enter the sync queue.
internal val LocalCalendarPreferences = staticCompositionLocalOf { CalendarPreferences() }

internal class CalendarPreferences(
    private val store: Preferences? = runCatching {
        Preferences.userNodeForPackage(CalendarPreferences::class.java)
    }.getOrNull(),
) {
    var drawerWidth: Dp?
        get() = runCatching { store?.getFloat("drawerWidthDp", 0f) }
            .getOrNull()?.takeIf { it.isFinite() && it >= CalendarWorkspaceStyle.MinDrawerWidth.value }?.dp
        set(value) {
            runCatching {
                if (value == null) store?.remove("drawerWidthDp") else store?.putFloat("drawerWidthDp", value.value)
            }
        }

    var exclusions: List<TimeWindow>
        get() = runCatching {
            store?.get("dailyExclusions", "").orEmpty().split(',').filter(String::isNotBlank).map {
                TimeWindow(it.substringBefore('-').toInt(), it.substringAfter('-').toInt())
            }.also { ranges -> require(ranges.zipWithNext().all { (a, b) -> a.until <= b.from }) }
        }.getOrDefault(emptyList())
        set(value) {
            runCatching { store?.put("dailyExclusions", value.joinToString(",") { "${it.from}-${it.until}" }) }
        }
}
