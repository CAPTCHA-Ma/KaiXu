package com.kaixu.android.presentation.viewmodel

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaixu.android.data.OnlineSession
import com.kaixu.android.data.SignIn
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.data.datasource.remote.*
import com.kaixu.domain.model.workspaces.WorkspaceKind
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal sealed interface Content {
    data class Login(val message: String? = null) : Content
    data object Loading : Content
    data object Offline : Content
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
    val laterPage: Boolean = false,
)

/** 返回路径只持有 ID。任何跳转、重连、前台恢复都重新授权，不回放页面。 */
private data class Target(val root: String? = null, val course: String? = null, val task: String? = null) {
    fun parent() = when {
        task != null -> copy(task = null)
        course != null -> copy(course = null)
        else -> Target()
    }
}

internal class WorkspaceViewModel(
    private val auth: SignIn,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) : ViewModel() {
    private val current = MutableStateFlow(WorkspaceState())
    val state = current.asStateFlow()
    private var active = false
    private var session: OnlineSession? = null
    private var expires = 0L
    private var timer: Job? = null
    private var request: Job? = null
    private var round = 0L
    private var target = Target()
    private val filters = mutableMapOf<String, DirectoryFilter>()
    private val searches = mutableMapOf<String, String>()
    private val filter get() = filters[session?.context?.accountId] ?: DirectoryFilter()

    private fun show(content: Content, later: Boolean = false) {
        val directory = content is Content.Directory
        current.value = WorkspaceState(content, session != null, target.root != null,
            if (directory) filter else DirectoryFilter(),
            if (directory) searches[session?.context?.accountId].orEmpty() else "", later)
    }

    private fun invalidate() {
        round++
        request?.cancel()
        request = null
    }

    fun availability(foregroundAndOnline: Boolean) {
        if (active == foregroundAndOnline) return
        active = foregroundAndOnline
        if (active) refresh() else {
            invalidate()
            show(Content.Offline)
        }
    }

    fun login(email: String, password: String) {
        if (!active || session != null || current.value.content !is Content.Login) return
        invalidate()
        val generation = round
        val started = now()
        show(Content.Loading)
        request = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val next = auth.login(email, password, generation)
                if (generation != round || !isActive) return@launch
                session = next
                expires = started + next.lifetimeMs
                timer = viewModelScope.launch {
                    delay((expires - now()).coerceAtLeast(1))
                    if (session === next) signOut(expired = true)
                }
                refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (generation == round) show(Content.Login(
                    if ((failure as? SyncProblem)?.status == 401) "邮箱或密码不正确，请重新登录"
                    else "登录失败，请检查网络和服务后重试"
                ))
            }
        }
        request?.start()
    }

    fun signOut(expired: Boolean = false) {
        invalidate()
        timer?.cancel()
        timer = null
        session = null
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
        if (active) read(target.parent()) else {
            target = target.parent()
            show(Content.Offline)
        }
    }
    fun refresh() = read(target)

    private fun read(destination: Target, cursor: String? = null) {
        if (!active) return
        val owner = session ?: return show(Content.Login())
        if (now() >= expires) return signOut(expired = true)
        invalidate()
        val ticket = round
        target = destination
        show(Content.Loading)
        request = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = owner.reads.load(destination, cursor)
                if (ticket != round || owner !== session || !isActive) return@launch
                if (now() >= expires) return@launch signOut(expired = true)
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
                    else -> show(Content.Failed)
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
