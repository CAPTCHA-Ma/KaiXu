package com.kaixu.desktop.sync

import com.kaixu.desktop.presentation.ui.workspaces.*
import java.util.UUID

/** All durations are relative to a monotonic clock. A slow tick cannot turn off a manual refresh. */
internal class FeedSchedule(val type: SourceType) {
    var last: Long? = null
    var version: String? = null
    var pendingAt: Long? = null
    var paused = false
    var blockedUntil = 0L
    var rateLimitedUntil = 0L
    var failures = 0
    var message: String? = null
    var warning: String? = null

    fun due(now: Long, minutes: Int, background: Boolean): Boolean {
        if (paused || minutes == 0 || now < blockedUntil) return false
        pendingAt?.let { return now >= it }
        if (failures > 0) return true
        val interval = minutes * 60_000L * if (background) 3 else 1
        return last?.let { now - it >= interval } ?: true
    }

    fun changed(now: Long) { pendingAt = now + 2_500 }

    fun success(now: Long, warnings: List<String> = emptyList()) {
        last = now
        failures = 0
        blockedUntil = 0
        rateLimitedUntil = 0
        message = null
        warning = warnings.joinToString("、").ifBlank { null }
    }

    fun failed(now: Long, code: String?, retry: Long?) {
        failures = minOf(9, failures + 1)
        val backoff = minOf(3_600_000L, 15_000L shl (failures - 1))
        blockedUntil = now + maxOf(backoff, (retry ?: 0) * 1_000L)
        if (retry != null) rateLimitedUntil = now + retry * 1_000L
        paused = type == SourceType.CANVAS && code == "SOURCE_AUTH_FAILED"
        pendingAt = null
        message = when {
            paused -> "Canvas 授权已失效，已暂停。请更新令牌后恢复。"
            code in listOf("SOURCE_RATE_LIMITED", "RATE_LIMITED") -> "请求较频繁，稍后自动重试。"
            code in listOf("SOURCE_LIMIT_EXCEEDED", "INVALID_SOURCE_DATA") -> "请缩小范围或核对来源数据。"
            type == SourceType.WECHAT -> "请核对微信桥接版本、授权范围和连接，稍后自动重试。"
            else -> "Canvas 暂不可用，请检查连接或选课范围，稍后自动重试。"
        }
    }
}

/** Queue one notice per workspace for each ten second window, retaining only still-visible unread rows. */
internal class FeedNotices {
    private data class Batch(val workspace: String, val due: Long, val ids: MutableSet<String>,
                             val id: String = UUID.randomUUID().toString())
    private val batches = mutableListOf<Batch>()

    fun add(now: Long, workspace: String, ids: Set<String>) {
        if (ids.isEmpty()) return
        val batch = batches.lastOrNull { it.workspace == workspace && it.due > now }
            ?: Batch(workspace, now + 10_000, mutableSetOf()).also { batches += it }
        batch.ids += ids
    }

    fun dismiss(id: String) { batches.removeAll { it.id == id } }
    fun ready(now: Long) = batches.firstOrNull()?.let { it.due <= now } == true
    fun retain(active: Set<String>) { batches.removeAll { it.workspace !in active } }

    fun next(now: Long, feeds: Map<String, WorkspaceFeed>, name: (String) -> String): FeedNotice? {
        while (true) {
            val batch = batches.firstOrNull()?.takeIf { it.due <= now } ?: return null
            val feed = feeds[batch.workspace]
            val entries = feed?.entries.orEmpty().filter { it.unread && it.id in batch.ids }
            if (entries.isEmpty()) {
                batches.removeAt(0)
                continue
            }
            val bindings = entries.mapTo(mutableSetOf()) { it.bindingId }
            val label = feed!!.bindings.filter { it.bindingId in bindings }.joinToString("、", limit = 2,
                truncated = "等") { it.name }
            return FeedNotice(batch.id, batch.workspace, name(batch.workspace), label, entries.size)
        }
    }
}
