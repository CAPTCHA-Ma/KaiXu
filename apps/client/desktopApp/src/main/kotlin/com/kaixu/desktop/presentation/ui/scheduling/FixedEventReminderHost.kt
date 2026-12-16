package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.viewmodel.scheduling.FixedEventReminders
import com.kaixu.domain.model.scheduling.ScheduleOccurrence
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

internal val LocalReminderClock = staticCompositionLocalOf<Clock> { Clock.systemUTC() }

/** 站内提醒跨页面保留，切换账号时连同空间销毁。 */
@Composable
internal fun FixedEventReminderHost(events: FixedEventUseCases, openRecord: (LocalRecordTarget) -> Unit) {
    val clock = LocalReminderClock.current
    val reminders = remember(events, clock) { FixedEventReminders(events, clock) }
    var visible by remember(reminders) { mutableStateOf<ScheduleOccurrence?>(null) }
    LaunchedEffect(reminders) {
        events.revision.collectLatest {
            while (true) {
                val wait = try {
                    reminders.poll().also { visible = reminders.current }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // 临时读取失败时隐藏可能已过时的内容，稍后重新核对。
                    visible = null
                    5_000L
                }
                delay(wait)
            }
        }
    }
    val item = visible ?: return
    fun dismiss() {
        reminders.dismiss(item)
        visible = reminders.current
    }
    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.BottomEnd) {
        ElevatedCard(Modifier.widthIn(max = 340.dp).testTag("event-reminder")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("日程提醒 · ${formatEventEditTime(item.startsAt)}", style = MaterialTheme.typography.labelLarge)
                Text(item.title, style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.align(Alignment.End)) {
                    TextButton(onClick = ::dismiss, modifier = Modifier.testTag("event-reminder-dismiss")) {
                        Text("知道了")
                    }
                    TextButton(onClick = {
                        dismiss()
                        openRecord(LocalRecordTarget(RecordKind.EVENT, item.seriesId ?: item.eventId, item.originalDate))
                    }, modifier = Modifier.testTag("event-reminder-open")) {
                        Text("查看日程")
                    }
                }
            }
        }
    }
}
