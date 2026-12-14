package com.kaixu.desktop.app

import androidx.lifecycle.ViewModel
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.desktop.sync.DesktopApi
import com.kaixu.desktop.sync.DesktopSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.room.useReaderConnection
import com.kaixu.app.di.AppGraph
import com.kaixu.core.session.SpaceContext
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
)

sealed interface DesktopSpaceState {
    data object Switching : DesktopSpaceState
    data object Failed : DesktopSpaceState
    data object Closed : DesktopSpaceState
}

/** 一个挂载独占导航 ViewModel、后台订阅、依赖图及数据库。 */
class DesktopSpace internal constructor(val sources: LocalDataSources) : DesktopSpaceState, ViewModelStoreOwner {
    val context = sources.context
    val graph = AppGraph(sources)
    override val viewModelStore = ViewModelStore()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    internal fun invalidate() {
        sources.invalidate()
        scope.cancel()
        viewModelStore.clear()
    }
}

/**
 * sessionEvents 由认证模块注入。每次登录/重绑发已核验的服务端 UUID，显式退出发 null。
 * 不使用可合并同值的登录状态来表示重登，不接收邮箱、昵称、凭据或未认证的输入。
 */
class DesktopAppContainer(
    sessionEvents: Flow<String?> = emptyFlow(),
    private val root: File = defaultDesktopDatabaseFile().parentFile.parentFile,
) : ViewModel() {
    private data class Request(val userId: String?, val generation: Long)
    internal val localResourceDirectory = root.resolve("local/resources")
    private val requests = Channel<Request>(Channel.CONFLATED)
    private val current = MutableStateFlow<DesktopSpaceState>(DesktopSpaceState.Switching)
    val state = current.asStateFlow()
    private var latest = Request(null, 0)
    private var session: DesktopSession? = null
    private val account = MutableStateFlow(AccountStatus())
    val accountStatus = account.asStateFlow()

    fun login(email: String, password: String) {
        val space = current.value as? DesktopSpace ?: return
        if (account.value.signingIn) return
        account.value = account.value.copy(signingIn = true, error = null)
        space.scope.launch {
            try {
                val confirmed = DesktopApi().login(email, password)
                publishIfCurrent(space) {
                    val previous = session
                    session = confirmed
                    switchTo(confirmed.account)
                    if (previous != null) revokeSession(previous)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                publishIfCurrent(space) {
                    account.value = account.value.copy(signingIn = false, error = "登录失败，请检查账号和服务连接。")
                }
            }
        }
    }

    fun logout() {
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
        space.scope.launch {
            sync.requests.collect {
                delay(250)
                publishIfCurrent(space) { account.value = account.value.copy(syncing = true) }
                val result = sync.synchronize(remote)
                // 即使撤权后另一范围读取失败，也要移除仓储内的旧任务快照。
                try {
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

    fun synchronize() { (current.value as? DesktopSpace)?.sources?.sync?.request() }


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
                        connect(next)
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

    init { switchTo(null) }

    private val events = viewModelScope.launch { sessionEvents.collect { session = null; switchTo(it) } }

    private suspend fun open(context: SpaceContext): DesktopSpace {
        val database = openDesktopDatabase(root.resolve(context.spaceId).resolve("kaixu.db"))
        try {
            // Room 延迟打开，先完成迁移与校验，再发布给 UI。
            database.useReaderConnection { }
            val sources = LocalDataSources(database, context)
            if (context.mode == SpaceMode.LOCAL) {
                WorkspaceFiles(sources, localResourceDirectory).recoverPendingImports()
            }
            return DesktopSpace(sources)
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
