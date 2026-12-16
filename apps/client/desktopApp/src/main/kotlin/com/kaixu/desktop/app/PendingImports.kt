package com.kaixu.desktop.app

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException

/** 标记先于文件内容落盘。进程终止会释放文件锁，下一次挂载再以 Room 登记结果为准。 */
internal class PendingImports(private val root: Path) {
    private companion object {
        const val PREFIX = ".kaixu-import-"
        const val FORMAT = "KaiXu/1\n"
        // 同进程不重复打开已锁文件，避免部分平台上关闭第二个描述符释放第一个锁。
        val active = ConcurrentHashMap.newKeySet<Path>()
        val log = System.getLogger("com.kaixu.desktop.imports")
    }

    suspend fun <T> track(id: String, name: String, deferCleanup: Boolean = false, block: suspend () -> T): T {
        val marker = root.resolve(PREFIX + id)
        check(active.add(marker))
        var finished = false
        try {
            return FileChannel.open(marker, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { channel ->
                channel.lock().use {
                    val bytes = ByteBuffer.wrap((FORMAT + name).encodeToByteArray())
                    while (bytes.hasRemaining()) channel.write(bytes)
                    channel.force(true)
                    try {
                        block().also { finished = !deferCleanup }
                    } finally {
                        if (Files.notExists(root.resolve(id), NOFOLLOW_LINKS)) finished = true
                    }
                }
            }
        } finally {
            try {
                if (finished) removeMarker(marker)
            } finally {
                active.remove(marker)
            }
        }
    }

    suspend fun recover(
        retain: suspend (String) -> Boolean = { false },
        registered: suspend (String) -> Boolean,
    ) {
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) return
        try {
            Files.newDirectoryStream(root, "$PREFIX*").use { entries ->
                for (marker in entries) {
                    val id = marker.fileName.toString().removePrefix(PREFIX)
                    if (runCatching { UUID.fromString(id).toString() }.getOrNull() != id) continue
                    if (!Files.isRegularFile(marker, NOFOLLOW_LINKS) || !active.add(marker)) continue
                    try {
                        if (!retain(id)) recoverOne(marker, id, registered)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // 权限不足、文件被占用或无法确认数据库状态时保留标记，下次挂载重试。
                        log.log(System.Logger.Level.WARNING, "暂时无法确认中断的资料导入，已保留待恢复记录。")
                    } finally {
                        active.remove(marker)
                    }
                }
            }
        } catch (_: IOException) {
            log.log(System.Logger.Level.WARNING, "无法扫描本地资料导入记录。")
        } catch (_: java.nio.file.DirectoryIteratorException) {
            log.log(System.Logger.Level.WARNING, "本地资料目录扫描未完成。")
        }
    }

    private suspend fun recoverOne(marker: Path, id: String, registered: suspend (String) -> Boolean) {
        FileChannel.open(marker, READ, WRITE, NOFOLLOW_LINKS).use { channel ->
            val lock = try { channel.tryLock() } catch (_: OverlappingFileLockException) { null }
            if (lock == null) return
            lock.use {
                if (channel.size() !in 1L..4096L) return
                val bytes = ByteBuffer.allocate(channel.size().toInt())
                while (bytes.hasRemaining()) if (channel.read(bytes) <= 0) return
                val record = bytes.array().decodeToString(throwOnInvalidSequence = true)
                if (!record.startsWith(FORMAT)) return
                val name = record.removePrefix(FORMAT)
                if (name.isBlank() || name == "." || name == ".." || name.any { it in "/\\:" || it.code < 32 }) return
                val directory = root.resolve(id)
                if (!registered(id) && !Files.notExists(directory, NOFOLLOW_LINKS)) {
                    if (!Files.isDirectory(directory, NOFOLLOW_LINKS) || Files.isSymbolicLink(directory)) return
                    val copy = directory.resolve(name)
                    if (Files.isRegularFile(copy, NOFOLLOW_LINKS)) Files.deleteIfExists(copy)
                    // 不递归删除，目录中用户自行加入的内容必须保留。
                    if (Files.newDirectoryStream(directory).use { !it.iterator().hasNext() }) Files.deleteIfExists(directory)
                }
            }
        }
        removeMarker(marker)
    }

    private fun removeMarker(marker: Path) {
        try {
            Files.deleteIfExists(marker)
        } catch (_: IOException) {
            log.log(System.Logger.Level.WARNING, "导入标记将在下次挂载时重新核对。")
        }
    }
}
