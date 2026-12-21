package com.kaixu.desktop.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.desktop.sync.DesktopApi
import com.kaixu.desktop.sync.DesktopSession
import com.kaixu.desktop.sync.SourceRepository
import com.kaixu.desktop.sync.ChatInbox
import com.kaixu.desktop.sync.ChatPreferences
import com.kaixu.desktop.sync.CanvasCourseCache
import com.kaixu.desktop.sync.FeedAccess
import com.kaixu.desktop.sync.FeedFiles
import com.kaixu.desktop.sync.FeedStore
import com.kaixu.desktop.sync.DesktopFeeds
import com.kaixu.desktop.sync.ResourceClient
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.desktop.sync.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.room.useReaderConnection
import com.kaixu.app.di.AppGraph
import com.kaixu.core.session.SpaceContext
import com.kaixu.core.session.isTemporarySessionFailure
import com.kaixu.core.session.SpaceMode
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.defaultDesktopDatabaseFile
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AccountStatus(
    val signingIn: Boolean = false,
    val error: String? = null,
    val syncing: Boolean = false,
    val result: SyncResult? = null,
    val displayName: String? = null,
)

data class WorkspaceMemberItem(
    val membershipId: String,
    val userId: String,
    val displayName: String,
    val role: String,
    val joinedAt: String? = null,
)

data class WorkspaceInvitationItem(
    val invitationId: String,
    val expiresAt: String,
    val issuedToken: String? = null,
)

data class WorkspaceSharingPreview(
    val workspaceId: String,
    val baseVersion: Long,
    val revision: String,
    val taskTitles: List<String>,
    val events: List<String> = emptyList(),
    val resources: List<String> = emptyList(),
    val files: List<String> = emptyList(),
)

class WorkspaceCollaborationException(message: String) : IllegalStateException(message)

sealed interface DesktopSpaceState {
    data object Switching : DesktopSpaceState
    data object Failed : DesktopSpaceState
    data object Closed : DesktopSpaceState
}

/** 本地空间可以先于认证完成挂载，在线服务就绪后一起通知当前界面。 */
internal class DesktopOnlineServices(val resources: ResourceClient, val feeds: DesktopFeeds?)

/** 一个挂载独占导航 ViewModel、后台订阅、依赖图及数据库。 */
class DesktopSpace internal constructor(val sources: LocalDataSources) : DesktopSpaceState, ViewModelStoreOwner {
    val context = sources.context
    val graph = AppGraph(sources)
    override val viewModelStore = ViewModelStore()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val chatInbox = MutableStateFlow<ChatInbox?>(null)
    internal var chatPreferences: ChatPreferences? = null
    internal var online by mutableStateOf<DesktopOnlineServices?>(null)
    internal var courseCache = CanvasCourseCache()
    internal var invalidChatSettings = false
    internal var accountDisplayName: String? = null

    internal fun invalidate() {
        online?.feeds?.close()
        online = null
        sources.invalidate()
        scope.cancel()
        viewModelStore.clear()
    }
}

/**
 * sessionEvents 由认证模块注入。每次登录/重绑发已核验的服务端 UUID，显式退出发 null。
 * 不使用可合并同值的登录状态来表示重登，不接收邮箱、昵称、凭据或未认证的输入。
 */
class DesktopAppContainer private constructor(
    sessionEvents: Flow<String?>,
    private val root: File,
    private val client: DesktopApi,
) : ViewModel() {
    constructor(
        sessionEvents: Flow<String?> = emptyFlow(),
        root: File = defaultDesktopDatabaseFile().parentFile.parentFile,
    ) : this(sessionEvents, root, DesktopApi())

    internal constructor(root: File, api: DesktopApi) : this(emptyFlow(), root, api)

    private data class Request(val userId: String?, val generation: Long)
    internal val localResourceDirectory = root.resolve("local/resources")
    private val requests = Channel<Request>(Channel.CONFLATED)
    private val current = MutableStateFlow<DesktopSpaceState>(DesktopSpaceState.Switching)
    val state = current.asStateFlow()
    private var latest = Request(null, 0)
    private var session: DesktopSession? = null
    private val account = MutableStateFlow(AccountStatus())
    val accountStatus = account.asStateFlow()

    private val credentials = client.credentials(root)
    private val resumeFile = root.resolve("last-verified-account")
    private val pendingDisplayNames = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun login(email: String, password: String, displayName: String? = null) {
        val space = current.value as? DesktopSpace ?: return
        if (account.value.signingIn) return
        account.value = account.value.copy(signingIn = true, error = null)
        space.scope.launch {
            try {
                val confirmed = client.login(email, password, displayName)
                val resolvedName = confirmed.displayName
                    ?: displayName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: email.trim().substringBefore('@').takeIf { it.isNotEmpty() }
                if (resolvedName != null) {
                    pendingDisplayNames[confirmed.account] = resolvedName
                }
                publishIfCurrent(space) {
                    val previous = session
                    resumeFile.writeText(confirmed.account)
                    confirmed.remember(credentials)
                    session = confirmed
                    switchTo(confirmed.account)
                    if (previous != null) revokeSession(previous)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = when {
                    (error as? SyncProblem)?.code == "EMAIL_ALREADY_REGISTERED" -> "邮箱已注册，请切换到登录或更换邮箱。"
                    displayName != null -> "注册未确认，请检查输入和网络，或尝试登录。"
                    else -> "登录失败，请检查账号和服务连接。"
                }
                publishIfCurrent(space) {
                    account.value = account.value.copy(signingIn = false, error = message)
                }
            }
        }
    }

    fun logout() {
        if (runCatching { credentials?.clear() }.isFailure) {
            account.value = account.value.copy(error = "无法清除本机登录凭据，请重试退出。")
            return
        }
        if (resumeFile.exists() && !resumeFile.delete()) {
            account.value = account.value.copy(error = "无法清除本机登录标记，请检查目录权限后重试退出。")
            return
        }
        val previous = session
        session = null
        switchTo(null)
        if (previous != null) revokeSession(previous)
    }

    private fun revokeSession(previous: DesktopSession) {
        val target = latest
        viewModelScope.launch {
            try {
                previous.logout()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isLatest(target) && target.userId == null) {
                    account.value = AccountStatus(error = "已退出本机，未能确认服务器会话已撤销。")
                }
            }
        }
    }

    private fun connect(space: DesktopSpace) {
        val sync = space.sources.sync ?: return
        val remote = session?.takeIf { it.account == space.context.accountId } ?: return
        fun mounted() = current.value === space && session === remote
        val workspaceFeeds = space.chatPreferences?.takeUnless { space.invalidChatSettings }?.let { prefs ->
            val directory = root.resolve("accounts/${remote.account}")
            space.courseCache = CanvasCourseCache(remote.account, directory.resolve("canvas-courses.dat"))
            val repo = remote.sourceRepository(space.courseCache, ::mounted)
            val feeds = DesktopFeeds(space.scope, prefs, repo,
                FeedStore(directory.resolve("feeds"), remote.account), directory.resolve("chat-inbox"),
                space.chatInbox, ::mounted,
                granted = { sync.resourceScopes.value[it]?.workspace?.status == WorkspaceStatus.ACTIVE },
                sync = sync::request,
                saveLocation = { eventId, location ->
                    // 候选在服务端创建。先拉取正式事件，再按返回的 ID 补齐本机地点。
                    check(mounted())
                    if (space.sources.fixedEvents.findEventById(eventId) == null) sync.synchronize(remote)
                    check(mounted())
                    space.sources.saveCandidateLocation(eventId, location)
                },
                files = FeedFiles(repo, { id, upload, valid ->
                    ResourceClient(space.sources, remote) {
                        mounted() && valid() && sync.resourceScopes.value[id]?.writable == true
                    }.upload(id, upload)
                }),
                background = { java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow == null })
            space.scope.launch {
                sync.resourceScopes.collect { scopes ->
                    feeds.permissions(scopes.filterValues { it.workspace.status == WorkspaceStatus.ACTIVE }
                        .mapValues { (_, grant) -> FeedAccess(grant.workspace.name,
                            "CREATE_TASK" in grant.workspace.allowedActions.orEmpty(), grant.writable) })
                }
            }
            feeds
        }
        space.online = DesktopOnlineServices(ResourceClient(space.sources, remote, ::mounted), workspaceFeeds)
        space.scope.launch {
            sync.requests.collect {
                delay(250)
                publishIfCurrent(space) { account.value = account.value.copy(syncing = true) }
                val result = sync.synchronize(remote)
                if (result == SyncResult.NEED_LOGIN) {
                    publishIfCurrent(space) {
                        session = null
                        switchTo(remote.account)
                        account.value = AccountStatus(result = SyncResult.NEED_LOGIN)
                    }
                    return@collect
                }
                // 即使撤权后另一范围读取失败，也要移除仓储内的旧任务快照。
                try {
                    space.graph.fixedEventUseCases.refresh()
                    space.graph.taskUseCases.refresh()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    publishIfCurrent(space) {
                        account.value = account.value.copy(syncing = false, result = SyncResult.UNAVAILABLE)
                    }
                    return@collect
                }
                publishIfCurrent(space) {
                    account.value = account.value.copy(syncing = false, result = result)
                    space.graph.localRevision.notifyChanged()
                }
            }
        }
        space.scope.launch {
            while (true) {
                sync.request()
                delay(60_000)
            }
        }
    }

    fun synchronize() {
        val space = current.value as? DesktopSpace ?: return
        if (space.context.accountId != null && !hasOnlineSession) {
            account.value = account.value.copy(result = SyncResult.NEED_LOGIN)
            return
        }
        space.sources.sync?.request()
    }

    internal fun chatInbox(sources: LocalDataSources) =
        (current.value as? DesktopSpace)?.takeIf { it.sources === sources }?.chatInbox

    val hasOnlineSession: Boolean
        get() = (current.value as? DesktopSpace)?.online != null

    internal fun sourceRepository(sources: LocalDataSources?): SourceRepository? {
        val space = current.value as? DesktopSpace ?: return null
        if (space.sources !== sources) return null
        val active = session?.takeIf { it.account == space.context.accountId } ?: return null
        return active.sourceRepository(space.courseCache) { current.value === space && session === active }.also { repo ->
            repo.sourceEdited = { id, source, credential ->
                space.scope.launch {
                    space.online?.feeds?.sourceEdited(id, source, credential)
                    space.courseCache.forget(id, repo.isCurrent)
                }
            }
        }
    }

    private fun requireOnlineSession(): Pair<DesktopSpace, DesktopSession> {
        val space = current.value as? DesktopSpace
            ?: throw WorkspaceCollaborationException("空间正在切换，请稍后重试。")
        val active = session?.takeIf { it.account == space.context.accountId }
            ?: throw WorkspaceCollaborationException("当前未连接在线会话，请先在设置中登录账号。")
        return space to active
    }

    private fun mapCollaborationError(error: Throwable, fallback: String): WorkspaceCollaborationException {
        if (error is WorkspaceCollaborationException) return error
        val problem = error as? SyncProblem
        val message = when (problem?.code) {
            "UNAUTHENTICATED" -> "登录状态已过期，请前往设置重新登录。"
            "FORBIDDEN" -> "当前账号无权执行该协作操作。"
            "MEMBERSHIP_REVOKED", "MEMBERSHIP_CHANGED" -> "成员资格已变更，正在刷新工作区。"
            "NOT_FOUND" -> "未找到有效邀请或目标项目不可访问。"
            "INVITATION_EXPIRED" -> "邀请码已过期，请联系项目组长重新生成。"
            "INVITATION_REVOKED" -> "邀请码已被撤销。"
            "INVITATION_USED" -> "该单次邀请码已被使用。"
            "WORKSPACE_ARCHIVED" -> "项目已归档，当前无法变更邀请或共享设置。"
            "SNAPSHOT_CHANGED", "VERSION_CONFLICT" -> "项目内容刚刚发生变化，请重新确认后再试。"
            "VALIDATION_FAILED" -> "输入格式无效，请检查邀请码后重试。"
            else -> when (problem?.status) {
                401 -> "登录状态已过期，请前往设置重新登录。"
                403 -> "当前账号无权执行该协作操作。"
                404 -> "未找到目标记录或邀请码无效。"
                else -> fallback
            }
        }
        return WorkspaceCollaborationException(message)
    }

    private suspend fun syncImmediately(space: DesktopSpace, active: DesktopSession) {
        val sync = space.sources.sync ?: return
        publishIfCurrent(space) { account.value = account.value.copy(syncing = true) }
        val result = sync.synchronize(active)
        runCatching { space.graph.fixedEventUseCases.refresh() }
        runCatching { space.graph.taskUseCases.refresh() }
        publishIfCurrent(space) {
            account.value = account.value.copy(syncing = false, result = result)
            space.graph.localRevision.notifyChanged()
        }
    }

    suspend fun acceptProjectInvitation(token: String): String {
        val cleaned = token.trim()
        if (cleaned.isEmpty()) throw WorkspaceCollaborationException("请输入邀请码。")
        val (space, active) = requireOnlineSession()
        return try {
            val joined = active.acceptInvitation(cleaned)
            val id = joined["id"]?.jsonPrimitive?.contentOrNull
                ?: throw WorkspaceCollaborationException("已接受邀请，请刷新目录查看。")
            syncImmediately(space, active)
            id
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw mapCollaborationError(error, "加入项目失败，请核对邀请码与网络连接。")
        }
    }

    suspend fun prepareProjectSharing(workspaceId: String): WorkspaceSharingPreview {
        val (space, active) = requireOnlineSession()
        return try {
            syncImmediately(space, active)
            val scope = "workspace:$workspaceId"
            val data = requireNotNull(space.sources.sync).inventory(active, workspaceId)
            val files = data.files.flatMap { id ->
                active.authed("/resources/$id/attachments").getValue("items").jsonArray.map {
                    val file = it.jsonObject
                    file.getValue("fileName").jsonPrimitive.content + " · v" + file.getValue("versionNo")
                }
            }
            val current = active.scopes(listOf(scope)).getValue("scopes").jsonArray.singleOrNull {
                it.jsonObject["scopeKey"] == JsonPrimitive(scope)
            }
            check(current?.jsonObject?.get("revision") == JsonPrimitive(data.revision))
            WorkspaceSharingPreview(workspaceId, data.version, data.revision, data.tasks,
                data.events, data.resources, files)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw mapCollaborationError(error, "读取共享预览失败，请检查网络连接。")
        }
    }

    suspend fun confirmProjectSharing(preview: WorkspaceSharingPreview) {
        val (space, active) = requireOnlineSession()
        try {
            active.confirmSharing(preview.workspaceId, preview.baseVersion, preview.revision)
            syncImmediately(space, active)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw mapCollaborationError(error, "开启项目共享失败，请重试。")
        }
    }

    suspend fun loadProjectCollaboration(
        workspaceId: String,
        includeInvitations: Boolean,
    ): Pair<List<WorkspaceMemberItem>, List<WorkspaceInvitationItem>> {
        val (_, active) = requireOnlineSession()
        return try {
            val memberArray = active.listMembers(workspaceId)["items"]?.jsonArray.orEmpty()
            val members = memberArray.mapNotNull { el ->
                val obj = el.jsonObject
                val mId = obj["membershipId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val uId = obj["userId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val name = obj["displayName"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: uId.take(8)
                val role = obj["role"]?.jsonPrimitive?.contentOrNull ?: "MEMBER"
                val joined = obj["joinedAt"]?.jsonPrimitive?.contentOrNull
                WorkspaceMemberItem(mId, uId, name, role, joined)
            }
            val invites = if (includeInvitations) {
                active.listInvitations(workspaceId)["items"]?.jsonArray.orEmpty().mapNotNull { el ->
                    val obj = el.jsonObject
                    val invId = obj["invitationId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val exp = obj["expiresAt"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    WorkspaceInvitationItem(invId, exp)
                }
            } else {
                emptyList()
            }
            members to invites
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw mapCollaborationError(error, "加载项目成员信息失败，请重试。")
        }
    }

    suspend fun issueProjectInvitation(workspaceId: String, expiresInDays: Int = 7): WorkspaceInvitationItem {
        val (_, active) = requireOnlineSession()
        return try {
            val res = active.createInvitation(workspaceId, expiresInDays)
            WorkspaceInvitationItem(
                invitationId = res["invitationId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                expiresAt = res["expiresAt"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                issuedToken = res["token"]?.jsonPrimitive?.contentOrNull,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw mapCollaborationError(error, "生成邀请码失败，请重试。")
        }
    }

    suspend fun revokeProjectInvitation(workspaceId: String, invitationId: String) {
        val (_, active) = requireOnlineSession()
        try {
            active.revokeInvitation(workspaceId, invitationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw mapCollaborationError(error, "撤销邀请失败，请重试。")
        }
    }

    suspend fun removeProjectMember(workspaceId: String, userId: String, membershipId: String) {
        val (space, active) = requireOnlineSession()
        try {
            active.removeMember(workspaceId, userId, membershipId)
            syncImmediately(space, active)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw mapCollaborationError(error, "移除成员失败，请重试。")
        }
    }

    suspend fun leaveSharedProject(workspaceId: String, membershipId: String) {
        val (space, active) = requireOnlineSession()
        try {
            active.leaveWorkspace(workspaceId, membershipId)
            space.online?.feeds?.revoke(workspaceId)
            syncImmediately(space, active)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw mapCollaborationError(error, "退出共享项目失败，请重试。")
        }
    }


    // 唯一的开关库协程。宿主销毁后仍须排空原库事务，故由 requests.close() 结束。
    private val worker = CoroutineScope(Dispatchers.Main.immediate).launch {
        var mounted: DesktopSpace? = null
        try {
            for (request in requests) {
                mounted?.let { withContext(Dispatchers.IO) { it.sources.close() } }
                mounted = null
                if (!isLatest(request)) continue
                try {
                    val context = request.userId?.let { SpaceContext.account(it, request.generation) }
                        ?: SpaceContext.local(request.generation)
                    val next = withContext(Dispatchers.IO) { open(context) }
                    mounted = next
                    if (isLatest(request)) {
                        current.value = next
                        if (next.accountDisplayName != null) {
                            account.value = account.value.copy(displayName = next.accountDisplayName)
                        }
                        if (session == null && request.generation == 1L && request.userId != null) {
                            restore(next, request.userId)
                        } else connect(next)
                    } else next.invalidate()
                } catch (_: Exception) {
                    // 挂载失败保持锁定，不能退回其他账号或独立库。
                    if (isLatest(request)) current.value = DesktopSpaceState.Failed
                }
            }
        } finally {
            mounted?.let { withContext(Dispatchers.IO) { it.sources.close() } }
        }
    }

    private fun restore(space: DesktopSpace, user: String) {
        val store = credentials ?: return
        space.scope.launch {
            while (current.value === space && session == null && !account.value.signingIn) {
                account.value = account.value.copy(signingIn = true)
                try {
                    val saved = withContext(Dispatchers.IO) { store.load() }
                    if (saved == null || saved.account != user) {
                        account.value = account.value.copy(signingIn = false, result = SyncResult.NEED_LOGIN)
                        return@launch
                    }
                    val restored = client.restore(store, saved)
                    publishIfCurrent(space) {
                        session = restored
                        connect(space)
                        account.value = AccountStatus(displayName = restored.displayName ?: space.accountDisplayName)
                    }
                    return@launch
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    val retry = error.isTemporarySessionFailure()
                    publishIfCurrent(space) {
                        account.value = account.value.copy(signingIn = false,
                            result = if (retry) SyncResult.UNAVAILABLE else SyncResult.NEED_LOGIN)
                    }
                    if (!retry) return@launch
                    delay(15_000)
                }
            }
        }
    }

    init {
        // 先打开上次的个人缓存，联网核验成功后再启动同步。
        val cached = runCatching { SpaceContext.account(resumeFile.readText(), 0).accountId }.getOrNull()
        switchTo(cached)
        if (cached != null && credentials == null) account.value = AccountStatus(result = SyncResult.NEED_LOGIN)
    }

    private val events = viewModelScope.launch { sessionEvents.collect { session = null; switchTo(it) } }

    private suspend fun open(context: SpaceContext): DesktopSpace {
        val database = openDesktopDatabase(root.resolve(context.spaceId).resolve("kaixu.db"))
        try {
            // Room 延迟打开，先完成迁移与校验，再发布给 UI。
            database.useReaderConnection { }
            val sources = LocalDataSources(database, context)
            if (context.mode == SpaceMode.LOCAL) {
                WorkspaceFiles(sources, localResourceDirectory).apply {
                    recoverPendingImports()
                    recoverPendingDeletes()
                }
            }
            return DesktopSpace(sources).also { space ->
                context.accountId?.let { id ->
                    val accountDir = root.resolve("accounts/$id")
                    val nameFile = accountDir.resolve("display-name")
                    val freshName = pendingDisplayNames.remove(id)?.takeIf { it.isNotBlank() }
                    if (freshName != null) {
                        runCatching {
                            accountDir.mkdirs()
                            nameFile.writeText(freshName, Charsets.UTF_8)
                        }
                    }
                    space.accountDisplayName = freshName
                        ?: runCatching { nameFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)?.trim() }
                            .getOrNull()
                            ?.takeIf { it.isNotEmpty() }
                    val prefs = ChatPreferences(accountDir, id)
                    try {
                        prefs.load()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        space.invalidChatSettings = true
                    }
                    space.chatPreferences = prefs
                }
            }
        } catch (error: Throwable) {
            database.close()
            throw error
        }
    }

    private fun isLatest(request: Request) = latest == request && current.value != DesktopSpaceState.Closed

    private fun switchTo(userId: String?) {
        val previous = current.value
        if (previous == DesktopSpaceState.Closed) return
        account.value = AccountStatus()
        latest = Request(userId, latest.generation + 1)
        current.value = DesktopSpaceState.Switching
        (previous as? DesktopSpace)?.invalidate()
        requests.trySend(latest)
    }

    fun retry() {
        if (current.value == DesktopSpaceState.Failed) switchTo(latest.userId)
    }

    /** 外部回调即使不响应取消，也必须在主线程核对挂载身份后才能发布。 */
    suspend fun publishIfCurrent(space: DesktopSpace, publish: () -> Unit) = withContext(Dispatchers.Main.immediate) {
        if (current.value === space) publish()
    }

    private fun stop() {
        events.cancel()
        session = null
        val previous = current.value
        current.value = DesktopSpaceState.Closed
        (previous as? DesktopSpace)?.invalidate()
        requests.close()
    }

    suspend fun shutdown() = withContext(Dispatchers.Main.immediate) {
        stop()
        worker.join()
    }

    override fun onCleared() {
        stop()
    }
}

internal suspend fun LocalDataSources.saveCandidateLocation(eventId: String, location: String) = writeTransaction {
    val event = requireNotNull(fixedEvents.findEventById(eventId))
    check(event.createdBy == actorId)
    // 重试确认时保留用户已编辑的地点及其他本机详情。
    if (event.localNotes.location.isBlank() && location.isNotBlank()) {
        check(fixedEvents.updateEvent(event.copy(localNotes = event.localNotes.copy(location = location.trim()))))
    }
}
