package com.kaixu.desktop.sync

import java.io.File
import java.time.OffsetDateTime
import java.util.UUID

internal enum class FileRestriction(val label: String) {
    RETIRED("QQ 来源已下线，无法接收或下载附件。"),
    DETACHED("来源已删除，附件仅供查看。"),
    DEMO("模拟来源无法下载附件。"),
    UNSUPPORTED("此来源不支持下载附件。"),
    INSECURE("请连接安全的开序服务后重试。"),
    MISSING_ID("缺少有效的附件定位信息，请重新获取候选。"),
    HISTORY("历史候选缺少原消息定位信息，请重新选择消息。"),
    INVALID("文件名或大小无效，无法核验附件。"),
    REVOKED("来源已撤权，请重新授权。"),
    PAUSED("来源已暂停，请恢复后重试。"),
    SCOPE("当前来源或授权范围不匹配，请重新选择。"),
    WINDOW("消息已超出授权时间，请重新选择时间范围并保存。"),
}

internal fun Candidate.fileRestriction(file: Attachment, source: Source?): FileRestriction? {
    if (retired) return FileRestriction.RETIRED
    if (sourceId == null) return FileRestriction.DETACHED
    if (isTest || source?.isTest == true) return FileRestriction.DEMO
    if (sourceType !in setOf("CANVAS", "WECHAT")) return FileRestriction.UNSUPPORTED
    if (runCatching { UUID.fromString(sourceId).toString() }.getOrNull() != sourceId ||
        file !in attachments || file.sourceId == null || !safeIdentifier(file.sourceId) ||
        attachments.count { it.sourceId == file.sourceId } != 1) return FileRestriction.MISSING_ID
    if (!safeFileName(file.name)) return FileRestriction.INVALID
    if (source != null) {
        if (source.revoked) return FileRestriction.REVOKED
        if (source.paused) return FileRestriction.PAUSED
        if (source.id != sourceId || source.config.type.name != sourceType ||
            source.status !in setOf("CONNECTED", "ERROR") || source.hasOtherScope ||
            !source.config.valid(false)) return FileRestriction.SCOPE
    }
    if (sourceType == "CANVAS") return when {
        !courseId.matches(file.sourceId) -> FileRestriction.MISSING_ID
        source?.hasCredential == false -> FileRestriction.REVOKED
        else -> null
    }
    if (groupId == null || senderId == null || sourceMessageId == null || occurredAt == null ||
        !safeIdentifier(groupId) || !safeIdentifier(senderId) || !safeIdentifier(sourceMessageId))
        return FileRestriction.HISTORY
    if (file.bytes == null || file.bytes < 0) return FileRestriction.INVALID
    if (source != null) {
        val config = source.config
        if (!config.workspaceChat && (groupId != config.range.singleOrNull() || senderId !in config.memberIds))
            return FileRestriction.SCOPE
        val now = OffsetDateTime.now(shanghai)
        if (occurredAt.isAfter(now) || occurredAt.isBefore(now.minusDays(config.days.toLong())))
            return FileRestriction.WINDOW
    }
    return null
}

internal class RestrictedFile(val reason: FileRestriction) : Exception()

/** 返回本机桥接核验结果。Canvas 由服务端实时核对选课与权限，成功保存后返回 null。 */
internal suspend fun SourceRepository.transferCandidateFile(
    candidate: Candidate, file: Attachment, destination: File? = null,
): FileState? = guarded {
    if (!secureSources) throw RestrictedFile(FileRestriction.INSECURE)
    candidate.fileRestriction(file, null)?.let { throw RestrictedFile(it) }
    val sourceId = requireNotNull(candidate.sourceId)
    if (candidate.sourceType == "CANVAS") {
        requireNotNull(canvasDownload)(sourceId, requireNotNull(file.sourceId), requireNotNull(destination))
        return@guarded null
    }

    // 全部候选可能不在当前来源分页中。每次领取先按本人登录会话重新读取已保存范围。
    val current = status(sourceId)
    candidate.fileRestriction(file, current)?.let { throw RestrictedFile(it) }
    val config = current.config
    val account = local { status() }
    if (account != config.account) throw RestrictedFile(FileRestriction.SCOPE)
    val group = requireNotNull(candidate.groupId)
    val selection = if (config.workspaceChat) current.copy(config = config.copy(
        range = listOf(group), memberIds = listOf(requireNotNull(candidate.senderId)))) else current
    val filter = MessageFilter(selection, group, selection.config.memberIds.toSet(), config.days)
    val selected = LocalFile(requireNotNull(file.sourceId), file.name, requireNotNull(file.bytes), FileState.UNVERIFIED)
    val row = LocalMessage(requireNotNull(candidate.sourceMessageId), account, filter.groupId,
        requireNotNull(candidate.senderId), candidate.senderName.orEmpty(), requireNotNull(candidate.occurredAt),
        "", listOf(selected))
    if (!filter.contains(row)) throw RestrictedFile(FileRestriction.WINDOW)
    local { receive(filter, row, selected, auto = false) }
}
