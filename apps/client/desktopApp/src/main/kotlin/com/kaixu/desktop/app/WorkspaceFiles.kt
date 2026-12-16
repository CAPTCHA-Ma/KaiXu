package com.kaixu.desktop.app

import androidx.compose.runtime.staticCompositionLocalOf
import com.kaixu.core.session.SpaceMode
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.defaultDesktopDatabaseFile
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceFile
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.desktop.sync.MAX_RESOURCE_BYTES
import com.kaixu.desktop.sync.ResourceFileError
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal val LocalResourceDirectory = staticCompositionLocalOf {
    defaultDesktopDatabaseFile().parentFile.resolve("resources")
}

internal enum class ImportResult { ADDED, DUPLICATE, RESTORED, MODIFIED_COPY }

/** 本机副本库仅在独立本地空间实例化。账号附件只使用无状态的文件读写函数。 */
internal class WorkspaceFiles(private val sources: LocalDataSources, directory: File) {
    companion object {
        /** 账号附件只读取用户选中的普通文件，不导入独立空间的副本库。 */
        suspend fun readUpload(file: File): ByteArray = withContext(Dispatchers.IO) {
            val path = file.toPath()
            if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw ResourceFileError("请选择普通文件。")
            val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(MAX_RESOURCE_BYTES + 1) }
            if (bytes.size !in 1..MAX_RESOURCE_BYTES) throw ResourceFileError("请选择非空文件，最大 20 MiB。")
            bytes
        }

        fun digest(bytes: ByteArray): String = HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(bytes))

        /** 同目录暂存，校验通过才发布。禁止覆盖已有文件（包括上传源文件及链接）。 */
        suspend fun saveDownload(file: File, expected: ResourceFile, bytes: ByteArray) = withContext(Dispatchers.IO) {
            if (bytes.size.toLong() != expected.byteCount || digest(bytes) != expected.sha256)
                throw ResourceFileError("下载内容与版本摘要不符，未保存。")
            val path = file.toPath().toAbsolutePath().normalize()
            if (Files.exists(path, NOFOLLOW_LINKS)) throw ResourceFileError("目标已存在，请选择新的文件名。")
            val temp = Files.createTempFile(path.parent, ".kaixu-", ".part")
            try {
                Files.write(temp, bytes, NOFOLLOW_LINKS)
                currentCoroutineContext().ensureActive()
                Files.move(temp, path)
                Unit
            } finally {
                Files.deleteIfExists(temp)
            }
        }
    }

    private val root = directory.toPath().toAbsolutePath().normalize()

    init {
        require(sources.context.mode == SpaceMode.LOCAL) { "当前仅支持独立本地资料。" }
    }

    private fun folder(id: String): Path {
        require(UUID.fromString(id).toString() == id)
        val folder = root.resolve(id)
        check(!Files.isSymbolicLink(root) && !Files.isSymbolicLink(folder)) { "资料目录不可用。" }
        return folder
    }

    fun location(resource: Resource): Path {
        require(resource.kind == ResourceKind.FILE)
        val directory = folder(resource.id)
        val path = directory.resolve(requireNotNull(resource.file).originalName).normalize()
        check(path.parent == directory && !Files.isSymbolicLink(path)) { "文件位置无效。" }
        return path
    }

    suspend fun recoverPendingImports() = withContext(Dispatchers.IO) {
        PendingImports(root).recover { id -> sources.resources.findResourceById(id) != null }
    }

    suspend fun importFile(workspaceId: String, source: File): ImportResult = withContext(Dispatchers.IO) {
        val input = source.toPath()
        require(Files.isRegularFile(input, NOFOLLOW_LINKS)) { "请选择普通文件，不支持文件夹或快捷链接。" }
        val id = UUID.randomUUID().toString()
        val directory = folder(id)
        Files.createDirectories(root)
        PendingImports(root).track(id, input.fileName.toString()) {
            importCopy(workspaceId, input, id, directory)
        }
    }

    private suspend fun importCopy(workspaceId: String, input: Path, id: String, directory: Path): ImportResult {
        Files.createDirectory(directory)
        val copy = directory.resolve(input.fileName)
        var keep = false
        return try {
            val metadata = copyAndHash(input, copy)
            currentCoroutineContext().ensureActive()
            // 一旦登记成功，即使用户切换页面也不能清掉已提交记录的副本。
            withContext(NonCancellable) {
                var inserted = false
                val record = try {
                    sources.writeTransaction {
                        sources.resources.registerFile(workspaceId, id, metadata).also { inserted = it.id == id }
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    // 空间可能在提交之后才失效。若在进入事务之前已失效，则可以清理本次临时副本。
                    keep = inserted
                    throw cancelled
                }
                if (record.id == id) {
                    keep = true
                    ImportResult.ADDED
                } else {
                    val existing = location(record)
                    if (Files.isRegularFile(existing, NOFOLLOW_LINKS)) {
                        // 摘要是导入时的快照，用户可能已经用外部应用编辑过工作区中的副本。
                        if (Files.mismatch(existing, copy) == -1L) ImportResult.DUPLICATE
                        else ImportResult.MODIFIED_COPY
                    } else {
                        Files.createDirectories(existing.parent)
                        Files.move(copy, existing)
                        ImportResult.RESTORED
                    }
                }
            }
        } finally {
            if (!keep) {
                Files.deleteIfExists(copy)
                Files.deleteIfExists(directory)
            }
        }
    }

    private suspend fun copyAndHash(input: Path, copy: Path): ResourceFile {
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        Files.newInputStream(input, NOFOLLOW_LINKS).buffered().use { from ->
            Files.newOutputStream(copy, CREATE_NEW).buffered().use { to ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = from.read(buffer)
                    if (count < 0) break
                    to.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    size += count
                }
            }
        }
        return ResourceFile(input.fileName.toString(), size, HexFormat.of().formatHex(digest.digest()))
    }
}
