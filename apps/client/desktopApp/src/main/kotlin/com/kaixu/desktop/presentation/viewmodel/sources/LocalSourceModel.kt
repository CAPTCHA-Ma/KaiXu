package com.kaixu.desktop.presentation.viewmodel.sources

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.sync.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class LocalState(
    val account: String? = null,
    val source: Source? = null,
    val groups: Page<Group>? = null,
    val group: Group? = null,
    val groupQuery: String = "",
    val localGroupSearch: Boolean = false,
    val query: String = "",
    val members: Page<GroupMember>? = null,
    val selected: Set<String> = emptySet(),
    val days: String = "7",
    val filter: MessageFilter? = null,
    val messages: Page<LocalMessage>? = null,
    val checked: Map<String, MessageDraft> = emptyMap(),
    val receipts: Map<Pair<String, String>, FileState> = emptyMap(),
    val auto: Boolean = false,
    val confirming: Boolean = false,
    val busy: Boolean = false,
    val notice: String? = null,
) {
    val ready get() = account != null && (source == null || source.config.account == account)
    val canConfirm get() = saved && !busy && checked.size in 1..200 && checked.values.all { it.valid }
    fun config(name: String) = if (ready && group != null && selected.isNotEmpty() && validDays)
        SourceConfig(SourceType.WECHAT, account!!, name.trim(), listOf(group.id), selected.sorted(), days.toInt()) else null
    val saved get() = source != null && config(source.config.name)?.let {
        it == source.config.copy(memberIds = source.config.memberIds.sorted())
    } == true
    val validDays get() = days.length in 1..2 && days.all { it in '0'..'9' } && days.toIntOrNull() in 1..90

    fun clearPreview() = copy(filter = null, messages = null, checked = emptyMap(), receipts = emptyMap(),
        auto = false, confirming = false, busy = false, notice = null)
}

private fun Exception.localError(): String {
    val code = (this as? SyncProblem)?.code
    return when (code) {
        "SOURCE_NOT_CONFIGURED" -> "$code · 请检查本机桥接和接收目录配置。"
        "SOURCE_SCOPE_MISMATCH" -> "$code · 账号或群范围已变，请刷新本机状态并重新选择。"
        "CANCELLED" -> "本机操作已取消。"
        "VALIDATION_FAILED" -> "请检查本机筛选条件或刷新后重试。"
        "SOURCE_AUTH_FAILED" -> "$code · 请核对本机账号和微信导出授权。"
        "SOURCE_BLOCKED" -> "$code · 授权数据不可读或下载控件受限，请检查授权。"
        "SOURCE_LIMIT_EXCEEDED" -> sourceMessage(code)
        else -> "SOURCE_UNAVAILABLE · 请检查本机桥接是否启动，稍后重试。"
    }
}

internal class LocalSourceModel(
    private val scope: CoroutineScope,
    private val repository: SourceRepository,
    private val knownIds: () -> Set<String>,
    private val onSynced: (Source, String) -> Unit,
) {
    private val mutable = MutableStateFlow(LocalState())
    val state = mutable.asStateFlow()
    private var ui: LocalState
        get() = mutable.value
        set(value) { mutable.value = value }
    private var request: Job? = null
    private var retryKey: UUID? = null
    private val seen = mutableSetOf<String>()

    private fun replace(next: LocalState) {
        request?.cancel()
        if (next.checked.isEmpty()) retryKey = null
        if (next.source?.id != ui.source?.id) seen.clear()
        ui = next
    }

    fun close() = replace(LocalState())

    fun cancel() {
        replace(ui.copy(busy = false, confirming = false, notice = "已取消本机操作。已提交的结果请刷新候选核对。",
            receipts = ui.receipts.filterValues { it != FileState.RECEIVING }))
    }

    private fun load(sync: Boolean = false, block: suspend () -> Unit) {
        request?.cancel()
        ui = ui.copy(busy = true, notice = null, confirming = false)
        request = scope.launch {
            try {
                block()
                ensureActive()
                ui = ui.copy(busy = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                val notice = when {
                    !sync -> error.localError()
                    error is IllegalArgumentException -> "记录含无效的标识、标题或附件信息，请取消勾选并重新核对。"
                    else -> error.safeMessage()
                }
                if ((error as? SyncProblem)?.code in setOf("SOURCE_AUTH_FAILED", "SOURCE_SCOPE_MISMATCH") && !sync) {
                    ui = LocalState(source = ui.source, notice = notice)
                } else ui = ui.copy(busy = false, notice = notice,
                    receipts = ui.receipts.mapValues { if (it.value == FileState.RECEIVING) FileState.FAILED else it.value })
            }
        }
    }

    fun open(previous: Source?) {
        if (previous != null && (!previous.config.local || previous.isTest || previous.revoked ||
                previous.paused || previous.running)) return
        replace(LocalState(source = previous))
        load {
            val account = repository.local { status() }
            if (previous != null && previous.config.account != account) throw SyncProblem(401, "SOURCE_AUTH_FAILED")
            ui = ui.copy(account = account)
            fetchGroups(account, null)
        }
    }

    private suspend fun fetchGroups(account: String, cursor: String?) {
        val query = ui.groupQuery.trim()
        var localOnly = cursor != null && ui.localGroupSearch
        val page = try {
            repository.local { groups(account, cursor, if (localOnly) "" else query) }
        } catch (problem: SyncProblem) {
            // 旧版禁止额外字段。只在带查询的首页遇到参数错误时降级，不能混用签名游标或吞掉授权错误。
            if (cursor != null || query.isEmpty() || problem.status !in setOf(400, 422) ||
                problem.code != "VALIDATION_FAILED") throw problem
            localOnly = true
            repository.local { groups(account, null) }
        }
        val rows = if (cursor == null) emptyList() else ui.groups?.items.orEmpty()
        val matches = page.items.filter { it.matches(query) }
        ui = ui.copy(groups = Page((rows + matches).distinctBy { it.id }, page.next), localGroupSearch = localOnly)
    }

    fun groupQuery(value: String) {
        if (!ui.ready || ui.groupQuery == value) return
        replace(LocalState(ui.account, ui.source, groupQuery = value.take(256)))
        if (value.isBlank()) searchGroups()
    }

    fun searchGroups() {
        val account = ui.account ?: return
        if (ui.busy) return
        replace(LocalState(account, ui.source, groupQuery = ui.groupQuery))
        load { fetchGroups(account, null) }
    }

    fun moreGroups() {
        val account = ui.account ?: return
        val cursor = ui.groups?.next ?: return
        if (!ui.busy) load { fetchGroups(account, cursor) }
    }

    fun saved(source: Source) {
        replace(ui.clearPreview().copy(source = source))
    }

    fun choose(group: Group, initial: Set<String>? = null) {
        if (!ui.ready || group !in ui.groups?.items.orEmpty()) return
        val saved = ui.source?.config?.takeIf { it.range.singleOrNull() == group.id }
        replace(LocalState(ui.account, ui.source, ui.groups, group,
            groupQuery = ui.groupQuery, localGroupSearch = ui.localGroupSearch,
            selected = initial ?: saved?.memberIds.orEmpty().toSet(), days = saved?.days?.toString() ?: "7"))
        search()
    }

    fun query(value: String) {
        if (value == ui.query) return
        replace(ui.clearPreview().copy(query = value, members = null))
    }

    fun search(more: Boolean = false) {
        val account = ui.account ?: return
        val group = ui.group ?: return
        val cursor = if (more) ui.members?.next ?: return else null
        val query = ui.query.trim()
        load {
            val page = repository.local { members(account, group.id, query, cursor) }
            val rows = if (more) ui.members?.items.orEmpty() else emptyList()
            ui = ui.copy(members = Page((rows + page.items.filter { it.matches(query) }).distinctBy { it.id }, page.next))
        }
    }

    fun member(id: String) {
        if (id !in ui.selected && (ui.selected.size >= 200 || ui.members?.items?.any { it.id == id } != true)) return
        replace(ui.clearPreview().copy(selected = ui.selected.toggle(id)))
    }

    fun days(value: String) {
        if (value != ui.days) replace(ui.clearPreview().copy(days = value))
    }

    fun preview(more: Boolean = false) {
        val source = ui.source ?: return
        val group = ui.group ?: return
        if (!ui.saved) return
        val cursor = if (more) ui.messages?.next ?: return else null
        val filter = if (more) ui.filter ?: return else MessageFilter(source, group.id, ui.selected, ui.days.toInt())
        if (!more) replace(ui.clearPreview())
        load {
            val result = repository.local { messages(filter, cursor) }
            val rows = ui.messages?.items.orEmpty() + result.items.filter { filter.contains(it) }
            ui = ui.copy(filter = filter, messages = Page(rows.distinctBy { it.id }, result.next))
        }
    }

    fun check(row: LocalMessage) {
        if (ui.busy || row !in ui.messages?.items.orEmpty()) return
        if (row.id !in ui.checked && ui.checked.size >= 200) return
        retryKey = null
        val next = if (row.id in ui.checked) ui.checked - row.id else ui.checked + (row.id to row.draft())
        ui = ui.copy(checked = next, confirming = false, notice = null)
    }

    fun edit(id: String, value: MessageDraft) {
        if (ui.busy || id !in ui.checked || ui.checked[id] == value) return
        retryKey = null
        ui = ui.copy(checked = ui.checked + (id to value), confirming = false, notice = null)
    }

    fun auto(enabled: Boolean) {
        if (ui.source?.config?.type == SourceType.WECHAT && !ui.busy) ui = ui.copy(auto = enabled)
    }

    fun receive(row: LocalMessage, file: LocalFile) {
        val filter = ui.filter ?: return
        if (ui.busy || row !in ui.messages?.items.orEmpty() || !filter.contains(row) || file !in row.files) return
        val key = row.id to file.id
        if (!safeFileName(file.name) || file.size < 0 || row.files.count { it.id == file.id } != 1) {
            ui = ui.copy(receipts = ui.receipts + (key to FileState.INVALID))
            return
        }
        ui = ui.copy(receipts = ui.receipts + (key to FileState.RECEIVING))
        val auto = ui.auto
        load {
            val result = repository.local { receive(filter, row, file, auto) }
            ui = ui.copy(receipts = ui.receipts + (key to result))
        }
    }

    fun confirm(show: Boolean) {
        if (!ui.busy) ui = ui.copy(confirming = show && ui.canConfirm && repository.secureSources)
    }

    fun sync() {
        val source = ui.source ?: return
        val filter = ui.filter ?: return
        if (!ui.confirming || !ui.canConfirm) return
        val checked = ui.checked
        val rows = ui.messages?.items.orEmpty().filter { it.id in checked }
        if (rows.size != checked.size) return
        val key = retryKey ?: UUID.randomUUID().also { retryKey = it }
        load(sync = true) {
            val ids = repository.syncSelected(source, filter, rows, checked, key)
            retryKey = null
            seen += knownIds()
            val duplicates = ids.count { !seen.add(it) }
            val summary = "已导入 ${ids.size} 条 · 已知重复 $duplicates 条（按候选 ID 核对）"
            ui = ui.copy(checked = emptyMap(), notice = summary)
            onSynced(source, summary)
        }
    }
}

private fun Set<String>.toggle(id: String) = if (id in this) this - id else this + id
