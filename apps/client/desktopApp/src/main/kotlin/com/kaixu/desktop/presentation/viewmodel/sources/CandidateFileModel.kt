package com.kaixu.desktop.presentation.viewmodel.sources

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.sync.*
import java.io.File
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class FileFeedback(val text: String, val success: Boolean = false)

internal data class CandidateFileState(
    val active: Attachment? = null,
    val feedback: Map<Attachment, FileFeedback> = emptyMap(),
)

internal class CandidateFileModel(
    private val scope: CoroutineScope,
    private val repository: SourceRepository,
    private val preview: () -> SourceState,
) {
    private val mutable = MutableStateFlow(CandidateFileState())
    val state = mutable.asStateFlow()
    private var job: Job? = null

    fun close() {
        job?.cancel()
        mutable.value = CandidateFileState()
    }

    fun cancel() {
        val active = mutable.value.active ?: return
        job?.cancel()
        finish(active, FileFeedback("操作已取消，请核对接收位置。"))
    }

    private fun finish(file: Attachment, result: FileFeedback) {
        mutable.value = CandidateFileState(feedback = mutable.value.feedback + (file to result))
    }

    fun restriction(detail: Candidate, file: Attachment): FileRestriction? {
        val source = preview().sources.items.find { it.id == detail.sourceId }
        return detail.fileRestriction(file, source)
            ?: if (!repository.secureSources) FileRestriction.INSECURE else null
    }

    fun start(detail: Candidate, file: Attachment, saveAs: (String) -> File?) {
        fun ready() = preview().let {
            !it.busy && !it.editing && !it.previewLoading && it.detail === detail &&
                mutable.value.active == null && restriction(detail, file) == null
        }
        if (!ready()) return
        val canvas = detail.sourceType == "CANVAS"
        val target = if (canvas) saveAs(file.name) ?: return else null
        // 原生保存对话框可能跨越切号、切换预览或来源状态更新。
        if (!ready()) return
        mutable.value = CandidateFileState(file, mutable.value.feedback - file)
        job = scope.launch {
            val feedback = try {
                when (val result = repository.transferCandidateFile(detail, file, target)) {
                    null -> FileFeedback("附件已保存。", success = true)
                    FileState.VERIFIED -> FileFeedback("已接收，大小和摘要校验通过。", success = true)
                    FileState.EXISTS -> FileFeedback("接收目录已有同名文件，内容未核验，未覆盖。")
                    FileState.MISSING -> FileFeedback("未找到原文件，请先在本机缓存后重试。")
                    else -> FileFeedback(result.label)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                FileFeedback(error.fileMessage(canvas))
            }
            ensureActive()
            if (preview().detail === detail) finish(file, feedback)
        }
    }
}

internal fun Exception.fileMessage(canvas: Boolean): String {
    if (this is RestrictedFile) return reason.label
    if (this is CanvasPublishFailed) return "保存失败。请另选可写且支持硬链接的磁盘，已有文件不会被覆盖。"
    if (this is FileAlreadyExistsException) return "目标已有同名文件，请另选文件名。"
    if (this is AccessDeniedException || this is SecurityException) return "无法写入，请检查保存位置和权限。"
    if (this !is SyncProblem) return if (canvas) "下载未完成，请检查连接和保存位置后重试。"
        else "接收未完成，请检查本机桥接后重试。"
    return when {
        code == "SOURCE_LIMIT_EXCEEDED" || status == 413 -> "附件超过 20 MiB，无法下载。"
        code == "JOB_CHANGED" -> "来源状态已变化，请刷新来源后重试。"
        code == "SCAN_REQUIRED" -> "请先在本机扫码登录，再重试接收。"
        code == "SOURCE_AUTH_FAILED" && !canvas -> "请检查本机登录账号和桥接授权。"
        code == "SOURCE_NOT_CONFIGURED" && !canvas -> "请先配置本机桥接和接收目录。"
        code == "SOURCE_BLOCKED" && !canvas -> "请核对本机授权和接收目录，目标磁盘需可写且支持硬链接。"
        code == "CANCELLED" -> "本机接收已取消。"
        status == 404 -> "来源或附件不可用，请刷新并核对授权。"
        status in 300..399 -> "已阻止重定向，请检查服务配置。"
        else -> sourceMessage(code, status)
    }
}
