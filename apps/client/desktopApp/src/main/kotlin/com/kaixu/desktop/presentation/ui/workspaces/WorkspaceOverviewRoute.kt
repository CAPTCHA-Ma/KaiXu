package com.kaixu.desktop.presentation.ui.workspaces

import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineWindow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Shanghai = ZoneId.of("Asia/Shanghai")

internal fun currentWorkspaceWindow(): WorkspaceDeadlineWindow {
    val now = Instant.now()
    val today = now.atZone(Shanghai).toLocalDate()
    val end = today.plusDays(7)
    return WorkspaceDeadlineWindow(
        todayDate = today.toString(),
        nowMillis = now.toEpochMilli(),
        upcomingEndDateExclusive = end.toString(),
        upcomingEndMillisExclusive = end.atStartOfDay(Shanghai).toInstant().toEpochMilli(),
    )
}

internal fun localMoment(millis: Long): String =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(Instant.ofEpochMilli(millis).atZone(Shanghai))
