package com.kaixu.desktop.presentation.viewmodel.sources

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.sync.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal fun sourceMessage(code: String?, http: Int? = null): String = when (code) {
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
    "JOB_CHANGED" -> "原任务已结束或更换，请核对最新状态。"
    "INVALID_CURSOR" -> "列表已变化，请重新刷新。"
    else -> when (http) {
        401 -> "登录已过期，请前往设置重新登录。"
        403 -> "当前账号没有操作权限，请核对授权。"
        404 -> "记录不可用，请刷新列表。"
        400, 422 -> "请核对来源账号和范围后重试。"
        429 -> "操作过于频繁，请稍后重试。"
        else -> "无法完成操作，请检查连接并刷新后重试。"
    }
}

internal fun Exception.safeMessage() = (this as? SyncProblem).let { sourceMessage(it?.code, it?.status) }

internal data class SourceState(
    val sources: Page<Source> = Page(emptyList()),
    val selected: Source? = null,
    val listing: Boolean = false,
    val listError: String? = null,
    val busy: Boolean = false,
    val editing: Boolean = false,
    val creating: Boolean = false,
    val notice: String? = null,
    val courses: List<Course>? = null,
    val candidates: Page<Candidate> = Page(emptyList()),
    val detail: Candidate? = null,
    val previewLoading: Boolean = false,
    val previewError: String? = null,
)

internal class SourceViewModel(private val repository: SourceRepository) : ViewModel() {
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

    fun list(more: Boolean = false) {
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
                if (!more) {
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
        chat.close()
        statusJob?.cancel()
        previewJob?.cancel()
        ui = SourceState(sources = ui.sources, selected = source, listing = ui.listing, listError = ui.listError)
        if (source != null) {
            preview()
            watch(source)
        }
    }

    fun edit(create: Boolean) {
        if (ui.busy || ui.listing) return
        chat.close()
        ui = ui.copy(editing = true, creating = create, notice = null, courses = null)
    }

    fun closeEditor() {
        if (ui.busy) return
        chat.close()
        ui = ui.copy(editing = false, creating = false, notice = null, courses = null)
    }

    fun save(config: SourceConfig) {
        if (!ui.editing) return
        val previous = if (ui.creating) null else ui.selected ?: return
        if (config.local && (config != chat.state.value.config(config.name) || chat.state.value.busy)) return
        change(previous, keepEditor = config.local) { repository.save(config, previous) }
    }

    fun updateCredential(config: SourceConfig, value: String) {
        if (!ui.editing || ui.busy) return
        val previous = if (ui.creating) null else ui.selected ?: return
        ui = ui.copy(courses = null)
        change(previous, keepEditor = true) { repository.save(previous?.config ?: config, previous, value) }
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
        if (ui.editing || source != ui.selected) return
        change(source) { repository.act(source, action) }
    }

    fun refresh() {
        val source = ui.selected ?: return
        change(source) { repository.status(source.id) }
    }

    private fun change(previous: Source?, keepEditor: Boolean = false, operation: suspend () -> Source) {
        if (ui.busy || ui.listing) return
        statusJob?.cancel()
        ui = ui.copy(busy = true, notice = null)
        statusJob = viewModelScope.launch {
            val result = try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // 409 不对新任务重放取消。503 也可能已经写入来源状态。
                val latest = if (previous == null) null else try {
                    repository.status(previous.id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) { null }
                ui = ui.copy(busy = false, notice = failure.safeMessage())
                if (latest != null) {
                    publish(latest)
                    preview()
                }
                watch(ui.selected)
                return@launch
            }
            if (keepEditor && result.config.local) chat.saved(result)
            ui = ui.copy(busy = false, editing = keepEditor, creating = false, courses = null,
                notice = when {
                    !keepEditor -> null
                    result.config.local -> "范围已保存。"
                    else -> "令牌已提交。请获取课程并保存范围。"
                })
            publish(result)
            if (!result.running) preview()
            watch(result)
        }
    }

    private fun publish(source: Source) {
        val items = ui.sources.items
        val rows = if (items.any { it.id == source.id }) items.map { if (it.id == source.id) source else it }
            else items + source
        val switched = ui.selected?.id != source.id
        ui = ui.copy(
            selected = source, sources = ui.sources.copy(items = rows),
            candidates = if (switched) Page(emptyList()) else ui.candidates,
            detail = if (switched) null else ui.detail,
        )
    }

    private fun watch(source: Source?) {
        if (source?.running != true) return
        statusJob = viewModelScope.launch {
            try {
                while (true) {
                    delay(900)
                    val latest = repository.status(source.id)
                    publish(latest)
                    if (!latest.running) {
                        preview()
                        break
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ui = ui.copy(notice = failure.safeMessage())
            }
        }
    }

    fun preview(more: Boolean = false) {
        val id = ui.selected?.id ?: return
        val cursor = if (more) ui.candidates.next ?: return else null
        loadPreview {
            val page = repository.candidates(id, cursor)
            val rows = if (more) (ui.candidates.items + page.items).distinctBy { it.id } else page.items
            ui = ui.copy(candidates = Page(rows, page.next), detail = null)
        }
    }

    fun detail(item: Candidate) {
        if (item.sourceId != ui.selected?.id) return
        loadPreview {
            val result = repository.detail(item)
            ui = ui.copy(detail = result)
        }
    }

    private fun loadPreview(block: suspend () -> Unit) {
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
