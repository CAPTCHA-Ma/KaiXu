package com.kaixu.desktop.sync

import com.kaixu.desktop.app.WorkspaceFiles
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.presentation.ui.resources.showFileDialog
import java.awt.AWTError
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.coroutines.*
import kotlinx.coroutines.swing.Swing

internal data class TransferReceipt(val label: String, val hash: String? = null, val feedback: String? = null)

internal class FeedTransferError(val userMessage: String) : Exception(userMessage)

private class DialogFailure : Exception()

internal fun receiveFailure(state: FileState): String = when (state) {
    FileState.EXISTS -> "接收目录内已有同名文件，未覆盖。请清理接收目录中的同名文件或更换接收目录后重试。"
    FileState.MISSING -> "未找到匹配的微信缓存文件，请先在微信中缓存或核对导出目录后重试。"
    FileState.EXPIRED -> "文件已过期，无法接收。"
    FileState.AMBIGUOUS -> "缓存中存在多个同名文件且无法唯一匹配，请清理多余副本后重试。"
    FileState.INVALID -> "文件大小或摘要校验未通过，未保存。"
    FileState.BLOCKED -> "自动接收受限，请先手动缓存后重试。"
    else -> "本机接收未完成，请核对微信桥接状态后重试。"
}

internal fun resolveReceiveDirectory(raw: String?): File? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (value.startsWith("\\\\") || value.startsWith("//") ||
        (value.length >= 2 && (value[0] == '\\' || value[0] == '/') && (value[1] == '\\' || value[1] == '/'))
    ) return null
    if (value.any { it == '\u0000' || it.isISOControl() }) return null
    return runCatching {
        val path = Path.of(value)
        if (!path.isAbsolute) return null
        val normalized = path.normalize()
        if (!normalized.isAbsolute) return null
        if (Files.isSymbolicLink(path) || Files.isSymbolicLink(normalized)) return null
        val attrs = Files.readAttributes(normalized, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (!attrs.isDirectory || attrs.isSymbolicLink || attrs.isOther) return null
        normalized.toFile()
    }.getOrNull()
}

internal fun downloadFailure(error: Exception): String {
    val problem = error as? SyncProblem
    return when {
        error is FeedTransferError -> error.userMessage
        error is ResourceFileError -> error.message?.takeIf { it.isNotBlank() }
            ?: "下载失败，请检查网络、来源授权和保存位置后重试。"
        error is DialogFailure -> "无法打开保存窗口，请重试。"
        error is FileAlreadyExistsException -> "同名文件已存在，请换一个文件名。"
        error is FeedUnavailable && error.code == "SOURCE_AUTH_FAILED" ||
            problem?.code == "SOURCE_AUTH_FAILED" -> "Canvas 授权已失效，请前往来源管理更新令牌。"
        problem?.status == 404 -> "文件不存在或已无权访问，请刷新来源。"
        problem?.status == 413 -> "文件超过 20 MiB 下载上限。"
        problem?.status == 429 -> "下载请求过于频繁，请稍后重试。"
        else -> "下载失败，请检查网络、来源授权和保存位置后重试。"
    }
}

/** Only entered after a file action. No server path or upstream URL is accepted as a local filename. */
internal class FeedFiles(
    private val repository: SourceRepository,
    private val upload: suspend (String, Upload, () -> Boolean) -> Unit,
    private val choose: (Boolean, String, String?, File?) -> File? = ::showFileDialog,
    private val receiveDirectory: () -> String? = { System.getenv("KAIXU_RECEIVE_DIR") },
) {
    constructor(
        repository: SourceRepository,
        upload: suspend (String, Upload, () -> Boolean) -> Unit,
        choose: (Boolean, String, String?) -> File?,
    ) : this(repository, upload, { save, title, name, _ -> choose(save, title, name) })

    private suspend fun pick(save: Boolean, title: String, name: String, initialDirectory: File? = null): File? =
        withContext(Dispatchers.Swing) {
            try {
                choose(save, title, name, initialDirectory)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw DialogFailure()
            } catch (_: AWTError) {
                throw DialogFailure()
            }
        }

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
                val local = pick(true, "下载到本机（请选择新的文件名）", file.name) ?: return null
                check(authorized())
                requireNotNull(repository.canvasDownload)(rule.source, id, local)
                check(authorized())
                val name = local.name.takeIf { safeFileName(it) && safeSelectionText(it) }
                return TransferReceipt(if (name == null) "已保存到本机" else "已保存 · $name")
            }
        }
        val expected = if (!canvas) {
            val filter = rule.filter(source, now, maxOf(source.config.days, 1 +
                java.time.Duration.between(Instant.ofEpochMilli(requireNotNull(entry.at)), now.toInstant()).toDays().toInt())
                .coerceAtMost(90))
            val meta = LocalFile(id, file.name, requireNotNull(file.bytes), FileState.UNVERIFIED)
            val row = LocalMessage(requireNotNull(record.messageId), rule.account, rule.target, requireNotNull(record.sender),
                entry.senderName.orEmpty(), Instant.ofEpochMilli(entry.at).atZone(shanghai).toOffsetDateTime(), "", listOf(meta))
            require(filter.contains(row) && repository.local { status() } == rule.account)
            check(authorized())
            val cached = record.receipts[id]
            if (cached != null) {
                if (!share) {
                    val status = file.status.takeIf { it == "已存为资料" } ?: FileState.VERIFIED.label
                    return TransferReceipt(status, cached, "已接收到本机接收目录，无需重复下载。")
                }
                cached
            } else {
                val receipt = repository.local { receipt(filter, row, meta) }
                check(authorized())
                if (receipt.state != FileState.VERIFIED) throw FeedTransferError(receiveFailure(receipt.state))
                val hash = requireNotNull(receipt.sha256)
                if (!share) return TransferReceipt(receipt.state.label, hash)
                hash
            }
        } else null
        require(share)
        val initialDirectory = if (canvas) null else withContext(Dispatchers.IO) {
            resolveReceiveDirectory(receiveDirectory())
        }
        val picked = if (canvas) null else pick(false, "选择本机已接收的同名原文件", file.name, initialDirectory)
            ?: return null
        check(authorized())
        val directory = withContext(Dispatchers.IO) { Files.createTempDirectory("kaixu-upload-").toFile() }
        val local = directory.resolve(file.name)
        try {
            if (canvas) {
                requireNotNull(repository.canvasDownload)(rule.source, id, local)
            } else {
                val chosen = requireNotNull(picked)
                if (chosen.name != file.name) {
                    throw FeedTransferError("所选文件名与附件「${file.name}」不一致，请在本机接收目录中选择同名原文件。")
                }
                val bytes = WorkspaceFiles.readUpload(chosen)
                if (bytes.size.toLong() != file.bytes || WorkspaceFiles.digest(bytes) != expected) {
                    throw FeedTransferError("所选文件内容与已校验附件不一致，请在本机接收目录中选择原文件。")
                }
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
