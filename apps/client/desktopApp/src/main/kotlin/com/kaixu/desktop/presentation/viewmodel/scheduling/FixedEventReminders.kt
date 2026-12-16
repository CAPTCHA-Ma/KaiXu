package com.kaixu.desktop.presentation.viewmodel.scheduling

import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.ScheduleOccurrence
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.validation.scheduling.FixedEventForm
import java.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 一个挂载空间一个实例。只处理挂载后跨过的触发时刻，导航、刷新和时钟回拨不重放。 */
internal class FixedEventReminders(
    private val events: FixedEventUseCases,
    private val clock: Clock,
) {
    private val zone = LocalZone.of("Asia/Shanghai")
    private var checkedThrough = clock.millis() - 1L
    private val delivered = mutableSetOf<Pair<String, Long>>()
    private val pending = linkedMapOf<Pair<String, Long>, ScheduleOccurrence>()

    val current get() = pending.values.firstOrNull()

    fun dismiss(item: ScheduleOccurrence) {
        pending.remove(item.key to item.startsAt)
    }

    /** 由同一 UI 协程串行调用。返回下次唤醒前的毫秒数，数据变化时提前唤醒。 */
    suspend fun poll(): Long {
        val now = clock.millis()
        val revision = events.revision.value
        val rows = withContext(Dispatchers.Default) {
            events.occurrences(now, now + FixedEventForm.MAX_REMINDER_MINUTES * 60_000L + 1L, zone)
        }
        // 查询期间刚刚取消或改期时，丢弃本轮结果，不推进时钟。
        if (events.revision.value != revision) return 1L

        val valid = mutableSetOf<Pair<String, Long>>()
        var next = now + 30_000L
        for (item in rows) {
            val minutes = item.reminderOffsetMinutes ?: continue
            if (minutes !in 0..FixedEventForm.MAX_REMINDER_MINUTES) continue
            val due = item.startsAt - minutes * 60_000L
            if (due > now) {
                next = minOf(next, due)
                continue
            }
            val id = item.key to item.startsAt
            valid += id
            if (id in pending || (due > checkedThrough && delivered.add(id))) pending[id] = item
            if (id in pending) next = minOf(next, item.endsAt)
        }
        pending.keys.retainAll(valid)
        checkedThrough = now
        return (next - clock.millis()).coerceAtLeast(1L)
    }
}
