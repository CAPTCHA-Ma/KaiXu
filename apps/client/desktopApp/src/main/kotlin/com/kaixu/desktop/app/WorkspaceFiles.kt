package com.kaixu.desktop.app

import androidx.compose.runtime.staticCompositionLocalOf
import com.kaixu.core.session.SpaceMode
import com.kaixu.data.datasource.EventResources
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.defaultDesktopDatabaseFile
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceFile
import com.kaixu.domain.model.resources.ResourceKind
import java.io.File
import java.io.IOException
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

/** 仅在独立本地空间使用。每个文件有单独的 UUID 目录，显示名称和文件名可以分别变化。 */
internal class WorkspaceFiles(private val sources: LocalDataSources, directory: File) {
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
        return location(resource.id, requireNotNull(resource.file).originalName)
    }

    fun location(id: String, name: String): Path {
        val directory = folder(id)
        val path = directory.resolve(name).normalize()
        check(path.parent == directory && !Files.isSymbolicLink(path)) { "文件位置无效。" }
        return path
    }

    suspend fun recoverPendingImports() = withContext(Dispatchers.IO) {
        // 独立事件副本保留标记，最后一处引用解除后再清理。与事件写入串行，避免清理尚未提交的副本。
        if (Files.isDirectory(root, NOFOLLOW_LINKS)) sources.writeTransaction {
            PendingImports(root).recover(retain = sources.resources::hasPrivateFile) { id ->
                sources.resources.findResourceById(id) != null
            }
        }
    }

    // 暂存文件名只含资料 UUID。提交前中断则还原，提交后中断则清理，不扫描或删除用户原件。
    private val deletePrefix = ".kaixu-delete-"

    suspend fun delete(resource: Resource) = withContext(Dispatchers.IO + NonCancellable) {
        if (resource.kind != ResourceKind.FILE) {
            sources.resources.deleteResource(resource.id, resource.localRevision)
            return@withContext
        }
        val path = location(resource)
        val staged = root.resolve(deletePrefix + resource.id)
        var moved = false
        try {
            sources.deleteLocalFile(resource.id, resource.localRevision, path.fileName.toString()) {
                check(Files.isRegularFile(path, NOFOLLOW_LINKS)) { "找不到资料副本，请重新导入后重试。" }
                Files.move(path, staged)
                moved = true
            }
        } finally {
            if (moved) reconcileDeletion(resource.id, staged)
        }
    }

    private suspend fun reconcileDeletion(id: String, staged: Path) {
        try {
            sources.writeTransaction {
                val directory = folder(id)
                if (!Files.isRegularFile(staged, NOFOLLOW_LINKS)) return@writeTransaction
                when (sources.isLocalFileDeleted(id)) {
                    true -> {
                        Files.delete(staged)
                        // 用户可能在副本旁另存了其他文件，绝不递归清理。
                        if (Files.isDirectory(directory, NOFOLLOW_LINKS) &&
                            Files.newDirectoryStream(directory).use { !it.iterator().hasNext() }
                        ) Files.deleteIfExists(directory)
                    }
                    false -> {
                        val original = checkNotNull(sources.resources.findResourceById(id))
                        Files.createDirectories(directory)
                        Files.move(staged, location(original))
                    }
                    null -> Unit
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            System.getLogger("com.kaixu.desktop.files").log(
                System.Logger.Level.WARNING, "资料副本暂时无法处理，将在下次打开时重试。",
            )
        }
    }

    suspend fun recoverPendingDeletes() = withContext(Dispatchers.IO) {
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) return@withContext
        try {
            Files.newDirectoryStream(root, "$deletePrefix*").use { entries ->
                for (path in entries) {
                    val id = path.fileName.toString().removePrefix(deletePrefix)
                    if (runCatching { UUID.fromString(id).toString() }.getOrNull() == id) reconcileDeletion(id, path)
                }
            }
        } catch (_: IOException) {
            System.getLogger("com.kaixu.desktop.files").log(System.Logger.Level.WARNING, "暂时无法扫描待清理的资料。")
        }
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

    /** 在事件保存事务内调用，冲突未确认时不会复制文件。标记保留到外层事务提交后。 */
    suspend fun saveEventResources(
        eventId: String,
        workspaceId: String?,
        selected: EventResources,
        files: List<File>,
    ) = withContext(Dispatchers.IO) {
        val ids = selected.workspaceIds.toMutableSet()
        val privateFiles = selected.privateFiles.toMutableMap()
        // 独立事件加入工作区时，为原有附件登记工作区副本，保留其他课次的私有引用。
        val promoted = if (workspaceId == null) emptyList() else {
            privateFiles.map { (id, name) -> location(id, name).toFile() }.also { privateFiles.clear() }
        }
        for (source in (promoted + files).distinct()) {
            val input = source.toPath()
            require(Files.isRegularFile(input, NOFOLLOW_LINKS)) { "无法读取「${source.name}」，请重新选择。" }
            val id = UUID.randomUUID().toString()
            val directory = folder(id)
            Files.createDirectories(root)
            PendingImports(root).track(id, source.name, deferCleanup = true) {
                Files.createDirectory(directory)
                val copy = directory.resolve(source.name)
                val metadata = copyAndHash(input, copy)
                if (workspaceId == null) {
                    privateFiles[id] = metadata.originalName
                } else {
                    val record = sources.resources.registerFile(workspaceId, id, metadata)
                    if (record.id != id) {
                        val existing = location(record)
                        check(Files.isRegularFile(existing, NOFOLLOW_LINKS) && Files.mismatch(existing, copy) == -1L) {
                            "工作区中的同名副本已修改或丢失，请先检查资料或重命名后再添加。"
                        }
                    }
                    ids.add(record.id)
                }
            }
        }
        sources.resources.replaceEventLinks(eventId, EventResources(ids, privateFiles))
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
