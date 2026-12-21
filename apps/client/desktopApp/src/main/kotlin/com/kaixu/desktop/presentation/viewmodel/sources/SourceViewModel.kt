package com.kaixu.desktop.presentation.viewmodel.sources

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.sync.*
import java.net.ConnectException
import java.net.http.HttpConnectTimeoutException
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private fun sourceProblemMessage(code: String?): String? = when (code) {
    "SOURCE_AUTH_FAILED" -> "来源授权已失效，请重新授权并核对配置后重试。"
    "SOURCE_LIMIT_EXCEEDED" -> "超出来源上限，请缩小课程范围或减少所选消息后重试。"
    "COURSE_SELECTION_REQUIRED" -> "请先选择 1–20 门课程并保存。"
    "SOURCE_SCOPE_MISMATCH" -> "群、成员或时间范围已变化，请重新保存后再试。"
    "OPERATION_ID_REUSED" -> "本次操作与已提交的内容不一致，请重新预览并确认。"
    "TEST_CREDENTIAL" -> "模拟来源不能保存令牌。"
    "LOCAL_SELECTION_REQUIRED" -> "请先在本机预览并勾选需要同步的记录。"
    "LOCAL_CREDENTIAL" -> "本机来源只能在本机桥接中授权。"
    "SOURCE_UNAVAILABLE" -> "来源暂时无法连接，请稍后重试。"
    "SOURCE_NOT_CONFIGURED" -> "尚未配置来源接口，请联系管理员开通后重试。"
    "SOURCE_BLOCKED" -> "来源功能受限，需管理员确认群消息接口及授权后才能使用。"
    "INVALID_SOURCE_DATA" -> "来源数据或范围无效，请检查配置后重试。"
    "RETRIEVAL_FAILED" -> "获取失败，请检查连接后重试。"
    "SOURCE_EXISTS" -> "此账号已有连接，请在列表中选择并修改配置。"
    "SOURCE_REVOKED" -> "授权已撤销，无法继续获取。"
    "SOURCE_PAUSED" -> "来源已暂停，请恢复后手动获取。"
    "RATE_LIMITED" -> "操作过于频繁，请稍后重试。"
    "JOB_CHANGED" -> "原任务已结束或更换，请核对最新状态。"
    "INVALID_CURSOR" -> "列表已变化，请重新刷新。"
    else -> null
}

internal fun sourceMessage(code: String?, http: Int? = null): String =
    sourceProblemMessage(code) ?: when (http) {
        401 -> "登录已过期，请前往设置重新登录。"
        403 -> "当前账号没有操作权限，请核对授权。"
        404 -> "记录不可用，请刷新列表。"
        400, 422 -> "请核对来源账号和范围后重试。"
        429 -> "操作过于频繁，请稍后重试。"
        null -> "无法完成操作，请检查连接并刷新后重试。"
        else -> "来源服务返回 HTTP $http，请刷新状态后重试。"
    }

internal fun Exception.safeMessage() = (this as? SyncProblem).let { sourceMessage(it?.code, it?.status) }

internal enum class RetrievalPhase(val label: String) {
    SUBMITTING("等待服务器接受"), RUNNING("获取中"), ENDED("获取已结束"), FAILED("获取失败"),
    CANCELLED("获取已取消"), UNKNOWN("获取结果待确认"),
}

internal data class RetrievalProgress(
    val phase: RetrievalPhase,
    private val start: TimeMark,
    val observed: Boolean = false,
    private val stoppedAt: Long? = null,
) {
    val active get() = stoppedAt == null
    val seconds get() = stoppedAt ?: start.elapsedNow().inWholeSeconds
    fun stop(result: RetrievalPhase) = copy(phase = result, stoppedAt = seconds)
}

internal data class SourceNotice(val text: String, val isError: Boolean = false)

internal data class SourceState(
    val sources: Page<Source> = Page(emptyList()),
    val selected: Source? = null,
    val listing: Boolean = false,
    val listError: String? = null,
    val busy: Boolean = false,
    val busyType: SourceType? = null,
    val progress: RetrievalProgress? = null,
    val editing: Boolean = false,
    val creating: Boolean = false,
    val notice: String? = null,
    val typeNotices: Map<SourceType, SourceNotice> = emptyMap(),
    val courses: List<Course>? = null,
    val candidates: Page<Candidate> = Page(emptyList()),
    val detail: Candidate? = null,
    val previewLoading: Boolean = false,
    val previewError: String? = null,
)

internal class SourceViewModel(
    private val repository: SourceRepository,
    private val clock: TimeSource = TimeSource.Monotonic,
    private val loadCandidates: Boolean = true,
) : ViewModel() {
    private val mutable = MutableStateFlow(SourceState())
    val state = mutable.asStateFlow()
    private var ui: SourceState
        get() = mutable.value
        set(value) { mutable.value = value }

    // 三类请求独立取消。每个网络挂起点在仓储内检查协程及挂载身份，再回主线程更新。
    private var listJob: Job? = null
    private var statusJob: Job? = null
    private var previewJob: Job? = null
    val secureSources get() = repository.secureSources
    val files = CandidateFileModel(viewModelScope, repository) { ui }
    val chat = LocalSourceModel(viewModelScope, repository, { ui.candidates.items.map { it.id }.toSet() }) { origin, result ->
        if (ui.selected?.id == origin.id) {
            ui = ui.copy(notice = result)
            preview()
            statusJob?.cancel()
            statusJob = viewModelScope.launch {
                try {
                    publish(repository.status(origin.id))
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { ui = ui.copy(notice = "$result 请刷新来源状态。") }
            }
        }
    }

    init { list() }

    fun list(more: Boolean = false, autoSelect: Boolean = true) {
        if (ui.busy || ui.editing) return
        if (!more) chat.close()
        val cursor = if (more) ui.sources.next ?: return else null
        listJob?.cancel()
        ui = ui.copy(listing = true, listError = null)
        listJob = viewModelScope.launch {
            try {
                val result = repository.sources(cursor)
                val rows = if (more) (ui.sources.items + result.items).distinctBy { it.id } else result.items
                ui = ui.copy(sources = Page(rows, result.next), listing = false)
                if (!more && autoSelect) {
                    val id = ui.selected?.id
                    select(rows.firstOrNull { it.id == id } ?: rows.firstOrNull())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ui = ui.copy(listing = false, listError = failure.safeMessage())
            }
        }
    }

    fun select(source: Source?) {
        if (ui.busy || ui.editing) return
        files.close()
        chat.close()
        statusJob?.cancel()
        previewJob?.cancel()
        ui = SourceState(
            sources = ui.sources,
            selected = source,
            listing = ui.listing,
            listError = ui.listError,
            typeNotices = ui.typeNotices,
            courses = if (source?.config?.type == SourceType.CANVAS) ui.courses else null,
        )
        if (source != null) {
            if (loadCandidates) preview()
            if (source.running) {
                ui = ui.copy(progress = observing())
                statusJob = viewModelScope.launch { watch(source) }
            }
        }
    }

    fun edit(create: Boolean) {
        if (ui.busy || ui.listing || !create && ui.selected?.config?.type?.retired == true) return
        files.close()
        chat.close()
        ui = ui.copy(editing = true, creating = create, notice = null, courses = null)
    }

    fun delete(source: Source) {
        if (ui.busy || ui.listing || ui.creating || source.id != ui.selected?.id) return
        files.close()
        chat.close()
        statusJob?.cancel()
        previewJob?.cancel()
        ui = ui.copy(busy = true, previewLoading = false, notice = null)
        statusJob = viewModelScope.launch {
            try {
                repository.delete(source)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val notice = if (failure is SyncProblem) failure.safeMessage()
                    else "未能确认删除结果，请刷新来源列表核对。"
                ui = ui.copy(busy = false, notice = notice)
                watch(ui.selected)
                return@launch
            }
            // 204 已确认。即使刷新失败，也不能用旧列表重新选中已删除的连接。
            ui = SourceState(sources = Page(ui.sources.items.filterNot { it.id == source.id }),
                notice = "来源已删除。已导入的候选和已有任务均保留。")
            list(autoSelect = false)
        }
    }

    fun closeEditor() {
        if (ui.busy) return
        chat.close()
        ui = ui.copy(editing = false, creating = false, notice = null, courses = null)
    }

    fun save(config: SourceConfig) {
        if (!ui.editing) return
        val previous = if (ui.creating) null else ui.selected ?: return
        if (config.local) {
            val view = chat.state.value
            if (!view.ready || view.busy || view.account != config.account || view.groups == null) return
            if (!config.workspaceChat && config != view.config(config.name)) return
        }
        change(previous, keepEditor = config.local && !config.workspaceChat) { repository.save(config, previous) }
    }

    fun updateCredential(config: SourceConfig, value: String) {
        if (!ui.editing || ui.busy) return
        val previous = if (ui.creating) null else ui.selected ?: return
        ui = ui.copy(courses = null)
        change(previous, discover = true) { repository.save(previous?.config ?: config, previous, value) }
    }

    fun clearTypeNotice(type: SourceType) {
        if (type in ui.typeNotices) ui = ui.copy(typeNotices = ui.typeNotices - type)
    }

    fun bindCanvas(url: String, token: String) {
        if (ui.busy || ui.listing) return
        val origin = url.trim().removeSuffix("/").lowercase()
        val config = SourceConfig(
            type = SourceType.CANVAS,
            account = java.util.UUID.randomUUID().toString(),
            name = "Canvas",
            range = emptyList(),
            canvasUrl = origin,
        )
        ui = ui.copy(courses = null, typeNotices = ui.typeNotices - SourceType.CANVAS)
        change(
            previous = null,
            discover = true,
            targetType = SourceType.CANVAS,
            successNotice = "Canvas 账号已绑定。",
        ) { repository.save(config, null, token) }
    }

    fun updateCanvasToken(source: Source, token: String) {
        if (ui.busy || ui.listing || source.config.type != SourceType.CANVAS || source.config.type.retired) return
        ui = ui.copy(courses = null, typeNotices = ui.typeNotices - SourceType.CANVAS)
        change(
            previous = source,
            discover = true,
            targetType = SourceType.CANVAS,
            successNotice = "令牌已更新。",
        ) { repository.save(source.config, source, token) }
    }

    fun bindWeChat(accountId: String) {
        if (ui.busy || ui.listing) return
        val view = chat.state.value
        if (!view.ready || view.busy || view.account != accountId || view.groups == null) return
        val config = SourceConfig(SourceType.WECHAT, accountId, "微信", emptyList())
        ui = ui.copy(typeNotices = ui.typeNotices - SourceType.WECHAT)
        change(
            previous = null,
            targetType = SourceType.WECHAT,
            successNotice = "微信账号已绑定。",
        ) { repository.save(config, null) }
    }

    fun switchWeChat(previous: Source, accountId: String) {
        if (ui.busy || ui.listing || !previous.config.local) return
        val view = chat.state.value
        if (!view.ready || view.busy || view.account != accountId || view.groups == null) return
        val config = SourceConfig(SourceType.WECHAT, accountId, "微信", emptyList())
        files.close()
        statusJob?.cancel()
        previewJob?.cancel()
        ui = ui.copy(busy = true, busyType = SourceType.WECHAT, notice = null, typeNotices = ui.typeNotices - SourceType.WECHAT)
        statusJob = viewModelScope.launch {
            try {
                repository.delete(previous)
                val created = repository.save(config, null)
                val rows = ui.sources.items.filterNot { it.id == previous.id } + created
                ui = ui.copy(
                    busy = false,
                    busyType = null,
                    sources = ui.sources.copy(items = rows),
                    selected = created,
                    typeNotices = ui.typeNotices + (SourceType.WECHAT to SourceNotice("已切换绑定为 $accountId。", false)),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val msg = failure.safeMessage()
                ui = ui.copy(
                    busy = false,
                    busyType = null,
                    notice = msg,
                    typeNotices = ui.typeNotices + (SourceType.WECHAT to SourceNotice(msg, true)),
                )
                list(autoSelect = false)
            }
        }
    }

    fun togglePause(source: Source) {
        if (ui.busy || ui.listing || source.config.type.retired || source.revoked || source.running) return
        val action = if (source.paused) SourceAction.RESUME else SourceAction.PAUSE
        val label = if (action == SourceAction.PAUSE) "已暂停同步。" else "已恢复同步。"
        change(
            previous = source,
            action = action,
            targetType = source.config.type,
            successNotice = label,
        ) { repository.act(source, action) }
    }

    fun unbind(source: Source) {
        if (ui.busy || ui.listing) return
        files.close()
        chat.close()
        statusJob?.cancel()
        previewJob?.cancel()
        val type = source.config.type
        ui = ui.copy(
            busy = true,
            busyType = type,
            previewLoading = false,
            notice = null,
            typeNotices = ui.typeNotices - type,
        )
        statusJob = viewModelScope.launch {
            try {
                repository.delete(source)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val notice = if (failure is SyncProblem) failure.safeMessage()
                    else "未能确认解绑结果，请刷新核对。"
                ui = ui.copy(
                    busy = false,
                    busyType = null,
                    notice = notice,
                    typeNotices = ui.typeNotices + (type to SourceNotice(notice, true)),
                )
                return@launch
            }
            val remaining = ui.sources.items.filterNot { it.id == source.id }
            val nextSelected = if (ui.selected?.id == source.id) remaining.firstOrNull() else ui.selected
            val msg = "已解除绑定，已导入的记录与任务会保留。"
            ui = ui.copy(
                busy = false,
                busyType = null,
                sources = ui.sources.copy(items = remaining),
                selected = nextSelected,
                courses = if (type == SourceType.CANVAS) null else ui.courses,
                notice = msg,
                typeNotices = ui.typeNotices + (type to SourceNotice(msg, false)),
            )
            list(autoSelect = false)
        }
    }

    fun courses() {
        val source = ui.selected ?: return
        if (!ui.editing || ui.creating || ui.busy || source.running) return
        ui = ui.copy(busy = true, notice = null, courses = null)
        statusJob?.cancel()
        statusJob = viewModelScope.launch {
            try {
                val result = repository.courses(source)
                ui = ui.copy(busy = false, courses = result)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                ui = ui.copy(busy = false, notice = error.safeMessage())
            }
        }
    }

    fun act(source: Source, action: SourceAction) {
        // 点击与轮询回包可能同帧发生。只能操作用户看到的任务，不能取新任务的 ID 代替。
        if (ui.editing || source != ui.selected || source.config.type.retired) return
        if (action == SourceAction.RETRIEVE && !repository.canStart(source)) return
        change(source, action = action) { repository.act(source, action) }
    }

    fun refresh() {
        val source = ui.selected ?: return
        change(source) { repository.status(source.id) }
    }

    private fun change(
        previous: Source?,
        keepEditor: Boolean = false,
        discover: Boolean = false,
        action: SourceAction? = null,
        targetType: SourceType? = previous?.config?.type,
        successNotice: String? = null,
        operation: suspend () -> Source,
    ) {
        if (ui.busy || ui.listing || previous?.config?.type?.retired == true) return
        files.close()
        statusJob?.cancel()
        val submitting = action == SourceAction.RETRIEVE
        val progress = if (submitting) RetrievalProgress(RetrievalPhase.SUBMITTING, clock.markNow()) else ui.progress
        ui = ui.copy(busy = true, busyType = targetType, notice = null, progress = progress)
        statusJob = viewModelScope.launch {
            val result = try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // 409 不对新任务重放取消。503 也可能已经写入来源状态。
                val unsent = submitting && (failure is ConnectException || failure is HttpConnectTimeoutException)
                // A gateway timeout does not establish whether the upstream accepted the POST.
                val gatewayTimeout = failure is SyncProblem && failure.status == 504 && sourceProblemMessage(failure.code) == null
                val unknown = submitting && !unsent && (failure !is SyncProblem || gatewayTimeout)
                var readFailure: Exception? = null
                val latest = if (previous == null || unsent) null else try {
                    repository.status(previous.id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    readFailure = error
                    null
                }
                // EOF、超时和无法解码的 202 都不能证明未建任务。终态也可能是刚完成的任务。
                val notice = when {
                    unsent -> "未能连接服务器，获取请求未发出。请检查连接后重试。"
                    !unknown -> failure.safeMessage()
                    latest?.running == true -> null
                    else -> (if (gatewayTimeout) "网关超时（HTTP 504）。" else "") +
                        "未能确认服务器是否接受获取，未自动重发。请核对状态和候选。" +
                        (readFailure as? SyncProblem)?.safeMessage().orEmpty()
                }
                val after = when {
                    !submitting || latest?.running == true -> progress
                    unknown -> progress?.stop(RetrievalPhase.UNKNOWN)
                    else -> progress?.stop(RetrievalPhase.FAILED)
                }
                val nextNotices = if (targetType != null && notice != null) {
                    ui.typeNotices + (targetType to SourceNotice(notice, true))
                } else ui.typeNotices
                val next = ui.copy(busy = false, busyType = null, notice = notice, typeNotices = nextNotices, progress = after)
                if (latest != null) {
                    publish(latest, next)
                    if (loadCandidates) preview()
                } else ui = next
                watch(ui.selected)
                return@launch
            }
            if (keepEditor && result.config.local) chat.saved(result)
            val resolvedType = targetType ?: result.config.type
            val nextNotices = if (successNotice != null && !discover) {
                ui.typeNotices + (resolvedType to SourceNotice(successNotice, false))
            } else ui.typeNotices
            val next = ui.copy(
                busy = false,
                busyType = null,
                editing = keepEditor,
                creating = false,
                courses = null,
                typeNotices = nextNotices,
                progress = if (action == SourceAction.CANCEL) progress?.stop(RetrievalPhase.CANCELLED) else progress,
                notice = when {
                    !keepEditor -> null
                    result.config.local -> "范围已保存。"
                    else -> null
                },
            )
            publish(result, next)
            if (discover) {
                ui = ui.copy(busy = true, busyType = resolvedType, notice = "正在读取课程…")
                try {
                    val courses = repository.courses(result)
                    val okMsg = "已读取 ${courses.size} 门课程，可在工作区选择需要同步的课程。"
                    ui = ui.copy(
                        busy = false,
                        busyType = null,
                        courses = courses,
                        notice = null,
                        typeNotices = ui.typeNotices + (resolvedType to SourceNotice(okMsg, false)),
                    )
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    val errMsg = "课程读取失败，" + e.safeMessage()
                    ui = ui.copy(
                        busy = false,
                        busyType = null,
                        notice = errMsg,
                        typeNotices = ui.typeNotices + (resolvedType to SourceNotice(errMsg, true)),
                    )
                }
            } else if (!result.running && loadCandidates) preview()
            watch(result)
        }
    }

    private fun observing() = RetrievalProgress(RetrievalPhase.RUNNING, clock.markNow(), observed = true)

    private fun publish(source: Source, next: SourceState = ui) {
        val items = ui.sources.items
        val rows = if (items.any { it.id == source.id }) items.map { if (it.id == source.id) source else it }
            else items + source
        val switched = ui.selected?.id != source.id
        val prior = next.progress
        ui = next.copy(
            selected = source, sources = ui.sources.copy(items = rows),
            progress = when {
                source.running && prior?.phase == RetrievalPhase.SUBMITTING -> prior.copy(phase = RetrievalPhase.RUNNING)
                source.running && (prior?.active != true || ui.selected?.jobId != source.jobId) -> observing()
                switched -> null
                !source.running && prior?.active == true -> prior.stop(
                    if (source.jobStatus == "FAILED" || source.status == "ERROR") RetrievalPhase.FAILED
                    else RetrievalPhase.ENDED
                )
                else -> prior
            },
            candidates = if (switched) Page(emptyList()) else ui.candidates,
            detail = if (switched) null else ui.detail,
        )
    }

    private suspend fun watch(source: Source?) {
        if (source?.running != true) return
        try {
            while (true) {
                delay(900)
                val latest = repository.status(source.id)
                publish(latest)
                if (!latest.running) {
                    if (loadCandidates) preview()
                    break
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ui = ui.copy(progress = ui.progress?.stop(RetrievalPhase.UNKNOWN),
                notice = ui.notice ?: "状态读取中断，请刷新状态。" + (failure as? SyncProblem)?.safeMessage().orEmpty())
        }
    }

    fun preview(more: Boolean = false) {
        if (ui.busy) return
        val id = ui.selected?.id ?: return
        val cursor = if (more) ui.candidates.next ?: return else null
        loadPreview {
            val page = repository.candidates(id, cursor)
            val rows = if (more) (ui.candidates.items + page.items).distinctBy { it.id } else page.items
            ui = ui.copy(candidates = Page(rows, page.next), detail = null)
        }
    }

    fun detail(item: Candidate) {
        if (ui.busy || item !in ui.candidates.items || item.sourceId != ui.selected?.id) return
        loadPreview {
            val result = repository.detail(item)
            ui = ui.copy(detail = result)
        }
    }

    private fun loadPreview(block: suspend () -> Unit) {
        files.close()
        previewJob?.cancel()
        ui = ui.copy(previewLoading = true, previewError = null)
        previewJob = viewModelScope.launch {
            try {
                block()
                ui = ui.copy(previewLoading = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ui = ui.copy(previewLoading = false, previewError = failure.safeMessage())
            }
        }
    }
}
