package com.kaixu.desktop.sync

import com.kaixu.desktop.app.WorkspaceFiles
import com.kaixu.desktop.presentation.ui.resources.chooseLocalFile
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.coroutines.*

internal data class TransferReceipt(val label: String, val hash: String? = null)

/** Only entered after a file action. No server path or upstream URL is accepted as a local filename. */
internal class FeedFiles(
    private val repository: SourceRepository,
    private val upload: suspend (String, Upload, () -> Boolean) -> Unit,
    private val choose: (Boolean, String, String?) -> File? = ::chooseLocalFile,
) {
    suspend fun transfer(
        rule: FeedRule, record: FeedRecord, id: String, share: Boolean, now: OffsetDateTime,
        authorized: () -> Boolean,
    ): TransferReceipt? {
        val entry = record.entry
        val file = entry.attachments.single { it.id == id && it.available }
        require(entry.bindingId == rule.id && rule.binding.enabled && !rule.type.retired &&
            safeIdentifier(id) && safeFileName(file.name) && repository.secureSources)
        check(authorized())
        val source = repository.status(rule.source)
        source.checkFeed(rule.type, rule.account)
        check(authorized())
        val canvas = rule.type == SourceType.CANVAS
        if (canvas) {
            require(rule.target in source.config.range && entry.kind in rule.binding.kinds && courseId.matches(id))
            if (!share) {
                val local = choose(true, "下载到本机", file.name) ?: return null
                check(authorized())
                requireNotNull(repository.canvasDownload)(rule.source, id, local)
                check(authorized())
                return TransferReceipt("已下载到本机")
            }
        }
        val expected = if (!canvas) {
            val filter = rule.filter(source, now, maxOf(source.config.days, 1 +
                java.time.Duration.between(Instant.ofEpochMilli(requireNotNull(entry.at)), now.toInstant()).toDays().toInt())
                .coerceAtMost(90))
            val meta = LocalFile(id, file.name, requireNotNull(file.bytes), FileState.UNVERIFIED)
            val row = LocalMessage(requireNotNull(record.messageId), rule.account, rule.target, requireNotNull(record.sender),
                entry.title, Instant.ofEpochMilli(entry.at).atZone(shanghai).toOffsetDateTime(), "", listOf(meta))
            require(filter.contains(row) && repository.local { status() } == rule.account)
            check(authorized())
            val cached = record.receipts[id]
            if (!share || cached == null) {
                val receipt = repository.local { receipt(filter, row, meta) }
                check(receipt.state == FileState.VERIFIED && authorized())
                if (!share) return TransferReceipt(receipt.state.label, requireNotNull(receipt.sha256))
                requireNotNull(receipt.sha256)
            } else cached
        } else null
        require(share)
        val picked = if (canvas) null else choose(false, "选择本机已接收的同名原文件", file.name) ?: return null
        check(authorized())
        val directory = withContext(Dispatchers.IO) { Files.createTempDirectory("kaixu-upload-").toFile() }
        val local = directory.resolve(file.name)
        try {
            if (canvas) {
                requireNotNull(repository.canvasDownload)(rule.source, id, local)
            } else {
                require(picked!!.name == file.name)
                val bytes = WorkspaceFiles.readUpload(picked)
                require(bytes.size.toLong() == file.bytes && WorkspaceFiles.digest(bytes) == expected)
                withContext(Dispatchers.IO) { Files.write(local.toPath(), bytes, java.nio.file.StandardOpenOption.CREATE_NEW) }
            }
            check(authorized())
            upload(rule.workspace, Upload(local, expectedHash = expected), authorized)
            check(authorized())
            return TransferReceipt("已存为资料", expected)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                Files.deleteIfExists(local.toPath())
                Files.deleteIfExists(directory.toPath())
            }
        }
    }
}
