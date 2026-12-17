package com.kaixu.desktop.sync

import com.kaixu.data.datasource.local.sync.SyncProblem
import java.io.File
import java.io.IOException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

internal class CanvasPublishFailed : IOException()

/** 文件名只由保存对话框决定。响应中的地址、文件名和错误详情均不参与落盘。 */
internal suspend fun saveCanvasDownload(
    client: HttpClient,
    request: HttpRequest,
    destination: File,
    isCurrent: () -> Boolean,
    link: (Path, Path) -> Path = Files::createLink,
) {
    val saved = withTimeoutOrNull(90_000) {
        val context = currentCoroutineContext()
        fun checkCurrent() {
            context.ensureActive()
            if (!isCurrent()) throw CancellationException()
        }
        runInterruptible(Dispatchers.IO) {
            checkCurrent()
            val target = destination.toPath().toAbsolutePath().normalize()
            require(safeFileName(destination.name) && target.fileName.toString() == destination.name)
            if (Files.exists(target, NOFOLLOW_LINKS)) throw FileAlreadyExistsException("")
            val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
            response.body().use { input ->
                val status = response.statusCode()
                if (status != 200) {
                    val code = runCatching {
                        Json.parseToJsonElement(input.readNBytes(8192).decodeToString()).jsonObject.value("code")
                    }.getOrNull()
                    throw SyncProblem(status, code)
                }
                val headers = response.headers()
                val type = headers.allValues("Content-Type").singleOrNull()?.substringBefore(';')?.trim()
                if (!type.equals("application/octet-stream", ignoreCase = true) ||
                    headers.firstValue("Content-Range").isPresent) throw SyncProblem(503, "INVALID_SOURCE_DATA")
                val length = headers.allValues("Content-Length").takeIf { it.isNotEmpty() }?.let {
                    it.singleOrNull()?.toLongOrNull()?.takeIf { size -> size >= 0 }
                        ?: throw SyncProblem(503, "INVALID_SOURCE_DATA")
                }
                // 候选记录的大小可能过时。只信本次响应的长度，并独立限制无长度的流。
                if (length != null && length > MAX_RESOURCE_BYTES) throw SyncProblem(413, "SOURCE_LIMIT_EXCEEDED")
                checkCurrent()
                val temp = Files.createTempFile(target.parent, ".kaixu-", ".part")
                try {
                    var total = 0L
                    Files.newOutputStream(temp, NOFOLLOW_LINKS).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            checkCurrent()
                            val count = input.read(buffer, 0, minOf(buffer.size, MAX_RESOURCE_BYTES - total.toInt() + 1))
                            if (count < 0) break
                            total += count
                            if (total > MAX_RESOURCE_BYTES) throw SyncProblem(413, "SOURCE_LIMIT_EXCEEDED")
                            output.write(buffer, 0, count)
                        }
                    }
                    if (length != null && length != total) throw IOException()
                    checkCurrent()
                    // 同目录排他发布。即使下载期间出现了目标或链接，也绝不替换它。
                    try {
                        link(target, temp)
                    } catch (exists: FileAlreadyExistsException) {
                        throw exists
                    } catch (_: UnsupportedOperationException) {
                        throw CanvasPublishFailed()
                    } catch (_: IOException) {
                        // Windows may report an unsupported volume as a FileSystemException.
                        throw CanvasPublishFailed()
                    }
                } finally {
                    Files.deleteIfExists(temp)
                }
            }
            true
        }
    }
    if (saved == null) throw IOException()
}
