package com.kaixu.android.presentation.viewmodel

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaixu.android.data.*
import com.kaixu.core.session.SpaceContext
import com.kaixu.core.session.isTemporarySessionFailure
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.data.datasource.local.sync.Comparison
import com.kaixu.data.datasource.local.sync.ConfirmedResource
import com.kaixu.data.remote.attachmentHistory
import com.kaixu.data.remote.workspaceMembers
import kotlinx.serialization.json.*
import kotlinx.coroutines.channels.Channel
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.data.datasource.remote.*
import com.kaixu.domain.model.workspaces.WorkspaceKind
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal sealed interface AccountData {
    data object Loading : AccountData
    data object Failed : AccountData
    data class Ready(
        val overview: AccountOverview,
        val result: SyncResult? = null,
        val reviews: List<Comparison> = emptyList(),
    ) : AccountData
}

internal sealed interface Content {
    data class Login(val message: String? = null) : Content
    data object Loading : Content
    data object Offline : Content
    data class Devices(val items: List<Device>) : Content
    data object Failed : Content
    data class Directory(val page: ReadPage<ReadWorkspace>) : Content
    data class Details(val workspace: ReadWorkspace, val page: ReadPage<ReadTask>) : Content
    data class Task(val workspace: ReadWorkspace, val task: ReadTask) : Content
}

internal data class WorkspaceState(
    val content: Content = Content.Offline,
    val signedIn: Boolean = false,
    val nested: Boolean = false,
    val filter: DirectoryFilter = DirectoryFilter(),
    val search: String = "",
    val message: String? = null,
    val focus: Focus? = null,
    val user: String? = null,
    val displayName: String? = null,
    val laterPage: Boolean = false,
)

/** 返回路径只持有 ID。任何跳转、重连、前台恢复都重新授权，不回放页面。 */
private enum class Panel { DEVICES }
private data class Target(val root: String? = null, val course: String? = null, val task: String? = null, val panel: Panel? = null) {
    fun parent() = when {
        task != null -> copy(task = null)
        course != null -> copy(course = null)
        else -> Target()
    }
}

internal class WorkspaceViewModel(
    private val auth: SignIn,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val store: SessionStore = SessionStore(),
    private val openAccount: ((SpaceContext) -> LocalDataSources)? = null,
) : ViewModel() {
    private val current = MutableStateFlow(WorkspaceState())
    val state = current.asStateFlow()
    private val accountData = MutableStateFlow<AccountData>(AccountData.Loading)
    val data = accountData.asStateFlow()
    private val accountSyncing = MutableStateFlow(false)
    val isSyncingAccount = accountSyncing.asStateFlow()
    private var syncRequests: Channel<Unit>? = null
    private var syncJob: Job? = null
    private var pendingWrite: CompletableDeferred<SyncResult>? = null
    private var retrySync: Job? = null
    private var active = false
    private var session: OnlineSession?
        get() = store.current
        set(value) { store.current = value }
    private var focus: Focus? = null
    private var message: String? = null
    private var submitting = false
    private var expires = 0L
    private var timer: Job? = null
    private var request: Job? = null
    private var round = 0L
    private var target = Target()
    private val filters = mutableMapOf<String, DirectoryFilter>()
    private val searches = mutableMapOf<String, String>()
    private val filter get() = filters[session?.context?.accountId] ?: DirectoryFilter()

    private var restoring = false
    private var retryRestore = false
    private var periodic: Job? = null

    init {
        if (openAccount != null) restoreSession()
    }

    private fun restoreSession() {
        if (restoring || session != null) return
        restoring = true
        retryRestore = false
        viewModelScope.launch {
            val saved = try {
                auth.restore(++round)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                retryRestore = failure.isTemporarySessionFailure()
                null
            } finally {
                restoring = false
            }
            if (saved != null) activate(saved, now())
            else if (active && retryRestore) {
                show(Content.Login("暂时无法恢复登录，稍后自动重试"))
                val ticket = round
                delay(15_000)
                if (active && ticket == round && retryRestore) restoreSession()
            } else if (active) refresh()
        }
    }

    private fun activate(next: OnlineSession, started: Long) {
        session = next
        val api = next.account
        expires = if (api == null) started + next.lifetimeMs else Long.MAX_VALUE
        show(if (active) Content.Loading else Content.Offline)
        mountAccount(next)
        startPolling()
        timer = viewModelScope.launch {
            // 在线调用由 AccountApi 在 401 时串行刷新。离线时不消耗刷新令牌。
            while (session === next) {
                val remaining = api?.remainingOfflineMs ?: (expires - now())
                if (remaining <= 0) {
                    signOut(expired = true)
                    break
                }
                delay(remaining)
            }
        }
        if (active) refresh() else syncRequests?.trySend(Unit)
    }

    private fun show(content: Content, later: Boolean = false) {
        val directory = content is Content.Directory
        val user = session?.context?.accountId
        current.value = WorkspaceState(
            content = content,
            signedIn = session != null,
            nested = target.root != null || target.panel != null,
            filter = if (directory) filter else DirectoryFilter(),
            search = if (directory) searches[user].orEmpty() else "",
            message = message,
            focus = focus.takeIf { active },
            user = user,
            displayName = session?.account?.displayName ?: session?.displayName,
            laterPage = later,
        )
    }

    private fun invalidate() {
        round++
        request?.cancel()
        request = null
    }

    private fun startPolling() {
        if (!active || syncRequests == null || periodic?.isActive == true) return
        periodic = viewModelScope.launch {
            while (isActive) {
                delay(60_000)
                if (!submitting && !accountSyncing.value) syncAccount()
            }
        }
    }

    fun availability(foregroundAndOnline: Boolean) {
        if (active == foregroundAndOnline) return
        active = foregroundAndOnline
        periodic?.cancel()
        if (active) {
            if (session?.account?.remainingOfflineMs?.let { it <= 0 } == true) signOut(expired = true)
            if (retryRestore) restoreSession() else if (!restoring) refresh()
            startPolling()
        } else {
            if (submitting) message = "提交结果待确认，请重新查看后再操作"
            submitting = false
            invalidate()
            show(Content.Offline)
        }
    }

    fun login(email: String, password: String) = authenticate(email, password, null)
    fun register(email: String, password: String, name: String) = authenticate(email, password, name)

    private fun authenticate(email: String, password: String, name: String?) {
        if (!active || restoring || session != null || current.value.content !is Content.Login) return
        retryRestore = false
        invalidate()
        val generation = round
        val started = now()
        show(Content.Loading)
        request = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val next = if (name == null) auth.login(email, password, generation)
                    else auth.register(email, password, name, generation)
                if (generation != round || !isActive) return@launch
                next.account?.rememberVerified()
                if (generation != round || !isActive) return@launch
                activate(next, started)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (generation == round) show(Content.Login(
                    when ((failure as? SyncProblem)?.status) {
                        401 -> "邮箱或密码不正确，请重新登录"
                        409 -> "此邮箱已注册，请登录"
                        400, 422 -> "请检查邮箱、显示名称和密码格式"
                        429 -> "操作过于频繁，请稍后重试"
                        else -> "认证失败，请检查网络和服务后重试"
                    }
                ))
            }
        }
        request?.start()
    }

    fun signOut(expired: Boolean = false) {
        retryRestore = false
        invalidate()
        periodic?.cancel()
        timer?.cancel()
        timer = null
        val previous = session?.account
        previous?.forget()
        session = null
        pendingWrite?.cancel()
        pendingWrite = null
        syncRequests?.close()
        syncRequests = null
        retrySync?.cancel()
        syncJob?.cancel()
        syncJob = null
        accountSyncing.value = false
        accountData.value = AccountData.Loading
        focus = null
        message = null
        submitting = false
        val logoutRound = round
        if (previous != null && !expired) viewModelScope.launch {
            try {
                previous.logout()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (round == logoutRound && session == null && current.value.content is Content.Login)
                    show(Content.Login("本机已退出，未能确认远端撤销"))
            }
        }
        target = Target()
        show(if (active) Content.Login("会话已过期，请重新登录".takeIf { expired }) else Content.Offline)
    }

    fun search(text: String) {
        val id = session?.context?.accountId ?: return
        if (current.value.content !is Content.Directory || text.length > 120) return
        searches[id] = text
        current.value = current.value.copy(search = text)
    }

    fun applyFilter(value: DirectoryFilter) {
        val id = session?.context?.accountId ?: return
        if (current.value.content !is Content.Directory) return
        filters[id] = value.copy(query = value.query.trim())
        refresh()
    }

    fun openWorkspace(id: String) {
        val directory = current.value.content as? Content.Directory ?: return
        if (directory.page.items.any { it.space.id == id }) read(Target(id))
    }

    fun openCourse() {
        val details = current.value.content as? Content.Details ?: return
        val course = details.workspace.space.linkedCourseId ?: return
        read(target.copy(course = course))
    }

    fun openTask(id: String) {
        val details = current.value.content as? Content.Details ?: return
        if (details.page.items.any { it.id == id }) read(target.copy(task = id))
    }

    fun next() {
        val cursor = when (val content = current.value.content) {
            is Content.Directory -> content.page.next
            is Content.Details -> content.page.next
            else -> null
        }
        if (cursor != null) read(target, cursor)
    }

    fun back() {
        if (submitting) return
        message = null
        if (active) read(target.parent()) else {
            target = target.parent()
            show(Content.Offline)
        }
    }
    fun refresh() {
        if (!submitting) {
            syncAccount()
            read(target)
        }
    }

    private fun activeApi() = requireNotNull(session?.account).also { check(active) }

    suspend fun members(id: String): List<String> {
        val api = activeApi()
        return workspaceMembers(id) { api.call(it) }.getValue("items").jsonArray.map {
            val member = it.jsonObject
            member.text("displayName") + if (member.text("role") == "OWNER") " · 所有者" else ""
        }
    }

    suspend fun candidates(): List<JsonObject> {
        val api = activeApi()
        return listOf("PENDING", "NEEDS_REVIEW").flatMap { status ->
            api.call("/candidates?status=$status&limit=20").getValue("items").jsonArray.map { it.jsonObject }
        }.filter { it.text("type") != "FIELD_CHANGE" && it.text("sourceType") != "QQ" }
    }

    suspend fun download(row: ConfirmedResource): Pair<String, ByteArray> {
        val api = activeApi()
        val sync = requireNotNull((accountData.value as AccountData.Ready).overview.sources.sync)
        val space = row.resource.workspaceId
        return sync.resourceRequest(AndroidSyncRemote(api), space) {
            check(sync.resourceScopes.value[space]?.records?.get(row.resource.id) == row)
            val history = api.call("/resources/${row.resource.id}/attachments").attachmentHistory()
            val current = history.single { it.current && it.id == row.currentAttachmentId }
            current.file.originalName to api.download(current.id, current.file)
        }.also { check(activeApi() === api) }
    }

    fun perform(action: Action) {
        val owner = session ?: return
        val api = owner.account ?: return
        if (!active || submitting || current.value.content == Content.Loading) return
        if (action is Action.Start && focus?.status in setOf("ACTIVE", "PAUSED")) return
        invalidate()
        val ticket = round
        submitting = true
        message = null
        show(Content.Loading)
        request = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val id = when (action) {
                    is Action.Remote -> api.submit(action)
                    is Action.Write -> {
                        val ready = accountData.value as? AccountData.Ready ?: throw SyncProblem(409, null)
                        val saved = ready.overview.submit(action)
                        currentCoroutineContext().ensureActive()
                        // 在线详情按服务器 ID 重读，等已有同步队列提交后再跳转。
                        val receipt = CompletableDeferred<SyncResult>()
                        pendingWrite = receipt
                        syncAccount()
                        when (receipt.await()) {
                            SyncResult.COMPLETE, SyncResult.REVOKED -> saved
                            SyncResult.NEED_LOGIN -> return@launch signOut(expired = true)
                            SyncResult.UNAVAILABLE -> throw SyncProblem(503, null)
                            else -> throw SyncProblem(409, null)
                        }
                    }
                }
                if (ticket != round || owner !== session || !isActive) return@launch
                when (action) {
                    is Action.Create -> target = target.copy(task = requireNotNull(id))
                    is Action.Review -> message = if (action.taskTitle == null) "已忽略候选" else "已创建独立任务"
                    is Action.Paste -> message = "已保存至候选列表"
                    is Action.Start -> focus = api.focus(requireNotNull(id))
                    is Action.ChangeFocus -> focus = api.focus(action.focus.id)
                    is Action.Revoke -> if (action.device.current) return@launch signOut(expired = true)
                    Action.Devices -> target = Target(panel = Panel.DEVICES)
                    else -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (ticket != round || owner !== session || !isActive) return@launch
                message = when ((failure as? SyncProblem)?.status) {
                    401 -> return@launch signOut(expired = true)
                    403, 404 -> {
                        target = Target()
                        "记录已不可访问，请检查权限"
                    }
                    409 -> "存在版本或状态冲突，请核对最新记录后再提交"
                    400, 422 -> "输入不符合要求，请检查后再提交"
                    429 -> "操作过于频繁，请稍后再试"
                    503 -> "已保存在本机，联网后会继续同步"
                    else -> if (failure is IllegalArgumentException) "请检查输入和工作区权限"
                        else "提交结果待确认，请重新查看后再操作"
                }
            }
            if (ticket == round && owner === session && isActive) {
                if (message != null && (action is Action.Start || action is Action.ChangeFocus))
                    message = "专注操作未确认，请检查网络与任务状态"
                submitting = false
                if (action is Action.Remote) syncAccount()
                read(target)
            }
        }
        request?.start()
    }

    fun syncAccount() {
        if (active) syncRequests?.trySend(Unit)
    }

    fun resolve(review: Comparison, retry: Boolean) {
        val snapshot = accountData.value as? AccountData.Ready ?: return
        if (!active || review !in snapshot.reviews || accountSyncing.value) return
        val owner = session ?: return
        viewModelScope.launch {
            try {
                requireNotNull(snapshot.overview.sources.sync).resolve(review, retry)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 版本或权限已改变时，重新取得两端的最新对比。
                if (session === owner) syncAccount()
            }
        }
    }

    // 一次登录只挂载一个账号库。合并重复请求，保持已挂载视图不闪烁，并自动推送本地写入到云端。
    private fun mountAccount(owner: OnlineSession) {
        val open = openAccount ?: return
        val api = owner.account ?: return
        val requests = Channel<Unit>(Channel.CONFLATED)
        syncRequests = requests
        syncJob = viewModelScope.launch {
            var sources: LocalDataSources? = null
            var overview: AccountOverview? = null
            var outboxWatcher: Job? = null
            val remote = AndroidSyncRemote(api)
            try {
                for (request in requests) {
                    if (session !== owner || (!active && overview != null)) continue
                    val receipt = pendingWrite
                    pendingWrite = null
                    retrySync?.cancel()
                    accountSyncing.value = true
                    try {
                        val local = sources ?: open(owner.context).also { opened ->
                            sources = opened
                            outboxWatcher = launch {
                                requireNotNull(opened.sync).requests.collect {
                                    if (!submitting) {
                                        delay(180)
                                        requests.trySend(Unit)
                                    }
                                }
                            }
                        }
                        val sync = requireNotNull(local.sync)
                        val mounted = overview ?: AccountOverview(local).also {
                            // 先挂载已验证身份对应的数据库，首次下载期间也能离线录入。
                            local.tasks.listTasks()
                            if (session !== owner) return@launch
                            overview = it
                            accountData.value = AccountData.Ready(it)
                        }
                        if (!active) continue
                        val result = withContext(Dispatchers.IO) {
                            sync.synchronize(remote, limit = 200)
                        }
                        if (session !== owner) break
                        if (result == SyncResult.NEED_LOGIN) return@launch signOut(expired = true)
                        val reviews = sync.comparisons()
                        if (session === owner) accountData.value = AccountData.Ready(mounted, result, reviews)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (session === owner) {
                            accountData.value = overview?.let { AccountData.Ready(it, SyncResult.UNAVAILABLE) }
                                ?: AccountData.Failed
                        }
                    } finally {
                        receipt?.complete((accountData.value as? AccountData.Ready)?.result ?: SyncResult.UNAVAILABLE)
                        if (session === owner) accountSyncing.value = false
                    }
                    if (session === owner && (accountData.value as? AccountData.Ready)?.result == SyncResult.UNAVAILABLE) {
                        retrySync = launch {
                            delay(30_000)
                            if (active && session === owner) requests.trySend(Unit)
                        }
                    }
                }
            } finally {
                outboxWatcher?.cancel()
                if (session === owner) accountSyncing.value = false
                sources?.let { local -> withContext(NonCancellable + Dispatchers.IO) { local.close() } }
            }
        }
    }

    fun poll() {
        if (!active || submitting || request?.isActive == true || session == null ||
            current.value.laterPage || current.value.content == Content.Failed) return
        read(target, background = true)
    }

    private fun read(destination: Target, cursor: String? = null, background: Boolean = false) {
        if (!active) return
        val owner = session ?: return show(Content.Login())
        if (now() >= expires) return signOut(expired = true)
        invalidate()
        val ticket = round
        target = destination
        if (!background) show(Content.Loading)
        request = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = when (destination.panel) {
                    Panel.DEVICES -> Content.Devices(requireNotNull(owner.account).devices())
                    null -> owner.reads.load(destination, cursor)
                }
                if (ticket != round || owner !== session || !isActive) return@launch
                if (now() >= expires) return@launch signOut(expired = true)
                val previous = current.value.content
                if (background && result is Content.Task && previous is Content.Task &&
                    result.task.version != previous.task.version) {
                    message = "任务已在其他设备修改，请刷新核对后再提交"
                    show(previous.copy(workspace = result.workspace))
                    return@launch
                }
                // 关联在进入课程或其子页时已改变，只保留项目本次返回的投影。
                if (destination.course != null && result is Content.Details &&
                    result.workspace.space.id == destination.root) {
                    target = Target(destination.root)
                    show(result)
                } else show(result, cursor != null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (ticket != round || owner !== session || !isActive) return@launch
                when ((failure as? SyncProblem)?.status) {
                    401 -> signOut(expired = true)
                    403, 404 -> {
                        // 四个 GET 均不能证明范围撤权。丢弃返回路径和游标，首页失败不循环。
                        if (destination.root != null || cursor != null) read(Target())
                        else show(Content.Failed)
                    }
                    else -> {
                        // 短暂网络故障不卸载当前工作区。权限变化仍按上面的分支处理。
                        val transient = failure is java.io.IOException ||
                            (failure is SyncProblem && failure.status in 500..599)
                        if (!background || !transient) show(Content.Failed)
                    }
                }
            }
        }
        request?.start()
    }

    private suspend fun WorkspaceReads.load(path: Target, cursor: String?): Content {
        val root = path.root ?: return Content.Directory(directory(filter, cursor))
        val parent = workspace(root)
        currentCoroutineContext().ensureActive()
        val space = when {
            path.course == null -> parent
            parent.space.linkedCourseId != path.course -> return Content.Details(parent, tasks(root, null))
            else -> workspace(path.course).also { require(it.space.kind == WorkspaceKind.COURSE) }
        }
        currentCoroutineContext().ensureActive()
        val id = space.space.id
        return if (path.task == null) Content.Details(space, tasks(id, cursor))
        else Content.Task(space, task(id, path.task))
    }
}
